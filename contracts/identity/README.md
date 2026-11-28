# Identity contract slice v1

This directory records the Sprint 1 design freeze selected by `SCRUM-65`.
It is the implementation convention for subsequent identity work until a
reviewed contract package supersedes it.

## Frozen surface

- GraphQL: `myAdminIdentity`, `institutionalUsers`,
  `linkInstitutionalUser`, `assignInstitutionalRoles`, and
  `setInstitutionalUserStatus`.
- gRPC: the matching RPCs in `sumak.auth.v1`.
- Kafka facts: `IdentityLinked`, `RoleAssignmentChanged`, and
  `AccountSuspended`.

Clients use GraphQL, internal synchronous integrations use gRPC, and facts use
Kafka. No business REST interface is introduced. `identity-svc` remains the
sole persistence owner. Contracts must not carry government-issued personal
identifiers, authentication credentials, or other unnecessary personal data.

## Decisions made for the design freeze

- IDs and commands are UUID strings; versions are non-negative 64-bit values.
- Every mutation carries `commandId` and `expectedVersion`.
- Institutional pagination uses an opaque cursor and a bounded `first`.
- The role catalog is closed to the five documented institutional roles.
- `issuer` and the opaque IdP `staffSubject` link an already provisioned
  account; SUMAK does not create directory users.
- Kafka payloads contain only an aggregate reference, version, timestamp, and
  the minimum change data. Suspension uses a reason code rather than free text.

The GraphQL SDL is in `contracts/graphql/identity-v1.graphqls`, the Protobuf
contract is in `contracts/protobuf/identity/v1/identity_service.proto`, and the
event contract is in `contracts/events/identity-v1.asyncapi.yaml`.

## Evidence status

These files are a repository design decision, not evidence of owner approval,
deployment, runtime behavior, or official compiler success. The reviewed
authoritative archive and compiler manifest are absent, so the official gate
remains `BLOCKED_CONTRACT` and compiler execution remains `NOT_RUN`.

The migration catalog remains unchanged: its rows cannot be promoted from
`PENDING` without reviewed source-to-target evidence. Compatibility baselines
must only change through explicit versioning review.

## Authoritative references

- `docs/11_Contratos/02_Operaciones_GraphQL_gRPC.md`
- `docs/11_Contratos/01_Comunicacion_y_eventos.md`
- `docs/11_Contratos/04_Estandares_y_fallos_de_contratos.md`
- `docs/10_Datos/identity-svc.md`
- `docs/03_Microservicios/01_Catalogo.md`

The `docs/` tree is the local source of truth and is intentionally not modified
by this implementation.
