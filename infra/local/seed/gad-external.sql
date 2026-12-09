-- Synthetic stand-in for the GAD staff database (an external system we do not own).
-- Read only by identity-svc to pre-register staff accounts; no service owns or migrates it (user decision 2026-12-07).
-- Identification numbers use province code 99, which does not exist, so none can be a real cédula. Names are invented.
-- Run as superuser against the gad_external database; safe to repeat.
CREATE TABLE IF NOT EXISTS gad_staff_registry (
  national_id TEXT PRIMARY KEY CHECK (national_id ~ '^[0-9]{10}$'),
  first_names TEXT NOT NULL,
  last_names  TEXT NOT NULL
);
INSERT INTO gad_staff_registry (national_id, first_names, last_names) VALUES
  ('9900000001', 'Ana', 'Prueba Benítez'),
  ('9900000002', 'Luis', 'Prueba Cárdenas'),
  ('9900000003', 'María', 'Prueba Delgado'),
  ('9900000004', 'Carlos', 'Prueba Espín'),
  ('9900000005', 'Sofía', 'Prueba Fierro'),
  ('9900000006', 'Jorge', 'Prueba Guerra'),
  ('9900000007', 'Lucía', 'Prueba Haro'),
  ('9900000008', 'Pedro', 'Prueba Idrovo'),
  ('9900000009', 'Elena', 'Prueba Jaramillo'),
  ('9900000010', 'Diego', 'Prueba Alvarado'),
  ('9900000011', 'Valeria', 'Prueba Benítez'),
  ('9900000012', 'Andrés', 'Prueba Cárdenas'),
  ('9900000013', 'Camila', 'Prueba Delgado'),
  ('9900000014', 'Marco', 'Prueba Espín'),
  ('9900000015', 'Paola', 'Prueba Fierro'),
  ('9900000016', 'Esteban', 'Prueba Guerra'),
  ('9900000017', 'Daniela', 'Prueba Haro'),
  ('9900000018', 'Iván', 'Prueba Idrovo'),
  ('9900000019', 'Gabriela', 'Prueba Jaramillo'),
  ('9900000020', 'Fernando', 'Prueba Alvarado'),
  ('9900000021', 'Rosa', 'Prueba Benítez'),
  ('9900000022', 'Mateo', 'Prueba Cárdenas'),
  ('9900000023', 'Carla', 'Prueba Delgado'),
  ('9900000024', 'Hugo', 'Prueba Espín'),
  ('9900000025', 'Isabel', 'Prueba Fierro'),
  ('9900000026', 'Raúl', 'Prueba Guerra'),
  ('9900000027', 'Tania', 'Prueba Haro'),
  ('9900000028', 'Óscar', 'Prueba Idrovo'),
  ('9900000029', 'Verónica', 'Prueba Jaramillo'),
  ('9900000030', 'Bruno', 'Prueba Alvarado')
ON CONFLICT (national_id) DO NOTHING;

-- Read-only account used by identity-svc; psql variable reader_password is passed by the seed job.
DO $$ BEGIN
  IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'gad_reader') THEN CREATE ROLE gad_reader LOGIN; END IF;
END $$;
ALTER ROLE gad_reader PASSWORD :'reader_password';
GRANT CONNECT ON DATABASE gad_external TO gad_reader;
GRANT USAGE ON SCHEMA public TO gad_reader;
GRANT SELECT ON gad_staff_registry TO gad_reader;
