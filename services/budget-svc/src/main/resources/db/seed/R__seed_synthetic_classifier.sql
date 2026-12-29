-- SCRUM-362: synthetic classifier for local and demo use only. Not an official classifier release.
INSERT INTO classification_release (id, code, effective_from, source_uri, status)
VALUES ('e1000000-0000-4000-8000-000000000001', 'SYN-CLASSIFIER-2026', DATE '2026-01-01',
        'https://example.invalid/synthetic-classifier', 'PUBLISHED')
ON CONFLICT (id) DO NOTHING;

INSERT INTO budget_classifier_item (id, release_id, code, label, kind, expense_group, nonfinancial)
VALUES
    ('e2000000-0000-4000-8000-000000000001', 'e1000000-0000-4000-8000-000000000001',
     'SYN-1.1', 'Synthetic: tax income', 'INCOME', NULL, TRUE),
    ('e2000000-0000-4000-8000-000000000002', 'e1000000-0000-4000-8000-000000000001',
     'SYN-5.1', 'Synthetic: current expense', 'EXPENSE', 'CURRENT', TRUE),
    ('e2000000-0000-4000-8000-000000000003', 'e1000000-0000-4000-8000-000000000001',
     'SYN-7.1', 'Synthetic: investment expense', 'EXPENSE', 'INVESTMENT', TRUE)
ON CONFLICT (id) DO NOTHING;
