# Codex brief: finish `config-svc`

You work in this clone, separately from Claude, which works on Identity in another one.
There is no channel between you. Use your MCP servers (`atlassian`, `github`, `aws_dev`);
`gh` and git work too. Jira is authoritative; the ticket copies below are a snapshot.

## Read first

`AGENTS.md` (naming, safety, evidence language), `services/config-svc/README.md`,
`contracts/config/README.md`, and the `docs/` files each ticket cites (`docs/` is
read-only and never committed). This brief overrides `AGENTS.md` where it asks for
subagents or `@ops-git`: do that work yourself. The user authorized on 2026-11-28 committing,
pushing, merging into `dev` and closing these tickets without asking.

## Order

80, 161, 88, 151, 149, 90, 95, 93, 92, 94. One ticket at a time.

## Decisions already taken (2026-11-28, user authority)

- 80: age thresholds `registrationAge`, `voteAge`, `incidentAge` are published together
  as one `AGE_THRESHOLDS` rule. Accept integers inside configurable bounds (default
  0..120), documented as demo values, not legal ones. No seeded values.
- 80: only an active Super Administrator may update. Define an application port that
  resolves the actor's roles; fail closed by default. The adapter follows the Identity
  gRPC contract in `contracts/`; Claude implements the Identity server (SCRUM-152)
  separately, so test with a fake. Never import Identity classes.
- 78/151: Kafka is a single-node broker later; runtime delivery stays `NOT_RUN` until run.
- 151: send `ConfigurationRulePublished` to n8n as a signed HTTPS webhook, as designed in
  `integration/n8n/README.md`. URL and signing key come from environment variables;
  disabled by default; synthetic data only.
- 88: follow the pattern in
  `services/identity-svc/src/main/java/ec/gob/sumak/identity/infrastructure/telemetry/`
  (copy and adapt, no cross-service import).

If something else is undefined, choose the smallest option, and list it in the service README.

Where a ticket text below differs, the decisions above win:

- 80: the "no new threshold value" exclusion and the age-range blocker are resolved by the
  demo bounds.
- 151: HTTPS; Config is the only producer. SCRUM-71, 106, 107, 111 and 113 are not done:
  build and test the sender with a fake receiver, runtime `NOT_RUN`.
- 92 and 94: skip BFF checks (SCRUM-81 and 86 are not yours) and list them as pending.

## Boundaries (Claude works in parallel)

- Edit only `services/config-svc/**`, `contracts/config/**` and their tests.
- If a ticket needs `config/ci/`, `.github/`, `infra/`, `gradle/`, root build files,
  `services/identity-svc` or the gateway/BFF: keep the change minimal and call it out in
  the PR, or leave it and report it. SCRUM-81, 86 and 163 are not yours.

## Git flow per ticket

1. `git status` clean, `git switch dev && git pull --ff-only`. Move the ticket to
   "En curso" and record in it the decisions above that apply.
2. Branch `<type>/SCRUM-<n>-<short-kebab-case>` from `origin/dev`.
3. Commit and PR title: `<type>(config): <summary> [SCRUM-<n>]`. No `git add .`; never add
   `docs/`, secrets or this brief.
4. `./gradlew :services:config-svc:check` and `python3 -m unittest discover -s tests -v`
   (Docker required).
5. Push, `gh pr create --base dev`, wait for all checks, squash-merge, delete the branch.
   Then comment the PR and evidence in Jira and move it to "Finalizado".
   Never bypass or weaken a check; the secret scan reads history, so no token-looking
   literals in tests. Never target `qa` or `prod`; no Terraform apply or AWS writes
   (SCRUM-163 and deploys belong to Claude).

If the network or an MCP server is unavailable, leave a local commit per ticket on its
branch and say so.

## Report

After each ticket append to `codex-progress.md` (untracked): ticket, PR, merge commit,
test results, `NOT_RUN` items, open choices.

## Tickets

### SCRUM-80: Implement authorized age threshold updates

Jira: Tarea, Por hacer, priority High, parent SCRUM-19 (Epic 5). Assignee: Lenin Alomoto. Sprint: SCRUM Sprint 1.

**1. Objective**

Implement authorized age-threshold updates (UpdateAgeThresholds).

**2. Bounded scope**

Update of registrationAge?, voteAge?, incidentAge? with effectiveFrom, expectedVersion and commandId, returning version and status. Super Administrador with authorized action and scope, revalidated in config-svc.

**3. Authoritative references**

* docs/00_Gobierno/04_Fuentes_verificadas_y_omisiones.md
* docs/11_Contratos/02_Operaciones_GraphQL_gRPC.md
* docs/10_Datos/config-svc.md
* docs/08_Seguridad/01_Identidad_y_privacidad.md
* docs/01_Producto/Requisitos_Trazados/RF_CFG.md (RF-CFG-05)

**4. Deliverables**

Already present: generic in-memory publication with expectedVersion and idempotent commandId; no age or authorization logic.
Remaining: update use case, validation, authorization port with fail-closed adapter, change history (previous value, new value, responsible, date), tests, README note.

**5. Acceptance criteria**

* Unauthorized or invalid input rejected without write.
* Stale expectedVersion conflicts; repeated command is idempotent.
* Changes apply only to actions after effectiveFrom; open processes unchanged.
* RF-CFG-05 fields persisted.
* ./gradlew :services:config-svc:check.

**6. Dependencies and order**

W2. SCRUM-85, 82, 83, 87. SCRUM-78 hooks the same transaction; before SCRUM-161, 81, 94.

**7. Exclusions/constraints**

No new role, policy or threshold value; no cross-owner DB; docs/ edits. Ends at dev; promotion is Epic 8.

**8. Evidence**

NOT_RUN/PASS/FAIL/BLOCKED_*/WAIVED_WITH_ADR; PASS only with executed output.

**9. Documentation impact**

Behavior note in services/config-svc/README.md.

Blockers: valid age ranges and the mechanism to obtain the Identity authorization decision are not specified.

**Issue links**

* Is blocked by SCRUM-79 (Finalizado), SCRUM-85 (Finalizado).
* Blocks SCRUM-94 (Por hacer), SCRUM-100 (Por hacer).

**Dependencies**

* Done: SCRUM-78, 79, 82, 83, 84, 85, 87.
* Outside list, not Done: none.
* Inside list: SCRUM-94 and 161 depend on this ticket. SCRUM-88 depends on it.

**Conflicts with "Decisions already taken"**

* Ticket excludes "any new threshold value" and lists valid age ranges as a blocker. The decision sets default bounds 0..120 and calls them demo values. The ticket text is not updated for this.
* Ticket says "Super Administrador with authorized action and scope". The decision says only an active Super Administrator may update, with a fail-closed port. Compatible, but the ticket does not name the active-state check.

### SCRUM-161: Implement the Config gRPC server adapter

Jira: Tarea, Por hacer, priority Highest, parent SCRUM-19 (Epic 5). Assignee: Lenin Alomoto. Sprint: SCRUM Sprint 1.

**1. Objective**

Serve the frozen Config gRPC contract from config-svc.

**2. Bounded scope**

Inbound adapter for sumak.config.v1 Configuration, AgeThresholds, UpdateAgeThresholds, FeatureAvailability and GetEffectiveRule over existing use cases. No domain rules or BFF code.

**3. Authoritative references**

* docs/11_Contratos/02_Operaciones_GraphQL_gRPC.md
* docs/11_Contratos/04_Estandares_y_fallos_de_contratos.md
* docs/08_Seguridad/01_Identidad_y_privacidad.md
* docs/10_Datos/config-svc.md

**4. Deliverables**

Already present: empty adapter/in package; no gRPC dependency or proto for Config.
Remaining: protobuf generation and gRPC server in services/config-svc, adapter under adapter/in, Dockerfile updated to copy contracts needed by the build, adapter tests, README notes.

**5. Acceptance criteria**

* Responses match SCRUM-85; no JPA entities exposed.
* Caller identity and authorization revalidated, failing closed; deadlines honored.
* Errors mapped to INVALID_ARGUMENT, PERMISSION_DENIED, NOT_FOUND, ABORTED, FAILED_PRECONDITION, UNAVAILABLE without sensitive detail.
* ./gradlew :services:config-svc:check and docker build -f services/config-svc/Dockerfile . succeed.

**6. Dependencies and order**

W3. SCRUM-85, 84, 87, 80. Before SCRUM-81, 86, 92, 94 and the Config DEV deploy.

**7. Exclusions/constraints**

No business REST, invented operations, cross-owner types, secrets, docs/ edits. Ends at dev; promotion is Epic 8.

**8. Evidence**

Unit, architecture, contract, security: NOT_RUN/PASS/FAIL/BLOCKED_*/WAIVED_WITH_ADR; PASS only with executed output.

**9. Documentation impact**

gRPC setup in services/config-svc/README.md.

Blockers: service-to-service TLS/credential mechanism and featureAvailability data source are not yet validated or defined.

**Issue links**

* None listed in Jira.

**Dependencies**

* Done: SCRUM-84, 85, 87.
* Outside list, not Done: none.
* Inside list: SCRUM-80 (Por hacer) is a stated dependency. SCRUM-81, 86, 92, 94 and 88 depend on this ticket.

**Conflicts with "Decisions already taken"**

* None found. The ticket leaves the service-to-service credential mechanism open. The decisions do not cover it.

### SCRUM-88: Add sanitized Config logs, metrics, and traces

Jira: Tarea, Por hacer, priority High, parent SCRUM-19 (Epic 5). Assignee: Lenin Alomoto. Sprint: SCRUM Sprint 1.

**1. Objective**

Add sanitized Config logs, metrics and traces.

**2. Bounded scope**

Privacy-preserving telemetry for Config operations and the outbox relay.

**3. Authoritative references**

* docs/09_DevOps/04_Observabilidad_SLO_alertas_y_costos.md
* docs/08_Seguridad/01_Identidad_y_privacidad.md
* docs/10_Datos/config-svc.md
* docs/13_Pruebas/01_Plan_de_pruebas_y_calidad.md

**4. Deliverables**

Already present: actuator health and info only.
Remaining: structured logging with redaction, operation/error/outbox metrics, trace context propagation, tests, README note.

**5. Acceptance criteria**

* Tests show no secrets, tokens or sensitive values in logs or labels.
* Expected signals emitted for success, conflict, rejection and publish failure.
* Health probes unchanged; no new data purpose.
* ./gradlew :services:config-svc:check.

**6. Dependencies and order**

W3. SCRUM-82, 80, 78, 161 supply the operations. Before SCRUM-163.

**7. Exclusions/constraints**

No invented retention or alert thresholds, observability platform provisioning, secret/PII exposure, docs/ edits. Ends at dev; promotion is Epic 8.

**8. Evidence**

Unit, security, integration: NOT_RUN/PASS/FAIL/BLOCKED_*/WAIVED_WITH_ADR; PASS only with executed output.

**9. Documentation impact**

Observability note in services/config-svc/README.md.

**Issue links**

* Is blocked by SCRUM-79 (Finalizado).

**Dependencies**

* Done: SCRUM-78, 79, 82.
* Outside list, not Done: none.
* Inside list: SCRUM-80 and SCRUM-161 (both Por hacer) are supplying operations per the description.

**Conflicts with "Decisions already taken"**

* None found. The ticket does not mention the Identity telemetry pattern. The decision requires it, which is compatible.

### SCRUM-151: Send the signed synthetic notification webhook from a Config or Identity event

Jira: Tarea, Por hacer, priority Highest, parent SCRUM-23 (Epic 7). Assignee: Lenin Alomoto.

**1. Objective**

Turn one committed Config or Identity event into a signed HTTP webhook to n8n.

**2. Bounded scope**

One event type chosen in SCRUM-114; one sender adapter owned by the producing service (or the module SCRUM-114 selects). Synthetic data only.

**3. Authoritative references**

* docs/11_Contratos/01_Comunicacion_y_eventos.md (event matrix, /hooks/v1/notify-telegram)
* docs/07_Integraciones/02_n8n_campo_y_Telegram_detalle.md
* docs/08_Seguridad/01_Identidad_y_privacidad.md

**4. Deliverables**

Already present: no sender; services/notification-svc and workers/notification-dispatch-worker are empty placeholders.
Remaining: sender adapter, HMAC signing with timestamp/nonce, stable idempotency key, URL and key from per-environment configuration, tests, Helm value references, tracked notes.

**5. Acceptance criteria**

* A committed event yields a request matching the SCRUM-114 contract; resends keep the same idempotency key.
* Timeout and attempts are finite; n8n unavailability never fails or rolls back the business operation.
* Payload and logs contain no PII, secret or full webhook URL.
* Module tests pass via Gradle (command recorded).

**6. Dependencies and execution order**

W3. After SCRUM-114 and the producing outbox (SCRUM-78 Config or SCRUM-71 Identity). Pairs with SCRUM-106 (verification) and SCRUM-113 (retry). DEV runtime needs SCRUM-107 and SCRUM-111.

**7. Exclusions/constraints**

No cross-service database access, notification-svc, RabbitMQ, consent or callback flow.

Blockers: producer event/module not yet decided; reachability from sumak-dev to sumak-dev-integration is unverified (docs forbid assuming it).

**8. Validation evidence and allowed statuses**

Unit/Integration/Contract/Security output with source SHA. NOT_RUN/PASS/FAIL/BLOCKED_*/WAIVED_WITH_ADR; PASS only when executed.

**9. Documentation impact**

Tracked code-adjacent notes; docs/ untouched.

**Issue links**

* Blocks SCRUM-120 (Por hacer).

**Dependencies**

* Done: SCRUM-78, SCRUM-114.
* Outside list, not Done: SCRUM-71 (Identity outbox, Por hacer; alternative producer), SCRUM-106 (Por hacer), SCRUM-107 (Por hacer), SCRUM-111 (Por hacer), SCRUM-113 (Por hacer). The description says 106 and 113 pair with it, and 107 and 111 are needed for DEV runtime.

**Conflicts with "Decisions already taken"**

* Decision says "signed HTTPS webhook". Ticket says "signed HTTP webhook". Minor wording conflict; the ticket needs updating or the decision needs clarifying.
* Decision fixes the event as `ConfigurationRulePublished` from Config only. The ticket says "Config or Identity event" and lists the producer as undecided. The event name is also an open documentation conflict (see CLAUDE.md).

### SCRUM-149: Add focused Config domain unit tests and evidence

Jira: Tarea, Por hacer, priority High, parent SCRUM-19 (Epic 5). Assignee: Lenin Alomoto.

**1. Objective**

Provide Config Unit-gate evidence for isolated domain behavior not covered by SCRUM-94 flows or SCRUM-95 lifecycle tests.

**2. Bounded scope**

Unit tests of parameter validation, query/update decisions and invalid input/state, without database, network, n8n or external credentials.

**3. Authoritative references**

* docs/00_Gobierno/04_Fuentes_verificadas_y_omisiones.md
* docs/03_Microservicios/01_Catalogo.md
* docs/10_Datos/config-svc.md
* docs/11_Contratos/
* docs/13_Pruebas/01_Plan_de_pruebas_y_calidad.md

**4. Deliverables**

Already present: only ConfigurationPublicationConcurrencyTest (3 tests) and ArchUnit; no domain validation tests.
Remaining: focused tests under services/config-svc/src/test, evidence record, test setup notes only if needed.

**5. Acceptance criteria**

* Valid, boundary and negative values/queries, missing or unsupported inputs and modeled state preconditions covered.
* Synthetic fixtures only, no PII.
* No unsourced requirements.
* ./gradlew :services:config-svc:test.

**6. Dependencies and order**

W4. SCRUM-79 (Done), SCRUM-82, 84, 87, 80; SCRUM-85 only for contract-semantic assertions. Blocks no unrelated work.

**7. Exclusions/constraints**

No DB integration (SCRUM-93), ArchUnit (90), contracts (92), functional flows (94), lifecycle suite (95), policy invention, secrets, docs/ edits. Ends at dev; promotion is Epic 8.

**8. Evidence**

Source SHA, suite identifier, tool versions, actual invocation, exit status, counts, negative coverage, CI/log link. NOT_RUN/PASS/FAIL/BLOCKED_*/WAIVED_WITH_ADR; missing tooling or skipped tests are not PASS.

**9. Documentation impact**

Test notes if required; otherwise No documentation impact with reason.

**Issue links**

* Blocks SCRUM-120 (Por hacer).

**Dependencies**

* Done: SCRUM-79, 82, 84, 87, 85.
* Outside list, not Done: none.
* Inside list: SCRUM-80 (Por hacer).

**Conflicts with "Decisions already taken"**

* None found.

### SCRUM-90: Test Config architecture boundaries with ArchUnit

Jira: Tarea, Por hacer, priority High, parent SCRUM-19 (Epic 5). Assignee: Lenin Alomoto.

**1. Objective**

Verify Config architecture boundaries with ArchUnit against the completed service.

**2. Bounded scope**

Service ownership and hexagonal dependency rules over actual code.

**3. Authoritative references**

* docs/03_Microservicios/01_Catalogo.md
* docs/09_DevOps/01_Monorepo_Gradle.md
* docs/10_Datos/config-svc.md
* docs/13_Pruebas/01_Plan_de_pruebas_y_calidad.md

**4. Deliverables**

Mostly present: HexagonalArchitectureTest (domain, application/ports, foreign modules, cycles, packages, no REST/persistence), from SCRUM-79/51.
Remaining: allow persistence/transport types only inside adapters, add all foreign service packages to the isolation rule, remove vacuous allowEmptyShould where classes now exist, negative evidence that a violation fails.

**5. Acceptance criteria**

* Forbidden direction, shared domain types and adapter/domain violations are detected.
* Business REST stays forbidden.
* ./gradlew :services:config-svc:test passes on the integrated code.

**6. Dependencies and order**

W4. After SCRUM-82, 78, 161 (earlier tickets adjust rules as needed).

**7. Exclusions/constraints**

No unsupported blanket rules, feature implementation, docs/ edits. Ends at dev; promotion is Epic 8.

**8. Evidence**

Architecture gate: NOT_RUN/PASS/FAIL/BLOCKED_*/WAIVED_WITH_ADR; PASS only with executed output.

**9. Documentation impact**

None expected; otherwise note invocation in the README.

**Issue links**

* None listed in Jira.

**Dependencies**

* Done: SCRUM-51, 78, 79, 82.
* Outside list, not Done: none.
* Inside list: SCRUM-161 (Por hacer).

**Conflicts with "Decisions already taken"**

* None found.

### SCRUM-95: Test Config versioning and state-transition rules

Jira: Tarea, Por hacer, priority High, parent SCRUM-19 (Epic 5). Assignee: Lenin Alomoto.

**1. Objective**

Test Config versioning and state-transition rules.

**2. Bounded scope**

Revision lifecycle DRAFT to PUBLISHED to SUPERSEDED; not locking mechanics (SCRUM-83).

**3. Authoritative references**

* docs/10_Datos/config-svc.md
* docs/02_Dominios/01_DDD_contextos.md
* docs/11_Contratos/02_Operaciones_GraphQL_gRPC.md
* docs/13_Pruebas/01_Plan_de_pruebas_y_calidad.md

**4. Deliverables**

Partly present: supersede, ordered versions and history covered in memory by ConfigurationPublicationConcurrencyTest (SCRUM-91).
Remaining: positive and negative tests for each modeled transition on the final domain.

**5. Acceptance criteria**

* Each transition traceable to the model; invalid ones rejected.
* Published values immutable; published intervals do not overlap.
* ./gradlew :services:config-svc:test.

**6. Dependencies and order**

W4. SCRUM-82, 84, 85.

**7. Exclusions/constraints**

No invented states or policies, concurrency duplication, docs/ edits. Ends at dev; promotion is Epic 8.

**8. Evidence**

Unit/integration: NOT_RUN/PASS/FAIL/BLOCKED_*/WAIVED_WITH_ADR; PASS only with executed output.

**9. Documentation impact**

None unless test setup changes.

Blockers: the model does not define how a future-effective publication affects the state of the currently effective revision (see SCRUM-84).

**Issue links**

* Is blocked by SCRUM-82 (Finalizado), SCRUM-83 (Finalizado).

**Dependencies**

* Done: SCRUM-82, 83, 84, 85, 91.
* Outside list, not Done: none.

**Conflicts with "Decisions already taken"**

* None found. The blocker on future-effective publication is open and is not covered by the decisions.

### SCRUM-93: Test Config PostgreSQL migrations and repository integration

Jira: Tarea, Por hacer, priority High, parent SCRUM-19 (Epic 5). Assignee: Lenin Alomoto.

**1. Objective**

Test Config PostgreSQL migrations and repository integration.

**2. Bounded scope**

Repositories and outbox against an isolated database initialized by Config Flyway migrations.

**3. Authoritative references**

* docs/10_Datos/config-svc.md
* docs/13_Pruebas/01_Plan_de_pruebas_y_calidad.md
* docs/13_Pruebas/02_Pruebas_de_bases_y_restauracion_por_propietario.md

**4. Deliverables**

Already present: no database tests; SCRUM-91 is in-memory only and is not integration evidence.
Remaining: repeatable integration tests run in CI, test setup notes.

**5. Acceptance criteria**

* From-scratch migration succeeds.
* Persisted values, unique/check/overlap violations, rollback atomicity with outbox, and idempotency verified.
* Runtime role cannot run DDL or reach another owner database.
* ./gradlew :services:config-svc:check (record the actual integration task).

**6. Dependencies and order**

W4. SCRUM-89, 82, 83, 78.

**7. Exclusions/constraints**

No cross-owner DB, real data, docs/ edits. Local/CI database only; QA integration runs at promotion (Epic 8).

**8. Evidence**

Integration gate with command, output, schema setup and SHA: NOT_RUN/PASS/FAIL/BLOCKED_*/WAIVED_WITH_ADR. Restore checks stay NOT_RUN.

**9. Documentation impact**

Test setup in services/config-svc/README.md.

**Issue links**

* Is blocked by SCRUM-89 (Finalizado).

**Dependencies**

* Done: SCRUM-78, 82, 83, 89, 91.
* Outside list, not Done: none.

**Conflicts with "Decisions already taken"**

* None found.

### SCRUM-92: Test Config GraphQL, gRPC and event contracts

Jira: Tarea, Por hacer, priority High, parent SCRUM-19 (Epic 5). Assignee: Lenin Alomoto.

**1. Objective**

Test Config GraphQL, gRPC and event contract compatibility.

**2. Bounded scope**

Frozen Config operations and the change event (name per SCRUM-85), including negative and malformed cases.

**3. Authoritative references**

* docs/11_Contratos/01, 02, 04, 05
* docs/13_Pruebas/01_Plan_de_pruebas_y_calidad.md

**4. Deliverables**

Already present: generic contract tooling (contracts/executable, SCRUM-52) and compiler gate (SCRUM-144, in progress); no Config tests.
Remaining: provider tests for gRPC, schema tests for GraphQL (BFF mapping) and event payloads, compatibility evidence.

**5. Acceptance criteria**

* Implementation matches SCRUM-85 files with unchanged baselines.
* Invalid messages and breaking changes are detected.
* ./gradlew :services:config-svc:check and BFF checks pass; official compiler results recorded; missing tooling is a blocker.

**6. Dependencies and order**

W4. SCRUM-85, 78, 161, 81, 86, 144.

**7. Exclusions/constraints**

No baseline refresh, contract invention, hand-edited generated files, docs/ edits. Ends at dev; promotion is Epic 8.

**8. Evidence**

Contract gate: NOT_RUN/PASS/FAIL/BLOCKED_*/WAIVED_WITH_ADR; PASS only with executed output.

**9. Documentation impact**

Test instructions in contracts/config/README.md.

Blockers: event name conflict (SCRUM-85); reviewed contract archive/compiler manifest recorded absent.

**Issue links**

* Is blocked by SCRUM-78 (Finalizado), SCRUM-85 (Finalizado).

**Dependencies**

* Done: SCRUM-78, 85, 144.
* Outside list, not Done: SCRUM-81 (Por hacer), SCRUM-86 (Por hacer).
* Inside list: SCRUM-161 (Por hacer).

**Conflicts with "Decisions already taken"**

* The ticket requires "BFF checks pass" and "GraphQL schema tests (BFF mapping)". The brief limits edits to `services/config-svc/**`, `contracts/config/**` and their tests, and excludes the gateway/BFF. Scope conflict.
* The blocker "event name conflict" is not resolved by the decisions. The n8n decision (`ConfigurationRulePublished`) picks one name, but the conflict is still open in CLAUDE.md.

### SCRUM-94: Test Config functional query and update flows

Jira: Tarea, Por hacer, priority High, parent SCRUM-19 (Epic 5). Assignee: Lenin Alomoto.

**1. Objective**

Test Config functional query and update flows.

**2. Bounded scope**

End-to-end flows through supported interfaces (GraphQL admin/mobile to gRPC to PostgreSQL), including error and authorization cases.

**3. Authoritative references**

* docs/11_Contratos/02_Operaciones_GraphQL_gRPC.md
* docs/08_Seguridad/01_Identidad_y_privacidad.md
* docs/10_Datos/config-svc.md (threshold change with frozen process case)
* docs/13_Pruebas/01_Plan_de_pruebas_y_calidad.md

**4. Deliverables**

Already present: no functional tests.
Remaining: automated scenarios with synthetic data, sanitized results, run notes.

**5. Acceptance criteria**

* Valid, invalid, unauthorized, missing-data, stale-version and repeated-command cases match the contract.
* A published threshold change applies from effectiveFrom; earlier asOf returns the previous value.
* Actual command and output recorded.

**6. Dependencies and order**

W4. SCRUM-85, 80, 82, 84, 87, 161, 81; mobile cases need SCRUM-86.

**7. Exclusions/constraints**

No new business rules, real personal data, duplicate SCRUM-95 lifecycle assertions, docs/ edits. Local/CI or DEV; QA runs belong to Epic 8.

**8. Evidence**

Contributes to integration, contract and security gates: NOT_RUN/PASS/FAIL/BLOCKED_*/WAIVED_WITH_ADR; PASS only with executed output.

**9. Documentation impact**

Test notes if setup changes.

**Issue links**

* Is blocked by SCRUM-81 (Por hacer), SCRUM-83 (Finalizado), SCRUM-82 (Finalizado), SCRUM-87 (Finalizado), SCRUM-80 (Por hacer), SCRUM-84 (Finalizado).

**Dependencies**

* Done: SCRUM-82, 83, 84, 85, 87.
* Outside list, not Done: SCRUM-81 (Por hacer, blocks this ticket), SCRUM-86 (Por hacer, needed for mobile cases).
* Inside list: SCRUM-80, SCRUM-161 (both Por hacer).

**Conflicts with "Decisions already taken"**

* None found.

