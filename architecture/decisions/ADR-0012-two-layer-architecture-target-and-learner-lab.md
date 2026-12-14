# ADR-0012: Two-layer architecture: professional target (Layer 1) and Learner Lab deployment (Layer 2)

- **Record status:** `Accepted` (2026-12-07, decided by the user in the architecture-definition session; see "Decision status per item").
- **Decision date:** 2026-12-07
- **Jira:** SCRUM-232 (https://sumak-project.atlassian.net/browse/SCRUM-232); follow-ups listed in `architecture/architecture-overview.md` section 8
- **Decision owner:** SUMAK platform architecture (project owner)
- **Related:** ADR-0009 (local DEV), ADR-0013 (Learner Lab account topology), ADR-0015 (environment parity and promotion), `architecture/architecture-overview.md`
- **Runtime evidence:** none. Nothing in this ADR is deployed or measured. Runtime statements are `propuesto`, `pendiente`, `TARGET_UNVERIFIED` or `NOT_RUN`.

## Context

- The design target in the requirements is "more than 100,000 concurrent users" (`docs/04_Arquitectura/05_Modelo_de_capacidad_100000_usuarios_y_carga.md` L7, `02_Concurrencia_y_votacion.md` L8). No approver is documented and the traced requirements are 5,000 concurrent users (RNF-PERF-01/02/14). All traffic figures are illustrative (`02_Concurrencia_y_votacion.md` L22) and nothing is measured.
- AWS Learner Lab imposes hard limits (`docs/06_AWS/01_Cuentas_red_y_capacidad.md` L72): 9 active EC2 per account across regions and services, 32 vCPU per region, instance sizes nano to large, EBS up to 100 GB per volume, RDS class up to medium and 100 GB gp2, only `LabRole`, no IRSA, no AWS Organizations, no confirmed private network or cross-account IAM (`01_Cuentas_red_y_capacidad.md` L69, `03_Mapa_de_recursos_y_dependencias_por_cuenta.md` L39). Primary region `us-east-1`, DR region `us-west-2`.
- The accounts are provided (10 in total for QA and PROD, DEV is local per ADR-0009). They cannot be created freely.
- Quality gate 6 forbids extrapolating Learner Lab results to institutional capacity (`.opencode/skills/sumak-quality-gate/SKILL.md` L13; `docs/13_Pruebas/01_Plan_de_pruebas_y_calidad.md` L17).
- Earlier in the session an account split by domain (edge, identity, civic, ballot, integration) was proposed as if it were architecture merit. Reviewed against AWS guidance, it is mostly a workaround for the 9-EC2 quota, not a professional best practice for one workload. This ADR separates the two concerns.

### External guidance consulted (secondary reading of search results; the full pages were not read)

- AWS whitepaper "Organizing Your AWS Environment Using Multiple Accounts": separate production from non-production; assign a single workload or a small set of closely related workloads to each production account; Security and Infrastructure OUs apart from workloads. <https://docs.aws.amazon.com/whitepapers/latest/organizing-your-aws-environment/organizing-your-aws-environment.html>
- AWS Well-Architected OPS06-BP02 "Test deployments": test in pre-production that mirrors production (same deployment configuration, controls and steps). <https://docs.aws.amazon.com/wellarchitected/latest/framework/ops_mit_deploy_risks_test_val_chg.html>
- AWS DevOps Guidance QA.TEM.1: pre-production may be small scale but production-like; build the artifact once and deploy the same artifact everywhere; load tests need production-equivalent environments. <https://docs.aws.amazon.com/wellarchitected/latest/devops-guidance/qa.tem.1-establish-dedicated-testing-environments.html>

## Decision

1. **Two layers are defined and kept apart.**
   - **Layer 1, professional target architecture.** What SUMAK would be on a real AWS organization with no Learner Lab quotas. It is the design defended in the thesis.
   - **Layer 2, Learner Lab deployment.** The adaptation that can be deployed with the provided accounts. It exists only because of Learner Lab constraints (ADR-0013).
2. **Layer 1 account model** (DEV is local and has no AWS account):

   | Account | Purpose | Notes |
   |---|---|---|
   | `management` | AWS Organizations, billing, SCPs; runs no workload | Not available in Learner Lab |
   | `security` | Security tooling, audit and alerts | May be merged with `log-archive` in a small variant |
   | `log-archive` | Immutable logs and CloudTrail | |
   | `shared-services` | CI/CD, image registry, runners | |
   | `sumak-qa` | Pre-production, same shape as production, smaller scale | Same IaC modules as production |
   | `sumak-perf` | Load and stress tests, production-equivalent capacity | May be an ephemeral environment created and destroyed by code in the minimal variant |
   | `sumak-prod` | Production, multi-AZ, autoscaling | Capacity for the 100,000 target is a calculation until measured |
   | `sumak-dr` | Disaster recovery in `us-west-2` | Restore from backups with fencing; no assumed hot replica |

   That is 8 accounts; the minimal variant (merge `security` and `log-archive`, ephemeral `sumak-perf`) is 6.
3. **Domains inside a Layer 1 workload account are namespaces:** `edge`, `identity`, `civic`, `ballot`, `integration`, with network policies between them. `ballot` additionally gets its own node group, its own RDS instances and its own KMS key.
4. **Layer 2 maps each Layer 1 domain namespace to an account** (ADR-0013). The same images and charts are used; only configuration changes (ADR-0015).
5. **Every difference between Layer 1 and Layer 2 is a recorded scoped exception** with its reason (ADR-0013, table "Layer 1 functions without an account in Layer 2").
6. **Capacity claims.** The 100,000 figure stays `TARGET_UNVERIFIED`. It is a calculation with declared assumptions. It is only affirmed after a measured load test in a production-equivalent environment, which Learner Lab cannot provide.
7. **Optional real AWS.** If the course accepts a real AWS organization and a budget exists, Layer 1 can be applied for a short window to measure capacity. Until then Layer 1 is expressed as the same Terraform modules with account and size variables and validated only with `terraform validate` and `terraform plan` (no apply, no cost). Applying anything requires explicit user approval.

## Decision status per item

| Item | Status |
|---|---|
| Two-layer framing (1, 4, 5, 6) | Decided by the user |
| Layer 1 account list and namespaces (2, 3) | Proposed by the architect, accepted with the framing; the 6-account minimal variant is an option, not chosen |
| Real AWS option (7) | Open: depends on whether the instructor accepts real AWS and on budget |

## Options considered

| Option | Verdict |
|---|---|
| A. A single design that mixes professional intent and Learner Lab workarounds | Rejected: hides which choices are architecture and which are quota workarounds |
| B. Two layers: target design plus recorded adaptation (**selected**) | Selected: honest, defensible, lets the same code serve both |
| C. Only the ideal design, ignoring Learner Lab | Rejected: nothing could be deployed or evidenced |

## Challenge and trade-offs

- Two layers mean two sets of documents. The cost is controlled by making topology configuration (ADR-0015) so the software is the same.
- Layer 1 is only a design plus validated plans. It is not runtime evidence. The thesis must say so.
- The documentation (`docs/06_AWS/01`) plans PROD across four accounts plus support accounts; that plan predates this decision and is superseded by ADR-0013.

## Consequences

- `docs/06_AWS/01_Cuentas_red_y_capacidad.md`, `03_Mapa_de_recursos_y_dependencias_por_cuenta.md` and `04_Arquitectura/05_Modelo_de_capacidad_100000_usuarios_y_carga.md` are updated to reference both layers (change log in `architecture/architecture-overview.md`).
- Terraform must be organized so account, size and replica counts are variables (follow-up ticket).
- No AWS apply is performed by this ADR.

## Evidence and validation

- Source check performed: AWS guidance pages above (search results only). Project sources cited by path and line in `architecture/architecture-overview.md`.
- Validation of Layer 1: `terraform validate` and `terraform plan` outputs `NOT_RUN` until the Terraform modules exist.
