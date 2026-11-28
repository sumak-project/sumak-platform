# SCRUM-91 — Concurrent configuration publication evidence

## Delivered behavior

- Publication requires an explicit expected version and rejects stale concurrent writers.
- Reusing a command identifier with the same input is idempotent; different input conflicts.
- A successful publication supersedes the prior current revision and atomically appends one
  ordered, versioned outbox record in the in-memory validation adapter.
- Immutable revision history remains queryable for local validation.

This ticket does not provide PostgreSQL persistence, a broker relay, recovery/load/stress evidence,
or QA/production promotion. The adapter is intentionally bounded to deterministic local concurrency
validation; no numeric load threshold is claimed.

## Authoritative references

- `docs/01_Producto/Requisitos_Trazados/RF_CFG.md` (`RF-CFG-05`, `RF-CFG-10`)
- `docs/03_Microservicios/02_Fichas.md`
- `docs/10_Datos/config-svc.md`
- `docs/11_Contratos/01_Comunicacion_y_eventos.md`
- `docs/11_Contratos/05_Matriz_de_eventos_consumidores_y_reintentos.md`

## Validation evidence

- `./gradlew :services:config-svc:check`: PASS in an isolated full Git clone (architecture boundary,
  Spotless, compilation, three publication concurrency tests, and the existing module suite).
- Load/stress validation: `NOT_RUN`; no approved numeric threshold belongs to this ticket.
