-- SCRUM-113: retain an inspectable, fixed sender terminal reason code.
-- Reason codes exclude URLs, credentials, payloads, chat identifiers and remote error text.
ALTER TABLE idempotency_record
    ADD COLUMN terminal_reason_code VARCHAR(120);
