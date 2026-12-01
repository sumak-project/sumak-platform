# SCRUM-167 part 1: api-gateway and bff-admin in DEV and QA

Date: 2026-11-30 (UTC). Source revision of both images:
`866905b553ca2be3e8a4a7225e36306518c1e2dd`. The deployment files are
uncommitted changes on `feat/SCRUM-167-gateway-entry-deploy`. Synthetic data only.

## Images

| Image | Digest (identical in DEV and QA) |
|---|---|
| `api-gateway` | `sha256:75bb9a8e142249106b9a0727cac25639809f12155c53a869466f961b338b104b` |
| `bff-admin` | `sha256:e3c7c93f2ce283e8bf39518b7337ac9b6a0310cbe56b6da193a65fd542b82980` |

Built once, pushed to DEV, copied to QA registry-to-registry
(`docker buildx imagetools create`).

## Applied

- Terraform `ecr-platform`, DEV `632080579751` and QA `043043557437`: 4 added,
  0 changed, 0 destroyed each; second plan without changes.
- DEV: `api-gateway` `NodePort` 30443, HTTPS; `bff-admin` `ClusterIP`, HTTP.
- QA: `api-gateway` `NodePort` 30444, HTTPS; `bff-admin` `ClusterIP`, HTTP. Caddy
  `public-ingress` (30443) unchanged.
- Headless Services `identity-svc-headless`, `config-svc-headless`; self-signed
  certificate generated in each cluster (`api-gateway-tls`).
- `identity-svc`, `config-svc`, Kafka and Keycloak were not redeployed.

First DEV `bff-admin` install failed: the injected service link
`BFF_ADMIN_PORT` overrode the application port. The failed release was removed,
the chart now defaults to `enableServiceLinks: false`, and the install passed.

## Verification (`kubectl port-forward svc/api-gateway`, both environments)

| Check | DEV | QA |
|---|---|---|
| Pods Ready, zero restarts, expected digest | PASS | PASS |
| HTTPS `/health/ready`, certificate verified (SAN `localhost`) | PASS 200 | PASS 200 |
| Plain HTTP refused | PASS | PASS |
| Anonymous and invalid-token `POST /graphql` | PASS 401 | PASS 401 |
| Demo user token through the gateway token route (internal issuer, audience `identity-svc`) | PASS 200 | PASS 200 |
| GraphQL `myAdminIdentity` (`SUPER_ADMINISTRATOR`/`GLOBAL`) | PASS | PASS |
| GraphQL `ageThresholds` | PASS (rule version 7) | PASS (rule version 3) |
| GraphQL `configuration` | PASS (1 item) | PASS (1 item) |
| Keycloak admin paths (anonymous and with token) and `master` token route | PASS 401 | PASS 401 |
| Image scan, local Trivy HIGH/CRITICAL and secrets | PASS | same digest |
| `python3 -m unittest discover -s tests`, `terraform fmt`/`validate` | PASS | PASS |

## NOT_RUN

- ALB, WAF, ASG target attachment, security group rules and NodePort
  reachability from outside the cluster (part 2).
- GraphQL mutations, denied-role user, `featureAvailability`.
- `round_robin` across more than one backend pod (one replica each).
- ECR scan findings, load, DAST and CI on this change.
- PROD: nothing prepared or applied.

## Operation

    scripts/<env>/deploy_<env>_edge.sh bff-admin sha256:<digest>
    scripts/<env>/deploy_<env>_edge.sh api-gateway sha256:<digest>

Same prerequisites as the service deployment scripts. Delete the
`api-gateway-tls` Secret and run the gateway deployment again to renew the
certificate (365 days).
