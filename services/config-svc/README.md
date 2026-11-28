# Config Service

## Purpose and ownership

`config-svc` owns versioned configuration parameters and effective policy rules in the CFG
bounded context. It is the sole owner of its future `sumak_config` PostgreSQL database.

## Current scope

SCRUM-79 provides only the Java 21 and Spring Boot hexagonal service skeleton:

- pure Java domain;
- application use cases;
- inbound and outbound ports;
- inbound and outbound adapters;
- a minimal Spring Boot entry point; and
- technical health and info actuator endpoints.

SCRUM-91 adds a bounded in-memory publication implementation for local validation. A publication
uses an explicit expected version, atomically supersedes the current rule revision, appends a
versioned outbox record, and stores an idempotent command receipt under one synchronized store
operation. Stale concurrent publishers fail without blind retry, while published history remains
available. No business REST API is exposed.

The in-memory adapter is not production persistence or broker delivery. PostgreSQL/Flyway,
effective-date queries, a leased outbox relay, GraphQL and gRPC contracts, authorization,
observability, recovery exercises, and measured load/stress validation remain future work.

## Architecture boundaries

Dependencies point inward. The domain must not import Spring, persistence, messaging, AWS, or
transport types. This module must not depend on another service module or share domain and
persistence classes across bounded contexts. Integrations will use versioned contracts.

## Local commands

From the repository root:

```bash
./gradlew :services:config-svc:compileJava
./gradlew :services:config-svc:test
./gradlew :services:config-svc:check
./gradlew :services:config-svc:bootJar
```

The current skeleton requires no database, broker, cloud resource, or credentials.

## Authoritative sources

- `docs/00_Gobierno/04_Fuentes_verificadas_y_omisiones.md`
- `docs/03_Microservicios/01_Catalogo.md`
- `docs/03_Microservicios/02_Fichas.md`
- `docs/04_Arquitectura/01_Vistas_y_patrones.md`
- `docs/09_DevOps/01_Monorepo_Gradle.md`
- `docs/10_Datos/config-svc.md`
- `docs/11_Contratos/01_Comunicacion_y_eventos.md`

The local `docs/` directory is the read-only source of truth and is not part of this module.
