ALTER TABLE schedules
    ADD COLUMN period_hours INTEGER NOT NULL DEFAULT 24 CHECK (period_hours >= 1 AND period_hours <= 8760);

COMMENT ON COLUMN schedules.period_hours IS 'Период сбора данных сводки в часах (по умолчанию 24)';
