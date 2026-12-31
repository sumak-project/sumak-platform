-- SCRUM-438: SYNTHETIC vote content for local, DEV and demo use only (the participatory budget shown in the citizen app).
-- Opt-in: add classpath:db/seed to VOTE_ELIGIBILITY_FLYWAY_LOCATIONS on the migration run. Never configured for PROD:
-- without the location this file does not exist for Flyway and no row is written. Repeatable and idempotent.
-- The OPEN process carries a synthetic snapshot hash and NO ballot snapshot is installed in the urna, so it can be read
-- but not voted on until the casting slices land. References (rule, programs) are invented opaque UUIDs.
INSERT INTO vote_process
    (id, title, title_ki, description_es, description_ki, opens_at, closes_at, status, rule_ref, protocol_version, snapshot_hash)
VALUES
    ('c2000000-0000-4000-8000-000000000001', 'Presupuesto Participativo 2027', '2027 Watapa Kullki', 'Priorice los proyectos de infraestructura y servicios sociales para su parroquia en el próximo ciclo fiscal.', 'Ñukanchik parroquiapa hatun ruraykunata akllay shamuk watapa kullkipak.', TIMESTAMPTZ '2026-12-01 00:00:00+00', TIMESTAMPTZ '2027-01-10 23:59:59+00', 'OPEN', 'b2000000-0000-4000-8000-000000000001', 'blind-v0', encode(sha256('synthetic-seed'::bytea), 'hex')),
    ('c2000000-0000-4000-8000-000000000002', 'Presupuesto Participativo 2025', '2025 Watapa Kullki Akllay', NULL, NULL, TIMESTAMPTZ '2025-11-01 00:00:00+00', TIMESTAMPTZ '2025-11-30 23:59:59+00', 'CLOSED', 'b2000000-0000-4000-8000-000000000001', 'blind-v0', encode(sha256('synthetic-seed'::bytea), 'hex')),
    ('c2000000-0000-4000-8000-000000000003', 'Presupuesto Participativo 2024', '2024 Watapa Kullki Akllay', NULL, NULL, TIMESTAMPTZ '2024-11-01 00:00:00+00', TIMESTAMPTZ '2024-11-30 23:59:59+00', 'CLOSED', 'b2000000-0000-4000-8000-000000000001', 'blind-v0', encode(sha256('synthetic-seed'::bytea), 'hex'))
ON CONFLICT (id) DO NOTHING;

INSERT INTO vote_option
    (id, process_id, program_ref, display_label, label_ki, description_es, description_ki, icon, tint, audio_seconds, position)
VALUES
    ('d2000000-0000-4000-8000-000000000001', 'c2000000-0000-4000-8000-000000000001', 'a2000000-0000-4000-8000-000000000001', 'Vialidad y Transporte', 'Ñankuna', 'Mantenimiento y asfaltado de vías rurales y urbanas para mejorar la conectividad y el transporte de productos agrícolas, reduciendo tiempos de traslado y costos operativos.', 'Llaktapi ñankunata allichina, chakra mikuykunata utkaylla apanapak.', 'car', 'BLUE', 105, 1),
    ('d2000000-0000-4000-8000-000000000002', 'c2000000-0000-4000-8000-000000000001', 'a2000000-0000-4000-8000-000000000002', 'Salud y Bienestar', 'Alli Kawsay', 'Equipamiento de centros de salud y campañas de prevención para toda la familia, asegurando atención primaria de calidad en las zonas más alejadas del cantón.', 'Hampi wasikunata allichina, tukuy ayllupak hampikunata kushpa, karumanpash alli yanapayta kuna.', 'pulse', 'PINK', 130, 2),
    ('d2000000-0000-4000-8000-000000000003', 'c2000000-0000-4000-8000-000000000001', 'a2000000-0000-4000-8000-000000000003', 'Educación y Tecnología', 'Yachay Wasi', 'Mejoramiento de infraestructura escolar y programas de becas para estudiantes destacados, fomentando el desarrollo tecnológico en las escuelas rurales.', 'Yachay wasikunata allichina, sumak yachakukkunapak yanapaykuna, kampu yachay wasikunapi yachayta sinchiyachina.', 'book', 'TEAL', 120, 3),
    ('d2000000-0000-4000-8000-000000000004', 'c2000000-0000-4000-8000-000000000001', 'a2000000-0000-4000-8000-000000000004', 'Ambiente y Servicios', 'Pachamama', 'Protección de fuentes de agua y manejo integral de residuos sólidos. Reforestación de áreas degradadas para proteger las cuencas hídricas locales.', 'Yakukunata mamachina, ushayta tantachina. Sachakunata tarpuna, yaku pukyukunata mamachinapak.', 'leaf', 'GREEN', 115, 4),
    ('d2000000-0000-4000-8000-000000000005', 'c2000000-0000-4000-8000-000000000001', 'a2000000-0000-4000-8000-000000000005', 'Seguridad Ciudadana', 'Llakta Kuyuri', 'Instalación de alarmas comunitarias y cámaras de vigilancia en puntos clave. Capacitación a brigadas barriales para fortalecer el tejido social preventivo.', 'Tantanakuy rimaykunata churana, rikuna camarakunata churana. Wasi-wasi kamachikkunata yachachina.', 'shield', 'ORANGE', 110, 5),
    ('d2000000-0000-4000-8000-000000000006', 'c2000000-0000-4000-8000-000000000001', 'a2000000-0000-4000-8000-000000000006', 'Fomento Productivo', 'Rurayta Sinchiyachina', 'Apoyo a emprendedores, agricultores y artesanos locales mediante ferias de exposición, capacitaciones y facilidades para acceso a crédito.', 'Rurak runakunata, chakra rurakkunata yanapana, raymikunapi rikuchina, yachachina, kullki mañanapi yanapana.', 'basket', 'PURPLE', 125, 6),
    ('d2000000-0000-4000-8000-000000000101', 'c2000000-0000-4000-8000-000000000002', 'a2000000-0000-4000-8000-000000000001', 'Vialidad y Transporte', 'Ñankuna', NULL, NULL, 'car', 'BLUE', NULL, 1),
    ('d2000000-0000-4000-8000-000000000102', 'c2000000-0000-4000-8000-000000000003', 'a2000000-0000-4000-8000-000000000001', 'Vialidad y Transporte', 'Ñankuna', NULL, NULL, 'car', 'BLUE', NULL, 1)
ON CONFLICT (id) DO NOTHING;

INSERT INTO vote_option_project
    (id, option_id, position, name_es, name_ki, duration_value, duration_unit, cost_usd)
VALUES
    ('e2000000-0000-4000-8000-000100000001', 'd2000000-0000-4000-8000-000000000001', 1, 'Adoquinado Comunidad La Esperanza', 'La Esperanza Llaktapi Rumi Ñan', 2.0, 'MONTHS', 120000.00),
    ('e2000000-0000-4000-8000-000100000002', 'd2000000-0000-4000-8000-000000000001', 2, 'Mantenimiento Vial Parroquia Tocachi', 'Tocachi Parroquiapi Ñan Allichina', 1.5, 'MONTHS', 85000.00),
    ('e2000000-0000-4000-8000-000100000003', 'd2000000-0000-4000-8000-000000000001', 3, 'Asfaltado Vía Principal Malchinguí', 'Malchinguí Hatun Ñan Asfalto', 6.0, 'MONTHS', 350000.00),
    ('e2000000-0000-4000-8000-000100000004', 'd2000000-0000-4000-8000-000000000001', 4, 'Bacheo en el Centro de Tabacundo', 'Tabacundo Chawpipi Ñan Allichina', 3.0, 'WEEKS', 40000.00),
    ('e2000000-0000-4000-8000-000200000001', 'd2000000-0000-4000-8000-000000000002', 1, 'Ampliación Centro de Salud Malchinguí', 'Malchinguí Hampi Wasi Mirachina', 4.0, 'MONTHS', 250000.00),
    ('e2000000-0000-4000-8000-000200000002', 'd2000000-0000-4000-8000-000000000002', 2, 'Equipamiento Médico Subcentro Tupigachi', 'Tupigachi Hampi Wasi Rurankuna', 1.0, 'MONTHS', 75000.00),
    ('e2000000-0000-4000-8000-000200000003', 'd2000000-0000-4000-8000-000000000002', 3, 'Brigadas Médicas Móviles (Anual)', 'Purik Hampik Tantakuna (Watapi)', 12.0, 'MONTHS', 60000.00),
    ('e2000000-0000-4000-8000-000300000001', 'd2000000-0000-4000-8000-000000000003', 1, 'Reparación de Aulas Escuela Tupigachi', 'Tupigachi Yachay Wasipi Ukukuna Allichina', 4.0, 'MONTHS', 90000.00),
    ('e2000000-0000-4000-8000-000300000002', 'd2000000-0000-4000-8000-000000000003', 2, 'Becas Tecnológicas Estudiantiles', 'Yachakukkunapak Yachay Yanapay', 12.0, 'MONTHS', 45000.00),
    ('e2000000-0000-4000-8000-000400000001', 'd2000000-0000-4000-8000-000000000004', 1, 'Reforestación Cuenca del Río Pisque', 'Pisque Mayupi Sachakuna Tarpuna', 6.0, 'MONTHS', 55000.00),
    ('e2000000-0000-4000-8000-000400000002', 'd2000000-0000-4000-8000-000000000004', 2, 'Centro de Acopio de Residuos Sólidos', 'Ushaykuna Tantachina Wasi', 5.0, 'MONTHS', 130000.00),
    ('e2000000-0000-4000-8000-000500000001', 'd2000000-0000-4000-8000-000000000005', 1, 'Alarmas Comunitarias en Barrios', 'Wasi-wasipi Rimaykuna', 2.0, 'MONTHS', 30000.00),
    ('e2000000-0000-4000-8000-000500000002', 'd2000000-0000-4000-8000-000000000005', 2, 'Cámaras de Vigilancia Tabacundo', 'Tabacundo Rikuna Camarakuna', 3.0, 'MONTHS', 95000.00),
    ('e2000000-0000-4000-8000-000600000001', 'd2000000-0000-4000-8000-000000000006', 1, 'Feria de Emprendedores Cantonal', 'Rurak Runakunapak Raymi', 1.0, 'MONTHS', 20000.00),
    ('e2000000-0000-4000-8000-000600000002', 'd2000000-0000-4000-8000-000000000006', 2, 'Capacitación en Crédito para Artesanos', 'Ruraykunapak Kullki Mañay Yachachina', 3.0, 'MONTHS', 35000.00)
ON CONFLICT (id) DO NOTHING;
