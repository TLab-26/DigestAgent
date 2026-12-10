ALTER TABLE chat_messages
    ADD COLUMN request_id UUID,
    ADD COLUMN done BOOLEAN NOT NULL DEFAULT true;

COMMENT ON COLUMN chat_messages.request_id IS 'ID запроса к агенту, к которому относится сообщение';
COMMENT ON COLUMN chat_messages.done IS 'Сообщение обработано: для сообщения пользователя — получен ответ или обработка завершилась';

CREATE INDEX idx_chat_messages_request ON chat_messages (session_id, request_id);

CREATE UNIQUE INDEX uk_chat_messages_pending
    ON chat_messages (session_id)
    WHERE done = false AND role = 'user';

ALTER TABLE schedules
    ADD COLUMN origin_session_id BIGINT REFERENCES chat_sessions (id) ON DELETE SET NULL;

COMMENT ON COLUMN schedules.origin_session_id IS 'Диалог, в котором создано расписание';

CREATE INDEX idx_schedules_origin_session ON schedules (origin_session_id);
