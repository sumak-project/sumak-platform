-- SCRUM-337: synthetic DRAFT works (work creation is outside this slice). Not real projects.
INSERT INTO public_work
    (id, cup, title, description, program_ref, budget_line_ref, parish_ref, work_type, fiscal_year,
     planned_start, planned_end, planned_amount)
VALUES
    ('a1000000-0000-4000-8000-000000000001', 'SYN-CUP-0001', 'Synthetic: rural road gravel surfacing',
     'Synthetic draft work for local and demo use.',
     'b1000000-0000-4000-8000-000000000001', 'c1000000-0000-4000-8000-000000000001',
     'd1000000-0000-4000-8000-000000000001', 'ROAD', 2026,
     DATE '2026-01-15', DATE '2026-12-15', 10000.00),
    ('a1000000-0000-4000-8000-000000000002', 'SYN-CUP-0002', 'Synthetic: community water tank',
     'Synthetic draft work for local and demo use.',
     'b1000000-0000-4000-8000-000000000001', 'c1000000-0000-4000-8000-000000000002',
     'd1000000-0000-4000-8000-000000000001', 'WATER', 2026,
     DATE '2026-01-15', DATE '2026-12-15', 20000.00),
    ('a1000000-0000-4000-8000-000000000003', 'SYN-CUP-0003', 'Synthetic: central park lighting',
     'Synthetic draft work for local and demo use.',
     'b1000000-0000-4000-8000-000000000001', 'c1000000-0000-4000-8000-000000000003',
     'd1000000-0000-4000-8000-000000000002', 'PUBLIC_SPACE', 2026,
     DATE '2026-01-15', DATE '2026-12-15', 30000.00),
    ('a1000000-0000-4000-8000-000000000004', 'SYN-CUP-0004', 'Synthetic: school access footbridge',
     'Synthetic draft work for local and demo use.',
     'b1000000-0000-4000-8000-000000000001', 'c1000000-0000-4000-8000-000000000004',
     'd1000000-0000-4000-8000-000000000002', 'BRIDGE', 2026,
     DATE '2026-01-15', DATE '2026-12-15', 40000.00),
    ('a1000000-0000-4000-8000-000000000005', 'SYN-CUP-0005', 'Synthetic: sports court roof',
     'Synthetic draft work for local and demo use.',
     'b1000000-0000-4000-8000-000000000001', 'c1000000-0000-4000-8000-000000000005',
     'd1000000-0000-4000-8000-000000000003', 'SPORT', 2026,
     DATE '2026-01-15', DATE '2026-12-15', 50000.00)
ON CONFLICT DO NOTHING;
