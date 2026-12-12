# PROD n8n host (activation configuration; execution NOT_RUN)

SCRUM-291 / ADR-0021 define an independent PROD runtime, database, credentials,
webhook, and bot. Activation configuration is in scope; actual AWS writes,
Terraform apply, and live notification evidence remain **NOT_RUN**.

Recorded exception (SCRUM-155): the documented account `sumak-prod-integration` is
unavailable, so the PROD host is in `sumak-prod-core`, in its default VPC, apart
from the application VPC. Definition:
[`infra/modules/n8n-host`](../../../../../../modules/n8n-host).

Pre-stage the account-local immutable `sumak/dev-integration/n8n*` ECR repositories with
the existing pinned digests. Inject the six existing PROD SSM parameters into
`/run` tmpfs only; set the test-chat ID as `SecureString`. Do not persist
secrets, create a deployment `.env`, or reuse any shared-host volume. The
instance's tagged Elastic IP and HTTPS `sslip.io` address are used by the final
CLI `notify` phase, which must require matching `SENT` for synthetic
`UP_COMPLETED` to `SPRINT1_TEST_CHAT`. See the integration runbook.

Activation steps and authorization remain **NOT_RUN**. Do not run Terraform,
create or change SSM parameters, enable the service, or add connectivity
without the required explicit approval. Configure the dedicated QA path
separately; the legacy shared-host `n8n-connectivity` root is not a substitute.
