package com.digest.agent.scheduler;

import java.time.Instant;
import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.digest.agent.domain.exception.MissingScheduleTaskException;
import com.digest.agent.domain.exception.ScheduleExecutionException;
import com.digest.agent.domain.repository.ScheduleRepository;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class SchedulerRunner {
    private final ScheduleRepository scheduleRepository;
    private final List<ScheduleTask> tasks;
    private final SchedulerChecker checker;
    private final ScheduleUpdater updater;

    @Transactional
    public void run(Long scheduleId) {
        var schedule = scheduleRepository.findForExecution(scheduleId).orElse(null);
        var now = Instant.now();
        if (!checker.isEligible(schedule, now)) {
            return;
        }
        Instant storedNextRunAt = schedule.getNextRunAt();
        updater.initializeNextRun(schedule);
        if (!checker.isDue(schedule, now)) {
            return;
        }
        if (tasks.isEmpty()) {
            throw new MissingScheduleTaskException(scheduleId);
        }
        for (ScheduleTask task : tasks) {
            try {
                task.execute(schedule);
            } catch (RuntimeException exception) {
                throw new ScheduleExecutionException(scheduleId, storedNextRunAt, exception);
            }
        }
        scheduleRepository.clearFailure(scheduleId);
        updater.completeRun(schedule, now, Instant.now());
    }
}