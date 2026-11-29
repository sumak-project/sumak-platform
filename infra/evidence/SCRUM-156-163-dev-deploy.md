# SCRUM-156 / SCRUM-163 — DEV deployment handoff

Account `632080579751`, `us-east-1`, cluster `sumak-dev`, namespace `sumak-dev`.
Synthetic data only. QA and PROD were not touched.

## Resume procedure

1. Verify identity with STS (`sumak-dev` profile).
2. Reach the private API: see the `admin-access` root README.
3. Database (once): apply the `postgresql` root, open an SSM port forward to the
   endpoint on port 5432 and run `scripts/dev/bootstrap_dev_database.sh`.
4. Build, scan (`trivy image --severity HIGH,CRITICAL --exit-code 1`) and push
   each image to `sumak/dev/<service>` as `git-<sha>`.
5. `DB_HOST=<endpoint> scripts/dev/deploy_dev_service.sh identity|config <digest>`.

`postgresql` inputs: network and security group outputs of the `network`, `eks`
(cluster security group, for both services) and `bastion` stacks.

## Exceptions

- Deployment runs from an operator workstation through SSM port forwarding, not
  from the GitHub workflows: hosted runners cannot reach the private endpoint.
  The `dev` GitHub environment approval is therefore not exercised.
- Image scan ran locally with `aquasec/trivy:0.70.0`, same policy as the
  publication workflow.
- Services connect with `sslmode=require` (encrypted, server certificate not
  verified). The bootstrap used `verify-full`.
- PostgreSQL ingress is shared by both services (EKS cluster security group).

## Evidence

Recorded after execution; see the section below.
