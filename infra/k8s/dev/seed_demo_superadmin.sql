-- Synthetic DEV accounts matching the demo realm users. Run once
-- against sumak_identity as a member of identity_owner; safe to repeat.
BEGIN;
SET LOCAL ROLE identity_owner;
INSERT INTO identity_account (id, issuer, subject, channel, status, row_version)
VALUES ('00000000-0000-4000-8000-0000000000a1',
        'http://keycloak.sumak-dev.svc.cluster.local:8080/realms/sumak-dev',
        '00000000-0000-4000-8000-000000000001', 'STAFF', 'ACTIVE', 1)
ON CONFLICT DO NOTHING;
INSERT INTO role_assignment
  (id, account_id, role_code, scope_type, scope_ref, valid_from, granted_by_ref)
VALUES ('00000000-0000-4000-8000-0000000000b1',
        '00000000-0000-4000-8000-0000000000a1', 'SUPER_ADMINISTRATOR',
        'GLOBAL', 'GLOBAL', CURRENT_TIMESTAMP, 'dev-seed')
ON CONFLICT DO NOTHING;
-- Second synthetic user that must be denied Super Administrator operations.
INSERT INTO identity_account (id, issuer, subject, channel, status, row_version)
VALUES ('00000000-0000-4000-8000-0000000000a2',
        'http://keycloak.sumak-dev.svc.cluster.local:8080/realms/sumak-dev',
        '00000000-0000-4000-8000-000000000002', 'STAFF', 'ACTIVE', 1)
ON CONFLICT DO NOTHING;
INSERT INTO role_assignment
  (id, account_id, role_code, scope_type, scope_ref, valid_from, granted_by_ref)
VALUES ('00000000-0000-4000-8000-0000000000b2',
        '00000000-0000-4000-8000-0000000000a2', 'WORKS_AND_FINANCE_ADMINISTRATOR',
        'GLOBAL', 'GLOBAL', CURRENT_TIMESTAMP, 'dev-seed')
ON CONFLICT DO NOTHING;
COMMIT;
