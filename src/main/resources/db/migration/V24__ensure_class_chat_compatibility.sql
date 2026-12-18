-- Older participant databases used V18/V19 for behavior indexes and account enrollment.
-- Bring their chat schema up to the B19 baseline without changing migration history.
CREATE TABLE IF NOT EXISTS class_chat_messages (
    class_id VARCHAR(32) NOT NULL REFERENCES classes(id) ON DELETE CASCADE,
    sequence BIGINT NOT NULL,
    sender_id VARCHAR(32) NOT NULL REFERENCES accounts(id),
    client_message_id VARCHAR(64) NOT NULL,
    body VARCHAR(1000) NOT NULL,
    created_at VARCHAR(40) NOT NULL,
    PRIMARY KEY (class_id, sequence),
    UNIQUE (class_id, sender_id, client_message_id)
);

CREATE OR REPLACE FUNCTION notify_class_chat_changed() RETURNS trigger AS $$
BEGIN
    PERFORM pg_notify('class_chat_changed', NEW.class_id);
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_trigger
        WHERE tgrelid = 'class_chat_messages'::regclass AND tgname = 'trg_class_chat_changed') THEN
        CREATE TRIGGER trg_class_chat_changed AFTER INSERT ON class_chat_messages
            FOR EACH ROW EXECUTE FUNCTION notify_class_chat_changed();
    END IF;
END;
$$;
