# Identity service

## Architecture boundaries

The service owns institutional identity and scoped authorization persistence.
It must not import another service's domain, persistence, or JPA types.
Cross-service collaboration uses versioned contracts.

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
