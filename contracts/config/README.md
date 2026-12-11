# Config contract slice v1

This directory records the Sprint 1 design freeze selected by `SCRUM-85`.
It is the implementation convention for subsequent configuration work until a
reviewed contract package supersedes it.

## Frozen surface

- GraphQL: `configuration`, `ageThresholds`, `featureAvailability`, and
  `updateAgeThresholds`.
- gRPC: the matching RPCs plus the internal `GetEffectiveRule` in
  `sumak.config.v1`.
- Kafka fact: `ConfigurationRulePublished`.

Clients use GraphQL, internal synchronous integrations use gRPC, and facts use
Kafka. No business REST interface is introduced. `config-svc` remains the sole
persistence owner.

## Decisions made for the design freeze

- The event is `ConfigurationRulePublished`, keyed by `ruleId` (user decision,
  2026-11-28). It follows the v2.1 event matrix and the current service code;
  the `ParameterChanged` name in the v2.0 documents is superseded.
- The documents do not define the shapes below. These are minimal choices:
  - `ParameterVersion` exposes `key`, `version`, `valueType`, `value`
    (JSON-encoded), `effectiveFrom`, `effectiveUntil`, and `state`, taken from
    the data dictionary. Approver references are not exposed.
  - The registration, vote, and incident ages form one rule set with a single
    version, reported as `ruleVersion`. Its rule code is `AGE_THRESHOLDS`.
  - An update requires at least one age; omitted ages keep their current value.
  - Feature availability is a list of `feature`, `version`, and `enabled`.
    Deferred modules report `enabled: false`.
  - Action names in `@requiresAction` use the `config.` prefix.
- Versions are non-negative; `expectedVersion` 0 means nothing is published.
- The mutation carries `commandId` and `expectedVersion`.
- A new revision does not change processes that already froze a version.
- The survey age threshold is deferred (`RF-CFG-04`).
- The event carries the same envelope fields as the identity slice plus
  `ruleId`, `ruleCode`, `version`, `effectiveFrom`, and optional
  `effectiveUntil`. Parameter values are not published.

The GraphQL SDL is in `contracts/graphql/config-v1.graphqls`, the Protobuf
contract is in `contracts/protobuf/config/v1/config_service.proto`, and the
event contract is in `contracts/events/config-v1.asyncapi.yaml`.

## Authorization

The GraphQL directives only declare requirements. `config-svc` must enforce the
action and institutional scope, and restrict updates to the Super Administrator.
The gRPC enforcement and its limits are described in
[the service README](../../services/config-svc/README.md); no GraphQL enforcement exists here.

## Evidence status

These files are a repository design decision, not evidence of owner approval,
deployment, or runtime behavior. The `validate` CI job compiles the GraphQL,
Protobuf and AsyncAPI files with the pinned tools in
`contracts/executable/validacion/compiler-manifest.json` (ADR-0005, review
pending). Breaking-change and lint checks are `NOT_RUN`.

Compatibility baselines must only change through explicit versioning review.

## Authoritative references

- `docs/11_Contratos/02_Operaciones_GraphQL_gRPC.md`
- `docs/11_Contratos/01_Comunicacion_y_eventos.md`
- `docs/11_Contratos/04_Estandares_y_fallos_de_contratos.md`
- `docs/11_Contratos/05_Matriz_de_eventos_consumidores_y_reintentos.md`
- `docs/10_Datos/config-svc.md`
- `docs/01_Producto/Requisitos_Trazados/RF_CFG.md`
