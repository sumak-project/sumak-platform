-- Synthetic local administrators matching seed/local-admins-keycloak.sh (account id == Keycloak user id == subject).
-- Run against sumak_identity as superuser; safe to repeat.
BEGIN;
SET LOCAL ROLE identity_owner;
INSERT INTO identity_account (id, issuer, subject, channel, status, row_version) VALUES
 ('00000000-0000-4000-8000-0000000000c1', 'http://localhost:18080/realms/sumak-dev', '00000000-0000-4000-8000-0000000000c1', 'STAFF', 'ACTIVE', 1),
 ('00000000-0000-4000-8000-0000000000c2', 'http://localhost:18080/realms/sumak-dev', '00000000-0000-4000-8000-0000000000c2', 'STAFF', 'ACTIVE', 1)
ON CONFLICT DO NOTHING;
INSERT INTO role_assignment (id, account_id, role_code, scope_type, scope_ref, valid_from, granted_by_ref) VALUES
 ('00000000-0000-4000-8000-0000000000d1', '00000000-0000-4000-8000-0000000000c1', 'SUPER_ADMINISTRATOR', 'GLOBAL', 'GLOBAL', CURRENT_TIMESTAMP, 'local-seed'),
 ('00000000-0000-4000-8000-0000000000d2', '00000000-0000-4000-8000-0000000000c2', 'SUPER_ADMINISTRATOR', 'GLOBAL', 'GLOBAL', CURRENT_TIMESTAMP, 'local-seed'),
 ('00000000-0000-4000-8000-0000000000d3', '00000000-0000-4000-8000-0000000000c1', 'WORKS_AND_FINANCE_ADMINISTRATOR', 'GLOBAL', 'GLOBAL', CURRENT_TIMESTAMP, 'local-seed'),
 ('00000000-0000-4000-8000-0000000000d4', '00000000-0000-4000-8000-0000000000c2', 'WORKS_AND_FINANCE_ADMINISTRATOR', 'GLOBAL', 'GLOBAL', CURRENT_TIMESTAMP, 'local-seed')
ON CONFLICT DO NOTHING;
COMMIT;
