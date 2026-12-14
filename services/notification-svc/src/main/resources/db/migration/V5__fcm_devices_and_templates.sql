-- SCRUM-248: FCM push channel. Devices are destinations of channel FCM, one per (recipient,
-- device_key); Telegram keeps one destination per recipient. Applied migrations are never edited;
-- recovery is roll-forward only.

ALTER TABLE notification_destination ALTER COLUMN phone_hash DROP NOT NULL;
ALTER TABLE notification_destination ADD COLUMN device_key VARCHAR(64);
ALTER TABLE notification_destination ADD COLUMN platform VARCHAR(16);

ALTER TABLE notification_destination DROP CONSTRAINT uq_notification_destination;
ALTER TABLE notification_destination DROP CONSTRAINT ck_notification_destination_channel;
ALTER TABLE notification_destination
    ADD CONSTRAINT ck_notification_destination_channel CHECK (channel IN ('TELEGRAM', 'FCM'));
ALTER TABLE notification_destination
    ADD CONSTRAINT ck_notification_destination_shape CHECK (
        (channel = 'TELEGRAM' AND device_key IS NULL)
        OR (channel = 'FCM' AND device_key IS NOT NULL AND platform IN ('WEB', 'ANDROID', 'IOS')));

CREATE UNIQUE INDEX uq_notification_destination_telegram
    ON notification_destination (recipient_ref, channel) WHERE channel = 'TELEGRAM';
CREATE UNIQUE INDEX uq_notification_destination_device
    ON notification_destination (recipient_ref, device_key) WHERE channel = 'FCM';

ALTER TABLE notification_delivery DROP CONSTRAINT ck_notification_delivery_channel;
ALTER TABLE notification_delivery
    ADD CONSTRAINT ck_notification_delivery_channel CHECK (channel IN ('TELEGRAM', 'FCM'));

-- FCM templates: same codes and variables as IN_APP/TELEGRAM, short bodies for a push.
INSERT INTO notification_template (id, code, channel, language, version, title, body)
VALUES
  ('00000000-0000-4000-8000-000000000261', 'IDENTITY_LINKED', 'FCM', 'es', 1,
   'Cuenta vinculada', 'Su cuenta institucional fue vinculada el {{occurred_at}}.'),
  ('00000000-0000-4000-8000-000000000262', 'ROLE_ASSIGNMENT_CHANGED', 'FCM', 'es', 1,
   'Roles actualizados', 'Sus roles y permisos cambiaron el {{occurred_at}}.'),
  ('00000000-0000-4000-8000-000000000263', 'ACCOUNT_SUSPENDED', 'FCM', 'es', 1,
   'Cuenta suspendida', 'Su cuenta fue suspendida el {{occurred_at}}. Estado: {{status}}.'),
  ('00000000-0000-4000-8000-000000000264', 'PROFILE_COMPLETED', 'FCM', 'es', 1,
   'Perfil completo', 'Su perfil quedó completo el {{occurred_at}}. Estado: {{status}}.'),
  ('00000000-0000-4000-8000-000000000265', 'PROFILE_UPDATED', 'FCM', 'es', 1,
   'Perfil actualizado', 'Su perfil fue actualizado el {{occurred_at}}.'),
  ('00000000-0000-4000-8000-000000000266', 'CONSENT_CHANGED', 'FCM', 'es', 1,
   'Consentimiento actualizado', 'Su consentimiento fue actualizado el {{occurred_at}}.'),
  ('00000000-0000-4000-8000-000000000267', 'CONFIG_RULE_PUBLISHED', 'FCM', 'es', 1,
   'Regla publicada', 'Se publicó la regla {{rule_code}} versión {{rule_version}}, vigente desde {{effective_from}}.'),
  ('00000000-0000-4000-8000-000000000268', 'LOGIN_SUCCEEDED', 'FCM', 'es', 1,
   'Inicio de sesión', 'Se registró un inicio de sesión en su cuenta el {{occurred_at}}.'),
  ('00000000-0000-4000-8000-000000000269', 'LOGOUT_SUCCEEDED', 'FCM', 'es', 1,
   'Cierre de sesión', 'Se registró un cierre de sesión en su cuenta el {{occurred_at}}.')
ON CONFLICT DO NOTHING;
