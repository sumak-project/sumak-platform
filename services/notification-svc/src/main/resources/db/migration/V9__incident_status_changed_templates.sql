-- SCRUM-338: notice of an incident status change. IncidentStatusChanged (contracts/events/incident-v1)
-- carries no readable incident code, so version 1 of the IN_APP template ({{incident_code}}) cannot be
-- filled; version 2 uses only event data and version 1 stays for the inbox rows that reference it.
-- Applied migrations are never edited; recovery is roll-forward only.
UPDATE notification_template
SET active = FALSE, updated_at = now(), row_version = row_version + 1
WHERE code = 'INCIDENT_STATUS_CHANGED' AND channel = 'IN_APP' AND language = 'es' AND version = 1;

INSERT INTO notification_template (id, code, channel, language, version, title, body)
VALUES
  ('00000000-0000-4000-8000-00000000020b', 'INCIDENT_STATUS_CHANGED', 'IN_APP', 'es', 2,
   'Actualización de su reporte', 'Su reporte de incidente fue actualizado el {{occurred_at}}. Estado: {{status}}.'),
  ('00000000-0000-4000-8000-00000000024b', 'INCIDENT_STATUS_CHANGED', 'TELEGRAM', 'es', 1,
   'Actualización de su reporte', 'Su reporte de incidente fue actualizado el {{occurred_at}}. Estado: {{status}}.'),
  ('00000000-0000-4000-8000-00000000026b', 'INCIDENT_STATUS_CHANGED', 'FCM', 'es', 1,
   'Actualización de su reporte', 'Su reporte de incidente cambió de estado: {{status}}.')
ON CONFLICT DO NOTHING;
