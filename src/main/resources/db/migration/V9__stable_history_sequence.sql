ALTER TABLE chat_messages
    ADD COLUMN sequence BIGINT;

ALTER TABLE digests
    ADD COLUMN sequence BIGINT,
    ADD COLUMN chat_session_id BIGINT REFERENCES chat_sessions (id) ON DELETE SET NULL;

UPDATE digests d
SET chat_session_id = s.origin_session_id
FROM schedules s
WHERE s.id = d.schedule_id
  AND s.origin_session_id IS NOT NULL;

WITH items AS (
    SELECT 'message' AS kind, m.id AS item_id, m.session_id, m.created_at
    FROM chat_messages m
    UNION ALL
    SELECT 'digest', d.id, d.chat_session_id, d.created_at
    FROM digests d
    WHERE d.chat_session_id IS NOT NULL
), numbered AS (
    SELECT kind, item_id, row_number() OVER (
        PARTITION BY session_id ORDER BY created_at, kind, item_id
    ) AS seq
    FROM items
)
UPDATE chat_messages m
SET sequence = n.seq
FROM numbered n
WHERE n.kind = 'message'
  AND n.item_id = m.id;

WITH items AS (
    SELECT 'message' AS kind, m.id AS item_id, m.session_id, m.created_at
    FROM chat_messages m
    UNION ALL
    SELECT 'digest', d.id, d.chat_session_id, d.created_at
    FROM digests d
    WHERE d.chat_session_id IS NOT NULL
), numbered AS (
    SELECT kind, item_id, row_number() OVER (
        PARTITION BY session_id ORDER BY created_at, kind, item_id
    ) AS seq
    FROM items
)
UPDATE digests d
SET sequence = n.seq
FROM numbered n
WHERE n.kind = 'digest'
  AND n.item_id = d.id;

CREATE UNIQUE INDEX uk_chat_messages_sequence
    ON chat_messages (session_id, sequence)
    WHERE sequence IS NOT NULL;

CREATE UNIQUE INDEX uk_digests_sequence
    ON digests (chat_session_id, sequence)
    WHERE sequence IS NOT NULL;

CREATE OR REPLACE FUNCTION assign_chat_sequence(p_session_id BIGINT) RETURNS BIGINT AS $$
DECLARE
    next_sequence BIGINT;
BEGIN
    PERFORM pg_advisory_xact_lock(hashtext('chat_session:' || p_session_id::text));
    SELECT coalesce(max(s.seq), 0) + 1
      INTO next_sequence
      FROM (
            SELECT max(m.sequence) AS seq
            FROM chat_messages m
            WHERE m.session_id = p_session_id
            UNION ALL
            SELECT max(d.sequence)
            FROM digests d
            WHERE d.chat_session_id = p_session_id
           ) s;
    RETURN next_sequence;
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION chat_messages_assign_sequence() RETURNS TRIGGER AS $$
BEGIN
    IF NEW.sequence IS NULL AND NEW.session_id IS NOT NULL THEN
        NEW.sequence := assign_chat_sequence(NEW.session_id);
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_chat_messages_sequence
    BEFORE INSERT ON chat_messages
    FOR EACH ROW EXECUTE FUNCTION chat_messages_assign_sequence();

CREATE OR REPLACE FUNCTION digests_assign_sequence() RETURNS TRIGGER AS $$
DECLARE
    session_id BIGINT;
BEGIN
    IF NEW.schedule_id IS NOT NULL THEN
        SELECT s.origin_session_id INTO session_id
        FROM schedules s
        WHERE s.id = NEW.schedule_id;
    END IF;
    NEW.chat_session_id := session_id;
    IF NEW.sequence IS NULL AND session_id IS NOT NULL THEN
        NEW.sequence := assign_chat_sequence(session_id);
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_digests_sequence
    BEFORE INSERT ON digests
    FOR EACH ROW EXECUTE FUNCTION digests_assign_sequence();
