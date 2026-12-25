package com.digest.agent.domain.repository;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;

@Repository
public class DigestChunkSearchImpl implements DigestChunkSearch {

    private final JdbcClient jdbcClient;
    private final double minScore;

    public DigestChunkSearchImpl(JdbcClient jdbcClient,
                                 @Value("${digest.embedding.min-score}") double minScore) {
        if (!Double.isFinite(minScore) || minScore < 0 || minScore > 1) {
            throw new IllegalArgumentException("Порог сходства для сводок должен быть от 0 до 1");
        }
        this.jdbcClient = jdbcClient;
        this.minScore = minScore;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true,
            timeoutString = "${digest.embedding.search-timeout-seconds:3}")
    public Result search(Long userId, Instant from, Instant until, String vector) {
        return executeSearch(userId, from, until, vector, null);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true,
            timeoutString = "${digest.embedding.search-timeout-seconds:3}")
    public Result search(Long userId, Instant from, Instant until, String vector, Long scheduleId) {
        return executeSearch(userId, from, until, vector, scheduleId);
    }

    private Result executeSearch(Long userId, Instant from, Instant until, String vector, Long scheduleId) {
        var rows = jdbcClient.sql("""
                WITH scoped AS MATERIALIZED (
                    SELECT id, indexed_content_hash
                    FROM digests
                    WHERE user_id = :userId AND content !~ '^[[:space:]]*$'
                      AND (CAST(:fromDate AS timestamptz) IS NULL OR created_at >= :fromDate)
                      AND (CAST(:untilDate AS timestamptz) IS NULL OR created_at < :untilDate)
                      AND (CAST(:scheduleId AS bigint) IS NULL OR schedule_id = :scheduleId)
                ), nearest AS MATERIALIZED (
                    SELECT c.id AS chunk_id, d.id AS digest_id, c.chunk_index,
                           1 - (c.embedding <=> CAST(:vector AS vector)) AS score
                    FROM scoped d
                    JOIN digest_chunks c ON c.digest_id = d.id AND c.user_id = :userId
                    WHERE d.indexed_content_hash IS NOT NULL
                    ORDER BY score DESC, d.id, c.chunk_index
                    LIMIT 5
                )
                SELECT coverage.partial, m.*, c.chunk_text, d.title, d.created_at, d.schedule_id,
                       s.title AS schedule_title
                FROM (SELECT EXISTS (
                    SELECT 1 FROM scoped WHERE indexed_content_hash IS NULL
                ) AS partial) coverage
                LEFT JOIN nearest m ON m.score >= :minScore
                LEFT JOIN digest_chunks c ON c.id = m.chunk_id
                LEFT JOIN digests d ON d.id = m.digest_id
                LEFT JOIN schedules s ON s.id = d.schedule_id AND s.user_id = :userId
                ORDER BY m.score DESC NULLS LAST, m.digest_id, m.chunk_index
                """)
                .param("userId", userId)
                .param("fromDate", utc(from), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("untilDate", utc(until), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("scheduleId", scheduleId, Types.BIGINT)
                .param("vector", vector)
                .param("minScore", minScore)
                .query((result, rowNum) -> {
                    Long digestId = result.getObject("digest_id", Long.class);
                    Match match = digestId == null ? null : new Match(
                            digestId, result.getString("title"),
                            result.getObject("created_at", OffsetDateTime.class).toInstant(),
                            result.getInt("chunk_index"), result.getString("chunk_text"),
                            result.getDouble("score"), result.getObject("schedule_id", Long.class),
                            result.getString("schedule_title"));
                    return new SearchRow(result.getBoolean("partial"), match);
                })
                .list();
        return new Result(rows.getFirst().partial(),
                rows.stream().map(SearchRow::match).filter(Objects::nonNull).toList());
    }

    private OffsetDateTime utc(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    private record SearchRow(boolean partial, Match match) {}
}
