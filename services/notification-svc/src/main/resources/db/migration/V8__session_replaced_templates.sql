-- SCRUM-261: notice for a session ended because the same user signed in elsewhere (one admin-web session per
-- administrator). Same variable as LOGIN_SUCCEEDED/LOGOUT_SUCCEEDED; no device, address or browser data.
-- Applied migrations are never edited; recovery is roll-forward only.
INSERT INTO notification_template (id, code, channel, language, version, title, body)
VALUES
  ('00000000-0000-4000-8000-00000000020a', 'SESSION_REPLACED', 'IN_APP', 'es', 1,
   'Sesión cerrada', 'Tu sesión se cerró porque iniciaste sesión en otro dispositivo ({{occurred_at}}).'),
  ('00000000-0000-4000-8000-00000000024a', 'SESSION_REPLACED', 'TELEGRAM', 'es', 1,
   'Sesión cerrada', 'Tu sesión se cerró porque iniciaste sesión en otro dispositivo ({{occurred_at}}).'),
  ('00000000-0000-4000-8000-00000000026a', 'SESSION_REPLACED', 'FCM', 'es', 1,
   'Sesión cerrada', 'Tu sesión se cerró porque iniciaste sesión en otro dispositivo.')
ON CONFLICT DO NOTHING;
