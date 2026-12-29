# ADR-0025: registry-svc integration direction, single import ingress and key custody

- **Record status:** `Accepted` by direct user decision on 2026-12-29. Implementation is `pendiente`; nothing is provisioned and runtime behavior is `NOT_RUN`.
- **Decision date:** 2026-12-29
- **Jira:** SCRUM-379 (https://sumak-project.atlassian.net/browse/SCRUM-379)
- **Decision owner:** SUMAK platform architecture (project owner)
- **Related:** ADR-0003 (resilience), ADR-0010 (saga, outbox, inbox, idempotency), ADR-0016 (reference data), ADR-0019 (single gateway), ADR-0024 (binding engineering standards)
- **Source documents:** `docs/10_Datos/registry-svc.md` (fields `document_hmac`, `document_cipher`, `name_cipher`), `docs/11_Contratos/02_Operaciones_GraphQL_gRPC.md` (`CheckEligibility`, `requestRegistryImport`, `registryImportService`), `docs/03_Microservicios/01_Catalogo.md` (registry-svc, M08)

## Context

registry-svc (SCRUM-378 scaffold) holds the municipal registry (padron), the most sensitive store of the platform. Three points were open: who calls whom, how batches enter, and who holds the keys. The 162-route trace (`03_Trazabilidad_API_original.md`, rows 70-72 and 162) still carried a REST-shaped candidate for imports, contradicting the rule of no business REST. The data dictionary only said "clave custodiada" without naming a custodian.

## Decision

1. **Caller direction.** identity-svc, vote-eligibility-svc and incident-svc call registry-svc through gRPC `CheckEligibility`. The dependency is always caller -> registry; registry-svc never calls them (it may consume their events only through versioned contracts). The response is minimal (`decision`, `validationRef`, `expiresAt`); no registry data leaves the service. Fail closed: if the registry is unavailable, times out or the circuit is open, the answer is `DENY` or `PENDING`, never an implicit approval. Calls go through `libs/sumak-resilience`; retry only for the idempotent check.
2. **Single import ingress.** A batch is requested only through gRPC `RequestRegistryImport`, issued by bff-admin for a Super Administrador (action and scope authorized), carrying `mediaRef`, `digest` and `commandId`. registry-svc stores the command and enqueues a RabbitMQ work item `registry.import`; a worker consumes it with a lease/claim (a row claim with expiry, so a crashed worker releases the job), with a dead-letter queue for poisoned items. There is no business REST route. This supersedes the REST-shaped candidate in the 162-route trace. The `RegistryImported` event carries counts and digest only (no document, name or row data) and is consumed by audit-svc. Status is read with `registryImport` / `registryImports`.
3. **Key custody.**
   - `document_hmac` = HMAC-SHA256 over the normalized document with a pepper held in AWS Secrets Manager / KMS. The pepper carries a key id; the key id is stored with the row (versioned) so rotation re-computes hashes in a controlled batch without breaking lookups.
   - `document_cipher` and `name_cipher` use envelope encryption: KMS data keys encrypt the values; only the encrypted data key and key id are stored.
   - The migration role (DDL) is separate from the runtime role (DML, no DDL, no KMS administration). The runtime role may only use `Decrypt`/`GenerateDataKey` on its own key.
   - Synthetic data only until institutional approval for real data exists.
   - No key material, pepper, data key, document or name in logs, environment dumps, traces or span attributes (`LogSanitizer`, ArchUnit and security tests).
   - Provisioning of KMS, secrets and pepper generation is out of this ADR and needs the usual Terraform approval.

## Consequences

- Positive: a single, auditable path into the most sensitive store; callers cannot create reverse coupling or cycles; leaking the database alone does not reveal documents; rotation is possible without downtime.
- Negative: every eligibility check adds a synchronous hop that can fail (accepted, because failing closed is the safe state); bff-admin gains one more operation; KMS calls add latency and cost, mitigated by caching data keys in the runtime for a short bounded time.
- Follow-ups (not done here): proto and GraphQL contract changes if any, `registry.import` queue and DLQ definitions, KMS/Secrets Manager Terraform, ArchUnit rule forbidding a registry-to-caller dependency.

## Alternatives rejected

| Alternative | Reason rejected |
|---|---|
| Registry pushes eligibility to callers (events or calls) | Reverse dependency; spreads registry data and couples the most sensitive service to its consumers |
| Replicate the padron into each caller (ADR-0016) | Multiplies PII copies and breaks segregation |
| REST upload endpoint or direct S3 trigger for imports | Contradicts no-business-REST; weaker authorization and idempotency |
| Several ingresses (gRPC service-to-service plus n8n) | Two audit paths; the former `registryImportService` shape is dropped in favor of the single bff-admin ingress |
| Plain SHA-256 or keyless hash of the document | Brute-forceable over the small cédula space |
| Application-managed static key in environment | Key in env dumps, no rotation, no separation of duties |

## Validation status

Documentation only. `docs/` (ignored, never committed) and the matching Confluence pages were updated in the same ticket. Runtime behavior, KMS use and the import worker are `NOT_RUN` / `pendiente`.
