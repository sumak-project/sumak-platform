# Identity service

## Architecture boundaries

The service owns institutional identity and scoped authorization persistence.
It must not import another service's domain, persistence, or JPA types.
Cross-service collaboration uses versioned contracts.

## Run locally

Use synthetic data only. The service needs a PostgreSQL 16 database and three
environment variables; there are no defaults and no credentials in source.

| Variable | Content |
|---|---|
| `IDENTITY_DB_URL` | JDBC URL, `jdbc:postgresql://<host>:<port>/sumak_identity` |
| `IDENTITY_DB_USERNAME` | database user |
| `IDENTITY_DB_PASSWORD` | database password (from a secret reference when deployed) |

```bash
./gradlew :services:identity-svc:bootRun
```

Flyway applies `db/migration` at startup with the datasource credentials.
Separate migration credentials can be set with `SPRING_FLYWAY_USER` and
`SPRING_FLYWAY_PASSWORD`.

| Endpoint (port 8080) | Behavior |
|---|---|
| `/health/live` | process only, no dependencies |
| `/health/ready` | readiness state and database; `503` without the database |
| `/health/startup` | process only |
| `/version` | build information |

The service exposes no business REST API. Startup fails if the database is
unreachable, so the orchestrator restarts it.

## PostgreSQL integration evidence

Identity database integration tests use Testcontainers with
`postgres:16-alpine` and execute Flyway migrations against a real PostgreSQL
instance. Run them separately from unit tests:

```bash
./gradlew :services:identity-svc:integrationTest --no-daemon
```

The task discovers only `**/*IT.class`. Current scenarios cover schema and seed
migrations, database constraints, idempotency/outbox atomicity and rollback,
and optimistic concurrency with two clients.

For commit-bound evidence, run:

```bash
python3 scripts/ci/run_identity_integration_gate.py \
  --root . \
  --source-sha <40-character-git-sha> \
  --evidence <output-json>
```

The runner reports the SQL component independently. It returns a blocking
overall result while Kafka/Rabbit integration is absent. A successful SQL
command alone is never an overall integration `PASS`.
