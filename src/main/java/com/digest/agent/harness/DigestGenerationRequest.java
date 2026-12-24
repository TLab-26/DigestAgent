package com.digest.agent.harness;

import org.springframework.ai.tool.ToolCallback;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

public record DigestGenerationRequest(
        Long userId,
        ZoneId timezone,
        Long scheduleId,
        String scheduleTitle,
        String promptTemplate,
        Instant periodFrom,
        Instant periodTo,
        int periodHours,
        String sourceData,
        List<String> activeSourceNames,
        List<ToolCallback> extraTools
) {
}
