# Ephemeral stack tests

PostgreSQL, Keycloak, `identity-svc`, `config-svc`, `bff-admin` and
`api-gateway` run locally with Docker Compose, built from the repository
Dockerfiles, with synthetic data only and no AWS access. The `Test Suite`
workflow (`.github/workflows/test-suite.yml`) runs the same commands on pull
requests and pushes to `dev`, `qa` and `prod`.

## Run

Requirements: Docker with Compose, Python 3.10+, `openssl`, Java 21 for unit tests.
Stop any tunnel using ports 18080-18082, 18443, 19090 or 19091 first.

```bash
# Unit
./gradlew :services:identity-svc:test :services:config-svc:test \
  :platform:api-gateway:test :platform:bff-admin:test

tests/e2e/stack.sh up          # builds the images; new random passwords in tests/e2e/.env
export SUMAK_DEMO_PASSWORD_DEV="$(sed -n 's/^DEMO_USER_PASSWORD=//p' tests/e2e/.env)"

# Functional: gRPC suite of scripts/e2e
python3 scripts/e2e/run_e2e.py --env dev --mutate --report build/test-suite/functional.json
# End to end: token -> gateway -> bff-admin /graphql -> gRPC -> PostgreSQL
python3 tests/e2e/client_path.py --report build/test-suite/e2e.json
# Load
tests/e2e/run_load.sh "$(git rev-parse HEAD)" build/test-suite/load.json

tests/e2e/stack.sh down        # removes containers, data and passwords
```

CI starts a fresh stack per job. Locally, restart it between suites if you want
the same starting state.

## Load test

`load.js` runs 10 virtual users for 60 s, alternating the `myAdminIdentity` and
`ageThresholds` queries. The status comes from
`scripts/ci/run_load_stress_gate.py`: `PASS` needs p95 at most 2000 ms, no HTTP
errors, every GraphQL check and `docker stats` samples taken during the run.
The result describes one runner and is not capacity evidence, and it does not
replace the promotion load gate on a deployed environment.

## Differences from the deployed environments

- Plain HTTP on loopback; the deployed gateway serves TLS behind an ALB and WAF.
- No Kafka (outbox relays off) and no notification webhook.
- The staff directory fails closed, so linking a new account is only checked as
  a rejection (`BLOCKED` in the functional report for the success case).
- The functional suite reports expired and foreign-environment tokens as
  `NOT_RUN`.
