# CLAUDE.md

@AGENTS.md

`AGENTS.md` (imported above) governs Jira/Git workflow, documentation authority and safety rules. This file only adds Claude Code specifics and the current sprint direction.

## Sprint 1 target (user direction, 2026-11-28)

Deliver, promoted `dev` -> `qa` -> `prod`:

1. `services/identity-svc`
2. `services/config-svc`
3. An n8n automation that sends Telegram notifications

Deadline: Monday 2026-11-30, both services working and well built plus n8n; later adjustments are out of scope. Promotion rules are in `AGENTS.md` ("Git and environments"); additionally:

- Gates are defined in `.opencode/skills/sumak-quality-gate/SKILL.md` (six, including load). A waiver needs `WAIVED_WITH_ADR` from the reviewer.
- QA reviewer: `ldalomoto` (GitHub environment `qa-promotion-approval`). Production reviewer: `JuanGuevara90` (GitHub environment `prod-promotion-approval`, created 2026-11-28; no workflow references it yet).
- Never copy data or secrets between environments.
- AWS: Claude profiles for `sumak-dev`, `sumak-dev-integration`, `sumak-qa` and `sumak-prod-core` are in `~/.aws/{config,credentials}-claude` (set `AWS_CONFIG_FILE` and `AWS_SHARED_CREDENTIALS_FILE`). Run STS before any AWS write; `infra/accounts-map.yaml` records only the DEV account ID so far.
- Synthetic data only. "Production" is the academic simulation described in `docs/06_AWS/`; the user reports that the instructor accepts it.
- Terraform apply and each promotion need explicit human approval.

## Standing rules (apply to every task)

- **Logs everywhere:** every class, handler, job and script you write or touch gets SLF4J logs with the 4 standard levels (`DEBUG`, `INFO`, `WARN`, `ERROR`) and the JSON field scheme in `AGENTS.md` ("Logging standard"). No `FATAL`, no `System.out`, no sensitive data.
- **OpenTelemetry everywhere:** instrument with OpenTelemetry and export OTLP to the Collector only; never call X-Ray, CloudWatch, Loki or other backend SDKs directly. The backend is the Grafana stack (Loki, Tempo, Prometheus) configured only in the Collector, not CloudWatch/X-Ray (user decision 2026-12-17, ADR-0008 amendment). The urna has no `trace_id`/`span_id`. No AWS deploy until the user approves. See `AGENTS.md` ("Observability standard") and ADR-0008.
- **Challenge the docs:** documentation can be wrong. Give opinions, corrections and recommendations with reasons and trade-offs. When the user decides a change, update `docs/` and Confluence to match in the same ticket, even though `docs/` is ignored by Git and never committed (see `AGENTS.md`, "Challenge the documentation").
- **Tickets and Confluence:** delete superseded backlog tickets and recreate them well (never closed ones); mirror every `docs/` change in Confluence and link it in the Jira tickets (see `AGENTS.md`).
- **Professional PRs:** use `.github/pull_request_template.md`; the title carries the Jira key and the body links `https://sumak-project.atlassian.net/browse/<KEY>`.

## State snapshot (2026-11-28, verify before relying on it)

- `identity-svc`: domain, 2 Flyway migrations, unit/architecture/security/Testcontainers tests. No Dockerfile or gRPC/GraphQL adapter found in the service directory.
- `config-svc`: skeleton, Dockerfile, 2 tests, no migrations.
- Terraform and deploy workflows exist for DEV only. Remote `qa` and `prod` branches still point to the initial commit and are unprotected. `dev` protection requires only the three security checks. No `qa` -> `prod` workflow exists.
- `integration/n8n/` is empty; no Telegram code or configuration.
- PR #61 (SCRUM-65) fails CI: identity contracts have no routed consumers. The fix is uncommitted in `.gitignore`, `config/ci/path-routing.json` and `tests/test_ci_path_routing.py`; `detect_changes.py` and the routing unit tests pass locally.

Execution order and pending decisions: `architecture/sprint-1-plan.md`.

## Open documentation conflicts

- `config-svc` event name: `ParameterChanged` (`docs/11_Contratos/01_...`) vs `ConfigurationRulePublished` (`docs/11_Contratos/05_...`). Resolve in the owning ticket.
- n8n/Telegram: see `docs/07_Integraciones/02_n8n_campo_y_Telegram_detalle.md`. The documented notification flow depends on notification/consent components outside this sprint; any reduced flow must be recorded as a scoped exception.

## Delegation and token economy

- Delegate Jira, GitHub, `docs/` research and broad exploration to subagents with `model: "haiku"`; use `sonnet` only when Haiku is insufficient (non-trivial tests or code).
- `@ops-git`, `@docs-researcher` and `@test-builder` in `AGENTS.md` map to these subagents. Their procedures are in `.opencode/skills/*/SKILL.md`; point the subagent to the relevant file.
- Subagents write long output to the scratchpad and return a compact summary. Run small checks inline.
- Work one ticket at a time.

## Commands

```bash
./gradlew check                                   # Java quality gates
python3 -m unittest discover -s tests -v          # CI, infra and contract gate tests
python3 -m unittest tests.test_ci_path_routing    # routing only
```

`AGENTS.md` statements that no Gradle Wrapper or application exists are outdated.
