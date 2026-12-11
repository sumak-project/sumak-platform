# ADR-0020: Temporary exception for application library findings in the n8n image

- **Record status:** `RECORDED`: `WAIVED_WITH_ADR`, temporary (not a pass)
- **Approved by:** project owner and QA reviewer (`ldalomoto`), 2026-12-11
- **Date:** 2026-12-11
- **Jira:** SCRUM-277
- **Owner:** project owner
- **Review by:** 2026-12-31, or on the next n8n release

## Context

Every deployable image is now scanned for HIGH and CRITICAL findings. With the
operating system packages patched, only `infra/images/n8n` still fails: Trivy
reports 33 findings (30 HIGH, 3 CRITICAL, 2026-12-11 database) in libraries that
n8n 2.49.9 bundles. Upstream 2.50.10 and 3.6.2, scanned unpatched on the same
day, also carry library findings, so an upgrade does not clear them.

## Decision

1. For the n8n image only, operating system findings keep blocking and library
   findings are listed in the job log without blocking.
2. Every other image blocks on both. No other image may use this exception.
3. Remove the exception when an n8n release scans clean.

## Risk and controls

The findings are real and are not assessed as unexploitable here. The n8n host
is separate from the services, uses synthetic data, runs with community
packages disabled, and has no application data of the platform.

## Alternatives

- Delete the affected libraries from the image: needs runtime tests of every
  workflow and breaks again on each upgrade.
- Upgrade to n8n 3.x now: major version, untested, and still not clean.
- Leave the gate failing: every pull request stays red and real regressions
  would be hidden.
