# SCRUM-136 QA public TLS ingress evidence (2026-11-29)

Status: QA **is exposed** at `https://100.57.125.187.sslip.io` (proxy deployed with a
Let's Encrypt production certificate) and the internet checks below passed. The QA
Keycloak administrator is not created (see Blocked).

## Done

- Realm file: `bruteForceProtected` true, temporary lockout, `failureFactor` 5,
  wait 60 s up to 900 s. ConfigMap applied, Keycloak restarted (realm re-imported).
- Lockout verified with a throwaway user (created and deleted through the
  `identity-svc-admin` service account): login 200, six wrong passwords 400, then the
  correct password 400; attack detection showed 5 failures, 1 temporary lockout.
- Both demo users obtained a token (200) with the generated secret password after
  the re-import.
- Proxy image: Caddy 2.11.9 (latest release) rebuilt with `golang.org/x/net` 0.62.0,
  no file capability, `caddy validate` passes as non-root with capabilities dropped.
  Pushed as `sumak/qa/caddy@sha256:3cf39d6da27c85bb3fdf3df82fd14b04b329d3b8fc47d06022b6c40283c81932`.
- Terraform applied: `qa/ecr-platform` 2 added; `qa/public-ingress` 1 imported,
  11 added, 1 changed, 0 destroyed. NLB
  `sumak-qa-ingress-63c8c950b16267d2.elb.us-east-1.amazonaws.com` on
  `100.57.125.187`; NAT egress address `100.63.133.172`. NAT gateway and
  NLB are billing.

## Blocked

- Creating the QA Keycloak bootstrap administrator (requested for the user) was denied
  by the Claude Code permission classifier ("Unauthorized Access"). The whole command
  was refused: no secret, credentials file or manifest change was made. Not retried.
- Master realm brute-force protection: `NOT_RUN` (no administrator).

## Open findings (nothing ignored)

- `trivy config`: 1 HIGH, AWS-0053 (public load balancer; the exposure is the approved
  purpose). Kubernetes manifest and Dockerfile: no HIGH/CRITICAL (Dockerfile scanned
  before the rebuild stage was added).
- `trivy image`: 1 HIGH, `go-jose/v3` 3.0.5 CVE-2026-116587, no fix. The module is
  linked through `smallstep/certificates`; this configuration uses neither
  `acme_server` nor `pki`/internal issuance, so it is judged unreachable from the
  configuration. Not verified with reachability tooling.

## Design notes

- Zone: logical key `us-east-1c`, physical `us-east-1a`. NLB, NAT gateway, the
  application subnet with egress and the proxy node share it. Targets in other zones
  stay unused, so ingress depends on that zone and one proxy replica.
- The default route gives internet egress to everything in that application subnet
  (its node and all pods on it). The bastion is in another subnet.
- Cost: the NAT gateway is billed per hour plus per GB, the NLB per hour plus
  capacity units, and public IPv4 addresses per hour. Remove them when QA is idle,
  keeping the reserved EIP (`prevent_destroy`; a full destroy of the root is refused).

## Deployment and internet checks

- Proxy deployed by `sed` of the three placeholders and `kubectl apply`: staging CA
  first (certificate obtained after one retried ACME timeout), then production CA.
- Certificate: issuer Let's Encrypt YE2, SAN `100.57.125.187.sslip.io`, verify
  return code 0, expires 2027-02-27.
- Target health: the `us-east-1a` node healthy, the other two `unused` (expected).
- Token via the public endpoint: both demo users 200, issuer unchanged
  (`http://keycloak.sumak-qa.svc.cluster.local:8080/realms/sumak-qa`).
- gRPC `MyAdminIdentity` and `AgeThresholds`: no token `UNAUTHENTICATED`; with token
  OK. Service pods were not restarted after the realm re-import, so they accept the
  new signing keys.
- 404: `/`, admin console, master realm and its token endpoint, realm root, discovery,
  actuator health, `/health/ready`, `/metrics`, GET on the token path, path traversal.
- gRPC reflection not served. On the public address only 443 answered; 30443, 80,
  8080 and 9090 did not.
- NodePort: node security group admits 30443 only from the NLB security group (plus its
  existing self-referencing rule); nodes have no public address.

## Operations

- Demo users are restored automatically: every new Keycloak pod starts with an empty
  database and `--import-realm` re-creates the realm, fixed user IDs and passwords from
  `keycloak-secrets`. Users created at runtime are lost. After editing the realm file,
  re-run `scripts/qa/deploy_qa_platform.sh` (or re-apply the ConfigMap) and restart
  Keycloak.
- Each proxy pod restart requests a new certificate (production CA rate limits).
- Anyone can trigger the temporary lockout of a known demo user name.
- The public token endpoint also accepts `identity-svc-admin` client credentials;
  they rest on the random client secret (realm brute-force protection covers users).

## NOT_RUN

Postman walkthrough, master realm protection, DAST, load, denied-role user, GraphQL.


## Removal (2026-11-30)

Replaced by the ALB entry (SCRUM-167, ADR-0007); removal requested by the user.

- Before: gateway targets 3/3 healthy; every `sumak-qa` pod image came from ECR.
- Deleted: `public-ingress` ConfigMap, Deployment and Service; Terraform apply
  `0 added, 0 changed, 11 destroyed` (NLB, listener, target group, NAT gateway and
  its address, route, security group and rules, ASG attachment); ECR
  `sumak/qa/caddy` with its images (2 destroyed).
- Kept: reserved address `100.57.125.187`, removed from state, unattached (billing).
- After: no NAT gateway; only the `sumak-qa` ALB; it answers 401 without a token;
  application pods Running. Login, Postman and load: NOT_RUN.
