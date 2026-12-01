CREATE INDEX idx_digests_index_queue ON digests (id) INCLUDE (user_id, index_error_code, index_retry_after)
    WHERE indexed_content_hash IS NULL AND content !~ '^[[:space:]]*$'
      AND (index_error_code IS NULL OR index_retry_after IS NOT NULL);

DROP INDEX idx_digests_pending_index;
