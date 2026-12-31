-- SCRUM-443: SYNTHETIC meetings for local, DEV and demo use only (the three meetings the citizen app showed as mock content).
-- Opt-in: add classpath:db/seed to ENGAGEMENT_FLYWAY_LOCATIONS on the migration run. Never configured for PROD:
-- without the location this file does not exist for Flyway and no row is written. Repeatable and idempotent
-- (fixed ids, ON CONFLICT DO NOTHING): administrators edit these rows afterwards and the seed never overwrites them.
-- Dates are relative to the first run (today 08:30, tomorrow 10:00, in four days 16:00, Ecuador time UTC-5) so the demo
-- always shows upcoming meetings. Real content is entered by administrators through the admin web.

INSERT INTO meeting
    (id, status, published_at, scheduled_at, created_at, updated_at, tag_es, tag_ki, title_es, title_ki, location_es, location_ki, urgent)
VALUES
    ('f4000000-0000-4000-8000-000000000001', 'PUBLISHED', now(),
     date_trunc('day', now() AT TIME ZONE 'America/Guayaquil') AT TIME ZONE 'America/Guayaquil' + INTERVAL '8 hours 30 minutes',
     now(), now(), '¡URGENTE HOY!', 'ÑAWPA KUNAN!', 'Asamblea del Presupuesto Participativo', 'Tantachikuy: Llaktapak Kullki Rurana',
     'Casa Comunal de Tabacundo Centro', 'Tabacundo Chawpi Kikin Wasi', TRUE),
    ('f4000000-0000-4000-8000-000000000002', 'PUBLISHED', now(),
     date_trunc('day', now() AT TIME ZONE 'America/Guayaquil') AT TIME ZONE 'America/Guayaquil' + INTERVAL '1 day 10 hours',
     now(), now(), '¡URGENTE MAÑANA!', 'ÑAWPA PUNCHA!', 'Taller de Priorización de Obras 2027', '2027 Ruraykunata Akllana Yachachina',
     'Salón del GAD de Malchinguí', 'Malchinguí Llakta Kamachik Wasi', TRUE),
    ('f4000000-0000-4000-8000-000000000003', 'PUBLISHED', now(),
     date_trunc('day', now() AT TIME ZONE 'America/Guayaquil') AT TIME ZONE 'America/Guayaquil' + INTERVAL '4 days 16 hours',
     now(), now(), 'Próxima', 'Shamuk', 'Rendición de Cuentas 2026', '2026 Yupay Kuyuchi',
     'Coliseo de Tupigachi', 'Tupigachi Hatun Wasi', FALSE)
ON CONFLICT (id) DO NOTHING;
