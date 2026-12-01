package com.digest.agent.embedding;

import com.digest.agent.web.DigestRoutes;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonValue;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

public sealed interface HistoryResponse {
    Status status();

    enum Status {
        OK, PARTIAL, ERROR;

        @JsonValue
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    record Result(Status status, LocalDate from, LocalDate until, List<Match> matches,
                  @JsonInclude(JsonInclude.Include.NON_NULL) String message) implements HistoryResponse {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Match(Long digestId, String title, Instant createdAt, int chunkIndex, String text, double score,
                 Long scheduleId, String scheduleTitle) {
        @JsonProperty("digestPath")
        public String digestPath() {
            return DigestRoutes.path(digestId);
        }
    }

    record SearchError(String code, String message, boolean retryable,
                       @JsonInclude(JsonInclude.Include.NON_NULL) List<ErrorDetail> details) implements HistoryResponse {
        @Override
        @JsonProperty("status")
        public Status status() {
            return Status.ERROR;
        }
    }

    record ErrorDetail(String field, String message) {}
}
