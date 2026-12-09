# Media Processor Function

## Scope

`media-processor-fn` is the bounded M26 technical adapter for validating an exact
S3 object before `media-svc` can mark it `READY`. It validates object identity,
SHA-256, size, MIME type and quarantine status, derives safe variants, and calls
the private `CompleteMediaValidation` port.

The adapter is transport-neutral in the current ticket. AWS event parsing, SQS
event-source mapping, IAM, DLQ provisioning and a concrete gRPC client remain
deployment adapters gated by the pending AWS-09 proof of concept. No AWS
deployment or runtime validation is claimed.

## Boundaries

- It owns no database and exposes no persistence port.
- Duplicate S3 deliveries are claimed by bucket, key, version and event ID.
- A failed callback releases the claim so the technical queue can retry.
- Invalid or unsafe objects produce `REJECTED`; variants are derived only after
  quarantine succeeds.
- It publishes no domain event and never handles signed URLs.
- `ProcessMedia` accepts only `schemaVersion=1`.

## Local validation

```bash
./gradlew :functions:media-processor-fn:check
```

## Authoritative sources

- `docs/03_Microservicios/01_Catalogo.md`
- `docs/10_Datos/media-svc.md`
- `docs/11_Contratos/01_Comunicacion_y_eventos.md`
- `docs/11_Contratos/02_Operaciones_GraphQL_gRPC.md`
- `docs/06_AWS/02_Servicios_y_PoC.md`
- `docs/06_AWS/04_PoC_y_registro_de_decisiones_bloqueantes.md`

The ignored local `docs/` directory remains the read-only source of truth.
