-- SCRUM-335: SYNTHETIC territory data. The parish names come from RF-CFG-07; every code and
-- boundary is invented (adjacent rectangles) and is NOT official cartography. Replace through a
-- new polygon version when the institutional source exists.

INSERT INTO territorial_unit (id, code, name, kind, parent_id) VALUES
    ('00000000-0000-4000-8000-000000000100', 'SYN-CANTON', 'Pedro Moncayo (synthetic)', 'CANTON', NULL),
    ('00000000-0000-4000-8000-000000000101', 'SYN-PARISH-01', 'Tabacundo', 'PARISH', '00000000-0000-4000-8000-000000000100'),
    ('00000000-0000-4000-8000-000000000102', 'SYN-PARISH-02', 'La Esperanza', 'PARISH', '00000000-0000-4000-8000-000000000100'),
    ('00000000-0000-4000-8000-000000000103', 'SYN-PARISH-03', 'Malchinguí', 'PARISH', '00000000-0000-4000-8000-000000000100'),
    ('00000000-0000-4000-8000-000000000104', 'SYN-PARISH-04', 'Tocachi', 'PARISH', '00000000-0000-4000-8000-000000000100'),
    ('00000000-0000-4000-8000-000000000105', 'SYN-PARISH-05', 'Tupigachi', 'PARISH', '00000000-0000-4000-8000-000000000100')
ON CONFLICT DO NOTHING;

INSERT INTO territory_polygon_version
    (id, unit_id, version, geom, source_ref, effective_from, status) VALUES
    ('00000000-0000-4000-9000-000000000100', '00000000-0000-4000-8000-000000000100', 1, ST_Multi(ST_MakeEnvelope(-78.32, -0.02, -78.17, 0.12, 4326)),
        'SYNTHETIC: not official cartography', DATE '2025-01-01', 'PUBLISHED'),
    ('00000000-0000-4000-9000-000000000101', '00000000-0000-4000-8000-000000000101', 1, ST_Multi(ST_MakeEnvelope(-78.32, -0.02, -78.29, 0.12, 4326)),
        'SYNTHETIC: not official cartography', DATE '2025-01-01', 'PUBLISHED'),
    ('00000000-0000-4000-9000-000000000102', '00000000-0000-4000-8000-000000000102', 1, ST_Multi(ST_MakeEnvelope(-78.29, -0.02, -78.26, 0.12, 4326)),
        'SYNTHETIC: not official cartography', DATE '2025-01-01', 'PUBLISHED'),
    ('00000000-0000-4000-9000-000000000103', '00000000-0000-4000-8000-000000000103', 1, ST_Multi(ST_MakeEnvelope(-78.26, -0.02, -78.23, 0.12, 4326)),
        'SYNTHETIC: not official cartography', DATE '2025-01-01', 'PUBLISHED'),
    ('00000000-0000-4000-9000-000000000104', '00000000-0000-4000-8000-000000000104', 1, ST_Multi(ST_MakeEnvelope(-78.23, -0.02, -78.20, 0.12, 4326)),
        'SYNTHETIC: not official cartography', DATE '2025-01-01', 'PUBLISHED'),
    ('00000000-0000-4000-9000-000000000105', '00000000-0000-4000-8000-000000000105', 1, ST_Multi(ST_MakeEnvelope(-78.20, -0.02, -78.17, 0.12, 4326)),
        'SYNTHETIC: not official cartography', DATE '2025-01-01', 'PUBLISHED')
ON CONFLICT DO NOTHING;
