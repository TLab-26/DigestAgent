package com.digest.agent.scheduler;

import java.time.Instant;

import org.springframework.stereotype.Component;

import com.digest.agent.domain.entity.Schedule;

@Component
public class SchedulerChecker {
    public boolean isEligible(Schedule schedule, Instant now) {
        return schedule != null && schedule.isActive() && schedule.getDeletedAt() == null
                && (schedule.getLockedUntil() == null || !schedule.getLockedUntil().isAfter(now));
    }

    public boolean isDue(Schedule schedule, Instant now) {
        return isEligible(schedule, now) && schedule.getNextRunAt() != null
                && !schedule.getNextRunAt().isAfter(now);
    }
}
