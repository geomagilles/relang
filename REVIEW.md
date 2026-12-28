# Pull request reviews

On the first review, examine the full PR against its base. Report all confirmed
findings together. Check related edge cases in the same pass, including failure
paths and regression coverage. Give a concrete reproduction and impact for each
defect. Separate blockers from minor findings.

On subsequent pushes, compare the last reviewed commit with the current head.
Check changed lines, affected callers and previously reported findings. Expand
the review when dependencies, the base or the change warrant it. If the last
reviewed commit is unavailable, review the full PR. Avoid repeating resolved
points unless new evidence changes the conclusion.

Group related nonblocking findings in one review. State the reviewed commit,
what was checked, which earlier findings are resolved and what remains.
A PR can be in review while final verification is pending. Flag real failures
and missing coverage. The delivery workflow checks final evidence before merge.
During pre-release development, skip migration guides and cross-version tests
unless explicitly required by the active contract. Check same-build recovery
and rejection of incompatible state where relevant.

## Configure Claude review automations

Copy the [opening prompt](development/reviews/open.md) into the PR opening
automation and the [follow-up prompt](development/reviews/push.md) into the
automation triggered by new pushes to an open PR. Repeat this step after
editing either template. Changes here do not update external automation settings.
