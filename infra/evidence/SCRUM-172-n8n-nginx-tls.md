# SCRUM-172: n8n host TLS proxy swapped to nginx (2026-11-30)

Reason: Caddy 2.11.9 reported 2 HIGH, one (`CVE-2026-116587`, go-jose v3) with no fixed version.
Approved by the project owner on 2026-11-30.

| Check | Result |
| --- | --- |
| Trivy HIGH,CRITICAL on `n8n-nginx:1.31.10-acme-0.4.2-nonroot` (`sha256:5e180cc1...`, runs as uid 101) | PASS, 0 |
| Repository tests (228) and `terraform fmt -check` | PASS |
| Local routing with a self-signed certificate: both webhook `POST` 200, other path/method 404, HSTS | PASS |
| ECR repository apply (account `772355916718`) | 2 added |
| Host update through SSM; `postgres` healthy, `n8n`, `nginx` up | PASS |
| Let's Encrypt certificate issued; client verification of `54.156.75.22.sslip.io` | PASS |
| `GET /` 404 with HSTS | PASS |
| Unsigned `POST` on DEV and QA paths: 401 `UNAUTHENTICATED` | PASS |
| Same checks repeated after moving the proxy to a non-root user (Trivy config scan of `infra`: 0) | PASS |
| `POST` over HTTP: 301 | PASS |
| Signed delivery to Telegram after the change | NOT_RUN |
| n8n and PostgreSQL image findings | FAIL, still open |

Found during the update: the host still ran `caddy:2.8.4` and `postgres:16.6-alpine`, so the
SCRUM-172 image pins had not been applied before. A database dump and the previous files are on
the host in `/opt/sumak/backup-pre-nginx`.

Pending: delete the unused `integration/n8n/deploy/Caddyfile` (needs the owner's manual approval).
