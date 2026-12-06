# ADR-0009: Local-first DEV with docker compose; AWS starts at QA

- **Record status:** `Proposed`. It becomes `Accepted` only after the user's confirmation is recorded in SCRUM-207 (ticket rule). The project owner gave this direction on 2026-12-06; the confirmation comment in Jira is `pendiente`.
- **Decision date:** 2026-12-06 (direction)
- **Jira:** SCRUM-207 (this ADR), epic SCRUM-208
- **Decision owner:** SUMAK platform architecture (project owner)
- **Runtime evidence:** none. No compose stack is validated yet (`infra/local/compose.yaml` is a placeholder) and no AWS state was read for this ADR. Runtime statements are `propuesto`, `pendiente` or `NOT_RUN`.

## Context

- The Learner Lab credit is limited, and the DEV account (`sumak-dev`) already has Terraform and a deploy workflow (`.github/workflows/cd-deploy.yml`, `dev-ecr-publish.yml`, `dev-helm-deploy.yml`).
- `docs/06_AWS/` and `docs/09_DevOps/` describe DEV as an AWS environment (account `sumak-dev`, EKS, RDS, CIDR 10.10.0.0/16). This ADR challenges that statement.
- Developer feedback loops on AWS are slow and cost credit; DEV holds synthetic data only.
- ADR-0008 already makes the OpenTelemetry Collector the only telemetry backend coupling point.

## Decision

1. **DEV runs locally with docker compose** (`infra/local/compose.yaml`, synthetic data only): services, PostgreSQL, messaging and the OTel Collector with Grafana, Loki and Tempo.
2. **AWS (Terraform) starts at QA**, then PROD. QA is the first environment deployed to AWS.
3. **Promotion `dev` -> `qa` happens only when a whole functionality is finished**, not per ticket. Ticket branches still merge into the `dev` branch through PRs with required CI. `qa` deploys to AWS; `qa` -> `prod` follows the existing rules in `AGENTS.md`.
4. **Observability:** locally, services send OTLP to the Collector, which exports to Grafana/Loki/Tempo. From QA, the Collector exports to CloudWatch and X-Ray (ADR-0008). Service code does not change.
5. **Never copy data or secrets between environments.** Each environment has its own synthetic seed and its own secrets.
6. Promotion rules and quality gates are unchanged: the same reviewed commit and image digest are promoted; no `NOT_RUN` or failed gate is skipped.

## Options considered

| Option | Credit | Parity with QA/PROD | Feedback speed | Verdict |
|---|---|---|---|---|
| A. Keep DEV on AWS (documented state) | Continuous spend | High | Slow | Rejected going forward |
| B. Local DEV with compose, AWS from QA (**selected**) | None for DEV | Medium; closed by the QA gate | Fast | Selected |
| C. Shared DEV on AWS plus local profiles | Spend remains | Medium | Medium; two paths to maintain | Rejected |

## Conflict evaluation with existing DEV assets

| Asset | Effect of this ADR | Proposed handling | Decision owner |
|---|---|---|---|
| `sumak-dev` account and Terraform (`infra/accounts/sumak-dev`) | Becomes legacy for new work | Left untouched here. No stop, destroy or apply without explicit user approval | Project owner |
| DEV deploy workflows (`cd-deploy.yml` with `DEPLOY-DEV`, `dev-ecr-publish.yml`, `dev-helm-deploy.yml`) | Stay valid but are no longer the dev gate | Not changed in this ticket. A follow-up ticket decides to keep, restrict or retire them | Project owner |
| Learner Lab credit and expiry | Not verified for this ADR | Read-only check only if the user asks; no AWS write | Project owner |
| Migration to a new account | QA becomes the first AWS environment there | Rebuild by Terraform in the new account; copy no data or secrets | Project owner |
| `infra/local/compose.yaml` | Placeholder (`services: {}`) | Filled by follow-up tickets with validated versions, health checks and profiles | Platform architecture |

## Challenge and trade-offs

- **Parity risk:** compose differs from EKS/RDS (networking, IAM, managed services, Learner Lab limits). Integration evidence for DEV moves from AWS to local, so a feature can pass locally and fail on AWS.
- **Mitigation:** the QA gate must still run on AWS and is never replaced by local evidence. Before each promotion, verify the same images and digests (and the same config shape) that passed local checks. Local results are not evidence for QA or PROD gates.
- **Cost of the choice:** QA failures surface later, and promotions are larger (a whole functionality), which raises the blast radius per promotion. Reasonable because credit is the binding constraint.
- **Other trade-offs:** developer machines need enough RAM for compose; onboarding depends on the compose stack being documented and reproducible; local data stays synthetic.

## Consequences

- The `dev` branch remains the integration branch; only the runtime moves to local.
- Compose profiles must keep the urna isolated and with OpenTelemetry as a no-op (ADR-0008).
- Existing DEV Terraform and workflows are not changed by this ADR.
- Logging and observability standards apply to local runs unchanged.

## Documentation changes (applied 2026-12-06)

The mirror of this decision was applied on 2026-12-06 to the ignored `docs/` source (read-only for this ADR) and to Confluence. Statements about DEV as an AWS environment were revisited in:

| `docs/` file | Topic |
|---|---|
| `docs/06_AWS/01_Cuentas_red_y_capacidad.md` | `sumak-dev` capacity and CIDR |
| `docs/06_AWS/03_Mapa_de_recursos_y_dependencias_por_cuenta.md` | DEV accounts in the resource map |
| `docs/06_AWS/04_PoC_y_registro_de_decisiones_bloqueantes.md` | PoCs located in DEV |
| `docs/09_DevOps/02_CI_CD_operacion_Jira.md`, `03_Pipelines_migraciones_y_despiegues_por_ambiente.md`, `04_Observabilidad_SLO_alertas_y_costos.md` | DEV deploy, promotion, local observability |
| `docs/04_Arquitectura/04_*`, `docs/03_Microservicios/01_Catalogo.md` | Architecture and catalog references to DEV |

Confluence pages (space SUMAK, `https://sumak-project.atlassian.net/wiki/spaces/SUMAK/pages/<id>`): 10223737, 10289276, 10354817, 10191039, 10256522, 10191056, 9961571, 10190980.

The earlier line-number proposal is superseded; refer to the files above. The user's explicit confirmation comment in SCRUM-207 is still required before the status changes from `Proposed` to `Accepted`.

## Rollback

Documentation-only decision. To revert, supersede this ADR and keep using the DEV AWS resources, which are untouched.

## Evidence language

Everything about compose behavior, AWS state, credit, parity and promotion results is `propuesto`, `pendiente` or `NOT_RUN`. This ADR is not evidence that any gate passes.

## References

- Jira: SCRUM-207, epic SCRUM-208; SCRUM-190 (ADR-0008).
- `architecture/decisions/ADR-0008-opentelemetry-observability.md`; `AGENTS.md` "Git and environments"; `infra/accounts-map.yaml`; `infra/local/compose.yaml`.
- `docs/06_AWS/01..04`, `docs/09_DevOps/01..03` (read-only, ignored by Git).
