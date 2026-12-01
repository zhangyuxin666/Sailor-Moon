-- PostgreSQL delivers the class ID to every listening app node after commit.
CREATE FUNCTION notify_class_chat_changed() RETURNS trigger AS $$
BEGIN
    PERFORM pg_notify('class_chat_changed', NEW.class_id);
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_class_chat_changed
    AFTER INSERT ON class_chat_messages
    FOR EACH ROW EXECUTE FUNCTION notify_class_chat_changed();
