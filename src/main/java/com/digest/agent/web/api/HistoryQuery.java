package com.digest.agent.web.api;

import com.digest.agent.domain.entity.User;
import tools.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
public class HistoryQuery {

    private static final String ITEMS_CTE = """
            WITH items AS (
                SELECT m.id AS item_id, 'message' AS kind, m.created_at, m.role::text AS role,
                       m.content, m.tool_calls::text AS tool_calls, m.tool_call_id, m.request_id,
                       NULL::bigint AS digest_id, NULL::varchar AS digest_title,
                       NULL::bigint AS digest_schedule_id, NULL::varchar AS digest_schedule_title
                FROM chat_messages m
                WHERE m.session_id = :sessionId
                UNION ALL
                SELECT d.id, 'digest', d.created_at, 'assistant', d.content, NULL, NULL, NULL,
                       d.id, d.title, d.schedule_id, s.title
                FROM digests d
                JOIN schedules s ON s.id = d.schedule_id
                WHERE s.origin_session_id = :sessionId
            ), numbered AS (
                SELECT *, row_number() OVER (ORDER BY created_at, kind, item_id) AS seq FROM items
            )
            """;

    static final long DIGEST_ITEM_ID_BASE = 1_000_000_000_000L;

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    public HistoryQuery(JdbcClient jdbcClient, ObjectMapper objectMapper) {
        this.jdbcClient = jdbcClient;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ApiDtos.HistoryPageDto history(Long sessionId, Long before, Long after, int limit, User user) {
        long maxSequence = maxSequence(sessionId);
        if (after != null && after > maxSequence) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CURSOR",
                    "Не удалось продолжить чтение истории.", false,
                    List.of(new ApiDtos.ApiErrorDetail("afterSequence",
                            "Укажите номер не больше последнего опубликованного.")));
        }

        List<Row> rows;
        boolean more;
        if (before != null) {
            rows = query(sessionId, "seq < :cursor", "seq DESC", before, limit);
            rows = reversed(rows);
            more = false;
        } else if (after != null) {
            rows = query(sessionId, "seq > :cursor", "seq ASC", after, limit);
            more = !rows.isEmpty() && maxSequence > rows.get(rows.size() - 1).seq();
        } else {
            rows = query(sessionId, "1 = 1", "seq DESC", null, limit);
            rows = reversed(rows);
            more = false;
        }

        List<ApiDtos.ChatItemDto> items = new ArrayList<>(rows.size());
        for (Row row : rows) {
            items.add(toItem(row, user));
        }

        String nextBefore = null;
        if (!rows.isEmpty() && after == null && rows.get(0).seq() > 1) {
            nextBefore = Long.toString(rows.get(0).seq());
        }
        String nextAfter;
        if (after != null) {
            nextAfter = rows.isEmpty() ? Long.toString(after) : Long.toString(rows.get(rows.size() - 1).seq());
        } else if (before != null) {
            nextAfter = null;
        } else {
            nextAfter = rows.isEmpty() ? "0" : Long.toString(rows.get(rows.size() - 1).seq());
        }

        return new ApiDtos.HistoryPageDto(items, nextBefore, nextAfter, more,
                latestRequest(sessionId, user.getTimezone()));
    }

    public ApiDtos.ChatRequestDto latestRequest(Long sessionId, String timezone) {
        return requestBy(sessionId, null, timezone);
    }

    public ApiDtos.ChatRequestDto request(Long sessionId, UUID requestId, String timezone) {
        return requestBy(sessionId, requestId, timezone);
    }

    private ApiDtos.ChatRequestDto requestBy(Long sessionId, UUID requestId, String timezone) {
        String filter = requestId == null ? "" : "\n                          and m.request_id = :requestId\n";
        var statement = jdbcClient.sql("""
                        SELECT m.id AS user_message_id, m.request_id, m.created_at, m.updated_at, m.done,
                               m.request_status, m.error_code, m.error_message,
                               (SELECT a.id FROM chat_messages a
                                 WHERE a.session_id = m.session_id
                                   AND a.request_id = m.request_id
                                   AND a.role = 'assistant'
                                 ORDER BY a.created_at DESC, a.id DESC LIMIT 1) AS assistant_message_id
                        FROM chat_messages m
                        WHERE m.session_id = :sessionId
                          and m.role = 'user'
                          and m.request_id is not null
                        """ + filter + """
                        ORDER BY m.created_at DESC, m.id DESC
                        LIMIT 1
                        """)
                .param("sessionId", sessionId);
        if (requestId != null) {
            statement = statement.param("requestId", requestId);
        }
        List<ApiDtos.ChatRequestDto> found = statement.query((rs, rowNum) -> toRequest(rs, sessionId, timezone))
                .list();
        return found.isEmpty() ? null : found.get(0);
    }

    private ApiDtos.ChatRequestDto toRequest(ResultSet rs, Long sessionId, String timezone) throws SQLException {
        long userId = rs.getLong("user_message_id");
        UUID requestId = rs.getObject("request_id", UUID.class);
        boolean done = rs.getBoolean("done");
        Long lastAssistantId = rs.getObject("assistant_message_id", Long.class);
        Instant created = instant(rs, "created_at");
        Instant updated = instant(rs, "updated_at");
        String storedStatus = rs.getString("request_status");
        String status = storedStatus != null
                ? storedStatus
                : done ? (lastAssistantId == null ? "failed" : "succeeded") : "running";
        Long assistantId = "succeeded".equals(status) ? lastAssistantId : null;
        ApiDtos.ApiErrorBody error = null;
        if ("failed".equals(status)) {
            String code = rs.getString("error_code");
            String message = rs.getString("error_message");
            error = new ApiDtos.ApiErrorBody(
                    code == null || code.isBlank() ? "AGENT_FAILED" : code,
                    message == null || message.isBlank()
                            ? "Не удалось получить ответ агента. Проверьте историю перед новой отправкой: "
                            + "часть действий могла выполниться."
                            : message,
                    false, List.of());
        }
        return new ApiDtos.ChatRequestDto(requestId.toString(), Long.toString(sessionId), status,
                Long.toString(userId), assistantId == null ? null : Long.toString(assistantId),
                created, updated == null ? created : updated, error);
    }

    private long maxSequence(Long sessionId) {
        return jdbcClient.sql(ITEMS_CTE + "select coalesce(max(seq), 0) from numbered")
                .param("sessionId", sessionId)
                .query(Long.class)
                .single();
    }

    private List<Row> query(Long sessionId, String where, String order, Long cursor, int limit) {
        var statement = jdbcClient.sql(ITEMS_CTE + "SELECT * FROM numbered WHERE " + where
                        + " ORDER BY " + order + " LIMIT :limit")
                .param("sessionId", sessionId)
                .param("limit", limit);
        if (cursor != null) {
            statement = statement.param("cursor", cursor);
        }
        return statement.query(this::toRow).list();
    }

    private Row toRow(ResultSet rs, int rowNum) throws SQLException {
        Long digestId = rs.getObject("digest_id", Long.class);
        ApiDtos.DigestSummaryDto digest = null;
        if (digestId != null) {
            Long scheduleId = rs.getObject("digest_schedule_id", Long.class);
            digest = new ApiDtos.DigestSummaryDto(Long.toString(digestId),
                    rs.getString("digest_title"), instant(rs, "created_at"), null,
                    scheduleId == null ? null : Long.toString(scheduleId),
                    rs.getString("digest_schedule_title"));
        }
        return new Row(rs.getLong("item_id"), rs.getString("kind"), rs.getString("role"),
                rs.getString("content"), rs.getString("tool_calls"), rs.getString("tool_call_id"),
                rs.getObject("request_id", UUID.class), instant(rs, "created_at"),
                rs.getLong("seq"), digest);
    }

    private ApiDtos.ChatItemDto toItem(Row row, User user) {
        ApiDtos.DigestSummaryDto digest = row.digest();
        if (digest != null) {
            digest = new ApiDtos.DigestSummaryDto(digest.id(), digest.title(), digest.createdAt(),
                    user.getTimezone(), digest.scheduleId(), digest.scheduleTitle());
        }
        List<ApiDtos.ToolCallDto> toolCalls = parseToolCalls(row.toolCalls());
        long itemId = digest == null
                ? row.id()
                : DIGEST_ITEM_ID_BASE + Long.parseLong(digest.id());
        return new ApiDtos.ChatItemDto(Long.toString(itemId), Long.toString(row.seq()),
                row.createdAt(), row.kind(), row.role(), row.content(),
                row.requestId() == null ? null : row.requestId().toString(),
                toolCalls, row.toolCallId(), digest);
    }

    @SuppressWarnings("unchecked")
    private List<ApiDtos.ToolCallDto> parseToolCalls(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<Map<String, Object>> parsed = objectMapper.readValue(json, List.class);
            List<ApiDtos.ToolCallDto> calls = new ArrayList<>(parsed.size());
            for (var call : parsed) {
                Object id = call.get("id");
                Object name = call.get("name");
                if (name == null) {
                    name = call.get("function");
                }
                Object arguments = call.get("arguments");
                calls.add(new ApiDtos.ToolCallDto(id == null ? null : id.toString(),
                        name == null ? null : name.toString(), arguments(arguments)));
            }
            return calls;
        } catch (Exception exception) {
            return List.of();
        }
    }

    private Object arguments(Object raw) {
        if (raw == null) {
            return "";
        }
        if (!(raw instanceof String text)) {
            return raw;
        }
        try {
            var node = objectMapper.readTree(text);
            if (node != null && node.isObject()) {
                return node;
            }
        } catch (Exception ignored) {
            return text;
        }
        return text;
    }

    private static List<Row> reversed(List<Row> rows) {
        List<Row> copy = new ArrayList<>(rows);
        Collections.reverse(copy);
        return copy;
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private record Row(long id, String kind, String role, String content, String toolCalls,
                       String toolCallId, UUID requestId, Instant createdAt, long seq,
                       ApiDtos.DigestSummaryDto digest) {
    }
}
