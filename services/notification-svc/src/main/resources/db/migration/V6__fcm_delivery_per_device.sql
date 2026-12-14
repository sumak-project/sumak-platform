-- SCRUM-249: one FCM delivery per active device. A Telegram delivery keeps one row per
-- (event, recipient); an FCM delivery is keyed by (event, destination). Applied migrations are
-- never edited; recovery is roll-forward only.

ALTER TABLE notification_delivery ADD COLUMN destination_ref UUID;
ALTER TABLE notification_delivery DROP CONSTRAINT uq_notification_delivery;
ALTER TABLE notification_delivery
    ADD CONSTRAINT ck_notification_delivery_destination CHECK (
        (channel = 'TELEGRAM' AND destination_ref IS NULL)
        OR (channel = 'FCM' AND destination_ref IS NOT NULL));

CREATE UNIQUE INDEX uq_notification_delivery_telegram
    ON notification_delivery (event_ref, recipient_ref, channel) WHERE channel = 'TELEGRAM';
CREATE UNIQUE INDEX uq_notification_delivery_fcm
    ON notification_delivery (event_ref, destination_ref) WHERE channel = 'FCM';
CREATE INDEX ix_notification_delivery_pending_channel
    ON notification_delivery (channel, status, updated_at) WHERE status = 'PENDING';
