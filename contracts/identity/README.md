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
- The role catalog is closed to the five documented roles: `CITIZEN`,
  `SUPER_ADMINISTRATOR`, `WORKS_AND_FINANCE_ADMINISTRATOR`,
  `INCIDENTS_AND_COMPLAINTS_OPERATOR`, and
  `SOCIAL_COMMUNICATION_AND_CITIZEN_PARTICIPATION`.
- Account status is `PRE_REGISTERED` (imported from the staff registry, no OIDC subject, read only), `PENDING`, `ACTIVE`, or `SUSPENDED`. Events keep `PENDING`, `ACTIVE`, `SUSPENDED` (no event is emitted for pre-registration).
- `issuer` and the opaque IdP `staffSubject` link an already provisioned
  account; SUMAK does not create directory users.
- Kafka facts carry the envelope fields plus only the documented data:
  `IdentityLinked` (`accountRef`, `channel`, `status`, `version`),
  `RoleAssignmentChanged` (`accountRef`, `authorizationVersion`,
  `affectedScopeRef`), and `AccountSuspended` (`accountRef`, `status`,
  `authorizationVersion`).

The GraphQL SDL is in `contracts/graphql/identity-v1.graphqls`, the Protobuf
contract is in `contracts/protobuf/identity/v1/identity_service.proto`, and the
event contract is in `contracts/events/identity-v1.asyncapi.yaml`.

## Authorization

The GraphQL directives only declare requirements: `@requiresAction` names the
action and `@requiresInstitutionalScope` requires an institutional scope.
`identity-svc` must enforce both (ABAC); enforcement is not implemented by this
contract slice.

## Evidence status

These files are a repository design decision, not evidence of owner approval,
deployment, or runtime behavior. The `validate` CI job compiles the GraphQL,
Protobuf and AsyncAPI files with the pinned tools in
`contracts/executable/validacion/compiler-manifest.json` (ADR-0005, review
pending). Breaking-change and lint checks are `NOT_RUN`.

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
