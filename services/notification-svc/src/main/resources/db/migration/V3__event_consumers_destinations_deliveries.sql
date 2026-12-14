-- SCRUM-204 (event slice): consumer inbox, Telegram destinations, delivery state machine and the
-- approved templates of the domain events for the IN_APP and TELEGRAM channels.
-- Applied migrations are never edited; recovery is roll-forward only.

-- Technical inbox of the Kafka consumers and the Keycloak poller: an event id is processed once.
CREATE TABLE inbox_event (
    event_id UUID PRIMARY KEY,
    event_type VARCHAR(64) NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Only the SHA-256 of the E.164 phone is stored. chat_id is plain text locally; encryption at rest
-- (KMS envelope) is a follow-up before any shared environment.
CREATE TABLE notification_destination (
    id UUID PRIMARY KEY,
    recipient_ref UUID NOT NULL,
    channel VARCHAR(16) NOT NULL,
    phone_hash CHAR(64) NOT NULL,
    chat_id TEXT NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT uq_notification_destination UNIQUE (recipient_ref, channel),
    CONSTRAINT ck_notification_destination_channel CHECK (channel IN ('TELEGRAM'))
);

-- One delivery per (event, recipient, channel). UNKNOWN is never resent blindly.
-- payload_redacted holds only the allowed template variables (no PII).
CREATE TABLE notification_delivery (
    id UUID PRIMARY KEY,
    event_ref UUID NOT NULL,
    recipient_ref UUID NOT NULL,
    channel VARCHAR(16) NOT NULL,
    template_code VARCHAR(45) NOT NULL,
    payload_redacted JSONB NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    attempts INTEGER NOT NULL DEFAULT 0,
    terminal_reason_code VARCHAR(40),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_notification_delivery UNIQUE (event_ref, recipient_ref, channel),
    CONSTRAINT ck_notification_delivery_channel CHECK (channel IN ('TELEGRAM')),
    CONSTRAINT ck_notification_delivery_status
        CHECK (status IN ('PENDING', 'SENT', 'FAILED', 'UNKNOWN'))
);

CREATE INDEX ix_notification_delivery_pending
    ON notification_delivery (status, updated_at) WHERE status = 'PENDING';

-- Message templates of the domain events. Variables are declared as {{name}}; the TELEGRAM bodies
-- use only variables that map to the n8n allowlist (occurred_at, status, rule_code, rule_version,
-- effective_from; the adapter sends them as camelCase). Fixed ids keep the seed idempotent across environments.
INSERT INTO notification_template (id, code, channel, language, version, title, body)
VALUES
  ('00000000-0000-4000-8000-000000000201', 'IDENTITY_LINKED', 'IN_APP', 'es', 1,
   'Cuenta vinculada', 'Su cuenta institucional fue vinculada el {{occurred_at}}.'),
  ('00000000-0000-4000-8000-000000000202', 'ROLE_ASSIGNMENT_CHANGED', 'IN_APP', 'es', 1,
   'Roles actualizados', 'Sus roles y permisos cambiaron el {{occurred_at}}.'),
  ('00000000-0000-4000-8000-000000000203', 'ACCOUNT_SUSPENDED', 'IN_APP', 'es', 1,
   'Cuenta suspendida', 'Su cuenta fue suspendida el {{occurred_at}}. Estado: {{status}}.'),
  ('00000000-0000-4000-8000-000000000204', 'PROFILE_COMPLETED', 'IN_APP', 'es', 1,
   'Perfil completo', 'Su perfil quedó completo el {{occurred_at}}. Estado: {{status}}.'),
  ('00000000-0000-4000-8000-000000000205', 'PROFILE_UPDATED', 'IN_APP', 'es', 1,
   'Perfil actualizado', 'Su perfil fue actualizado el {{occurred_at}}.'),
  ('00000000-0000-4000-8000-000000000206', 'CONSENT_CHANGED', 'IN_APP', 'es', 1,
   'Consentimiento actualizado', 'Su consentimiento fue actualizado el {{occurred_at}}.'),
  ('00000000-0000-4000-8000-000000000207', 'CONFIG_RULE_PUBLISHED', 'IN_APP', 'es', 1,
   'Regla publicada', 'Se publicó la regla {{rule_code}} versión {{rule_version}}, vigente desde {{effective_from}}.'),
  ('00000000-0000-4000-8000-000000000208', 'LOGIN_SUCCEEDED', 'IN_APP', 'es', 1,
   'Inicio de sesión', 'Se registró un inicio de sesión en su cuenta el {{occurred_at}}.'),
  ('00000000-0000-4000-8000-000000000209', 'LOGOUT_SUCCEEDED', 'IN_APP', 'es', 1,
   'Cierre de sesión', 'Se registró un cierre de sesión en su cuenta el {{occurred_at}}.'),
  ('00000000-0000-4000-8000-000000000241', 'IDENTITY_LINKED', 'TELEGRAM', 'es', 1,
   'Cuenta vinculada', 'Su cuenta institucional fue vinculada el {{occurred_at}}.'),
  ('00000000-0000-4000-8000-000000000242', 'ROLE_ASSIGNMENT_CHANGED', 'TELEGRAM', 'es', 1,
   'Roles actualizados', 'Sus roles y permisos cambiaron el {{occurred_at}}.'),
  ('00000000-0000-4000-8000-000000000243', 'ACCOUNT_SUSPENDED', 'TELEGRAM', 'es', 1,
   'Cuenta suspendida', 'Su cuenta fue suspendida el {{occurred_at}}. Estado: {{status}}.'),
  ('00000000-0000-4000-8000-000000000244', 'PROFILE_COMPLETED', 'TELEGRAM', 'es', 1,
   'Perfil completo', 'Su perfil quedó completo el {{occurred_at}}. Estado: {{status}}.'),
  ('00000000-0000-4000-8000-000000000245', 'PROFILE_UPDATED', 'TELEGRAM', 'es', 1,
   'Perfil actualizado', 'Su perfil fue actualizado el {{occurred_at}}.'),
  ('00000000-0000-4000-8000-000000000246', 'CONSENT_CHANGED', 'TELEGRAM', 'es', 1,
   'Consentimiento actualizado', 'Su consentimiento fue actualizado el {{occurred_at}}.'),
  ('00000000-0000-4000-8000-000000000247', 'CONFIG_RULE_PUBLISHED', 'TELEGRAM', 'es', 1,
   'Regla publicada', 'Se publicó la regla {{rule_code}} versión {{rule_version}}, vigente desde {{effective_from}}.'),
  ('00000000-0000-4000-8000-000000000248', 'LOGIN_SUCCEEDED', 'TELEGRAM', 'es', 1,
   'Inicio de sesión', 'Se registró un inicio de sesión en su cuenta el {{occurred_at}}.'),
  ('00000000-0000-4000-8000-000000000249', 'LOGOUT_SUCCEEDED', 'TELEGRAM', 'es', 1,
   'Cierre de sesión', 'Se registró un cierre de sesión en su cuenta el {{occurred_at}}.')
ON CONFLICT DO NOTHING;
