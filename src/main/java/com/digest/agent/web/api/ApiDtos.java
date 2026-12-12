package com.digest.agent.web.api;

import java.time.Instant;
import java.util.List;

public final class ApiDtos {

    private ApiDtos() {
    }

    public record PageDto<T>(List<T> items, String nextCursor) {
    }

    public record SessionDto(String id, String title, Instant createdAt, Instant updatedAt,
                             String timezone, ChatRequestDto latestRequest) {
    }

    public record ChatRequestDto(String requestId, String sessionId, String status,
                                 String userMessageId, String assistantMessageId,
                                 Instant createdAt, Instant updatedAt, ApiErrorBody error) {
    }

    public record ApiErrorBody(String code, String message, boolean retryable,
                               List<ApiErrorDetail> details) {
    }

    public record ApiErrorDetail(String field, String message) {
    }

    public record ApiErrorResponse(ApiErrorBody error) {
    }

    public record ToolCallDto(String id, String name, Object arguments) {
    }

    public record DigestSummaryDto(String id, String title, Instant createdAt, String timezone,
                                   String scheduleId, String scheduleTitle) {
    }

    public record DigestDetailDto(String id, String title, Instant createdAt, String timezone,
                                  String scheduleId, String scheduleTitle, String content) {
    }

    public record ChatItemDto(String id, String sequence, Instant createdAt, String kind,
                              String role, String content, String requestId,
                              List<ToolCallDto> toolCalls, String toolCallId,
                              DigestSummaryDto digest) {
    }

    public record HistoryPageDto(List<ChatItemDto> items, String nextBeforeSequence,
                                 String nextAfterSequence, boolean hasMore,
                                 ChatRequestDto latestRequest) {
    }

    public record SourceDto(String id, String name, String url, String status) {
    }

    public record ScheduleErrorDto(String code, String message, Instant occurredAt) {
    }

    public record ScheduleDto(String id, String title, String state, String cronExpression,
                              String timezone, String promptTemplate, List<SourceDto> sources,
                              Instant lastRunAt, Instant nextRunAt, ScheduleErrorDto lastError,
                              Instant createdAt, String originSessionId) {
    }
}
