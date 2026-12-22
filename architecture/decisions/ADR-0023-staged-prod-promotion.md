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

Promote `qa` to `prod` in consecutive slices of about 70-80 files.

1. `scripts/ci/plan_prod_slices.py` walks the commits between `prod` and `qa` and cuts
   them into slices at commit boundaries (a commit is never split). Every slice head is
   a commit that is already an ancestor of `qa`; the last slice head is the `qa` tip.
   The limit is 75 files per slice; the gate rejects more than 80.
2. Each slice is a branch `promote/prod-NN` (two digits, same repository) pointing at its
   head commit, and a PR into `prod`. It is merged with a merge commit, so `prod` keeps
   the exact commits that were reviewed and tested in `qa`. No commit is rewritten.
3. `prod-promotion-gate` requires, for every slice PR: a non-draft PR from
   `promote/prod-NN`; the head is an ancestor of the current `qa` commit (GitHub compare
   API) and is not already in `prod`; at most 80 changed files; `Promotion-Commit` in the
   body naming a commit with the same tree as the current `qa` tip whose six-gate
   evidence artifact validates; and the manual `prod-promotion-approval` of the PROD
   reviewer. The stale check is kept: if `qa` moves, evidence and approval are repeated.
4. Slice 00 is the only exception. It cannot satisfy the new rule because `prod` has no
   gate yet. It changes exactly one file, `.github/workflows/prod-promotion-gate.yml`,
   byte-identical to the `qa` version (the gate checks both). It is cut from `prod`, not
   from `qa`; later slices merge cleanly because the file is identical. It needs the
   engineer's written acceptance as a documented exception and Juan's approval.
5. `qa` is frozen while slices are open: no new dev-to-qa promotion until the last slice
   is merged, otherwise every open slice needs new evidence.

## Challenge to the requested rule

The request was six-gate evidence "at that exact SHA" for every slice. That is not
feasible: most slice heads are old commits that predate the promotion workflows and
would not compile or run the gates in isolation (a slice is a partial state). Instead
the evidence is that of the whole `qa` tree, which is the state that every slice
converges to, and each slice proves it is an ancestor of that tree. The final slice
equals `qa`, so `prod` ends with exactly the tree that passed all six gates. Each slice
PR also runs the security scanning checks. The trade-off: an intermediate `prod` state
is not by itself gate-tested. It is never deployed (this repository only approves
merges), and `prod` is only meaningful at the last slice.

## Consequences

- N small reviews (about 20 to 30) instead of one 1,240-file review; each reviewer
  approval is a protected environment run.
- Merge commits stay in the history; if the engineer wants a linear `prod`, the final
  tree is the same.
- Deleting a `promote/prod-NN` branch after merge is allowed; the plan can be recomputed
  from `prod` and `qa` at any time.

## Validation

`python3 -m unittest tests.test_plan_prod_slices tests.test_prod_promotion_workflow`.
