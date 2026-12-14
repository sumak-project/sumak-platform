-- "Connect with Telegram": single-use link tokens. Only the SHA-256 of the token is stored, never
-- the token. display_name is only for the welcome message and is purged with the row. chat_hash is
-- the SHA-256 of the chat that used the token, so a retry from the same chat is idempotent.
-- Applied migrations are never edited; recovery is roll-forward only.
CREATE TABLE telegram_link_token (
    token_hash CHAR(64) PRIMARY KEY,
    recipient_ref UUID NOT NULL,
    display_name VARCHAR(64) NOT NULL,
    phone_hash CHAR(64),
    expires_at TIMESTAMPTZ NOT NULL,
    used_at TIMESTAMPTZ,
    chat_hash CHAR(64),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_telegram_link_token_used CHECK ((used_at IS NULL) = (chat_hash IS NULL))
);

CREATE INDEX ix_telegram_link_token_recipient ON telegram_link_token (recipient_ref) WHERE used_at IS NULL;
CREATE INDEX ix_telegram_link_token_expiry ON telegram_link_token (expires_at);

-- A destination linked from Telegram has no phone.
ALTER TABLE notification_destination ALTER COLUMN phone_hash DROP NOT NULL;
