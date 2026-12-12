ALTER TABLE chat_messages
    ADD COLUMN request_status VARCHAR(16),
    ADD COLUMN error_code VARCHAR(64),
    ADD COLUMN error_message TEXT;

UPDATE chat_messages
SET request_status = CASE WHEN done THEN 'succeeded' ELSE 'running' END
WHERE request_id IS NOT NULL
  AND role = 'user';

COMMENT ON COLUMN chat_messages.request_status IS 'Состояние запроса к агенту: queued, running, succeeded, failed';
COMMENT ON COLUMN chat_messages.error_code IS 'Код ошибки обработки запроса';
COMMENT ON COLUMN chat_messages.error_message IS 'Пояснение ошибки обработки запроса';

CREATE INDEX idx_chat_messages_active_request
    ON chat_messages (request_status)
    WHERE request_status IN ('queued', 'running');
