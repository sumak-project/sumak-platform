# Postman guide: DEV, QA and PROD

Synthetic data only. This guide contains no secrets; it states where to read them. Clients use **GraphQL** through `api-gateway`. gRPC is internal only (section 10).

## 0. Verification status

`VERIFIED 2026-11-29` = the request was run that day with an equivalent client (Python). **The Postman and DBeaver interfaces were not walked through (`NOT_RUN`)**. `NOT_RUN` = not executed; the expected result comes from the code. Details: `infra/evidence/SCRUM-167-entry-alb-waf.md`.

| Environment | Status |
|---|---|
| DEV (ALB and port-forward) | Token, GraphQL queries and deny cases `VERIFIED 2026-11-29`; mutations `NOT_RUN` |
| QA (ALB and port-forward) | Same as DEV |
| PROD | Everything `NOT_RUN`: no services or public entry, database only |

## 1. Data per environment

| Item | DEV | QA | PROD |
|---|---|---|---|
| AWS profile | `sumak-dev` | `sumak-qa` | `sumak-prod-core` |
| ALB DNS name | `sumak-dev-1117037935.us-east-1.elb.amazonaws.com` | `sumak-qa-33591697.us-east-1.elb.amazonaws.com` | none |
| Certificate host name (provisional) | `dev.sumak.test` | `qa.sumak.test` | none |
| Base URL through the ALB | `https://dev.sumak.test` | `https://qa.sumak.test` | none |
| Base URL through port-forward | `https://localhost:18443` | `https://localhost:28443` | none |
| Realm / client | `sumak-dev` / `sumak-dev-cli` | `sumak-qa` / `sumak-qa-cli` | pending |
| PostgreSQL (tunnel) | `127.0.0.1:15432` | `127.0.0.1:25432` | `127.0.0.1:35432` |

The ALB DNS name changes if the load balancer or the account is recreated: `terraform output alb_dns_name` in `infra/accounts/sumak-<env>/us-east-1/<env>/alb`. A Cloudflare host name is not configured yet.

## 2. Step 1: reach the gateway

AWS access (Learner Lab running, valid credentials, `~/.sumak/`, see `~/.sumak/ACCESO.md`):

```bash
export AWS_CONFIG_FILE=~/.aws/config-claude AWS_SHARED_CREDENTIALS_FILE=~/.aws/credentials-claude
aws sts get-caller-identity --profile sumak-dev      # or sumak-qa
```

### 2.1 Through the ALB

Only Cloudflare ranges and the operator addresses in `operator_ingress_cidrs` can connect. A timeout normally means your public address changed: update the untracked `operator.auto.tfvars` and apply the `alb` root (approval required).

The certificate is self-signed for `<env>.sumak.test`, a name with no DNS record:

1. Resolve the ALB: `getent ahostsv4 <ALB DNS name>`.
2. Add `<one of those addresses> dev.sumak.test` (or `qa.sumak.test`) to the hosts file. The addresses change over time; remove the line afterwards.
3. Postman > *Settings > Certificates > CA Certificates*: select `~/.sumak/tls/<env>/selfsigned.crt` (public certificate; never select or share `entry.key`). Keep *SSL certificate verification* on. The file only exists on the machine that created it.

Command line equivalent, without editing the hosts file:

```bash
curl --cacert ~/.sumak/tls/dev/selfsigned.crt \
  --connect-to dev.sumak.test:443:sumak-dev-1117037935.us-east-1.elb.amazonaws.com:443 \
  https://dev.sumak.test/health/ready
```

### 2.2 Alternative: port-forward (no ALB, no WAF)

```bash
~/.sumak/tunnel.sh dev        # dedicated terminal; wait for "Ready"

export AWS_PROFILE=sumak-dev AWS_REGION=us-east-1 KUBECONFIG=~/.sumak/kubeconfig-dev
~/.sumak/bin/kubectl -n sumak-dev get secret api-gateway-tls \
  -o jsonpath='{.data.tls\.crt}' | base64 -d > ~/.sumak/gateway-dev.crt
~/.sumak/bin/kubectl -n sumak-dev port-forward svc/api-gateway 18443:8080
```

For QA use `qa`, `sumak-qa` and local port 28443. Add `gateway-<env>.crt` as the Postman CA certificate (it is issued for `localhost`). With your own credentials: `SUMAK_AWS=user ~/.sumak/tunnel.sh dev`. Postman must run on the same machine.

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

The Keycloak administrator is created with `~/.sumak/create-keycloak-admin.sh <env>`, which **restarts Keycloak** (do not run it just to test). It is never reachable through the gateway.

## 4. Postman variables

One Environment per environment. Store `password` and `token` only as *Current value*, type *secret*; do not export or sync them.

| Variable | DEV | QA |
|---|---|---|
| `base` | `https://dev.sumak.test` or `https://localhost:18443` | `https://qa.sumak.test` or `https://localhost:28443` |
| `realm` | `sumak-dev` | `sumak-qa` |
| `username` | `demo-superadmin` | same |
| `password`, `token` | secret | secret |

| User | Role | Use |
|---|---|---|
| `demo-superadmin` | `SUPER_ADMINISTRATOR` | all operations |
| `demo-works-admin` | `WORKS_AND_FINANCE_ADMINISTRATOR` | `myAdminIdentity`, config reads; denied in administration |

## 5. Token

| Field | Value |
|---|---|
| Method and URL | `POST {{base}}/realms/{{realm}}/protocol/openid-connect/token` (no query string) |
| Body | `x-www-form-urlencoded` |
| Status | `VERIFIED 2026-11-29` DEV and QA, both users |

| Parameter | Value |
|---|---|
| `grant_type` | `password` (demonstration flow) |
| `client_id` | `{{realm}}-cli` (public client, no secret) |
| `username` | `{{username}}` |
| `password` | `{{password}}` |

*Scripts > Post-response*: `pm.environment.set("token", pm.response.json().access_token);`

Expected: `200` with `access_token` and `expires_in` (about 300 s). `400 invalid_grant`: wrong password, locked or suspended user (five wrong passwords lock the demo user temporarily). `401`: path or realm misspelled. The token `issuer` is the cluster internal Keycloak name; this is expected.

In DEV and QA a `200` also sends the Telegram message `[SUMAK <ENV>] Someone logged in at <time>.` without user data (at most one per 5 s; QA needs its Telegram values, see `integration/n8n/DEPLOY_DEV.md`). A failed login sends nothing.

## 6. GraphQL requests

| Field | Value |
|---|---|
| Method and URL | `POST {{base}}/graphql` (exact path: no trailing slash or query string) |
| Headers | `Authorization: Bearer {{token}}`, `Content-Type: application/json` |
| Body | *raw JSON* `{"query": "...", "variables": {...}}` or Postman *GraphQL* body |
| Limits | 8 KB body through the ALB (64 KiB direct), depth 8, complexity 2000 |

Introspection is off: in the Postman GraphQL tab import `contracts/graphql/identity-v1.graphqls` or `config-v1.graphqls` as the schema. Send one mutation per request. `DateTime` needs an offset.

## 7. identity (`contracts/graphql/identity-v1.graphqls`)

### 7.1 myAdminIdentity (`VERIFIED`)

```graphql
{ myAdminIdentity { accountRef roles { role scope } effectiveActions scopes version } }
```

```json
{"data":{"myAdminIdentity":{"accountRef":"00000000-0000-4000-8000-0000000000a1",
 "roles":[{"role":"SUPER_ADMINISTRATOR","scope":"GLOBAL"}],
 "effectiveActions":["identity.users.read","identity.users.link","identity.users.status.write","identity.roles.assign"],
 "scopes":["GLOBAL"],"version":3}}}
```

### 7.2 institutionalUsers (`VERIFIED`, super admin)

```graphql
query Users($first: Int!, $cursor: String) {
  institutionalUsers(first: $first, cursor: $cursor) {
    edges { node { accountRef issuer staffSubject status roles { role scope } version } }
    pageInfo { endCursor hasNextPage }
  }
}
```

Variables `{"first": 10}`; `first` 1 to 100; optional `status`, `role`. Resume only from `pageInfo.endCursor`. Seeded accounts end in `a1` (super admin) and `a2` (works admin). With `demo-works-admin`: `FORBIDDEN`. The `issuer` field was not part of the verified request.

### 7.3 Mutations (`NOT_RUN`: they change data)

```graphql
mutation Link($input: LinkInstitutionalUserInput!) {
  linkInstitutionalUser(input: $input) { accountRef status roles { role scope } version }
}
```

```json
{"input": {"issuer": "http://keycloak.sumak-dev.svc.cluster.local:8080/realms/sumak-dev",
 "staffSubject": "synthetic-subject-001", "initialRole": "WORKS_AND_FINANCE_ADMINISTRATOR",
 "scope": "GLOBAL", "expectedVersion": 0, "commandId": "{{$guid}}"}}
```

Expected today: `PRECONDITION_FAILED` for a new subject (the deployed staff directory verifies nobody); `CONFLICT` for a linked one.

```graphql
mutation Roles($input: AssignInstitutionalRolesInput!) {
  assignInstitutionalRoles(input: $input) { accountRef status roles { role scope } version }
}
```

```json
{"input": {"userId": "00000000-0000-4000-8000-0000000000a2",
 "assignments": [{"role": "WORKS_AND_FINANCE_ADMINISTRATOR", "scope": "GLOBAL"}],
 "expectedVersion": 5, "commandId": "{{$guid}}"}}
```

**Replaces** all roles (`[]` revokes them) and closes the user's sessions. Use the current `version` (5 is an example).

```graphql
mutation Status($input: SetInstitutionalUserStatusInput!) {
  setInstitutionalUserStatus(input: $input) { accountRef status version }
}
```

```json
{"input": {"userId": "00000000-0000-4000-8000-0000000000a2", "status": "SUSPENDED",
 "reason": "DEMO_SYNTHETIC_TEST", "expectedVersion": 5, "commandId": "{{$guid}}"}}
```

Revert with `ACTIVE`, version + 1 and a new `commandId`. Never apply either mutation to `demo-superadmin`. To replay an unknown outcome, resend the same `commandId` (replace `{{$guid}}` with a fixed UUID).

## 8. config (`contracts/graphql/config-v1.graphqls`)

### 8.1 ageThresholds (`VERIFIED`, both users)

```graphql
{ ageThresholds { registrationAge voteAge incidentAge ruleVersion } }
```

```json
{"data":{"ageThresholds":{"registrationAge":16,"voteAge":18,"incidentAge":14,"ruleVersion":7}}}
```

Observed 2026-11-29: ages 16 / 18 / 14; version 7 in DEV and 3 in QA (may change). Optional argument `asOf`.

### 8.2 configuration (`VERIFIED`)

```graphql
{ configuration(keys: ["AGE_THRESHOLDS"]) { key version valueType value effectiveFrom effectiveUntil state } }
```

Expected: one item, `valueType` `INTEGER_SET`, `value` as JSON text, `state` `PUBLISHED`. Empty or omitted `keys` returns all; an unknown key returns `[]`.

### 8.3 featureAvailability

```graphql
{ featureAvailability { feature enabled version } }
```

Not implemented in config-svc: answers `INTERNAL` (`VERIFIED`).

### 8.4 updateAgeThresholds (`NOT_RUN`: permanent history)

```graphql
mutation Ages($input: UpdateAgeThresholdsInput!) {
  updateAgeThresholds(input: $input) { version status }
}
```

```json
{"input": {"voteAge": 18, "effectiveFrom": "<UTC timestamp a few minutes ahead>",
 "expectedVersion": 3, "commandId": "{{$guid}}"}}
```

At least one age (demo range 1 to 120). `expectedVersion` is the **latest** published version, including future ones: query `configuration(asOf: "2999-01-01T00:00:00Z")`. History is not deleted, and in DEV a publication sends Telegram notifications.

## 9. Errors and deny cases

| Request | Result | Status |
|---|---|---|
| `/graphql` without token or with an invalid one | HTTP `401`, empty body | `VERIFIED` |
| Any other path or method (`/`, `/admin`, `/realms/master/...`, discovery, `GET /graphql`, `/graphql/`, `/graphql?x=1`, gRPC paths) | HTTP `401` or `400` | `VERIFIED` (`401`) |
| `demo-works-admin` on `institutionalUsers` | `200`, `FORBIDDEN`, `data: null` | `VERIFIED` |
| Introspection query | `VALIDATION_FAILED` | `VERIFIED` |
| `GET /health?q=<script>alert(1)</script>` (URL encoded) | HTTP `403` from the ALB (WAF) | `VERIFIED` ALB only |
| Body over 8 KB, or a script tag in the body | HTTP `403` from the ALB (WAF) | `VERIFIED` ALB only |
| More than 1000 requests in 5 minutes from one client | HTTP `403` | `NOT_RUN` |
| Plain HTTP, or an address outside the allowed ranges | no connection | port 80 `VERIFIED`; other address `NOT_RUN` |

GraphQL errors carry only `message` and `extensions.code`: `UNAUTHENTICATED`, `FORBIDDEN`, `NOT_FOUND`, `VALIDATION_FAILED`, `CONFLICT`, `PRECONDITION_FAILED`, `RATE_LIMITED`, `UNAVAILABLE`, `DEADLINE_EXCEEDED` (2 s queries, 5 s commands), `INTERNAL`. Gateway failures have an empty body (`408`, `413`, `502`, `503`, `504`, `500`).

Health, anonymous: `GET {{base}}/health`, `/health/live`, `/health/ready`, `/health/startup`, `/version` (`/health/ready` `VERIFIED`).

## 10. Internal-only debugging: gRPC and service health

**Not a client interface.** Only for operators with the tunnel open; no gRPC is exposed by the gateway or the ALB.

| Item | DEV | QA |
|---|---|---|
| identity / config gRPC (no TLS) | `127.0.0.1:19090` / `:19091` | `127.0.0.1:29090` / `:29091` |
| identity / config HTTP health | `127.0.0.1:18080` / `:18081` | `127.0.0.1:28080` / `:28081` |
| Keycloak (token) | `http://127.0.0.1:18082` | `http://127.0.0.1:28082` |

Import `identity/v1/identity_service.proto` and `config/v1/config_service.proto` from `contracts/protobuf`; metadata `authorization: Bearer <token>`. Services: `sumak.auth.v1.IdentityService`, `sumak.config.v1.ConfigService` (additionally `GetEffectiveRule`, which has no GraphQL operation). No reflection. Read-only RPCs and health `VERIFIED 2026-11-29`.

The older QA public route (Caddy NLB, `https://100.57.125.187.sslip.io`, token and gRPC) **still exists, has no WAF and is pending decommission** (`infra/evidence/SCRUM-136-qa-public-ingress.md`). Do not use it for new clients.

## 11. DBeaver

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

## 12. PROD

| Element | Status |
|---|---|
| Tunnel | opens PostgreSQL 35432; services and Keycloak "not deployed" |
| Token, health, GraphQL | `NOT_RUN` (not deployed) |
| Public entry | Terraform root prepared, not applied |
| DBeaver | `NOT_RUN` here (see section 11) |

Do not copy data or secrets from DEV or QA.

## 13. Pending

- Real walkthrough in the Postman and DBeaver interfaces.
- Mutations through GraphQL.
- Cloudflare host name, Origin CA certificate and origin pulls.
- Keycloak administrator login.
- PROD configuration.
