# ADR-0023: Staged qa-to-prod promotion by slices

Proposed 2026-12-22 (user decision; awaits the instructor and the engineer) ·
[SCRUM-348](https://sumak-project.atlassian.net/browse/SCRUM-348) · Implementation: `pendiente`

## Context

`prod` is far behind `qa`: about 340 commits and 1,240 files. The instructor and the
engineer reject large pull requests, and `prod-promotion-gate` accepts only a PR whose
head is the `qa` branch at its current SHA, so the only possible PR is one with all of
those files. A promotion must still be dev, then qa, then prod, with the same reviewed
commits and without skipped gates.

## Decision

Promote `qa` to `prod` in content slices of at most 80 files (planned at 75).

1. A slice is a branch `promote/prod-NN` (two digits, same repository) made from the
   previous slice (the first from the `prod` head) plus the **qa-tree version** of a
   bounded set of paths. Content is copied from the `qa` tree, not from history, so
   every file in `prod` is byte-identical to the file that passed the gates in `qa`.
2. `scripts/ci/plan_prod_slices.py` partitions `git diff prod qa` into slices by
   dependency order: CI and build configuration, libraries, contracts, services,
   gateway and BFFs, clients, n8n, infrastructure code, operator scripts, tests,
   architecture documents, evidence records. Large areas are split by path. With
   `--build` it creates the local branches (no push). After the last slice the `prod`
   tree equals the `qa` tree. Today: 22 slices including slice 00.
3. `prod-promotion-gate` requires, for every slice PR: a non-draft PR from
   `promote/prod-NN` of this repository; 1 to 80 changed files; every changed path
   byte-identical to the current `qa` tree (a deletion must also be absent in `qa`);
   `Promotion-Commit` in the body naming a commit with the same tree as the current
   `qa` tip, whose six-gate evidence artifact validates; and the manual
   `prod-promotion-approval` of the PROD reviewer, with a re-check that `qa` did not
   advance since the evidence. The PR is merged by the PROD reviewer with a merge commit.
4. Slice 00 is the only bootstrap exception: it changes exactly
   `.github/workflows/prod-promotion-gate.yml` and `.github/workflows/qa-provenance.yml`
   (both identical to `qa`), because `prod` has no gate yet and a PR to `prod` runs the
   workflows `prod` already has, so the fix that skips the legacy provenance check
   (amendment below, SCRUM-350) must travel in slice 00 (SCRUM-352). It needs the engineer's written acceptance.
5. `qa` is frozen while slices are open; a new promotion into `qa` invalidates the
   evidence and the slices must be rebuilt.
6. Nobody except the PROD reviewer accepts or merges a PROD PR. Only the PROD
   reviewer approves the environment.

## Challenge to the requested rule

A per-slice "exact-SHA" six-gate evidence and a slice made of a prefix of the `qa`
history are both unworkable: prefixes are partial states (they do not compile, and
predate the promotion workflows), and a slice built by file area has no commit of its
own that the gates ever ran on. The evidence therefore belongs to the whole `qa` tree,
and each slice proves that its content is a subset of exactly that tree.

Trade-off, stated honestly: an intermediate `prod` state is a partial copy of a good
tree, not a gate-tested state. Mitigations: dependency order (libraries and contracts
before services and clients), the per-PR security scanning checks, no deployment from
this repository (the gate only approves a merge), and the final `prod` tree is exactly
the tested `qa` tree. The instructor and the engineer must accept this before any slice
PR is opened.

## Consequences

- About 22 reviews of at most 80 files instead of one 1,240-file review.
- Merge commits stay in `prod` history; its tree is the `qa` tree after the last slice.
- Slice branches are disposable and can be rebuilt from `prod` and `qa` at any time.

## Validation

`python3 -m unittest tests.test_plan_prod_slices tests.test_prod_promotion_workflow`.

## Amendment (SCRUM-350): legacy provenance check skipped for slices

The legacy `Release provenance` check (`qa-provenance.yml`, manifest based) contradicts the staged gate: it needs `config/release/manifest.json` (removed on `qa`) and rejects any file not declared as adapted. For heads named `promote/prod-NN` the job is skipped (a skipped job satisfies the required check) because `prod-promotion-gate.yml` already proves content identity with `qa`, six-gate evidence and approval. Every other PR to `prod` still runs the full check.
