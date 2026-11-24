package com.digest.agent.embedding;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

@Repository
@RequiredArgsConstructor
public class EmbeddingProviderState {

    private final JdbcClient jdbcClient;

    public State find(String configId) {
        return jdbcClient.sql("""
                SELECT pause_until, key_blocked FROM embedding_openrouter_state WHERE config_id = :configId
                """)
                .param("configId", configId)
                .query((rs, rowNum) -> {
                    OffsetDateTime pauseUntil = rs.getObject("pause_until", OffsetDateTime.class);
                    return new State(pauseUntil == null ? null : pauseUntil.toInstant(), rs.getBoolean("key_blocked"));
                })
                .optional()
                .orElseGet(() -> new State(null, false));
    }

    public void pause(String configId, Instant until) {
        update(configId, until.atOffset(ZoneOffset.UTC), false);
    }

    public void blockKey(String configId) {
        update(configId, null, true);
    }

    private void update(String configId, OffsetDateTime until, boolean keyBlocked) {
        jdbcClient.sql("""
                INSERT INTO embedding_openrouter_state (config_id, pause_until, key_blocked)
                VALUES (:configId, :until, :keyBlocked)
                ON CONFLICT (config_id) DO UPDATE SET
                    pause_until = GREATEST(embedding_openrouter_state.pause_until, EXCLUDED.pause_until),
                    key_blocked = embedding_openrouter_state.key_blocked OR EXCLUDED.key_blocked
                """)
                .param("configId", configId)
                .param("until", until, java.sql.Types.TIMESTAMP_WITH_TIMEZONE)
                .param("keyBlocked", keyBlocked)
                .update();
    }

    public record State(Instant pauseUntil, boolean keyBlocked) {
        public boolean isPaused(Instant now) {
            return pauseUntil != null && pauseUntil.isAfter(now);
        }
    }
}
