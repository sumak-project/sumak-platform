-- Approved IN_APP message templates (Spanish) so the inbox is usable end to end.
-- Variables are declared as {{name}}; no PII. Fixed ids keep the seed idempotent across environments.
INSERT INTO notification_template (id, code, channel, language, version, title, body)
VALUES
  ('00000000-0000-4000-8000-000000000101', 'INCIDENT_STATUS_CHANGED', 'IN_APP', 'es', 1,
   'Actualización de su reporte', 'Su reporte {{incident_code}} cambió al estado {{status}}.'),
  ('00000000-0000-4000-8000-000000000102', 'WELCOME', 'IN_APP', 'es', 1,
   'Bienvenido a SUMAK', 'Su cuenta está activa. Puede revisar su perfil y sus preferencias.')
ON CONFLICT DO NOTHING;
