# QA environment operator runbook (SCRUM-295)

## SCRUM-310: Persistent QA RabbitMQ and Kafka data

The QA EKS root defines one encrypted, private, metered One Zone EFS filesystem
in `us-east-1a`, using bursting throughput, no backups, and static EFS CSI
provisioning. RabbitMQ and Kafka use separate access points and retained PVs.
Each broker is a single pod scheduled in the filesystem AZ; this is not HA.
Cross-AZ scheduling is unsupported. NFS latency and file-locking behavior must
be verified against the live broker versions before acceptance.

Mount Kafka storage at `/var/lib/kafka/data` and configure Kafka `log.dirs` to
that exact path. Mount RabbitMQ storage at `/var/lib/rabbitmq`; retain the fixed
hostname `rabbitmq`. Keep queues durable and apply normal retention policies.
QA RabbitMQ is built from `infra/images/rabbitmq/Dockerfile` (`4.4.2-alpine` plus `apk upgrade`) without the management plugin. Verify the
selected image's supported clean digest and scan findings before rollout.
Existing `emptyDir` data is not migrated automatically: drain and export any
needed data before switching storage.

After explicit QA rollout approval, apply only the reviewed QA Terraform and
manifests. Verify the filesystem, mount targets, CSI driver, separate access
points/PVs, AZ placement, broker readiness, RabbitMQ fixed identity, Kafka
`log.dirs`, queue durability, and synthetic data persistence. After explicit
stop/start approval, stop and restart QA, then verify the same synthetic data
and broker identities are present. Live rollout and stop/start remain
**NOT_RUN** until authorized and evidenced. Destroy requires separate explicit
approval; retained PVs do not protect data from filesystem/environment
destruction. Confirm the target account and inspect the destroy plan before
proceeding; stop if any target is ambiguous.

Implementation/validation references: [`01_Comunicacion_y_eventos.md`](../../docs/11_Contratos/01_Comunicacion_y_eventos.md),
[`02_Continuidad_y_backups.md`](../../docs/08_Seguridad/02_Continuidad_y_backups.md),
RTO-AWS-05D, and RTO-DEV-07. Live NFS compatibility and persistence evidence
remain required; this note is not authorization to apply or destroy resources.

## SCRUM-309: Persistent Keycloak database

QA launch uses the reviewed image flow:

```sh
./sumak up qa --from images
```

This is QA-only and configures Keycloak against the optimized PostgreSQL image
on the existing `rds-core-qa` instance, using database `sumak_keycloak`.
Bootstrap creates/uses `keycloak_owner` as `NOLOGIN` owner and
`keycloak_runtime` as the dedicated login; bootstrap grants the runtime role
`CREATE` on the Keycloak schema for automatic Keycloak schema upgrades.
Credentials are generated and managed through the existing idempotent secret
bootstrap; never place them in command arguments, logs, or this README.
The existing `rds-core-qa` → `keycloak-runtime` → `keycloak-db` path is retained
for this QA-only exception to the documented edge-placement target.

On startup, Keycloak applies supported schema upgrades automatically. Realm
import skips a realm that already exists; changes to an existing realm require
an explicit future change, not startup overwrite. This is a first seed into the
persistent database, not a migration of data from ephemeral H2. Verify
persistence with a synthetic user across a restart; do not use real personal
data. Legacy deployment/bootstrap scripts are references only, not the
supported launch path.

Local tests, image scan, and CI are required evidence. Live stop/start and
backup validation, AWS operations, and promotion remain **NOT_RUN** unless
separately authorized and evidenced. No infrastructure apply is authorized by
this runbook section.

This runbook covers only the synthetic QA environment in its own AWS account
(`sumak-qa`, `us-east-1`). It is an operator procedure, not authorization to
write AWS resources. Obtain explicit approval for the planned infrastructure
changes before applying them. Never use real personal data.

## Before starting

1. From the repository root, use Git and Docker on Linux with access to the
   Docker socket. Use a clean checkout of the approved QA revision. Promotion
   requires the `dev` → `qa` PR, passing gates and QA approval. `up` builds
   images for initial provisioning; use [CD](../../infra/tools/README.md#post-promotion-cd-and-pending-deployments-scrum-294)
   for an approved digest rollout to an existing environment.
2. Populate root `credentials.env` privately with the temporary QA Learner Lab
   values required by `credentials.example`: `SUMAK_QA_AWS_ACCOUNT_ID`,
   `SUMAK_QA_AWS_ACCESS_KEY_ID`, `SUMAK_QA_AWS_SECRET_ACCESS_KEY`, and
   `SUMAK_QA_AWS_SESSION_TOKEN`. Never commit, print, paste into tickets, or
   include these values in command arguments. The selected profile is
   `sumak-qa`. QA does not require DEV or PROD keys. Refresh expired temporary
   credentials only through the approved Learner Lab process. On first use,
   run `umask 077` then `cp -n credentials.example credentials.env`; uncomment only the
   QA AWS and Telegram keys and comment out the DEV block. Keep webhook
   values out of this file.
3. Confirm the account ID and available credit with the operator; `check` will
   verify STS against the declared ID before further preflight calls.
4. n8n and Telegram: `./sumak up qa` provisions everything itself; there is
   nothing to pre-stage and no host AWS profile is needed. Provide the Telegram
   bot token and the synthetic test-chat ID once, as two more lines of
   `credentials.env`: `SUMAK_QA_TELEGRAM_BOT_TOKEN` and
   `SUMAK_QA_TELEGRAM_CHAT_ID` (numeric, may start with `-`; both or neither).
   They may be omitted once they are stored in SSM; a value given here replaces
   the stored one. Do not copy another environment's bot or chat. Without them
   the `check` phase stops, before anything is applied, naming the missing keys.
   The host runs in a public subnet of the QA VPC; a Route 53 private zone
   resolves its `sslip.io` name to the private address, because the application
   subnets have no internet egress.
5. The lab ALB defaults to a self-signed certificate. Its ARN override is
   optional; do not add a certificate key to `credentials.env`. When
   `SUMAK_QA_WEB_ORIGIN` is set (valid `https://qa.<host>` origin), the CLI passes
   its host as `TF_VAR_additional_dns_names` to the `alb` root (SCRUM-420), so the
   self-signed certificate also lists that host in its SAN, after the
   `sumak-qa.sumak.test` name. The Android QA APK trusts the fetched certificate
   only for that host and rejects it when the SAN lacks it. If the origin changes
   (new public IP), re-run `./sumak up qa` (or `./sumak apply qa`, `alb` root) with
   the new `SUMAK_QA_WEB_ORIGIN`: Terraform re-issues the certificate and ACM
   replaces it before destroy, then rebuild the APK so it fetches the new
   certificate. Unset origin: the SAN is unchanged.

## Telegram linking and browser push inputs

Set these in the shell that runs `./sumak up qa` or `./sumak deploy qa`; each environment has its own values and a
redeploy without them turns the feature off again (the FCM Secret is kept once created).

| Variable | Purpose |
| --- | --- |
| `NOTIFICATION_TELEGRAM_BOT_USERNAME` | public bot username used in the `t.me` link |
| `SUMAK_FIREBASE_API_KEY`, `_AUTH_DOMAIN`, `_PROJECT_ID`, `_MESSAGING_SENDER_ID`, `_APP_ID`, `_VAPID_KEY` | public Firebase web identifiers (all six or none) |
| `NOTIFICATION_FCM_CREDENTIAL_HOST_FILE` | path of the Firebase service-account JSON; mounted read-only, never committed |

The Telegram path and the host update are in [the n8n README](../../integration/n8n/README.md).
Sending push needs Internet egress from the application subnets (`fcm.googleapis.com`, `oauth2.googleapis.com`):
opt in with `application_egress_enabled = true` in the untracked
`infra/accounts/sumak-qa/us-east-1/qa/network/operator.auto.tfvars` (NAT gateway, fixed cost, explicit approval).
Without it browsers can register but no push is delivered.

## Dry-run checkpoint

Preview the phase selection without AWS credentials or calls:

```sh
./sumak up qa --dry-run
```

On a fresh local phase state the output lists all nine phases in order,
`check`, `infra`, `images`, `database`, `deploy`, `admin`, `smoke`, `verify`, `notify`,
as `RUN`. This command only plans; it is not proof that any phase or AWS
operation passed. Previously completed phases are shown as skipped. Stop if
the output differs from the reviewed plan.

## Approved bring-up

After explicit approval for QA infrastructure changes, run:

```sh
./sumak up qa
```

The runner checks the selected credentials/account, asks for one confirmation
(type `qa`), then plans and applies the environment's ordered infrastructure
roots one by one, printing each root's change counts before applying it. It
creates a missing state bucket and imports it into `state-backend`. Right
before the last root (`n8n`) it creates the missing SSM parameters under
`/sumak/qa/n8n/` (PostgreSQL password, encryption key, webhook credential and
HMAC key are generated and never rotated; Telegram values come from
`credentials.env`), then builds, scans and pushes `n8n`, `n8n-postgres` and
`n8n-nginx` to `sumak/qa/*` (repositories from `ecr-platform`), so the host
boots with its images present. Existing images are not rebuilt. Trivy
HIGH/CRITICAL findings block the push, except the bundled libraries of `n8n`
(temporary waiver, ADR-0020, review by 2026-12-31). The phase refuses a tree
with uncommitted tracked changes. It then builds
and pushes images by digest, bootstraps databases, deploys, provisions the
synthetic `sumak-admin`, checks readiness, then waits up to 15 minutes for n8n
to answer over HTTPS and sends the signed synthetic
`UP_COMPLETED` notification to the configured test-chat alias. Infrastructure
apply does not permit resource destroy or replacement. Do not use `--yes`
unless the run is already approved; it skips the
interactive confirmation and is not an approval mechanism.

## Application notifications

`deploy` reads the `webhook_url` output of the QA `n8n` Terraform state
and the account of the selected credentials, and configures config-svc,
notification-svc and api-gateway with it and the webhook secrets from SSM.
No `NOTIFY_*` variable is needed (`NOTIFY_WEBHOOK_URL` still overrides). If the
`n8n` root is not applied, `deploy` stops before touching the cluster.
`./sumak apply qa` alone never builds images: when they are missing it stops at
the `n8n` root and prints `./sumak images qa --only n8n,n8n-postgres,n8n-nginx`.
The host ignores first-boot script changes, so new n8n image digests do not
reach an existing host (see the n8n deployment notes). Only the notification
workflow is imported; the "Connect with Telegram" workflow is not deployed.

## Local variable files

The CLI passes some values as `TF_VAR_*`, and Terraform silently prefers a
`terraform.tfvars` or `*.auto.tfvars[.json]` file over them. `./sumak up qa` and
`./sumak apply qa` therefore refuse, naming the files, when such a file in a
QA root sets one of these:

- every root: `account_id`;
- `eks`: `cluster_role_arn`, `node_role_arn`, `private_subnet_ids`, `availability_zones`;
- `bastion`: `existing_running_ec2_count`, `existing_running_vcpu_count`;
- `postgresql`: `vpc_id`, `private_data_subnet_ids`, `identity_service_security_group_id`,
  `config_service_security_group_id`, `admin_security_group_id`;
- `n8n`: `vpc_id`, `subnet_id`, `n8n_image_digests`;
- `alb`: `certificate_arn`, only when `SUMAK_QA_CERTIFICATE_ARN` is set; `additional_dns_names`, only when `SUMAK_QA_WEB_ORIGIN` is set.

Other operator values (for example `operator_ingress_cidrs` in
`alb/operator.auto.tfvars`) are allowed. The CLI never moves or deletes a file:
move it out of the root, or remove the listed variables, yourself.

The admin password is kept in Secrets Manager at
`sumak/qa/admin-bootstrap`; it is never printed by the CLI. To retrieve it,
use the AWS Console with the authorized QA identity: open Secrets Manager in
`us-east-1`, select `sumak/qa/admin-bootstrap`, and use **Retrieve secret
value**. Do not copy the secret into shell history, logs, Jira, or a file.
Keep access restricted and follow the organization's credential-handling
policy. `--rotate-admin` changes this credential and must not be used as a
recovery shortcut.

Smoke success means the CLI received HTTP 200 from
`https://<qa-alb-dns>/health/ready`; certificate verification is disabled for
that smoke call only because the current certificate is self-signed. A
successful smoke phase is not evidence of broader acceptance or production
readiness. The verify phase (SCRUM-354) runs after smoke: through the EKS
tunnel it checks that every deployed workload has all replicas ready and that
each Spring service answers `/health/ready` with 200 (via the API-server
service proxy); Keycloak, Kafka and RabbitMQ get only the readiness check. It
prints one `PASS|FAIL|NOT_RUN` line per component and fails the run on any
`FAIL`. The authenticated end-to-end call is reported `NOT_RUN` (token source
for QA not decided); `NOT_RUN` is not a pass. The notify phase is successful only when its response matches the
delivery ID and `SENT`; reconcile an unknown result before retrying.

## Checkpoints and recovery

The runner records each completed phase and commit in
`.sumak/state-qa.json`. A failed phase stops the run and is not recorded.
Default rerun skips completed phases. Use `--from PHASE` to redo that phase
and all later phases, or `--only PHASE` to run a single phase, only after
checking actual environment state and identifying side effects. For expired
AWS credentials, refresh the temporary QA credentials and rerun:

```sh
./sumak up qa
```

For example, a reviewed plan-only inspection of a phase selection is:

```sh
./sumak up qa --from deploy --dry-run
```

Do not blindly replay `notify`: inspect the sender's delivery result and
reconcile unknown outcomes first. `UNKNOWN` is not proof that nothing was
sent. Do not delete the local phase state to force a rerun.

## Teardown

Teardown permanently deletes QA resources and secrets, including ECR images,
all state-bucket object versions, and Secrets Manager values with no recovery
window. It can consume the environment's remaining Learner Lab credit. Require
explicit teardown approval, confirm the target account independently, and
inspect the removal plan first:

```sh
./sumak down qa --dry-run
```

This CLI also requires valid QA credentials for `--dry-run`; it then uses
read-only discovery to construct the plan. Without credentials it exits before
planning.

Only after approval, provide the exact declared QA account ID:

```sh
./sumak down qa --confirm 'REPLACE_WITH_QA_ACCOUNT_ID'
```

The CLI also checks live STS and `infra/accounts-map.yaml` when that file
contains a full account ID. `dev` is not a valid teardown target. Stop and
investigate any account mismatch or post-teardown tagged-resource leftovers.
After verified teardown, use a fresh checkout or `./sumak up qa --from check`
for the next approved build. Old local checkpoints do not prove resources exist.

Legacy `bootstrap_qa_database.sh` and `deploy_qa_*.sh` are reference scripts;
`up` uses `db-bootstrap` and `deploy` instead and manages its own SSM tunnels.

## Evidence and limits

Local dry-run output is planning evidence only. Keep the actual approved run's
workflow/output evidence in the associated review; do not claim a live pass
from this document. AWS apply, deployment, Keycloak/RDS operations, smoke, and
notification against live QA remain **NOT_RUN** until an approved run produces
verifiable evidence. See [the operator tools overview](../../infra/tools/README.md)
and [n8n runbook](../../integration/n8n/RUNBOOK.md).

## SCRUM-302: QA browser OIDC recovery

The browser edge renderer is a **render-only** helper:

```text
python3 scripts/qa/browser_edge.py <QA-HTTPS-origin> <webhook-host> <ALB-DNS> <ACM-certificate-name>
```

It validates the supplied QA endpoint values and prints a shell payload; it does
not discover infrastructure, call AWS, connect to a host, or apply the rendered
configuration. Treat rendered output as a proposed operational change: review
it before any separately authorized execution. Never place credentials or
tokens in arguments or output. Use read-only sources to obtain both hosts, ALB DNS
name, and certificate name; do not hard-code environment-specific values in
tracked files.

`SUMAK_QA_WEB_ORIGIN` must be injected through the private QA deployment
environment and used only when `SUMAK_ENV=qa` and the target is `sumak-qa`.
It identifies the browser callback/origin; it is distinct from the webhook
host. `scripts/sumak/access.py` validates it as a public HTTPS issuer origin;
OIDC issuer validation uses that public origin while JWKS retrieval remains
private at the in-cluster Keycloak URL. Do not log tokens, cookies, passwords,
or credentials.

The QA realm may be absent or stale because its current storage is ephemeral.
Do not assume the desired OIDC client exists merely because a realm file or
seed definition is present. Verify the existing QA realm/client state through
the approved private QA workflow before relying on it; any realm reseed or
infrastructure operation requires its own authorization and is outside this
render-only helper.

The legacy `deploy_qa_platform.sh`, `deploy_qa_service.sh` (identity only),
and `deploy_qa_edge.sh` paths require `SUMAK_QA_WEB_ORIGIN` in their environment.
They validate it before configuring OIDC; the newer `./sumak` QA workflow
passes the variable only to QA `up`/`deploy` execution. For administrator
recovery, the private bootstrap checks successful password authentication via
the existing QA CLI client before binding the generated Keycloak subject to
the privileged identity account; it does not read or log the token. The
browser client uses Authorization Code with PKCE S256 only. Use the public
origin `https://qa.<domain>` without a trailing slash. Browser administrator
rotation is not supported by this recovery path; do not use `--rotate-admin`
with `SUMAK_QA_WEB_ORIGIN`.

Relevant tracked sources: [`access.py`](../sumak/access.py),
[`up.py`](../sumak/up.py), [`deploy.py`](../sumak/deploy.py),
[`sumak`](../../sumak), the [QA realm seed](../../infra/k8s/qa/sumak-qa-realm.json),
and the [browser edge renderer](browser_edge.py). Validation references:
[`test_sumak_up.py`](../../tests/test_sumak_up.py),
[`test_sumak_deploy.py`](../../tests/test_sumak_deploy.py), and
[`test_qa_browser_edge.py`](../../tests/test_qa_browser_edge.py). Local checks
and PR CI results must be recorded with their actual command output; no live QA
recovery is claimed by this operational note.

## Citizen incident flow (SCRUM-342)

Prepared, not yet run on QA. `./sumak` covers `incident-svc` and `geo-svc`; the legacy shell scripts do not.
QA only: neither service is in the PROD inventory. Each step changes AWS or the cluster and needs approval.

1. `./sumak apply qa`: two ECR repositories and four Secrets Manager placeholders (`rds-core-qa/incident-*`,
   `rds-core-qa/geo-*`). No new node, database instance or ingress rule.
2. `./sumak images qa` from a clean checkout of the promoted commit.
3. `./sumak db-bootstrap qa`: `sumak_incident_write` and `sumak_geo` with postgis and their roles.
4. `./sumak deploy qa` with the usual QA variables. QA seeds synthetic content by default (see "QA synthetic seed"
   below); the geo parishes are required, otherwise every reported incident is rejected.
5. On an n8n host that already existed, reload the workflows (SCRUM-338 template) with the
   [in-place update](../../integration/n8n/README.md) after step 1. A newly created host already has them.

Kafka: the broker keeps every topic 24 hours (ADR-0022 limit for the GPS topics). A consumer stopped for longer
loses those events. Topics are auto-created and have **no ACLs**: the listener is PLAINTEXT, so the "restricted"
GPS topic and dead-letter topic are readable by any pod until broker authentication exists.

## Registry and voting-domain services (SCRUM-417)

QA only (not in the PROD inventory): `registry-svc`, `vote-eligibility-svc`, `vote-ballot-svc` (urna, no OpenTelemetry) and
`vote-tally-svc`, each with its own database (`sumak_registry`, `sumak_vote_eligibility`, `sumak_vote_ballot`, `sumak_vote_tally`)
and `<svc>_migration`/`<svc>_runtime` roles; no store is shared. Prepared, not yet run. Every step needs approval.

1. `./sumak apply qa`: four ECR repositories and eight Secrets Manager placeholders (`rds-core-qa/{registry,vote-eligibility,ballot,vote-tally}-*`).
2. `./sumak images qa --only registry-svc,vote-eligibility-svc,vote-ballot-svc,vote-tally-svc`.
3. `./sumak db-bootstrap qa`.
4. `./sumak deploy qa --only grpc-headless,registry-svc,vote-ballot-svc,vote-eligibility-svc,vote-tally-svc`: `grpc-headless` adds the new
   service credentials (`REGISTRY_*`, `VOTE_ELIGIBILITY_*`, `BALLOT_*`, `VOTE_TALLY_*`) to `grpc-service-tokens` without rotating existing keys.
5. `./sumak verify qa`.

Pepper (SCRUM-418): the `postgresql` Terraform root creates the Secrets Manager secret `sumak/qa/registry/pepper`
(`{"key_id","pepper"}`, random value generated once, not rotated by a re-apply, no recovery window) and `deploy` injects only
`REGISTRY_PEPPER_SECRET_ID`/`REGISTRY_PEPPER_REGION`. registry-svc reads it through its `HmacKeyProvider` port with the node
role (no IAM resource is created: Learner Lab roles are pre-provisioned; if the node role cannot read the secret the service
answers PENDING, fail closed), so KMS HMAC can replace it later. The value is never printed or logged.

Known gap: no Kafka or RabbitMQ settings are written (the services have no relay or consumer yet).

## QA synthetic seed (SCRUM-445)

`sumak deploy qa` enables the opt-in Flyway seed location (`<SERVICE>_FLYWAY_LOCATIONS=classpath:db/migration,classpath:db/seed`)
on the migration Job of geo-svc, works-svc, budget-svc, vote-eligibility-svc and engagement-svc, so QA comes up with the
content the citizen app shows (news, tracked works, budget classifier, vote content, parishes) after `qa-up`.
The seeds are repeatable and idempotent (fixed ids, `ON CONFLICT DO NOTHING`): administrators edit the rows through the
admin web and a later deploy never overwrites them. The data is invented. QA only: PROD and local defaults stay
`classpath:db/migration`. Set `SUMAK_QA_SYNTHETIC_SEED=false` to deploy QA without it (`SUMAK_GEO_SYNTHETIC_SEED=true` still
forces the parish seed). The migration Job also sets `SPRING_FLYWAY_IGNORE_MIGRATION_PATTERNS=repeatable:missing,*:future`.

## engagement-svc in QA (SCRUM-445)

Same path as its siblings: ECR repo `sumak/qa/engagement-svc` and secret owner `engagement` (Terraform, apply needs approval),
`sumak images qa`, `sumak db-bootstrap qa`, `sumak deploy qa` (`ENGAGEMENT_GRPC_SERVICE_TOKEN` generated in
`grpc-service-tokens`, copied to bff-admin as `BFF_ADMIN_ENGAGEMENT_GRPC_SERVICE_TOKEN`; bff-admin also gets the
`BFF_ADMIN_ENGAGEMENT_GRPC_TARGET` and `BFF_ADMIN_VOTING_GRPC_*` target and token). The service has no Kafka relay.
