# n8n environment deployment notes

## Current topology and activation boundary (SCRUM-291 / ADR-0021)

The shared DEV/QA-host model and its operational evidence below are historical
and superseded by ADR-0021. Never reuse the former shared host's volumes.
DEV uses its dedicated local stack or its existing dedicated dev-integration
host; QA and PROD each use an independent account-local host/runtime, database,
credentials, webhook, and bot. PROD has activation configuration documented
here, but actual AWS writes, Terraform apply, and live delivery remain
**NOT_RUN** and require explicit user authorization.

For QA and PROD, `./sumak up <env>` pushes `n8n`, `n8n-postgres` and
`n8n-nginx` to that account's `sumak/<env>/*` repositories, creates the six SSM
parameters and then applies the `n8n` root with the pushed digests (SCRUM-300).
The QA and PROD host runs in a public subnet of the environment VPC, and a
Route 53 private zone resolves its `sslip.io` name to the private address for
the services (no NAT). A host created earlier in the default VPC is replaced,
which `up` refuses: review `./sumak plan <env>`, then run
`./sumak apply <env> --allow-destroy` once. DEV keeps the pinned `sumak/dev-integration/n8n*` references of the compose
file. Runtime secrets come only from that environment's six SSM parameters,
injected into `/run` tmpfs. Never persist values, create a deployment `.env`, or
copy secrets between environments.

`up <qa|prod>` notification is the final phase and must emit only signed
synthetic `UP_COMPLETED` (`occurredAt`) to `SPRINT1_TEST_CHAT`. Discover the
environment instance's tagged Elastic IP and use its HTTPS `sslip.io` endpoint.
Require a matching `SENT`; manually reconcile an `UNKNOWN` before running
`--only notify`. See [RUNBOOK.md](RUNBOOK.md).

### Manual secret rotation (QA/PROD)

`up` covers the first bring-up. To rotate by hand (needs a host AWS profile
named as in `integration/n8n/scripts/n8n_ssm.py`; account IDs are read from
`infra/accounts-map.yaml`), existing generated parameters are left unchanged by:

```sh
python3 integration/n8n/scripts/bootstrap_dev_ssm_secrets.py --environment qa
python3 integration/n8n/scripts/bootstrap_dev_ssm_secrets.py --environment prod
```

Set the Telegram token and fixed test-chat alias through hidden stdin prompts.
This works before host creation and writes those values directly to that
environment's SSM parameters. `--instance-id` is optional and requests a
service restart after setting values, so use it only once the host exists:

```sh
python3 integration/n8n/scripts/set_dev_telegram_secrets.py --environment qa
python3 integration/n8n/scripts/set_dev_telegram_secrets.py --environment prod --instance-id <instance-id>
```

The helpers do not print or persist secret values. Use synthetic test-chat
credentials only.

## Scope

SCRUM-107 deploys one SSM-managed Amazon Linux 2023 `t3.small` in account
`772355916718`, `us-east-1`. It runs pinned PostgreSQL, n8n, and nginx
containers with persistent Docker volumes. The PostgreSQL port and n8n editor
bind only inside the host; nginx routes only the two notification `POST` paths below.

## Transport headers and image findings (SCRUM-172)

nginx replaced Caddy on 2026-11-30: Caddy 2.11.9 carried a HIGH finding with no fixed version
(`go-jose` v3). The image is `infra/images/n8n-nginx` (slim nginx plus the official ACME module,
Trivy HIGH,CRITICAL: 0), published to this account's ECR and pulled by digest. nginx obtains the
Let's Encrypt certificate itself (HTTP-01 on port 80, state in the `acme-state` volume) and sends
`Strict-Transport-Security` on every HTTPS response.

PostgreSQL (`infra/images/n8n-postgres`) and n8n (`infra/images/n8n`) are rebuilt the same way:
current Alpine packages, `su-exec` in place of `gosu`; and patched libxml2, no npm, no server copy
of `markdown-it` 13. Community packages are therefore disabled.

To publish a new image (the repositories are immutable, so use a new tag, then update the digest in
`deploy/docker-compose.yml`; replace `n8n-nginx` with `n8n` or `n8n-postgres` as needed):

```sh
R=772355916718.dkr.ecr.us-east-1.amazonaws.com
aws ecr get-login-password --profile sumak-dev-integration --region us-east-1 |
  docker login -u AWS --password-stdin $R
docker build -t $R/sumak/dev-integration/n8n-nginx:<tag> infra/images/n8n-nginx
docker push $R/sumak/dev-integration/n8n-nginx:<tag>
```

Trivy HIGH,CRITICAL on the three images: 0 (2026-11-30). Known residual: the prebuilt editor
assets of n8n still bundle `markdown-it` 13 code, which the scanner no longer sees; the editor is
reachable only through the SSM tunnel. A host in another account needs the same image digests in
its own registry.

## Historical shared DEV/QA instance (SCRUM-154 — SUPERSEDED)

The following shared-host configuration and evidence are retained for
historical context only. They do not describe the current topology and must not
be used for new deployments.

User-approved layout of 2026-11-30: this instance serves DEV and QA; PROD has its
own host. It departs from the documented QA host account `sumak-qa` and from one
runtime and vendor database per environment.

| | DEV | QA |
| --- | --- | --- |
| Workflow | the versioned export | derived at start by `deploy/render-workflow.js` |
| Path | `/hooks/v1/notify-telegram` | `/hooks/v1/qa/notify-telegram` |
| Parameters (this account) | `/sumak/dev/n8n/*` | `/sumak/qa/n8n/webhook-*`, `telegram-*` |
| Network path | `sumak-dev/.../n8n-connectivity` | `sumak-qa/.../n8n-connectivity` |

Each environment has its own webhook credential, HMAC key, Telegram parameters
and replay/dedup directory. Not isolated: the host, the n8n database, the editor,
and process environment — whoever edits a workflow there can read both sets. QA
is published only when its webhook parameters exist.

QA setup (the Telegram values are typed at hidden prompts):

```sh
python3 integration/n8n/scripts/bootstrap_dev_ssm_secrets.py --environment qa
python3 integration/n8n/scripts/set_dev_telegram_secrets.py --environment qa \
  --instance-id i-083482e5b7f177dfb
```

The PROD host (`infra/accounts/sumak-prod-core/us-east-1/prod/n8n`) is
provisioned only: Docker and files are installed, the service is not enabled, no
workflow is published and no PROD parameter exists.

### Delivery check of 2026-11-30

- QA: at 18:47:04Z one signed synthetic `CONFIG_RULE_PUBLISHED` request to
  `/hooks/v1/qa/notify-telegram` returned 200 `SENT` (delivery
  `ffb88b0b-c033-4591-a124-9ebd94266848`). The project owner confirmed that the
  message arrived in the QA test chat.
- DEV: the project owner confirmed that the DEV notifications of the same day
  arrived in the DEV test chat.
- `NOT_RUN`: delivery triggered by the QA services (gateway login or
  `config-svc`) with the code to be promoted.

## Update a running instance

Terraform ignores AMI and first-boot script changes, so an apply never replaces or
stops the host. To deliver changed files, run the rendered script through SSM (it
holds parameter names only), then restart. Volumes are kept.

```sh
cd infra/accounts/dev-integration/n8n
terraform apply   # records the new bootstrap_script output
terraform output -raw bootstrap_script | base64 -w0 > "$TMPDIR/bootstrap.b64"
jq -n --rawfile s "$TMPDIR/bootstrap.b64" '{commands:[
  "echo \($s|rtrimstr("\n")) | base64 -d | bash",
  "systemctl restart sumak-n8n.service"]}' > "$TMPDIR/parameters.json"
aws ssm send-command --profile sumak-dev-integration --region us-east-1 \
  --instance-ids <instance-id> --document-name AWS-RunShellScript \
  --parameters "file://$TMPDIR/parameters.json"
```

## Deploy and restart

```sh
export AWS_CONFIG_FILE=$HOME/.aws/config-claude
export AWS_SHARED_CREDENTIALS_FILE=$HOME/.aws/credentials-claude
python3 integration/n8n/scripts/bootstrap_dev_ssm_secrets.py
cd infra/accounts/dev-integration/n8n
AWS_PROFILE=sumak-dev-integration terraform init
AWS_PROFILE=sumak-dev-integration terraform apply
```

Restart through SSM (never copy or display Parameter Store values):

```sh
aws ssm send-command --profile sumak-dev-integration --region us-east-1 \
  --instance-ids <instance-id> --document-name AWS-RunShellScript \
  --parameters 'commands=sudo systemctl restart sumak-n8n.service'
```

Use the `ssm_port_forwarding` Terraform output for the editor, then browse
`http://127.0.0.1:5678`. It is intentionally not public.

## Telegram setup

Telegram starts as `__UNSET__` SecureStrings. Enter the team test values with
hidden prompts, then the script requests an SSM restart:

```sh
python3 integration/n8n/scripts/set_dev_telegram_secrets.py \
  --instance-id <instance-id>
```

## Teardown

```sh
cd infra/accounts/dev-integration/n8n
AWS_PROFILE=sumak-dev-integration terraform destroy
aws ssm delete-parameters --profile sumak-dev-integration --region us-east-1 \
  --names /sumak/dev/n8n/postgres-password /sumak/dev/n8n/encryption-key \
  /sumak/dev/n8n/webhook-credential /sumak/dev/n8n/webhook-hmac-key \
  /sumak/dev/n8n/telegram-bot-token /sumak/dev/n8n/telegram-test-chat-id
```

## Sanitized evidence — 2026-11-29

- Account identity: `772355916718`; Terraform final resource set: one instance,
  one EIP and association, one security group (80/443 only).
- Services: PASS — PostgreSQL healthy; n8n and Caddy running; n8n is bound to
  `127.0.0.1:5678`.
- TLS: PASS — trusted HTTPS request completed; non-webhook root returned 404.
- Public editor/API: PASS — root/editor route returned 404.
- Unsigned webhook: PASS — valid JSON POST without authentication returned 401.
- Signed synthetic request with placeholder Telegram values: PASS — accepted (200) with
  `outcome: FAILED`; the same body again returned 401 `STALE_OR_REPLAYED`; a wrong HMAC key
  returned 401 `UNAUTHENTICATED`. Real Telegram delivery: NOT_RUN.
- Egress restricted to TCP 443: PASS — applied in place; unsigned request still 401, SSM command ran
  and `api.telegram.org` was reachable from the instance.
- Real Telegram values entered (13:58 UTC): signed synthetic request returned 200 `SENT`; the same
  `deliveryId` returned 200 `SENT` with `duplicate: true`.
- Delivery from `config-svc` in `sumak-dev` (14:09 UTC): a synthetic `UpdateAgeThresholds`
  publication (version 3) was recorded `SENT` by the sender. Network path:
  [n8n-connectivity](../../infra/accounts/sumak-dev/us-east-1/dev/n8n-connectivity/README.md).

- n8n outage (14:21 UTC): with `sumak-n8n.service` stopped, a publication (version 4) succeeded and
  the sender recorded `UNKNOWN` (`ATTEMPTS_EXHAUSTED:NETWORK_ERROR`). After the restart, version 5
  was recorded `SENT`; version 4 was not resent.
- Local end-to-end check against a stub Telegram API (same day): 35 passed, 0 failed.
- Load run (about 14:40 UTC),
  `python3 integration/n8n/tests/load_webhook.py` against the DEV endpoint, one repeated
  `deliveryId`: 100 requests, concurrency 5, 9.6 s, p50 428 ms, p95 783 ms, max 1072 ms; 96
  returned 200 `SENT`, 4 returned 202 `IN_PROGRESS`, one send. No capacity claim.
- `NOT_RUN` in AWS: Telegram outage, rate limit, load with distinct deliveries.

## Login notification and shared host evidence — 2026-11-30

Synthetic data only. Times in UTC.

- Terraform: DEV host root, four resources moved to `infra/modules/n8n-host`,
  0 added/changed/destroyed; instance not replaced or stopped. QA connectivity:
  10 added, then no changes. PROD host (`369879349549`): 4 added, then no
  changes; SSM `Online`, `sumak-n8n.service` disabled and inactive, no container.
- Host updated through SSM: PostgreSQL healthy; both workflows published.
- Two faults found by this update and fixed (the host had not received the
  workflow of SCRUM-113 until then): `TELEGRAM_API_BASE_URL` unset gave
  `UNKNOWN` (PR #124); the start script unset the bot token and gave `FAILED`
  (PR #125). The stub checks did not catch the second one.
- Signed synthetic request: DEV 200 `SENT`; QA 200 `FAILED` (QA Telegram values
  still `__UNSET__`); each environment rejects the other's secrets with 401.
- Gateway image `sha256:0f7f9307255b7b16a7495e4a7602c8d57a96d863406ebfd214f3fd8cded8f5d6`
  (source `da23763`, local Trivy HIGH/CRITICAL and secrets: PASS) deployed to DEV
  and copied to QA with the same digest. QA received it by direct deployment, not
  through the `dev` -> `qa` promotion pull request and its gates (as the edge
  components in SCRUM-167); promotion gates `NOT_RUN`.
- DEV, through `port-forward`: login 200, one gateway log line `status=200`,
  delivery record `SENT`. Wrong password: 400, no notification.
- QA, same check: login 200, notification accepted by n8n (`status=200`),
  delivery record `FAILED` until the Telegram values are entered.
- Gateway log of both runs: no line with the user name, token or password.
- Local n8n with the deployment start script and a stub: DEV and QA `SENT` to
  separate chat ids.
- `NOT_RUN`: QA Telegram delivery, login through the ALB or the Postman
  interface, load, DAST, Telegram outage in AWS, any PROD activation.

## State and known gaps

- Terraform state: S3 bucket `sumak-dev-integration-tfstate-772355916718-us-east-1` (versioned,
  encrypted, public access blocked; created with the AWS CLI), key
  `us-east-1/dev-integration/n8n/terraform.tfstate`.
- Changing files under `deploy/` or the workflow does not reconfigure a running instance; see
  [Update a running instance](#update-a-running-instance). The definition is
  `infra/modules/n8n-host`.
- The Docker Compose plugin is downloaded at first boot without a checksum check.
- Temporary scanner exception `AVD-AWS-0104`, approved by the project owner on 2026-11-29: egress
  is TCP 443 to any address, because SSM, image registries, ACME and Telegram publish no stable
  CIDR set. To remove later: filtered egress (for example an allow-listing proxy or AWS Network
  Firewall plus VPC endpoints for SSM). Reviewer confirmation pending.
- No database backup. The host name depends on the third-party `sslip.io` DNS service.
- Historical note (superseded by ADR-0021): QA shared the former host. Current
  QA/PROD dedicated activation and migration state is **NOT_RUN**.
