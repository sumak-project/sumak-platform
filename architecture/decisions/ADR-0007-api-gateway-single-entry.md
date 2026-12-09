# ADR-0007: api-gateway as the Single Public Entry behind ALB and AWS WAF

- **Record status:** `RECORDED`
- **Decision approval:** PR review `PENDING`
- **Waiver:** AWS-0053 `WAIVED_WITH_ADR`, per resource, reviewer `ldalomoto`
- **Decision date:** 2026-11-29
- **Jira:** SCRUM-167
- **Decision owner:** SUMAK platform architecture
- **Runtime evidence:** `infra/evidence/SCRUM-167-entry-alb-waf.md`

## Context

Clients need one HTTPS entry per environment. The instructor operates the
Cloudflare zone. The Learner Lab does not allow new IAM roles, so no AWS Load
Balancer Controller is installed.

## Decision

```text
client -> Cloudflare (instructor, proxied CNAME, SSL Full strict)
       -> public ALB, 3 public subnets, AWS WAF
       -> api-gateway HTTPS NodePort on the private EKS nodes
       -> Keycloak (token route) | bff-admin (POST /graphql) -> gRPC services
```

- No NLB and no Elastic IP in this path.
- Clients use **GraphQL** (and the token route). **gRPC is internal only.**
- Terraform (`infra/modules/alb`, one `alb` root per environment) manages the
  ALB, an instance target group attached to the node Auto Scaling group, the
  security group rules and the web ACL. NodePorts: DEV 30443, QA 30444, PROD
  30445 (proposed).
- Listener: HTTPS 443 only, `ELBSecurityPolicy-TLS13-1-2-2021-06`. ALB to node
  is HTTPS to the gateway self-signed certificate, which the ALB does not verify.
- The certificate is imported into ACM by
  `scripts/security/entry_certificate.sh`; the private key is never in Terraform
  state. Today it is a provisional self-signed certificate for
  `<env>.sumak.test`. The same script creates the CSR for a Cloudflare Origin CA
  certificate and imports the signed result.
- ALB ingress: pinned Cloudflare IPv4 ranges, plus `operator_ingress_cidrs`
  (empty by default, supplied untracked). The ALB can only reach the nodes on
  the NodePort.

## AWS-0053 waiver

The entry load balancer must be public. AWS-0053 is ignored only by
`#trivy:ignore:AVD-AWS-0053` on the entry balancer resources
(`infra/modules/alb`, and the QA `infra/modules/public-ingress` NLB), never
repository-wide. `tests/test_trivy_suppression_boundaries.py` enforces this.

## Compensating controls

| Control | State |
|---|---|
| Ingress limited to Cloudflare and operator ranges | Active |
| TLS 1.3 policy, single HTTPS listener | Active |
| WAF: AWS common and known bad inputs rule sets | Active in DEV and QA |
| WAF rate limit, 1000 requests per 5 minutes per client | Configured; blocking under load `NOT_RUN` |
| Gateway route allowlist and token validation; BFF token validation; service authorization | Active |
| Body 64 KiB, GraphQL depth 8, complexity 2000, introspection off | Active in gateway/BFF |
| gRPC deadlines: queries 2 s, commands 5 s | Configured |
| Cloudflare proxy, DDoS protection and SSL Full (strict) | **Not active** |
| Cloudflare Authenticated Origin Pulls (ALB mTLS) | **Not active**; variable disabled, `NOT_RUN` |
| Publicly trusted or Origin CA certificate | **Not active** |
| WAF logging and ALB access logs | **Not active** |

## Limits and residual risks

- Cloudflare ranges are shared by all Cloudflare customers. Until origin pulls
  are enabled, another Cloudflare account could proxy to the ALB, bypassing the
  instructor's zone settings. Global origin pulls use a certificate shared by all
  zones; only a zone or hostname certificate proves the instructor's zone.
- The rate limit uses `CF-Connecting-IP` only for connections from Cloudflare
  ranges and the connection address otherwise. A Cloudflare request without the
  header is not counted.
- An ALB web ACL inspects only the **first 8 KB of the body**. The common rule
  set blocks bodies over 8 KB (`SizeRestrictions_BODY`), so the effective public
  body limit is 8 KB, below the 64 KiB of the gateway and BFF. Raising it needs
  a reviewed rule override and leaves the remainder uninspected.
- Gateway `/health`, `/health/*` and `/version` are anonymous and reachable
  through the ALB.
- The ALB, WAF and gateway do not limit failed logins per user; Keycloak brute
  force protection and the WAF rate limit apply.
- **mTLS between services is deferred.** BFF to services is plaintext gRPC and
  carries the user token inside the cluster. BFF to Keycloak key set and gateway
  to BFF are plain HTTP inside the cluster.
- gRPC `round_robin` is implemented in the BFF over headless Services, but
  distribution across multiple replicas is **unverified** (one replica each).
  DNS is re-resolved only when connections fail or close, so new pods may receive
  no calls until then.
- One api-gateway replica per environment: the entry is not highly available even
  though the ALB spans three zones.
- Operator addresses are stored in the encrypted Terraform state.

## Operations

- **Account change:** a recreated account or ALB gets a new DNS name. The
  Cloudflare CNAME must be updated, the certificate imported again and
  `certificate_arn` changed.
- Cloudflare range changes: update `infra/modules/alb/cloudflare.tf` and its
  test, then apply.
- Origin pulls: upload the CA bundle to S3, set `origin_pull_trust_store`,
  apply. Direct operator requests without a client certificate then fail.
- Deletion protection must be disabled deliberately before teardown.

## Amendment 2026-11-30: DNS-only public hostname

- **Decision approval:** project owner direction ("use the domain as it is");
  PR review `PENDING`. The AWS-0107 ignores in `infra/modules/alb/public.tf` are
  recorded here and are not a reviewer waiver.
- The instructor registered the QA hostname as a **DNS-only** CNAME to the ALB,
  and the project adapts to it instead of requesting zone changes.
- `public_ingress = true` (QA only; default `false`) admits any IPv4 client on
  443 and on 80. Port 80 only redirects to HTTPS.
- The certificate is issued by Let's Encrypt through HTTP-01 with
  `scripts/security/entry_certificate_acme.sh <env> <hostname>`: a temporary
  port 80 fixed-response rule answers the challenge, then the certificate is
  imported into ACM. The first switch from the provisional self-signed
  certificate needs a new ARN and a Terraform apply (ACM rejects that
  re-import); later renewals re-import into the same ARN. It expires after 90
  days and renewal is manual.
- Residual risk: no Cloudflare proxy or DDoS protection in front of the entry.
  WAF managed rules and rate limit, the gateway route allowlist and token
  validation remain. The token route and `/health` are reachable by anyone.
- PROD keeps `public_ingress = false` until its hostname is requested and the
  change is reviewed.

## Pending

- Instructor: CNAME, SSL mode, Origin CA certificate, origin pulls.
- If the instructor can register only IP addresses, a CNAME to the ALB is not
  possible. Options, none approved: an NLB with Elastic IPs in front of the ALB,
  or a Cloudflare Tunnel (preferred if offered; it would remove the public
  origin).
- The QA Caddy NLB path (SCRUM-136, gRPC and token, no WAF) was removed on
  2026-11-30: NLB, NAT gateway, proxy workload and its image repository.
- PROD: root prepared for review only; nothing applied.

## Options considered

1. **ALB with AWS WAF to a NodePort** — selected.
2. NLB pass-through to an in-cluster proxy (SCRUM-136) — rejected as the target:
   no managed WAF.
3. AWS Load Balancer Controller ingress — rejected: requires IAM resources.
4. Amazon API Gateway — not adopted (see ADR-0001).
