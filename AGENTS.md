# SUMAK repository guidance

## Workflow rules (Jira + Git) — mandatory

All technical artifacts (tickets, branches, commits, PRs, code) MUST be in English.

1. Jira + Git automation flow:
   - When an issue is created in Jira without an assignee, auto-assign it to me (the sole developer).
   - While a ticket is in Backlog / To Do, NO Git branch is created.
   - Only when the ticket moves to In Progress, create the working branch from `origin/dev`.
   - When a Pull Request targeting `dev` is opened with the issue key in its title/body, the Jira issue must move automatically to In Review.
   - When the PR is merged into `dev`, the Jira issue must move to Done and the remote branch must be deleted automatically.

2. Naming conventions (100% English):
   - Branches: `<type>/<ISSUE-KEY>-<short-kebab-case>` (types: feat, fix, chore, refactor, test, docs, ci). Example: `feat/SUMAK-12-identity-domain`.
   - Commits (Conventional Commits): `<type>(<scope>): <imperative summary in English> [<ISSUE-KEY>]`. Example: `feat(identity): add user aggregate [SUMAK-12]`.
   - Pull Requests: same format as the main commit, always targeting `dev` at this stage.

3. Scope and safety best practices in Git:
   - Forbidden: giant commits/PRs with thousands of lines or mixed functionalities. Each branch, commit and PR must resolve a single, bounded objective.
   - Enrich tickets incrementally when they are selected for implementation; do not delay delivery to rewrite the whole backlog.
   - Process backlog work in epic order unless Jira priority, an explicit dependency, or a documented blocker requires a different sequence. Verify that the preceding epic is complete before starting the next one, and record any exception in the selected ticket.
   - Before moving a selected ticket to In Progress, complete its Jira description in English with: objective and bounded scope, authoritative `docs/` references, concrete deliverables, verifiable acceptance criteria, exclusions or constraints, and expected validation evidence. Keep this documentation concise and specific to the selected task.
   - If the existing summary is generic, use the authoritative documentation and epic context to clarify the ticket without expanding it beyond one bounded objective. Never invent requirements; record unresolved ambiguity as a blocker.
   - Complete each implemented ticket with proportionate documentation as an explicit deliverable. This documentation must briefly capture the implemented behavior or decision, relevant setup or operational notes, and links to the authoritative source and validation evidence when applicable. Update tracked, code-adjacent documentation when behavior, contracts, setup, or operations change; otherwise record `No documentation impact` with the reason in the PR and Jira evidence. The ignored `docs/` source of truth is updated under the rule in "Challenge the documentation", never as a substitute for tracked documentation.
   - Before closing a ticket, verify that its Jira description and completion evidence agree with the delivered scope, acceptance criteria, tests, and documentation impact. Do not retroactively rewrite unrelated backlog tickets; improve them only when they are selected.
   - Before creating a new branch or starting a task, run `git fetch --prune origin` to refresh remote refs and remove deleted branches, then create the branch cleanly from `origin/dev` (avoid automatic `git pull` on branches with uncommitted changes).
- Synchronization rule (mandatory): before starting any new task or creating a new branch after a merge, sync the local dev branch by running:
  ```
  git checkout dev && git fetch --prune origin && git reset --hard origin/dev
  ```
  First verify with `git status` that there are no uncommitted local changes. Never auto-pull on a dirty working tree.
   - Always verify `git status` and `git diff` before committing; never blind `git add .` and never include `docs/` or secrets.

## Subagent Delegation Policy

Classify every user turn by its requested work before taking action:

- **Git, Jira, and pull request operations:** delegate ticket selection, assignment, transitions, branch preparation, commits, pushes, pull requests, CI waiting, merges, branch cleanup, and Jira closure to `@ops-git`, which MUST follow `/sumak-jira-git-flow`. This delegation replaces direct execution by the primary agent for those lifecycle operations; the primary agent remains responsible for orchestration and final verification.
- **Architecture and implementation work:** for architecture, Java code, Terraform, AWS infrastructure, or quality tasks, the active agent acts as architect and coordinator. It MUST delegate the applicable work below automatically before editing:
  - Delegate every read or analysis of `docs/`, and every extensive repository exploration, to `@docs-researcher`. Consume only its compact summary of authoritative contracts, constraints, and acceptance criteria.
  - Delegate every creation or update of Unit, ArchUnit, Integration, Contract, or Security tests to `@test-builder`, which MUST follow `/sumak-quality-gate`.
  - Delegate runbook and operational documentation drafting, Terraform or YAML format validation, diff review, and PR readiness to `@ops-git`.

The primary agent reserves its context and tools for architecture decisions, core domain and contract design, critical AWS MCP calls, integration of delegated results, and final review. Delegation does not transfer responsibility for the final result, and subagents must remain within their configured read, edit, and command permissions.

## Autopilot by Ticket

When the user asks `ejecuta el siguiente ticket` or `continúa con la épica X`, the primary agent MUST orchestrate the following sequence automatically. Do not ask for confirmation between stages unless a safety blocker, missing authorization, failed required check, or ambiguous epic prevents progress.

1. Invoke `@ops-git` with `bootstrap-ticket` to find an existing In Progress issue or identify the next issue from the requested epic or prioritized backlog. For a To Do issue, return its epic context and current fields without transitioning it or creating a branch yet.
2. Invoke `@docs-researcher` to read `docs/` and return the authoritative scope, constraints, deliverables, acceptance criteria, documentation references, and expected validation evidence for that ticket.
3. Invoke `@ops-git` to update the selected Jira issue in English with the research summary, assign it when unassigned, transition it to In Progress, and prepare a clean workspace on a correctly named branch from `origin/dev`.
4. The primary agent implements the bounded core change, including application code, Terraform, or policy files as applicable, while integrating the research summary.
5. Invoke `@test-builder` for applicable Unit, ArchUnit, Integration, Contract, or Security tests and mandatory quality-gate evidence. If no test category applies, record the reason explicitly instead of inventing a passing result.
6. Invoke `@ops-git` with `close-ticket` to validate the diff and local checks, create the English conventional commit, push, open the PR to `dev`, wait for required CI, squash-merge, delete the remote branch, synchronize local `dev`, add the PR link and validation evidence to Jira, and transition the issue to Done.

Each stage must receive the issue key and the relevant output of the previous stage. Stop the sequence on a dirty-worktree conflict, failed mandatory check, CI failure, merge conflict, expired credentials, or Jira/GitHub authorization failure; report the blocker without bypassing safeguards.

## Git and environments

- Repository remote: `https://github.com/sumak-project/sumak-platform.git` (org `sumak-project`, repo `sumak-platform`). Default branch is `dev`. Authenticated via the GitHub MCP server token configured in `~/.config/opencode/opencode.json` (`GITHUB_PAT`).
- `dev` is the integration branch for ticket work; `qa` and `prod` are active promotion targets. Code never reaches them directly: ticket branches merge into `dev` through a PR with all required CI/CD checks; `dev` is promoted to `qa` only through a PR that passes the integration tests and the other promotion gates, with manual approval; `qa` is promoted to `prod` only after QA passes, with approval from the configured GitHub reviewer. Promote the same reviewed commit and image digest; never skip an environment or a failed or `NOT_RUN` gate. A promotion may happen when a microservice is complete or at the end of the sprint. When `prod` is far behind `qa`, promote in file-capped slices `promote/prod-NN` (ADR-0023, `Proposed`; planner `scripts/ci/plan_prod_slices.py`).
- When the user says "sube a git" / "upload to git", push the current working tree to `origin dev` of `sumak-project/sumak-platform` (commit pending changes first if needed, respecting `.gitignore` which excludes `docs/`). Use the token above if git credentials are missing.">

- Do not run `git init`, add remotes, create the first commit, or perform the first push. The remote already exists with `dev` as its main branch; the user owns repository initialization and first publication.
- The repository is now only an initial monorepo skeleton. There is no Gradle Wrapper or implemented application yet; do not report builds, deployments, tests, capacity, security, or AWS resources as implemented or passing.
- Commands in `docs/09_DevOps/01_Monorepo_Gradle.md` describe the target monorepo and remain non-runnable until the corresponding toolchains and modules are implemented.
- `docs/` is intentionally ignored by Git and must remain available locally as the source of truth. Do not move, delete, or force-add it. Edit it only to record a change the user and agents have jointly decided, in the same ticket (see "Challenge the documentation"); it is never committed.
- Machine-readable contracts are stored only in `docs/11_Contratos/SUMAK_MVP_v2_1_Contratos_Ejecutables.{zip,tar.gz}`. The `ejecutables/` links in `07_Contratos_implementables.md` do not resolve in the working tree.

## Logging standard (mandatory, everywhere)

Decided by the user on 2026-12-06 (SCRUM-184). Every service, adapter, handler, job, function and script MUST log; code without logs is incomplete.

- API: SLF4J (`LoggerFactory.getLogger`); implementation Logback. Never `System.out`, `printStackTrace` or `java.util.logging`.
- Exactly 4 levels, one meaning each: `DEBUG` (diagnostic detail, off by default outside DEV), `INFO` (normal business/lifecycle events: operation start/end, state changes), `WARN` (recoverable or unexpected-but-handled: retries, fallbacks, validation rejections), `ERROR` (operation failed or needs attention; critical failures are `ERROR` plus a `severity` field). There is no `FATAL`.
- `trace_id` and `span_id` come from the active OpenTelemetry span context (see "Observability standard").
- Output is JSON with one naming scheme: `timestamp` (UTC ISO-8601), `level`, `service`, `version`, `environment`, `message`, `correlation_id`, `trace_id`, `span_id`, `operation`, `duration_ms` (when applicable), `error_code` (when applicable). Snake_case field names, no variants.
- Propagate `correlation_id` through MDC across HTTP, gRPC, events and n8n. Exception: the ballot box (urna) must not correlate `trace_id`.
- Never log JWT, cédula, credentials, ballots/votes, photos/EXIF, presigned URLs, keys or exact GPS. Technical logs never replace business audit records.
- Log guards are tested (ArchUnit/security tests). Authoritative sources: `docs/01_Producto/Requisitos_Trazados/RTO_OBS.md` (RTO-OBS-01/02) and `docs/09_DevOps/04_Observabilidad_SLO_alertas_y_costos.md`.

## Observability standard (mandatory, everywhere)

Decided by the user on 2026-12-06 (SCRUM-190, `architecture/decisions/ADR-0008-opentelemetry-observability.md`). Implementation is `pendiente`; nothing is deployed.

- OpenTelemetry is the single instrumentation standard for every service, adapter, handler, job, function and script: traces, metrics and log correlation (`trace_id`, `span_id`).
- Services speak only OTLP to an OpenTelemetry Collector (AWS ADOT). Never call Loki, Tempo, Prometheus, CloudWatch, X-Ray or vendor SDKs directly; an ArchUnit rule is planned in SCRUM-191.
- Backends are configured only in the Collector. The backend is the Grafana stack (Loki logs, Tempo traces, Prometheus metrics, Grafana UI), decided by the user on 2026-12-17 (ADR-0008 amendment, SCRUM-345); CloudWatch/X-Ray are not the observability backend. Locally this stack already runs in `infra/local`; where it runs in QA/PROD is open. AWS managed services (ALB, RDS) still emit their own CloudWatch metrics, which Grafana may read as a datasource. Backend changes are Collector configuration only, with no service code change.
- Urna (ballot box): OpenTelemetry is a no-op (no exporter, no instrumentation, no `traceparent` in or out); no `trace_id`/`span_id`; correlation only through `correlation_id`.
- Span attributes, events and metric labels follow the same sensitive-data rules as logs (`LogSanitizer`); labels are low cardinality.
- Sampling: 100% in DEV, QA and PROD for now (low volume; user decision 2026-12-06), parent-based, ratio configurable by `OTEL_TRACES_SAMPLER_ARG` (default 1.0); head-vs-tail sampling is revisited with real traffic in SCRUM-194.
- No AWS deploy (Terraform, Helm, Collector) for this standard until the user approves it.

## Engineering standards (mandatory, everywhere)

Decided by the user on 2026-12-26 (SCRUM-354, `architecture/decisions/ADR-0024-binding-engineering-standards.md`).

- TDD: write and run the failing test first, then make it pass, then refactor. The PR records the red and the green evidence, or says why no test applies.
- SOLID and hexagonal architecture: small ports, injected adapters, no static singletons, framework-free domain (ArchUnit enforces it).
- Transactional outbox, inbox (shared `libs/sumak-messaging`) and idempotency keys for state-changing services; CQRS with a `CqrsSeparationTest`; every outbound call through `libs/sumak-resilience`; saga and reference-data replication when a flow crosses services (ADR-0010, ADR-0016).
- Configuration only by injected environment; the same code runs in local, QA and PROD.
- Every PR fills "Patterns applied" in the template: which pattern, where, and any known gap. Never hide a gap.

## Cross-service consistency standard (SAGA, outbox, idempotency)

Proposed in `architecture/decisions/ADR-0010-saga-outbox-idempotency.md` (SCRUM-215, status `Proposed`; implementation `pendiente`).

- SAGA only for flows that cross services; default is choreography over Kafka, with idempotent compensations.
- Every service that changes state or emits events needs a transactional outbox, an inbox (`event_id` dedupe in the same transaction) for each consumer, and an idempotency key on each write command.
- Calls between services use `libs/sumak-resilience` (circuit breaker, timeout, retry); retry only for `IDEMPOTENT` operations.

## Challenge the documentation (mandatory)

Documentation is not always right. Agents MUST give the user opinions, corrections and improvement recommendations about the platform whenever they see a better path, always with reasons (for example concurrency, cost, security, simplicity, delivery risk) and the trade-off against the documented choice. Do not silently follow a flawed document nor silently deviate from it.

- `docs/` is not edited on opinion alone. Once the user and agents jointly decide a change, the SAME ticket that changes the decision MUST also update `docs/` and the matching Confluence page, and record the decision in the ticket or an ADR. `docs/` stays ignored and is never committed or force-added.
- Never edit `docs/` on a unilateral agent opinion.
- The PR states whether `docs/` and Confluence were updated or are not applicable (PR template checkbox).
- Tickets: when new work supersedes an older ticket that is still in Backlog/To Do or an early phase and was poorly done, delete it and recreate it properly. Keep tickets that are already closed and done. Apply the same rule to future tickets.
- Confluence mirrors `docs/`: when a decision changes documentation, update the matching Confluence page too (minimal edit) and link the page in the related Jira tickets.

## Authority and navigation

- Read `docs/00_Gobierno/04_Fuentes_verificadas_y_omisiones.md` before older v2.0 governance notes. In particular, requirements v2.5 were received; do not repeat the obsolete “missing F02” claim.
- Resolve conflicts in this order: latest explicit MVP direction; undisplaced v2.5 requirements; Learner Lab v1.2 limits; original DB/API designs; then the v2.0 redesign. See `docs/00_Gobierno/04_Fuentes_verificadas_y_omisiones.md`.
- Use `docs/01_Producto/Requisitos_Trazados/` for individual RF/RNF/RTO text and status. Preserve both occurrences of `RF-NEWS-05` and `RF-NEWS-06`; they are intentional duplicate identifiers with different wording.
- Service boundaries come from `docs/03_Microservicios/01_Catalogo.md`; persistence ownership and fields come from `docs/10_Datos/<service>.md`; cross-service protocols come from `docs/11_Contratos/`.
- Treat the 162-route API mapping as candidate/partial, not certified equivalence. `03_Trazabilidad_API_original.md` is historical; the current limitation is recorded in `06_Verificacion_API_v2_5_1_y_alcance_GraphQL.md`.

## Instructor reference project

- `/home/david/Documentos/microservices` is a local, instructor-provided
  multi-technology reference project. Agents may consult its hierarchy,
  patterns, and code when designing or implementing bounded SUMAK work.
- The reference project is non-authoritative. SUMAK governance, requirements,
  contracts, service and data ownership, Learner Lab constraints, and the
  precedence rules above always prevail.
- Reuse requires a compatibility and security review. Never copy credentials or
  environment-specific configuration, and never treat reference behavior,
  configuration, screenshots, or successful execution as approval or validation
  evidence for SUMAK.

## Non-obvious constraints

- `docs/` is the source of truth and is updated with each decided change (with Confluence), in the same ticket; it is never committed and never edited on a unilateral agent opinion.
- Preserve evidence language: `propuesto`, `pendiente`, `NOT_RUN`, or a documented blocker is not `PASS`, approval, or implementation. A document or screenshot alone is not runtime evidence.
- Do not introduce business REST merely to provide Swagger. The target split is GraphQL for clients, gRPC internally, Kafka for facts/replay, RabbitMQ for work, WSS for notifications, and HTTP only for authorized webhooks/technical interfaces.
- The proposed 22 services own 19 independent PostgreSQL databases and 3 DynamoDB tables. No cross-owner SQL/FKs/migrations or shared JPA/domain DTOs; integrations use versioned contracts. Keep voter eligibility, anonymous ballot, and tally stores/services separated.
- Never claim real-vote readiness, >100k capacity, legal/fiscal compliance, AWS availability, WCAG compliance, RPO/RTO, or use of real personal data without the approvals and measured evidence identified in governance and QA docs.

## Contract package verification

- Extract archives to a temporary directory (prefer `/tmp/opencode`), not over `docs/`. Inside the extracted package, Python 3.10+ and Node 20+ are expected.
- Fast local checks documented by the package:

  ```bash
  python3 tools/generar.py
  python3 tools/integraciones.py
  python3 tools/trazabilidad.py
  node tools/validar.cjs
  python3 -m unittest discover -s tests -v
  python3 tools/revisar_estructura.py
  ```

- Official compiler checks additionally require network-installed dependencies; follow the archived `README.md` and `validacion/COMPILADORES.md`. Missing GraphQL/AsyncAPI/Protobuf/OpenAPI tooling is a failure/pending gate, never an implicit pass.
- Contract schemas and generated outputs are regenerated deterministically; do not hand-edit generated files. Never refresh `catalogo/schemas-baseline.json` or Protobuf tag baselines automatically. Existing fields/tags require explicit versioning review; removed Protobuf fields reserve both name and number.
