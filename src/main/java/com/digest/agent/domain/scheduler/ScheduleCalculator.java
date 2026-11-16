package com.digest.agent.domain.scheduler;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;

import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;

import com.digest.agent.domain.entity.Schedule;
import com.digest.agent.domain.exception.InvalidScheduleCronException;
import com.digest.agent.domain.exception.InvalidScheduleTimezoneException;

@Component
public class ScheduleCalculator {
    public void validate(Schedule schedule) {
        parseCron(schedule);
        userZone(schedule);
    }

    public Instant nextRun(Schedule schedule, Instant after) {
        return nextRun(parseCron(schedule), after, userZone(schedule));
    }

    private CronExpression parseCron(Schedule schedule) {
        if (schedule.getCronExpression() == null) {
            throw new InvalidScheduleCronException(schedule.getId(), "cron expression is missing");
        }
        try {
            return CronExpression.parse(schedule.getCronExpression());
        } catch (IllegalArgumentException exception) {
            throw new InvalidScheduleCronException(schedule.getId(), "invalid cron expression", exception);
        }
    }

    private ZoneId userZone(Schedule schedule) {
        if (schedule.getUser() == null || schedule.getUser().getTimezone() == null) {
            throw new InvalidScheduleTimezoneException(schedule.getId(), "user timezone is missing");
        }
        try {
            return ZoneId.of(schedule.getUser().getTimezone());
        } catch (DateTimeException exception) {
            throw new InvalidScheduleTimezoneException(schedule.getId(), "invalid user timezone", exception);
        }
    }

    private Instant nextRun(CronExpression cron, Instant after, ZoneId zone) {
        var next = cron.next(after.atZone(zone));
        return next == null ? null : next.toInstant();
    }
}