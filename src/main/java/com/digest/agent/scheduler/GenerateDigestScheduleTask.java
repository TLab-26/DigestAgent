package com.digest.agent.scheduler;

import com.digest.agent.domain.entity.Schedule;
import com.digest.agent.service.DigestGenerationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class GenerateDigestScheduleTask implements ScheduleTask {

    private final DigestGenerationService digestGenerationService;

    @Override
    public void execute(Schedule schedule) {
        digestGenerationService.generate(schedule);
    }
}
