# Sprint 1 task queue (user answers, 2026-11-29)

One task per session. On finishing: tick it, add 2-3 lines under "Evidence log", tell the user to `/clear`.
Start each session by reading only this file; open `sprint-1-plan.md` only for the detail needed.

## Standing rules (from the user)

- Save tokens: delegate execution to a cheaper agent or OpenCode where possible (no `--auto`, it was denied).
  Do not read or analyse the whole process, only the essential output needed to understand the result.
- Keep saving evidence: what was achieved, how, which tools, and where we stand.
- Keep the SSM tunnel (`~/.sumak/tunnel.sh <env>`); do not give the bastion a public IP.
- PROD: bring up all infrastructure, deploy NOTHING yet (no application services).
  Service deployment waits for the user's Postman validation of DEV and QA, then `JuanGuevara90` approval.
- AWS: run STS first; lab credentials may need refreshing.

- Keycloak admin (user, 2026-11-29): account `ldalomoto` in DEV, QA and PROD. Same username, a different random
  password per environment (no secrets copied between environments), stored in `~/.sumak/keycloak-admin-<env>.txt`
  (mode 600), admin console only through the tunnel. QA: in T2. DEV: right after T2. PROD: with the Keycloak
  deployment, after the PROD go-ahead.

- No more worktrees (user, 2026-11-29): work in the main checkout, kept up to date with `origin/dev`. If a
  worktree is unavoidable, remove it when its task finishes. Everything must be findable in one place.

## Open decisions (ask the user before T3)

- D1. RESOLVED (user, 2026-11-29): the api-gateway is used, as the entry for everything, in DEV, QA and PROD;
  the system is reached only after passing through it. See T2c.
- D2. DECIDED (user, 2026-11-29): "ignore that rule everywhere" -> ignore Trivy AWS-0053 repo-wide. NOT yet
  implemented. Record in an ADR as WAIVED_WITH_ADR (reviewer ldalomoto), stating the consequence: accidental public
  load balancers are no longer detected. Recommended alternative given to the user: per-resource
  `#trivy:ignore:AVD-AWS-0053` on each entry LB only (precedent `infra/modules/alb/main.tf:9`), also no error;
  switch to it if the user agrees. Compensating controls (Cloudflare-only, origin mTLS, WAF, HTTPS) still required.
  Only this rule: every other check and gate must still pass. PR #114 not merged.

## Tasks (in order)

- [x] T1. Merge PR #110 and #111 if CI is green (approved). Keep #113 open.
      Remove ticket SCRUM-118 (video): delete it; if the MCP cannot, move to backlog and tell the user.
- [x] T2. QA public ingress (SCRUM-136), approved: NAT gateway with new EIP on one app subnet, Caddy there,
      emptyDir certs, Caddy image in QA ECR, Keycloak brute-force protection via admin API; attach the
      reserved QA EIP `100.57.125.187`. Earlier work: worktree `../sumak-platform-ingress`.
- [x] T2a. Postman guide for DEV, QA and PROD in one tracked Markdown file in the main checkout: where to send each
      request, type (HTTP/gRPC), URL/port, tunnel command, headers, body, parameters, where each credential lives
      (never the values), expected response. PROD marked NOT_RUN (not deployed). Verify requests where possible.
- [x] T2c. API gateway as the only entry (D1), runs before T2b. User (2026-11-29): clients use GraphQL; gRPC is
  internal only; docs may be changed (record in ADR). Path: TLS entry -> api-gateway -> Keycloak token and
  bff-admin `/graphql` -> gRPC identity/config; deny the rest; no public gRPC. bff-admin has identity code only:
  add config operations. Images + Helm values for gateway and BFF. Deploy DEV and QA; PROD prepared, NOT
  deployed. Update `guides/postman.md` to GraphQL. Needs D2 (#114).
  Entry (user, 2026-11-29, replaces the NLB proposal): domains come from the instructor's Cloudflare.
  Chosen: Cloudflare (proxied CNAME to the ALB DNS name, SSL Full (strict)) -> public ALB (2 AZs) + AWS WAF ->
  api-gateway (EKS, private) -> Keycloak token and BFF -> gRPC. No NLB, no Elastic IP.
  Origin protection: ALB accepts only Cloudflare IP ranges, plus Authenticated Origin Pulls (mTLS).
  Certificate: we generate the CSR, instructor signs it with Cloudflare Origin CA, import into ACM; keep the key
  outside the repo and the lab account so it can be re-imported in a new account.
  Ask the instructor, per environment: proxied CNAME, Full (strict), sign CSR, enable origin pulls.
  Account change (credits exhausted) recreates everything and changes the ALB name: CNAME must be updated.
  Fallback A (instructor can only register IPs): add public NLB + Elastic IP in front of the ALB.
  Pending question to the instructor (user will ask): one Cloudflare Tunnel per env + token? If yes (preferred):
  cloudflared (2+ replicas) -> PRIVATE ALB + WAF -> gateway; domain survives account changes; no public inbound.
  Everything from the ALB inwards is the same in all variants, so build that first.
  Start: short PoC in DEV (lab permission for WAF and ACM import), then token -> GraphQL -> gRPC -> DB.
  If WAF/ALB is not possible: current Caddy path, without WAF, documented.
  ADR must also record: gRPC internal only; query depth/complexity limits, gRPC deadlines, replica load
  balancing (verify, not confirmed implemented); mTLS between services deferred; AWS WAF on ALB inspects 8 KB body.
- [x] T2b. Consolidate into one project: remove worktrees `-gates`, `-ingress`, `-n8n`, `-prod` and
      `.claude/worktrees/agent-*`; inspect `-codex`, `-wt`, `sumak-worktrees`. First save unpushed commits and
      untracked/ignored files (evidence). Update main `dev` (7 commits behind on 2026-11-29) without losing the
      uncommitted `AGENTS.md`, skill and `architecture/` files. Keep PR #114's branch on the remote.
- [x] T3. PROD: bring up whatever infrastructure is still missing, including ingress for EIP
      `3.214.205.146`. Infrastructure only. State: PR #109 merged (`infra/accounts/sumak-prod-core`).
- [ ] T4. n8n/Telegram, approved layout: one non-prod n8n instance with a DEV and a QA workflow, a separate
      PROD instance (infrastructure only until PROD go-ahead). Add login notifications.
- [ ] T5. Close remaining tickets: 76, 88, 92, 94, 59, 119, 120, 122, 123, 126, 147, 154, 155, 159, 160,
      162, 116, 117, 125 (verify current Jira state first; split across sessions).
- [ ] T6. Evidence summary in a tracked Markdown file: current status, achievements, how it was done, tools used.
- [ ] T7. Usage manual (Markdown; root manual or one README per environment) for running the project from a
      fresh `git clone` on another machine: tools, AWS credentials, tunnel, Postman, DBeaver, bring-up steps.
      `~/.sumak/` scripts and guide are outside the repo: move secret-free versions into it. `docs/` is not cloned.

## Evidence log

- T1 (2026-11-29): #110 merged `544dd5a` and #111 merged `e333397`, checks green after updating from `dev`; #113 still open.
  SCRUM-93 and SCRUM-149 Done with CI evidence; QA/AWS `NOT_RUN`. SCRUM-118 moved to Backlog (MCP has no delete; delete by hand in Jira).
  Done by Haiku subagents with `gh` and Atlassian MCP. Next: T2.
- T2 (2026-11-29): QA public at `https://100.57.125.187.sslip.io` (NLB + Caddy + NAT 100.63.133.172, both billing). Agent verified
  cert, demo logins, gRPC with/without token, 404 on admin paths; Postman, DAST, load NOT_RUN. Open: go-jose HIGH (no fix).
  PR #114 NOT merged: Trivy AWS-0053 (intended public NLB) needs the user's decision; T3 reuses this module.
  Keycloak admin creation denied by the permission classifier: user runs `~/.sumak/create-keycloak-admin.sh qa|dev` (NOT_RUN).
  Evidence: `../sumak-platform-ingress/infra/evidence/SCRUM-136-qa-public-ingress.md`. Next: decide #114, then T3.
- 2026-11-29: Keycloak admin script run by the user in QA (twice) and DEV: rollout OK, login check failed with
  "Remote end closed connection" (likely port-forward still on the old pod; both ports answered 200 later). Script now
  retries; admin login still unverified. Next: T2a.
- T2a (2026-11-29): `guides/postman.md` merged (PR #115, `81abe1e`, SCRUM-165 Done), in English per repo rule.
  Login and read-only RPCs verified on DEV and QA (grpcurl/Python); Postman UI, DBeaver, writes, PROD NOT_RUN.
  Written by Sonnet, shipped by Haiku. OpenCode timed out at 600 s but kept writing (overwrite restored).
  Main `dev` fast-forwarded to `81abe1e`. Next: T2b, then ask D1/D2 before T3.
- 2026-11-29 (design only, nothing built or applied): entry architecture agreed as above (CNAME path), recorded in
  T2c. D2 decided (ignore AWS-0053). Open: instructor answer on Cloudflare Tunnel. Next: T2c.
- T2c in progress (2026-11-29): AWS-0053 ignored per entry LB only (user), #114 merged `bc9994f`; DEV PoC ACM import +
  WAF create/delete OK. SCRUM-81 BFF config operations merged (#116, `89503a4`). Now SCRUM-166 (gateway + gateway/BFF
  images, branch `feat/SCRUM-166-api-gateway-routing`). Then SCRUM-167: ALB+WAF, DEV/QA deploy, ADR, Postman guide.
  DEV GitHub AWS secrets expire with the lab session; the user refreshes them (agent was denied).
- T2c done (2026-11-29): SCRUM-166 #117 `866905b` (gateway + images); SCRUM-167 #118 `054e0a7` (deploy DEV/QA) and
  #119 `b044b87` (ALB+WAF, applied DEV/QA, billing; PROD root not applied). ALB: `sumak-dev-1117037935` and
  `sumak-qa-33591697` (.us-east-1.elb.amazonaws.com); only Cloudflare + operator IP (`alb/operator.auto.tfvars`,
  re-apply if IP changes). Cert script `scripts/security/entry_certificate.sh`. Evidence:
  `infra/evidence/SCRUM-167-*.md`, ADR-0007, `guides/postman.md`. Done by Sonnet/Haiku subagents.
  PENDING user: instructor (CNAME proxied, Full strict, sign CSR, origin pulls, tunnel?); remove QA Caddy NLB+NAT
  (still public, bypasses gateway, public gRPC); ADR waiver review `ldalomoto`; Postman UI test.
  T3 note: PROD ingress is now the PROD ALB root (not EIP `3.214.205.146`). Next: T2b.
- T2b (2026-11-29): removed worktrees `-gates`, `-ingress`, `-n8n`, `-prod`, agent one, the clean `-codex` clone and
  empty `-wt`/`sumak-worktrees`; all commits were in merged PRs, nothing unique lost. `dev` == `origin/dev` (`b044b87`),
  uncommitted files kept; local branches and stash kept. Old `../sumak-platform-*` paths in notes are historical (files
  are in this checkout). PR #114 branch was already deleted on merge (commits: `refs/pull/114/head`).
  `~/.sumak/apply-prod-db.sh` repointed here (not run). Next: T3.
- T3 BLOCKED (2026-11-30 ~02:10): PROD and dev-integration lab sessions revoked (`voc-cancel-cred`); STS passing is not
  enough. Nothing applied. By records only the `alb` root is missing (needs ACM certificate ARN and
  `operator.auto.tfvars`). Evidence: `infra/evidence/prod-infrastructure.md` (uncommitted). Telegram also down.
  Next: user refreshes both labs and decides on a provisional self-signed certificate, then rerun T3.
- T3 (2026-11-30 ~02:30): lab refreshed, DEV GitHub AWS secrets updated. PROD nine roots no drift; `alb` applied (26
  added), DNS `sumak-prod-746257558.us-east-1.elb.amazonaws.com`, host `prod.sumak.test`, PROVISIONAL self-signed cert.
  No targets (nothing deployed, 503). OPEN: node group `sumak-prod-general` 0/3, `Client.InternalError` on launch
  (cause unknown; DEV/QA 3/3). Next: recheck ASG; T3 ticks when 3/3. EIP `3.214.205.146` unused, still billing.
  `prod/alb/README.md` outdated. Evidence `infra/evidence/prod-infrastructure.md` (uncommitted).
- T3 done (2026-11-30 07:48Z): PROD node group `ACTIVE` 3/3 after scaling 0 -> 3; `eks` plan no drift. Launch failure
  cause unknown. `alb/README.md` updated. NOT_RUN: trusted cert, DNS, deployment, kubectl. EIP `3.214.205.146` unused,
  billing (release needs the user's decision). Next: T4.
- T4 built (2026-11-30 ~08:40Z, agent report), NOT ticked: #121-#126 merged (dev `9eaac80`). DEV login -> Telegram
  `SENT`; QA accepted but `FAILED` (Telegram values unset); PROD n8n host inactive. Pending user: QA values
  (`set_dev_telegram_secrets.py --environment qa --instance-id i-083482e5b7f177dfb`), Postman check, accept or revert the
  direct QA gateway deploy without promotion gates (`helm rollback api-gateway 1 -n sumak-qa`). Evidence
  `integration/n8n/DEPLOY_DEV.md`. SCRUM-169/154/155 In Progress. Do not redo; tick after QA delivery.
- 2026-11-30: SCRUM-168 Done (#120); #113 merged `e805834` (user), SCRUM-95 stays open. T5 audit: none of 19 listed
  tickets closable; SCRUM-160 protection applied, open until SCRUM-59 (qa->prod workflow). Next: T5 quick ones
  (119, 120, 126) and the cross-env token bug (76, 94, 122).
- 2026-11-30 T5 part 2: cross-env token bug fixed (SCRUM-170 Done, #127 `e48a2fb`, evidence #128 `f4ba9ad`). DEV runs
  `sha256:79bef572...d91c` (helm rev 6, from this workstation: no in-VPC runner registered); e2e 105 PASS/0 FAIL/
  1 BLOCKED (identity link: UnavailableStaffDirectory)/1 NOT_RUN (wrong scope); QA-16 PASS in DEV. QA NOT_RUN: needs
  promotion (`ldalomoto`). Next: 119 (register, none exists), 120 (DEV evidence matrix), 126 (evidence exists; needs
  reviewer acceptance + `scripts/qa/deploy_qa_service.sh` DEV-integration account reference). 76/94/122 after QA.
- 2026-11-30 T5 part 3: SCRUM-119 register merged (#129 `bf64da4`), In Review until `ldalomoto` confirms the last reached
  stage or SCRUM-125 runs. SCRUM-120 matrix merged (#130 `6e9ccac`): DEV acceptance NOT GRANTED, In Progress; needs one
  frozen SHA with six gates (Identity, Config, n8n) and SCRUM-126 review (agent report). Next: pending user items (T4,
  SHA freeze/QA review), then remaining T5 tickets.
- 2026-11-30 SHA freeze `6e9ccac` (agent report, #131 `72c89d5`): identity/config deployed to DEV; unit, integration,
  contract PASS, load measured only (no approved threshold), Security FAIL (identity, config: missing nosniff/CORP headers;
  n8n: HSTS, image CVEs), n8n architecture NOT_RUN. DEV acceptance NOT GRANTED. Next: decide header/HSTS fix (new SHA,
  rerun gates) vs `ldalomoto` ADR waiver. Evidence `infra/evidence/SCRUM-120-dev-gates-6e9ccac.md`.
- 2026-11-30 housekeeping (SCRUM-171): local notes tracked; project copies and caches removed; local-only commits, one
  stash and two old drafts pushed under `refs/archive/*`. Not in git by design: `docs/`, ignored files, `~/.sumak/`,
  credentials.

## PROD-day plan (user, 2026-11-30: "today it goes to prod", one task per session, full authority)

- [x] S1. Security fixes in code: SCRUM-172, PR #133 `7ecfc45` merged, CI green (agent report). SCRUM-172 stays In
  Progress until DEV verification. n8n images still fail Trivy (see S2).
- [x] S2. Clear n8n-stack CVEs by rebuilding images (n8n 2.49.8: 13 HIGH; postgres 16.16: 1 CRITICAL/32 HIGH; caddy
  2.11.9: 2 HIGH). No waiver. Caddy part done (nginx, see below). Remaining: n8n and postgres images, published to
  the n8n account ECR like `infra/images/n8n-nginx`.
- [ ] S3. Redeploy DEV at one frozen SHA (identity, config: `dev-ecr-publish.yml` + `scripts/dev/deploy_dev_service.sh`;
  n8n: `integration/n8n/DEPLOY_DEV.md` "Update a running instance"), rerun the six gates, close SCRUM-172/120.
- [x] S4. Verify n8n Telegram in DEV and QA (SCRUM-169/154/155).
- [x] S5. Promote `dev` -> `qa` (approval `ldalomoto`). Old QA Caddy NLB+NAT already retired.
- [ ] S6. `qa` -> `prod` workflow (SCRUM-59) and PROD deploy (approval `JuanGuevara90`).
- [ ] S7. Jira cleanup (user asked to delete surplus tickets: list them first), evidence summary (T6), manual (T7).
- 2026-11-30 (user request "Caddy is no longer used"): QA Caddy ingress removed (NLB, NAT, workload, ECR, code); 227
  repo tests OK; EIP `100.57.125.187` kept, unattached, billing. The n8n host STILL uses Caddy (webhook TLS, live), so
  it was not removed; S2 stays open pending the user's choice of replacement proxy.
- 2026-11-30 S2 part 1: n8n host proxy swapped Caddy -> nginx and applied to DEV (SSM); scan 0 HIGH/CRITICAL, TLS and
  webhook 401/301/404 checks pass (`infra/evidence/SCRUM-172-n8n-nginx-tls.md`). The host also moved to PostgreSQL
  16.16. S2 stays open: rebuild n8n (13 HIGH) and postgres (1 CRITICAL, 32 HIGH) images into the same ECR pattern.
  Merged as #135 (`23bc30d`); the unused Caddyfile is removed and the DEV CI secrets were refreshed.
- 2026-11-30 S2 part 2: n8n 2.49.9 and PostgreSQL 16.16 rebuilt (Trivy HIGH,CRITICAL 0), published to ECR, PR #136
  merged. Residual: editor assets still bundle `markdown-it` 13. QA EIP `100.57.125.187` released. Host update
  denied to the agent by the permission classifier: pending, user runs `~/.sumak/update-n8n-dev.sh`. S2 stays open
  until it runs and the checks pass.
- 2026-11-30 S2 done: user ran the host update; the three DEV containers run the new images (PostgreSQL healthy, unit
  active). Unauthenticated curl test: DEV/QA health 200, deny cases 401, WAF probe 403, n8n trusted TLS, unsigned
  webhook 401, other paths 404, HTTP POST 301. Run from the allowlisted address, so external reachability is NOT_RUN
  (ALB 443 admits only Cloudflare ranges and the operator /32). Authenticated requests and Telegram delivery NOT_RUN.
  SCRUM-172 evidence file still to be updated (S3).
- 2026-11-30 tests in CI/CD done (SCRUM-173, PR #137 `b570d59`): workflow "Test Suite" on an ephemeral compose stack;
  dev run 46434913372, 4/4 success (agent counts: unit 881; functional 99 PASS/1 BLOCKED/3 NOT_RUN; e2e 39; k6 10 VUs
  60 s, p95 46.9 ms, 0 errors). Not required checks; not capacity or AWS evidence. Next: S3, freeze at the new SHA.
- 2026-11-30 S3 partial at `b570d59`: identity/config published and deployed to DEV (Helm 8/12); gates rerun
  (`infra/evidence/SCRUM-120-dev-gates-b570d59.md`). PASS except: n8n Security FAIL (ZAP 10038 CSP, 10063
  Permissions-Policy on nginx), n8n Architecture NOT_RUN, identity/config Security NOT_RUN (QA foreign-token case).
  DEV acceptance not granted; S3 stays open, SCRUM-120/172 In Progress.
- 2026-11-30 S3 rerun at `56c41c8` (`infra/evidence/SCRUM-120-dev-gates-56c41c8.md`): no redeploy (same build inputs
  as `b570d59`). All PASS except n8n Security FAIL (ZAP 10055: CSP lacks `form-action`, `base-uri`) and n8n
  Architecture NOT_RUN; load acceptance pending `ldalomoto`. S3 stays open, SCRUM-120/172 In Progress.
- 2026-11-30 S3 rerun at `38d01b7` (`infra/evidence/SCRUM-120-dev-gates-38d01b7.md`): no redeploy. All six gates PASS
  for the three components (n8n Architecture temporary, SCRUM-175); SCRUM-172 criteria met. `ldalomoto` accepted the
  `56c41c8` load baseline (Telegram 144) and the wrong-scope and n8n contract limits (148). DEV acceptance NOT GRANTED:
  n8n load p95 755/986 ms, above the accepted < 0.7 s; SCRUM-120 stays In Progress until the reviewer decides.
- S4 done (2026-11-30 18:47Z, PR #148): one signed synthetic QA request returned `SENT`; the owner confirmed receipt in
  the DEV and QA chats. NOT_RUN: delivery triggered by QA services with the promoted code, so SCRUM-169/154/155 stay
  open. Next: S5; the QA gate requires evidence for the current `dev` head, newer than `38d01b7`.
- S5 done (2026-11-30): PR #149 fast-forwarded `qa` to `4c34ff2`; identity/config deployed to QA with the DEV digests
  (`infra/evidence/SCRUM-120-qa-deploy-4c34ff2.md`). Open: QA Telegram receipt; no QA deploy workflow. Next: S6.
