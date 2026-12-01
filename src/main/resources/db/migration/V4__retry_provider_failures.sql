UPDATE digests
SET index_error_code = NULL, index_retry_after = NULL
WHERE indexed_content_hash IS NULL
  AND index_error_code IN ('HTTP_402', 'HTTP_404', 'TLS_ERROR');
