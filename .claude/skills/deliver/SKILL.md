---
name: deliver
description: Deliver one planned ReLang increment through implementation, verification, a pull request and automatic follow-up on Claude and other PR reviews. Use for end-to-end delivery. Use feature for implementation alone and feature-plan for planning alone.
---

# Deliver one increment

Deliver the selected behavior with reproducible evidence on the reviewed head.
Stop before merge. Follow the user's narrower stopping point when specified.
Keep the same ID, branch and PR across retries.

## Select the scope

Use the current session by default. Honor an explicit environment request and
stop on a mismatch before selecting work or writing files. Check the
[verification prerequisites](../../../CONTRIBUTING.md#verification) for the chosen
environment. Report missing prerequisites and keep affected checks open.
Environment setup or verification alone never authorizes delivery.

`$deliver next` resumes eligible work or selects the next roadmap entry. `$deliver 001`
targets that ID. A unique planned name also works.
Do not release or run baseline as a side effect of delivery.

For an explicit range such as `$deliver 005 to 012`, run single-increment deliveries
in roadmap order. Keep the requested endpoint across retries. Run standard checks
and review for each PR. Defer all native execution to the [last PR](#verify-the-final-candidate).
Continue to the next requested ID only after the preceding delivery
has cleared review and verification and its merge into the target is confirmed.
While waiting, prepare acceptance cases and scope questions for the remaining IDs
without implementing them or changing their status.

An explicit delivery request includes the Git and PR steps, review fixes, necessary
in-thread explanations and thread resolution unless the user limits them.
Honor an explicit stop at PR creation.
Automatic skill selection alone gives no authority to publish. Respect narrower requests
throughout, including in delegated work.

## Select and prepare

1. Read [AGENTS.md](../../../AGENTS.md), the [dashboard](../../../development/README.md)
   and the [roadmap](../../../development/ROADMAP.md#selection-rules). Inspect Git status,
   current branch, upstream and any related PR. Before any writes, capture the fingerprint
   with `python3 .claude/skills/spec-diff/scripts/spec_state.py`. Keep **all of specs/**
   strictly read-only, including drafts, Git index entries, scripts, symlinks and agents.
   On unexpected changes stop and report them without restoring anyone's work.
2. Resolve the actual PR base and fetch its latest reference without changing working files.
   Use `$dev-status` and the roadmap rules. Verify 000 and every prerequisite against
   dated evidence. Report unknown, ambiguous, blocked or ineligible selections without
   creating rows or starting work. Resume interrupted publication or PR review on the
   same branch and ID before selecting another entry, even if the tracker says Done.
   Recheck the live head and feedback. A completed entry needs no second implementation.
3. Use `$spec-diff` with the selected scope's full pin and the fetched target SHA.
   Read the pinned documents via `git show`. Distinguish unrelated drift from changed
   acceptance criteria. Reconcile clear in-scope changes in the future plan with their
   source revision. Report unresolved design or dependency conflicts before implementing
   affected behavior. Preserve historical pins and evidence.
4. Create or resume a dedicated branch for the increment. Check the entire diff against
   the intended base. Avoid unrelated commits, including an unmerged roadmap PR.
   Identify open PRs touching the same shared files. Coordinate ownership and integration
   order where changes overlap. If the target changes, recheck overlap and drift.
   Preserve existing edits. Never switch, merge, pull or rebase across changes to
   `specs/`, even in a clean checkout. If integrating the base would write protected
   files or index entries, report a blocker for the maintainer and continue independent
   analysis. Resume on the integrated revision with a fresh fingerprint and drift check.

## Choose the next action

After preparation, use the existing plan, diff, verification record and live PR to
find the first unmet requirement. Revalidate assumptions when inputs change.
Reuse the selected ID, pin, base and dependency evidence across skills in this
session. Always perform required protection checks and fresh remote reads.

| Current evidence | Next action |
| --- | --- |
| An open PR exists | [Resume review](#follow-the-pr-through-review) immediately. Address gaps on that branch. |
| Publication was interrupted | Compare local and remote commits and search for the PR before retrying any write. |
| Scope or tests are underspecified | Use `$feature-plan <ID>` to fill those gaps in the existing records. |
| A planned case fails or lacks focused evidence | Run the smallest check that can distinguish the expected behavior from the current behavior. |
| All planned implementation cases pass focused checks | [Update documentation for this increment](#update-documentation-for-every-increment) before [independent review](#review-the-integrated-diff) and [publication](#publish-for-review). |

## Implement one observable behavior at a time

Use `$feature-plan <ID>` to validate the existing plan. Preserve valid work.
Start `$feature <ID>` as soon as the first unblocked case has an expected result,
a nearby implementation or test to follow, and a focused command. Keep planning
and evidence in the existing increment files. Keep roadmap and dashboard in sync.

1. Choose the case that resolves the most consequential uncertainty or unblocks
   other work. Use `$test` and `$conformance` to reproduce the gap. Check that the
   test ran and failed for the expected reason. If it already passes, confirm it
   exercises the intended path, retain the evidence and move to the next gap.
2. Follow the nearest construct through the affected layers from source to
   execution and diagnostics. Make the smallest complete change for that case.
   Rerun the focused check and adjacent positive, negative and boundary cases.
   Cover each confirmed defect with a regression. Continue through the entire plan.
3. Exercise affected paths with `$durability`, `$runner` and `$tooling`.
   Include unchanged consumers. Compare uninterrupted
   execution with fresh-process recovery, including partially evaluated operands
   and repeated effects. Plan native cases now and follow [candidate timing](#verify-the-final-candidate).
4. Apply the pre-release rule in AGENTS.md to older plans and feedback. Record
   why legacy-only requests are excluded. Follow the [RFC process](../../../development/decisions/README.md#snapshot-and-runtime-compatibility-rfcs)
   for persisted formats, runtime tags or compatibility contracts. Raise unresolved
   contract decisions early and continue independent work.

For example, [025](../../../development/versions/025-transfer-boundary/README.md)
rejects an empty handle list before dispatch. A test with a populated list alone
could miss a check that only inspects values. Pair the empty case with a valid
transfer and separately verify that local restoration preserves handle identity.

Use independent implementation agents for separable work. Give each the same pin,
protection rules, expected result, disjoint files and focused command. Ask for
changed files, observed results and open risks. Assign one owner per shared file.
Keep shared records, integration, Git and publication with the coordinator.
Preserve concurrent edits. Run independent reads together and serialize work
that shares mutable build outputs or depends on an unsettled interface.

## Update documentation for every increment

Include documentation in each increment's own PR, including intermediate PRs
in an explicit range. Repeat this step if review changes the documented behavior.

1. Follow [`$docs` feature synchronization](../docs/SKILL.md#feature-synchronization).
   Update affected user guides, reference topics, CLI help, executable examples
   and READMEs to match the implemented behavior. Explain any inapplicable updates.
2. Run the affected examples against this increment and check their output and
   diagnostics. Verify links. Confirm a real Writerside build during `$verify full`
   for this PR. A placeholder task cannot establish success.
3. Record commands, revision, results and any pending checks in the increment's
   `verification.md`. Keep the increment open until required documentation checks pass.

## Review the integrated diff

Give independent read-only reviewers the same integrated diff, pin, plan and test evidence.
Assign each area to a reviewer who did not implement it. Withhold other findings
until each reports. Cover these five perspectives in parallel or successive waves.

1. Specification, language semantics and current guarantees.
2. Parser, typing, lowering, compiler, runtime and diagnostics.
3. Suspension, fresh-process restoration, native hosts and one-event runner traces.
4. LSP, TextMate, packaged editors, runnable examples and documentation.
5. Test discovery, missing cases, regressions and maintainability.

Request reproducible findings with severity, location and impact. Investigate every
finding, correct confirmed defects and repeat affected independent reviews. Run focused
checks during fixes. Review the combined changes before each push.
Record rejected findings with evidence. P0 (unsafe or unusable behavior) and P1 (incorrect
behavior or missing required evidence) must be cleared. Report unavailable independent
review as an open step. Never weaken the acceptance criteria to close a finding.

## Publish for review

1. Check scope with `$compliance <ID>` read-only. Reproduce each confirmed defect,
   add regression coverage and run affected tests. Run `$verify fast` for the integrated
   implementation. Fix known failures before pushing. Reserve full local verification
   for the [final candidate](#verify-the-final-candidate).
2. Keep the increment **In progress** until verified. Append dated focused evidence
   in `verification.md` and state which checks remain pending in the PR. A review PR
   may be open while final checks are pending. Never report it as complete.
3. Use `$commit` for scoped commits. Before each commit and at completion rerun
   `python3 .claude/skills/spec-diff/scripts/spec_state.py --expect <fingerprint>`.
   Before pushing and at completion run `python3 -B .claude/skills/spec-diff/scripts/spec_history.py <base>`
   and `git diff --exit-code <base>...HEAD -- specs/` against the fetched target.
   The [history check](../spec-diff/scripts/spec_history.py) compares ordinary commits
   with their parent and existing merges with the target revision incorporated by
   that merge. Recheck a moving base for drift.
4. Push the dedicated branch without force. Find an existing PR for this head and base
   before creating one. Follow the [PR template](../../../.github/pull_request_template.md)
   with current examples, behavior changes, verification evidence and limits.
   Verify the remote head matches the intended commit. After a partial failure inspect
   remote state before retrying. Never duplicate a PR or claim an unconfirmed push.

## Follow the PR through review

On opening, updating or resuming a PR, immediately read and follow the
[complete review procedure](references/review.md). Honor an explicit stop at
creation. Keep this loop active through fixes and evidence pushes. Require
current-head Claude review, all applicable checks and resolution of every point
before handoff. Follow the interruption and completion rules below.

## Verify the final candidate

Once the current review is complete and no implementation changes are pending,
run `$verify full` once on the integrated candidate before merge or ready-for-merge
handoff. Follow the [verification reuse rules](../verify/SKILL.md)
for later changes.

**Explicit range.** Treat native validation as a range-wide requirement. On each
intermediate PR, record deferred cases and the final ID in `verification.md` and
the PR. This deferral allows progression after standard verification and merge.
Never report deferred cases as passed. On resumption, recover cases from earlier
IDs. Run `$native` once for the combined range after the last PR clears review
and all other required checks, before handoff. Include every deferred case and
record results against that head. Skip even focused native probes until then.
An interrupted range keeps native validation pending.

**Single increment.** Use `$native` on request or to qualify native behavior.
Reserve the full suite for the reviewed, otherwise merge-ready candidate.
Earlier focused probes are allowed only to reproduce or verify a specific defect.

Never chain the native suite to fast checks or launch it speculatively during
review. If qualification exposes a defect, add a
regression, fix it, push and repeat the review loop. Recheck the affected gates
on the reviewed head using the verification reuse rules. An explicit request for
an earlier native run takes precedence. Release checks remain mandatory.

Apply the [Definition of Done](../../../AGENTS.md#definition-of-done) and
[cross-component checks](../../../development/ROADMAP.md#every-increment).
Inspect reports and artifacts. Missing, skipped, placeholder or failing required checks
keep delivery open. Fix failures, run targeted regressions and repeat affected gates.

Record commands, environment, revision, inputs, skips and results in `verification.md`.
Update LANGUAGE, both COMPLIANCE tables, changelog, roadmap and dashboard together.
Combine evidence-only edits in one commit if needed. Follow the same protected push
procedure and repeat review and inspect applicable checks on the new head. Reuse matching local
results without creating another evidence commit for the same inputs.

Finish only after two complete reads at least a minute apart show the same verified
head and base, unchanged discussion, all applicable checks passing and confirmed conflict-free
mergeability. Require Claude review of that head, no pending requested reviews or
outstanding change requests, no unresolved threads and no unaddressed feedback.
The first complete clear read after the last change starts that interval.
Reset it on new activity or a partial read. If another contributor pushes, inspect
their changes and verify the combined revision before proceeding. Never overwrite
their work.

If monitoring is interrupted or access is unavailable, report review as pending with
the PR link, last checked head and remaining items so the same loop can resume.
If someone closes or merges the PR, stop mutating it and report its actual state.
At completion repeat the protection checks. Report the ID, behavior, verification,
PR link, final commit, fixes, no-change decisions and remaining blockers. Stop before merge. For a requested range, confirm integration and refresh the target before continuing.
