package com.digest.agent.scheduler;

import com.digest.agent.domain.entity.Schedule;

@FunctionalInterface
public interface ScheduleTask {
    void execute(Schedule schedule);
}