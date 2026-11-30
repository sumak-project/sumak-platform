# Postman guide: DEV, QA and PROD

Synthetic data only. This guide contains no secrets; it states where to read them.

## 0. Verification status

`VERIFIED 2026-11-29` = the request was run that day with an equivalent client (Python for HTTP, `grpcurl` 1.9.4 for gRPC). **The Postman and DBeaver interfaces were not walked through in this verification (`NOT_RUN`)**. `NOT_RUN` = not executed; the expected result comes from the code.

| Environment | Status |
|---|---|
| DEV (tunnel) | Login, health and read-only RPCs `VERIFIED 2026-11-29`; RPCs that change data `NOT_RUN` |
| QA (tunnel and public) | Same as DEV |
| PROD | Everything `NOT_RUN`: no services deployed, database only |

## 1. Data per environment

| Item | DEV | QA (tunnel) | QA (public) | PROD |
|---|---|---|---|---|
| AWS profile | `sumak-dev` | `sumak-qa` | `sumak-qa` (only to read the password) | `sumak-prod-core` |
| Keycloak (base) | `http://127.0.0.1:18082` | `http://127.0.0.1:28082` | `https://100.57.125.187.sslip.io` | 38082, not deployed |
| Realm / client | `sumak-dev` / `sumak-dev-cli` | `sumak-qa` / `sumak-qa-cli` | same as QA | pending |
| identity gRPC | `127.0.0.1:19090` | `127.0.0.1:29090` | `100.57.125.187.sslip.io:443` | 39090, not deployed |
| config gRPC | `127.0.0.1:19091` | `127.0.0.1:29091` | `100.57.125.187.sslip.io:443` | 39091, not deployed |
| identity HTTP | `127.0.0.1:18080` | `127.0.0.1:28080` | not exposed (404) | 38080, not deployed |
| config HTTP | `127.0.0.1:18081` | `127.0.0.1:28081` | not exposed (404) | 38081, not deployed |
| PostgreSQL | `127.0.0.1:15432` | `127.0.0.1:25432` | not exposed | `127.0.0.1:35432` |
| TLS | no | no | yes | pending |

Postman must be the desktop application on the same machine as the tunnel (the cloud cannot reach `127.0.0.1`).

## 2. Step 1: access

Requirements: Learner Lab running, valid credentials and `~/.sumak/` (see `~/.sumak/ACCESO.md`).

```bash
export AWS_CONFIG_FILE=~/.aws/config-claude AWS_SHARED_CREDENTIALS_FILE=~/.aws/credentials-claude
aws sts get-caller-identity --profile sumak-dev      # o sumak-qa

~/.sumak/tunnel.sh dev       # terminal dedicada; Ctrl+C cierra
~/.sumak/tunnel.sh qa        # otra terminal
~/.sumak/tunnel.sh prod      # solo PostgreSQL; los servicios salen "not deployed"
```

With your own credentials: `SUMAK_AWS=user ~/.sumak/tunnel.sh dev`. Wait for the `Ready` message. If the port is busy, a tunnel is probably already open.

### QA public route

No tunnel needed. It comes from PR #114 (not integrated); evidence in `infra/evidence/SCRUM-136-qa-public-ingress.md` on branch `feat/SCRUM-136-public-tls-ingress`. It can be retired to save cost, and its certificate is reissued when the proxy restarts.

| Route | Exposed |
|---|---|
| `POST /realms/sumak-qa/protocol/openid-connect/token` | yes |
| `/sumak.auth.v1.IdentityService/*` (gRPC) | yes |
| `/sumak.config.v1.ConfigService/*` (gRPC) | yes |
| `/`, admin console, realm `master`, discovery, health, metrics, reflection, gRPC health | no (404 from the Caddy configuration) |

Verified 2026-11-29: token, read-only gRPC and 404 on `/`, `/health/ready` and `/realms/sumak-qa`. The remaining routes return 404: according to the PR evidence, not repeated. Five or more wrong passwords temporarily lock the demo user.

## 3. Credentials

| Credential | Where it is |
|---|---|
| Password of `demo-superadmin` and `demo-works-admin` | Secret `keycloak-secrets`, key `DEMO_USER_PASSWORD`, namespace `sumak-<env>` |
| Database password | Secrets Manager `rds-core-<env>/identity-runtime` and `/config-runtime` |
| Keycloak administrator (`ldalomoto`) | `~/.sumak/keycloak-admin-<env>.txt` (mode 600; exist for dev and qa). **Login not verified** |

Read the demo password (requires the tunnel open; for QA replace `dev` with `qa`):

```bash
AWS_PROFILE=sumak-dev AWS_REGION=us-east-1 KUBECONFIG=~/.sumak/kubeconfig-dev \
  ~/.sumak/bin/kubectl -n sumak-dev get secret keycloak-secrets \
  -o jsonpath='{.data.DEMO_USER_PASSWORD}' | base64 -d; echo
```

For the public route this same command is also used (with the QA tunnel open).

The Keycloak administrator is created with `~/.sumak/create-keycloak-admin.sh <env>`, which **restarts Keycloak** (changes data; do not run it just to test). The SCRUM-136 evidence still describes it as blocked in QA; the existence of the local file does not prove that login works. Expected console: `http://127.0.0.1:<18082|28082>` through the tunnel, never through the public route.

## 4. Step 2: Postman variables

Create one Environment per environment. Store `password` and `token` only as *Current value* and with type *secret*; do not export or sync their values.

| Variable | DEV | QA tunnel | QA public |
|---|---|---|---|
| `kc` | `http://127.0.0.1:18082` | `http://127.0.0.1:28082` | `https://100.57.125.187.sslip.io` |
| `realm` | `sumak-dev` | `sumak-qa` | `sumak-qa` |
| `identity` | `127.0.0.1:19090` | `127.0.0.1:29090` | `100.57.125.187.sslip.io:443` |
| `config` | `127.0.0.1:19091` | `127.0.0.1:29091` | `100.57.125.187.sslip.io:443` |
| `username` | `demo-superadmin` | same | same |
| `password`, `token` | secret | secret | secret |

| User | Role | Use |
|---|---|---|
| `demo-superadmin` | `SUPER_ADMINISTRATOR` | all operations |
| `demo-works-admin` | `WORKS_AND_FINANCE_ADMINISTRATOR` | `MyAdminIdentity`, config reads; denied in administration |

## 5. Keycloak token (HTTP)

| Field | Value |
|---|---|
| Method and URL | `POST {{kc}}/realms/{{realm}}/protocol/openid-connect/token` |
| Body | `x-www-form-urlencoded` |
| TLS | public route only (certificate verification enabled) |
| Changes data | No business data changed (creates a session) |
| Status | `VERIFIED 2026-11-29` DEV, QA tunnel and QA public, both users |

| Parameter | Value | Explanation |
|---|---|---|
| `grant_type` | `password` | demonstration flow |
| `client_id` | `{{realm}}-cli` | public client, no secret |
| `username` | `{{username}}` | demo user |
| `password` | `{{password}}` | section 3 |

*Scripts > Post-response* tab:

```js
pm.environment.set("token", pm.response.json().access_token);
```

Expected: `200` with `access_token`, `expires_in` (~300 s), `refresh_token`, `token_type`.

| Error | Cause |
|---|---|
| `400 invalid_grant` | wrong password (verified through the tunnel), user locked or suspended |
| `404` | route or realm misspelled |
| connection refused | tunnel closed |

The token `issuer` is the cluster's internal name (`http://keycloak.sumak-<env>.svc.cluster.local:8080/realms/sumak-<env>`) even through the public route; this is expected.

Discovery (tunnel only): `GET {{kc}}/realms/{{realm}}/.well-known/openid-configuration`, no auth, `200`, changes no data. `VERIFIED 2026-11-29` DEV and QA.

## 6. Health (HTTP, tunnel only)

`GET`, no TLS, no authentication, no parameters, changes no data. Base: identity `http://127.0.0.1:<18080|28080>`, config `http://127.0.0.1:<18081|28081>`.

| Route | identity | config | Status DEV and QA |
|---|---|---|---|
| `/health` | 200 `{"status":"UP","groups":[...]}` | same | `VERIFIED 2026-11-29` |
| `/health/live` | 200 `UP` | 200 `UP` | `VERIFIED 2026-11-29` |
| `/health/ready` (includes DB) | 200 `UP` | 200 `UP` | `VERIFIED 2026-11-29` |
| `/health/startup` | 200 `UP` | 200 `UP` | `VERIFIED 2026-11-29` |
| `/version` | 200 build data | 404 | `VERIFIED 2026-11-29` |
| `/info` | 404 | 200 `{}` | `VERIFIED 2026-11-29` |

Errors: `503` if a dependency fails; connection refused if the tunnel is down.

gRPC health (`grpc.health.v1.Health/Check`, message `{}`, gRPC ports through the tunnel, no auth): both services register it and `{"status":"SERVING"}` is expected. Requires importing the official gRPC `health.proto` (it is not in the repository). `NOT_RUN`. Not routed through the public route.

## 7. Configure gRPC in Postman

1. *New > gRPC*; URL `{{identity}}` or `{{config}}`.
2. TLS: lock icon off through the tunnel; on (with certificate verification) through the public route.
3. *Service definition > Import a .proto file*; *import path* = `<repo>/contracts/protobuf`; files `identity/v1/identity_service.proto` and `config/v1/config_service.proto`. No server reflection is documented (the evidence indicates it is not served).
4. *Metadata*: `authorization` = `Bearer {{token}}`.
5. Paste the message and *Invoke*. The token lasts 5 minutes.

Notes: `context.request_id` is optional (free-text correlation). The `int64` fields (`version`, `expectedVersion`, `ruleVersion`) arrive as text. Dates are RFC 3339 UTC. `snake_case` or `camelCase` names are accepted. If config answers `UNAVAILABLE AUTHORIZATION_UNAVAILABLE`, check identity (config queries it for authorization).

### Common errors

| Code | Reason | Service | Cause |
|---|---|---|---|
| `UNAUTHENTICATED` | `UNAUTHENTICATED` | both | no token, expired, altered, from another environment, ID token or account not active |
| `PERMISSION_DENIED` | `AUTHORIZATION_DENIED` | both | insufficient role (config: account without roles cannot read) |
| `INVALID_ARGUMENT` | `INVALID_REQUEST` | both | missing or malformed field |
| `NOT_FOUND` | `ACCOUNT_NOT_FOUND` | identity | nonexistent `user_id` |
| `ABORTED` | `VERSION_CONFLICT` | both | outdated `expected_version` |
| `FAILED_PRECONDITION` | `IDEMPOTENCY_CONFLICT` | both | `command_id` reused with different content |
| `FAILED_PRECONDITION` | `INVALID_STATE` | identity | transition not allowed |
| `FAILED_PRECONDITION` | `SUBJECT_NOT_PROVISIONED` | identity | subject cannot be verified in the directory |
| `ALREADY_EXISTS` | `IDENTITY_ALREADY_LINKED` | identity | identity already linked |
| `UNAVAILABLE` | `AUTHENTICATION_UNAVAILABLE`, `SESSION_TERMINATION_FAILED` | identity | provider unavailable; in the second, the local change was already applied and it is retried with the same `command_id` |
| `UNAVAILABLE` | `AUTHORIZATION_UNAVAILABLE`, `STORE_UNAVAILABLE` | config | identity or DB unavailable |
| `NOT_FOUND` | `AGE_THRESHOLDS_NOT_FOUND`, `RULE_NOT_FOUND` | config | no effective rule at `as_of` |
| `UNIMPLEMENTED` | `NOT_IMPLEMENTED` | config | `FeatureAvailability` |

## 8. identity (`sumak.auth.v1.IdentityService`)

| RPC | Role | Changes data | Status (DEV, QA tunnel, QA public) |
|---|---|---|---|
| `MyAdminIdentity` | any active account | no | `VERIFIED 2026-11-29` |
| `InstitutionalUsers` | super admin | no | `VERIFIED 2026-11-29` |
| `LinkInstitutionalUser` | super admin | yes (today always rejected for new subjects) | `NOT_RUN` |
| `AssignInstitutionalRoles` | super admin | **yes** | `NOT_RUN` |
| `SetInstitutionalUserStatus` | super admin | **yes** | `NOT_RUN` |

Seeded accounts: super admin `00000000-0000-4000-8000-0000000000a1`; works admin `00000000-0000-4000-8000-0000000000a2`.

### 8.1 MyAdminIdentity

```json
{"context": {"request_id": "postman-001"}}
```

Expected: `accountRef`, `roles[]` (role, `scope`, `validFrom`), `effectiveActions[]` (for super admin: `identity.users.read`, `identity.users.link`, `identity.users.status.write`, `identity.roles.assign`; for works admin none appears), `scopes[]`, `version`. Errors: `UNAUTHENTICATED` (verified without token).

### 8.2 InstitutionalUsers

```json
{"first": 10}
```

| Field | Explanation |
|---|---|
| `first` | required, 1 to 100 |
| `status` | optional: `INSTITUTIONAL_USER_STATUS_PENDING`, `_ACTIVE`, `_SUSPENDED` |
| `role` | optional: `INSTITUTIONAL_ROLE_...` |
| `cursor` | optional: previous `endCursor`, with the same filters and the same actor |

Expected: `users[]` (`accountRef`, `issuer`, `staffSubject`, `status`, `roles`, `version`), `endCursor`, `hasNextPage`. Verified: `{"first":0}` gives `INVALID_ARGUMENT`; with works admin, `PERMISSION_DENIED`. Note `accountRef`, `issuer` and `version` for the following commands.

### 8.3 LinkInstitutionalUser

```json
{"issuer": "http://keycloak.sumak-dev.svc.cluster.local:8080/realms/sumak-dev",
 "staff_subject": "synthetic-subject-001",
 "initial_role": "INSTITUTIONAL_ROLE_WORKS_AND_FINANCE_ADMINISTRATOR",
 "scope": "GLOBAL", "expected_version": 0,
 "command_id": "11111111-1111-4111-8111-111111111111"}
```

| Field | Rule |
|---|---|
| `issuer`, `staff_subject` | not empty, maximum 255; in QA use the `sumak-qa` issuer |
| `initial_role` | not `UNSPECIFIED` or `CITIZEN` |
| `scope` | `GLOBAL` or `GEO:<ref>`, `BUDG:<ref>`, `WORKS:<ref>` (maximum 120) |
| `expected_version` | always `0` |
| `command_id` | new UUID per command (in Postman `{{$guid}}`) |

Expected today: `FAILED_PRECONDITION SUBJECT_NOT_PROVISIONED`, because the deployed staff directory does not verify anyone. With an already linked subject: `ALREADY_EXISTS`. Success (`InstitutionalUser` in `PENDING`) is not reachable.

### 8.4 AssignInstitutionalRoles

```json
{"user_id": "00000000-0000-4000-8000-0000000000a2",
 "assignments": [{"role": "INSTITUTIONAL_ROLE_WORKS_AND_FINANCE_ADMINISTRATOR", "scope": "GLOBAL"}],
 "expected_version": 5,
 "command_id": "22222222-2222-4222-8222-222222222222"}
```

- **Replaces** all roles; `[]` revokes them. Maximum 50. `valid_from` and `valid_until` are optional.
- Active accounts only. `expected_version`: the current one according to `InstitutionalUsers` (the 5 is only an example).
- Attempts to close the user's sessions. Do not apply it to `demo-superadmin`: you would lose administrative access.
- Expected: `accountRef`, `status`, `roles`, `version` + 1. Repeating with the same `command_id` and content returns the original result.

### 8.5 SetInstitutionalUserStatus

```json
{"user_id": "00000000-0000-4000-8000-0000000000a2",
 "status": "INSTITUTIONAL_USER_STATUS_SUSPENDED",
 "reason": "DEMO_SYNTHETIC_TEST", "expected_version": 5,
 "command_id": "33333333-3333-4333-8333-333333333333"}
```

`status`: `SUSPENDED` or `ACTIVE` (not `PENDING`). `reason`: code `[A-Z][A-Z0-9_]{0,47}`. Suspending invalidates the user's access. Revert with `ACTIVE`, version + 1 and a new `command_id`. Do not suspend `demo-superadmin`. Expected: `InstitutionalUser` with the new status and version.

## 9. config (`sumak.config.v1.ConfigService`)

| RPC | Role | Changes data | Status (DEV, QA tunnel, QA public) |
|---|---|---|---|
| `Configuration` | any active role | no | `VERIFIED 2026-11-29` (super admin) |
| `AgeThresholds` | any active role | no | `VERIFIED 2026-11-29` (both users) |
| `GetEffectiveRule` | any active role | no | `VERIFIED 2026-11-29` |
| `UpdateAgeThresholds` | super admin | **yes, permanent history** | `NOT_RUN` |
| `FeatureAvailability` | any active role | no | **Not implemented**; `UNIMPLEMENTED` `VERIFIED 2026-11-29` |

Values observed on 2026-11-29: ages 16 / 18 / 14 in DEV and QA; version 7 in DEV and 3 in QA (they may change).

### 9.1 Configuration

```json
{"keys": ["AGE_THRESHOLDS"]}
```

`keys` optional (empty = all; each one non-empty); `as_of` optional (default now). Expected: `parameters[]` with `key`, `version`, `valueType` `INTEGER_SET`, `value` (JSON as text), `effectiveFrom`, `effectiveUntil` if applicable, `state`. An unknown key returns an empty list.

### 9.2 AgeThresholds

```json
{}
```

`as_of` optional. Expected: `registrationAge`, `voteAge`, `incidentAge`, `ruleVersion`. Verified without token: `UNAUTHENTICATED`. With a date before the first publication: `NOT_FOUND` (`NOT_RUN`).

### 9.3 GetEffectiveRule

```json
{"rule_code": "AGE_THRESHOLDS", "as_of": "2026-11-30T12:00:00Z"}
```

Both fields required (verified: without `as_of` gives `INVALID_ARGUMENT`). Expected: `ruleRef`, `version`, `parameters`, `effectiveFrom`, `effectiveUntil` if applicable.

### 9.4 UpdateAgeThresholds

```json
{"vote_age": 18, "effective_from": "<fecha UTC unos minutos en el futuro>",
 "expected_version": 3,
 "command_id": "44444444-4444-4444-8444-444444444444"}
```

| Field | Rule |
|---|---|
| `registration_age`, `vote_age`, `incident_age` | at least one; demo range 1 to 120; omitted ones are kept. The first publication requires all three |
| `effective_from` | required, not in the past |
| `expected_version` | **latest** published version, including future ones: query `Configuration` with `as_of` `2999-01-01T00:00:00Z` |
| `command_id` | UUID |

Expected: `version` + 1 and `status` `CONFIGURATION_STATE_PUBLISHED`. `INVALID_ARGUMENT` errors: `AGE_OUT_OF_BOUNDS`, `EFFECTIVE_FROM_IN_PAST`, `INCOMPLETE_FIRST_PUBLICATION`; `FAILED_PRECONDITION BOUNDS_NOT_CONFIGURED`; `ABORTED VERSION_CONFLICT`.

Warnings: history is not deleted; a very distant date forces later publications to be even later; in DEV a publication sends Telegram notifications (webhook enabled).

### 9.5 FeatureAvailability

Message `{}`. Response: `UNIMPLEMENTED NOT_IMPLEMENTED`.

## 10. DBeaver

All `NOT_RUN` in this verification (no SQL connection was opened). On 2026-11-29 it was confirmed that the `identity-runtime` and `config-runtime` secrets for DEV and QA can be read. `ACCESO.md` records that PROD was tested with DBeaver/bastion that day.

| Field | Value |
|---|---|
| Type | PostgreSQL |
| Host / port | `127.0.0.1` / 15432 (DEV), 25432 (QA), 35432 (PROD) |
| SSL mode | `require` |
| Database / user | `sumak_identity` / `identity_runtime`; `sumak_config` / `config_runtime` |
| Password | Secrets Manager `rds-core-<env>/identity-runtime` or `/config-runtime` |

```bash
AWS_PROFILE=sumak-dev AWS_REGION=us-east-1 aws secretsmanager get-secret-value \
  --secret-id rds-core-dev/identity-runtime --query SecretString --output text
```

For QA: `sumak-qa` and `rds-core-qa/...`. For PROD: `sumak-prod-core` and `rds-core-prod/...`. The value is plain text in DEV and QA; PROD pending verification. Do not store the password in repository files. The runtime role **can write data** (no DDL): use only `SELECT` and mark the connection as *read-only*. Errors: `password authentication failed` (secret from another environment or database), connection refused (tunnel closed).

## 11. PROD

| Element | Status |
|---|---|
| Tunnel | opens PostgreSQL 35432; services and Keycloak "not deployed" |
| Token, health, all RPCs | `NOT_RUN` (not deployed) |
| Public route | does not exist |
| DBeaver | `NOT_RUN` here (see section 10) |

Do not copy data or secrets from DEV or QA.

## 12. Pending

- Real walkthrough in the Postman and DBeaver interfaces.
- RPCs that change data (the `scripts/e2e/run_e2e.py --mutate` suite covers part of them; see `scripts/e2e/README.md` and its evidence).
- Keycloak administrator login.
- gRPC health.
- PROD configuration.
