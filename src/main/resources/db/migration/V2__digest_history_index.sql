ALTER TABLE digests
    ADD COLUMN indexed_content_hash VARCHAR(64),
    ADD COLUMN index_error_code VARCHAR(64),
    ADD COLUMN index_retry_after TIMESTAMPTZ;

CREATE TABLE embedding_openrouter_state (
    config_id VARCHAR(64) PRIMARY KEY,
    pause_until TIMESTAMPTZ,
    key_blocked BOOLEAN NOT NULL DEFAULT FALSE
);

DELETE FROM digest_chunks;

CREATE INDEX idx_digests_pending_index ON digests (id) WHERE indexed_content_hash IS NULL;

COMMENT ON COLUMN digest_chunks.embedding IS 'Вектор из 1024 координат модели Nemotron 3.5 Embed 1B';
