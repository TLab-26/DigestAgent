package com.digest.agent.scheduler;

import com.digest.agent.domain.exception.InvalidScheduleRequestException;
import com.digest.agent.domain.exception.ScheduleExecutionException;
import com.digest.agent.domain.exception.SchedulePollingException;
import com.digest.agent.domain.exception.ScheduleSubmissionException;
import com.digest.agent.domain.repository.ScheduleRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import com.digest.agent.domain.exception.DigestSaveException;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;

@Slf4j
@Component
public class SchedulerWorker {
    private static final Duration RETRY_DELAY = Duration.ofMinutes(5);
    private static final int BATCH_SIZE = 100;
    private final ScheduleRepository scheduleRepository;
    private final SchedulerRunner runner;
    private final TaskExecutor executor;
    private final Set<Long> pending = ConcurrentHashMap.newKeySet();

    public SchedulerWorker(SchedulerRunner runner,
            @Qualifier("scheduleExecutor") TaskExecutor executor, ScheduleRepository scheduleRepository) {
        this.scheduleRepository = scheduleRepository;
        this.runner = runner;
        this.executor = executor;
    }

    public boolean submit(Long scheduleId) {
        if (scheduleId == null) {
            throw new ScheduleSubmissionException(null, new InvalidScheduleRequestException("schedule id is null"));
        }
        if (!pending.add(scheduleId)) {
            return true;
        }
        try {
            executor.execute(() -> {
                try {
                    runner.run(scheduleId);
                } catch (ScheduleExecutionException exception) {
                    log.error("Failed to execute schedule {}", scheduleId, exception);
                    var now = Instant.now();
                    String code = saveFailure(exception) ? "DIGEST_SAVE_FAILED" : "DIGEST_GENERATION_FAILED";
                    String message = "DIGEST_SAVE_FAILED".equals(code)
                            ? "Не удалось сохранить подготовленную сводку."
                            : "Не удалось получить данные источников.";
                    try {
                        scheduleRepository.recordFailure(scheduleId, code, message, now);
                    } catch (RuntimeException storageFailure) {
                        log.error("Failed to store schedule {} error", scheduleId, storageFailure);
                    }
                    try {
                        scheduleRepository.deferFailedRun(scheduleId, exception.getStoredNextRunAt(), now, now.plus(RETRY_DELAY));
                    } catch (RuntimeException storageFailure) {
                        log.error("Failed to defer schedule {} after generation failure", scheduleId, storageFailure);
                    }
                } catch (Exception exception) {
                    log.error("Failed to run schedule {}", scheduleId, exception);
                } finally {
                    pending.remove(scheduleId);
                }
            });
            return true;
        } catch (RejectedExecutionException exception) {
            pending.remove(scheduleId);
            log.debug("Scheduler pool is full or shutting down; schedule {} will be retried", scheduleId);
            return false;
        } catch (RuntimeException exception) {
            pending.remove(scheduleId);
            throw new ScheduleSubmissionException(scheduleId, exception);
        }
    }
    @Scheduled(fixedDelayString = "${digest.scheduler.poll-delay-ms:10000}")
    public void checkSchedules() {
        var now = Instant.now();
        long afterId = 0;
        while (true) {
            List<Long> ids;
            try {
                ids = scheduleRepository.findDueIds(now, afterId, Limit.of(BATCH_SIZE));
            } catch (DataAccessException exception) {
                log.error("Failed to poll schedules; the next poll will retry",
                        new SchedulePollingException(afterId, exception));
                return;
            }
            for (Long id : ids) {
                if (!trySubmit(id)) {
                    return;
                }
            }
            if (ids.size() < BATCH_SIZE) {
                return;
            }
            afterId = ids.getLast();
        }
    }

    private boolean saveFailure(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof DigestSaveException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private boolean trySubmit(Long id) {
        try {
            return submit(id);
        } catch (ScheduleSubmissionException exception) {
            log.error("Could not submit schedule {}; continuing with other schedules", id, exception);
            return true;
        }
    }

}
