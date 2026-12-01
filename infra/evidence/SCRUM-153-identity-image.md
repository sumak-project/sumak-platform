# SCRUM-153 — Identity service OCI image evidence

## Scope

`services/identity-svc/Dockerfile` is a multi-stage image with digest-pinned
base images, a non-root `10001:10001` runtime, and a Docker health check for
`/health/live`, `/health/ready`, and `/health/startup`. The static policy test
is `tests/test_identity_svc_oci_contract.py`.

## Executed local validation

Source SHA at the start of validation: `3db1a042278c3a1b205e4a40cc021a6a6e968dab`.

| Command or check | Result |
| --- | --- |
| `docker build -f services/identity-svc/Dockerfile .` | PASS (Docker 29.10.1; `:services:identity-svc:bootJar` completed successfully) |
| Synthetic PostgreSQL container and hardened identity container (`--read-only`, `/tmp` tmpfs, UID `10001:10001`) | PASS |
| `/health/live`, `/health/ready`, `/health/startup` | PASS: each returned `{"status":"UP"}` |
| `trivy image --scanners vuln --severity HIGH,CRITICAL --exit-code 1 --ignore-unfixed sumak/identity-svc:scrum-153` | PASS: 0 HIGH/CRITICAL findings in Alpine and JAR targets |

Local image ID: `sha256:138c4e240427a067516f00da44160f7844f9e9b86be285f0425a5f9ddecf7546`.
The runtime identity observed by `docker inspect` was `10001:10001`. The
PostgreSQL and identity containers and the temporary network were removed after
the health checks. No registry, AWS, QA, or production action is in scope.

## Reproduction outline

```bash
docker build -f services/identity-svc/Dockerfile -t sumak/identity-svc:scrum-153 .
docker network create scrum-153-net
docker run --name scrum-153-postgres -d --rm \
  --network scrum-153-net -e POSTGRES_DB=sumak_identity -e POSTGRES_USER=identity_runtime \
  -e POSTGRES_PASSWORD='<synthetic-password>' postgres:16-alpine
docker run --name scrum-153-identity -d --rm --read-only \
  --tmpfs /tmp:rw,noexec,nosuid,size=64m --user 10001:10001 \
  --cap-drop ALL --security-opt no-new-privileges --network scrum-153-net \
  -p 127.0.0.1:18080:8080 \
  -e IDENTITY_DB_URL=jdbc:postgresql://scrum-153-postgres:5432/sumak_identity \
  -e IDENTITY_DB_USERNAME=identity_runtime -e IDENTITY_DB_PASSWORD='<synthetic-password>' \
  sumak/identity-svc:scrum-153
trivy image --scanners vuln --severity HIGH,CRITICAL --exit-code 1 --ignore-unfixed \
  sumak/identity-svc:scrum-153
docker rm -f scrum-153-identity scrum-153-postgres
docker network rm scrum-153-net
```
