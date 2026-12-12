ALTER TABLE chat_messages
    ADD COLUMN updated_at TIMESTAMPTZ;

UPDATE chat_messages
SET updated_at = created_at
WHERE request_id IS NOT NULL
  AND role = 'user';

COMMENT ON COLUMN chat_messages.updated_at IS
    'Время последней смены состояния запроса к агенту';
