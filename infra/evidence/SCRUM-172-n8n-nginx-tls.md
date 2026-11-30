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

The unused `integration/n8n/deploy/Caddyfile` was removed in PR #135.

## DEV verification at `b570d59` (2026-11-30)

The rows above describe the first host update. The n8n and PostgreSQL images were
rebuilt afterwards (PR #136) and applied by the project owner. Full record:
[SCRUM-120 gates for `b570d59`](SCRUM-120-dev-gates-b570d59.md).

| Check | Result |
| --- | --- |
| identity-svc and config-svc redeployed; `nosniff` and CORP headers present; ZAP baseline on both | PASS, 0 FAIL, 0 WARN |
| n8n host files, workflow and three image digests match the SHA | PASS |
| Trivy HIGH,CRITICAL on the three host images | PASS, 0 (editor assets still bundle `markdown-it` 13) |
| HSTS on public responses; HTTP `POST` 301; webhook negatives | PASS, 16 of 16 |
| Signed delivery accepted by the webhook | PASS, 200 `SENT`; receipt not checked by a person |
| ZAP baseline on the public n8n host | **FAIL**: Content-Security-Policy (10038) and Permissions-Policy (10063) not set |

The findings listed in this issue are cleared in DEV. The criterion "a rerun of
the gates pass" is not met, so SCRUM-172 stays open.

## DEV verification at `56c41c8` (2026-11-30)

After PR #139 and the host update by the project owner. Full record:
[SCRUM-120 gates for `56c41c8`](SCRUM-120-dev-gates-56c41c8.md).

| Check | Result |
| --- | --- |
| Public 404 responses send HSTS, CSP and Permissions-Policy | PASS, 5 paths |
| ZAP 10035, 10038, 10063 on the n8n host; 10021 and 90004 on both services | PASS, not reported |
| Trivy HIGH,CRITICAL on both service images and the three host images | PASS, 0 |
| ZAP baseline on the public n8n host | **FAIL**: rule 10055, the policy lacks `form-action` and `base-uri` |

The criterion "a rerun of the gates pass" is still not met, so SCRUM-172 stays
open.

## DEV verification at `38d01b7` (2026-11-30)

After PR #143 and the host update by the project owner. Full record:
[SCRUM-120 gates for `38d01b7`](SCRUM-120-dev-gates-38d01b7.md).

| Check | Result |
| --- | --- |
| ZAP baseline on the public n8n host | PASS, 0 FAIL, 0 WARN (10055 gone) |
| ZAP baseline on both services; Netty header tests in the Gradle checks | PASS |
| Trivy HIGH,CRITICAL on both service images and the three host images | PASS, 0 |
| Rerun of the six gates | All `PASS` for the three components |

The issue's criteria are met. nginx replaced Caddy, so HSTS is now served by
nginx. DEV acceptance (SCRUM-120) is separate and is not granted by this.
