# geo-svc

Territory owner (GEO). First slice: [SCRUM-335](https://sumak-project.atlassian.net/browse/SCRUM-335),
decision [ADR-0022](../../architecture/decisions/ADR-0022-event-based-incident-location-validation.md).

- Consumes `{env}.sumak.incident.incident-reported.v1` (inbox; broken events go unchanged to
  `{env}.sumak.geo.incident-reported.dlq.v1`, which must be restricted with 24 hour retention).
  A store failure pauses the partition and the record is retried.
- Publishes `{env}.sumak.geo.location-validated.v1` / `location-rejected.v1` through an outbox.
- gRPC `sumak.geo.v1.GeoService/ListParishes` (service credential, fail closed).
- The reported point is never stored, logged or traced.

The optional seed territory is **synthetic** (RF-CFG-07 parish names, invented codes and
rectangles). It is not loaded by default: set
`GEO_FLYWAY_LOCATIONS=classpath:db/migration,classpath:db/seed` on the migration run of a local or
DEV database. In QA it is an explicit opt-in (`SUMAK_GEO_SYNTHETIC_SEED=true` for `sumak deploy qa`,
synthetic data only); never load it in PROD. Once loaded, later local runs need the same value or
Flyway validation reports the seed as missing (`sumak deploy` already ignores missing repeatables).

## Configuration

`GEO_DB_URL`, `GEO_DB_USERNAME`, `GEO_DB_PASSWORD`; migration profile:
`GEO_DB_MIGRATION_USERNAME`, `GEO_DB_MIGRATION_PASSWORD`; `GEO_KAFKA_ENABLED`,
`GEO_KAFKA_BOOTSTRAP_SERVERS`, `GEO_OUTBOX_RELAY_ENABLED`, `GEO_GRPC_SERVICE_TOKEN`,
`GEO_MAX_ACCURACY_METERS` (default 100, not yet approved), `OTEL_EXPORTER_OTLP_ENDPOINT`.

The database bootstrap must create the `postgis` extension with a privileged role before migrating.
The local Compose stack runs the service with topics and seed (SCRUM-341,
[infra/local](../../infra/local/README.md)). QA deployment is prepared (SCRUM-342,
[scripts/qa](../../scripts/qa/README.md)) and not yet run; Kafka ACLs do not exist.
