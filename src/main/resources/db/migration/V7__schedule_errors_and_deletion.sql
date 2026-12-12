ALTER TABLE schedules
    ADD COLUMN deleted_at TIMESTAMPTZ,
    ADD COLUMN last_error_code VARCHAR(64),
    ADD COLUMN last_error_message TEXT,
    ADD COLUMN last_error_at TIMESTAMPTZ;

COMMENT ON COLUMN schedules.deleted_at IS 'Момент удаления подписки; запись остаётся доступной по ID';
COMMENT ON COLUMN schedules.last_error_code IS 'Код последней ошибки планового запуска';
COMMENT ON COLUMN schedules.last_error_message IS 'Пояснение последней ошибки планового запуска';
COMMENT ON COLUMN schedules.last_error_at IS 'Время последней ошибки планового запуска';

CREATE INDEX idx_schedules_deleted_at ON schedules (deleted_at);
