package com.digest.agent.scheduler;

import java.time.Instant;

import org.springframework.stereotype.Component;

import com.digest.agent.domain.entity.Schedule;
import com.digest.agent.domain.exception.InvalidScheduleException;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class ScheduleUpdater {
    private final ScheduleCalculator calculator;

    public void initializeNextRun(Schedule schedule) {
        if (schedule.getNextRunAt() != null) {
            calculator.validate(schedule);
            return;
        }
        var baseline = schedule.getLastRunAt() != null
                ? schedule.getLastRunAt() : schedule.getCreatedAt();
        if (baseline == null) {
            throw new InvalidScheduleException(schedule.getId(), "creation time and last run time are missing");
        }
        updateNextRun(schedule, baseline);
    }

    public void completeRun(Schedule schedule, Instant startedAt, Instant completedAt) {
        updateNextRun(schedule, completedAt);
        schedule.setLastRunAt(startedAt);
        schedule.setLastErrorCode(null);
        schedule.setLastErrorMessage(null);
        schedule.setLastErrorAt(null);
        schedule.setLockedUntil(null);
    }

    private void updateNextRun(Schedule schedule, Instant after) {
        var next = calculator.nextRun(schedule, after);
        schedule.setNextRunAt(next);
        if (next == null) {
            schedule.setActive(false);
        }
    }
}
