---
name: deliver
description: Deliver one planned ReLang increment through implementation, verification, a pull request and automatic follow-up on Claude and other PR reviews. Use for end-to-end delivery. Use feature for implementation alone and feature-plan for planning alone.
---

# Deliver one increment

Deliver the selected behavior with reproducible evidence on the reviewed head.
Stop before merge unless the user explicitly authorizes it. Honor narrower stops.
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
and review for each PR. Before implementation check the whole range against
the [native acceptance rules](#native-qualification) and flag incompatible prerequisites.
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
| An after-merge hold has lifted | [Resume qualification](#native-qualification) on its merged revision, independently of the next PR. |
| An open PR exists | [Resume review](#follow-the-pr-through-review) immediately. Address gaps on that branch. |
| Publication was interrupted | Compare local and remote commits and search for the PR before retrying any write. |
| Plan is incomplete or stale | Apply the [readiness check](../feature-plan/SKILL.md#implementation-readiness) before starting or resuming implementation. |
| A case lacks applicable focused evidence | [Coordinate implementation](#coordinate-implementation) for the next unblocked case. |
| All currently due cases pass | [Update documentation](#update-documentation-for-every-increment), [review](#review-the-integrated-diff) and [publish](#publish-for-review). |

## Coordinate implementation

Confirm [implementation readiness](../feature-plan/SKILL.md#implementation-readiness)
for the selected ID. Use `$feature-plan` to fill gaps. Give `$feature` the pin,
approved scope, prior evidence and ordered cases. Let it own the
[implementation loop](../feature/SKILL.md#implement-and-test-each-case).
Track uncovered cases and blocked decisions. Apply the pre-release rule to older
plans and review feedback, explaining exclusions. Escalate unresolved RFCs early.
Maintain `plan.md` and dated `verification.md` for the ID. Keep the roadmap and dashboard synchronized.

Use independent implementation agents for separable work. Give each the same pin,
protection rules, expected result, disjoint files and focused command. Ask for
changed files, observed results and open risks. Assign one owner per shared file.
Keep shared records, integration, Git and publication with the coordinator.
Preserve concurrent edits. Run independent reads together and serialize work
that shares mutable build outputs or depends on an unsettled interface.

## Update documentation for every increment

For every PR, including intermediate IDs, give [`$docs`](../docs/SKILL.md#feature-synchronization)
the changed behavior and examples from `$feature`. Require updated user documentation,
examples and affected READMEs or justified exclusions. Check example and link
results. Reuse matching evidence and revisit only affected pages after review fixes.
Record results and pending checks in the increment's `verification.md`. Require
the real Writerside result from `$verify full` before completion.

## Review the integrated diff

Give independent read-only reviewers the same integrated diff, pin, plan and test evidence.
Assign each area to a reviewer who did not implement it. Withhold other findings
until each reports. Cover these five perspectives in parallel or successive waves.

1. Specification, language semantics and current guarantees.
2. Parser, typing, lowering, compiler, runtime and diagnostics.
3. Suspension, fresh-process restoration, native hosts and one-event runner traces.
4. LSP, TextMate, packaged editors, runnable examples and documentation. Review [Language Guide coverage](../../../relang-docs/AGENTS.md#language-guide) against each user-visible acceptance case, including navigation, examples and host restrictions.
5. Test discovery, missing cases, regressions and maintainability.

Request reproducible findings with severity, location and impact. Investigate every
finding, correct confirmed defects and repeat affected independent reviews. Run focused
checks during fixes.
Record rejected findings with evidence. P0 (unsafe or unusable behavior) and P1 (incorrect
behavior or missing required evidence) must be cleared. If any perspective is unavailable,
record the gap. After the other publication checks, only a draft explicitly
listing missing reviews may be opened. Require independent coverage of all five perspectives
and affected rechecks before requesting review, marking ready for review,
declaring completion or handing off for merge. Preserve a user-requested draft.
Never weaken acceptance criteria to close a finding.

## Publish for review

For initial publication, run `$verify fast` on the integrated implementation.
Give `$compliance <ID>` the results and focused evidence. Route missing checks
to `$verify` at the appropriate stage. Send confirmed defects to `$feature` for
regression coverage and fixes. Repeat affected checks and independent reviews.
Clear known failures before pushing. Keep the increment **In progress** and
list pending final checks in the PR and dated `verification.md`.

Use the [protected push procedure](#protected-push) for every push.
For subsequent batches, apply [verification reuse](../verify/SKILL.md#coordinate-delivery-checks)
and refresh only affected compliance findings. Reassess the whole scope if it changes.

## Protected push

1. Review the combined diff and run the [local audits](../../../CONTRIBUTING.md#github-actions).
2. Use `$commit` for scoped commits. Before each commit and at completion rerun
   `python3 .claude/skills/spec-diff/scripts/spec_state.py --expect <fingerprint>`.
   Before pushing and at completion run `python3 -B .claude/skills/spec-diff/scripts/spec_history.py <base>`
   and `git diff --exit-code <base>...HEAD -- specs/` against the fetched target.
   The [history check](../spec-diff/scripts/spec_history.py) compares ordinary commits
   with their parent and existing merges with the target revision incorporated by
   that merge. Recheck a moving base for drift.
3. Push the dedicated branch without force. Find an existing PR for this head and base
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
handoff. Follow the [verification reuse rules](../verify/SKILL.md#validate-and-report-evidence)
for later changes.

### Native qualification

**Execution holds take precedence.** [Recover pending cases](../verify/SKILL.md#find-pending-native-cases)
on every delivery, including `$deliver next`. Keep held cases UNVERIFIED on
the dashboard. They block an ID only if its own acceptance or a prerequisite
requires that evidence. Otherwise proceed through review, standard verification
and handoff, including for the endpoint. Never run a suite that would execute
held cases. Carry inseparable native checks forward with the hold.

**Explicit range.** Implement native tests with each increment. Classify cases
against the pinned contract, accepted decisions and acceptance criteria.

- If an intermediate ID requires native execution to prove acceptance or satisfy
  a dependency, report the conflict before starting that ID. Keep it blocked and
  its dependents ineligible. Propose a range ending at that ID. Never silently
  split the range, run early or waive required evidence.
- Otherwise record each deferred case, originating ID, command and final ID in
  the increment's `verification.md` and PR as UNVERIFIED. Before each intermediate
  handoff, link those records under pending native qualification on the
  [dashboard](../../../development/README.md). The increment can be
  Done after all its own gates pass. Confirm integration before using it as a
  dependency. Keep cumulative qualification pending across interruptions.
- For eligible cases, run `$native` once on the combined
  candidate after the final PR clears review and all other required checks.
  Defer even focused native probes until then. Check every eligible case ran.
  Record results by originating ID and tested SHA in the final increment.
  For a failure, keep merged IDs Done and preserve their historical evidence.
  Record the originating ID and failure in the final increment's `plan.md`,
  `verification.md` and the dashboard. Fix it on that final PR within range
  scope. Keep the final ID In progress and block handoff until requalification
  passes. Leave unrelated prerequisite checks intact.

**After-merge holds.** Before selecting new work, recover the last recorded
stage from the dashboard and linked results. Keep this obligation separate from
unrelated PRs. Independent work may proceed in isolation under repository
protections. Wait if qualification is a prerequisite or isolation is unavailable.
Continue monitoring open PRs.

1. For the initial run, pin the exact target SHA that completed the required
   integrations. Recover it from merge history after interruption. If ambiguous,
   report the missing evidence. For 026–036, let 027 proceed and hand off 036
   on their own gates. After all eleven merges, run the combined native checks
   on that merged revision, including the installed wheel and external consumer.
2. Record results by case, originating ID and SHA. Retry infrastructure failures
   on the same inputs. For a confirmed defect, preserve the original failure and
   fix it with regression coverage on a dedicated follow-up PR. Requalify all
   affected cases on its reviewed candidate after other checks pass. Record both
   the failing and corrected SHAs. On resumption, continue the fix or recheck
   the corrected candidate. Repeat if inputs change.
3. Clear passing initial cases with recorded evidence. Keep failed cases pending
   until the verified fix is integrated and its tested inputs still match.
   Recheck changed inputs on the integrated revision. Preserve merged IDs and
   closed PRs. A later release pass alone cannot close this obligation.
   Use a follow-up branch for record updates. No hold grants merge authority.

**Changed ranges.** If shortening or abandoning a range makes a trigger
unreachable, report the affected cases and ask the user to replace the trigger
or lift the hold. Keep it in force pending an answer. Record the decision on
the dashboard with the affected IDs and follow the revised timing.

Only for cases without an after-merge obligation, reassign eligible pending
cases to the new endpoint
on the dashboard. If the range stops or the endpoint is already merged, retain
the links for the next eligible delivery or release verification. A subsequent
single delivery includes only eligible cases at its reviewed candidate. A new range
carries them to its endpoint. Remove pending entries only after recording passing
evidence by case and revision. Never rewrite a merged increment's original result.

**Single increment.** Use `$native` on request or to qualify native behavior.
Reserve the full suite for the reviewed, otherwise merge-ready candidate.
Earlier focused probes are allowed only to reproduce or verify a specific defect.

Never chain the native suite to fast checks or launch it speculatively during
review. If pre-merge qualification exposes a defect, add a
regression, fix it, push and repeat the review loop. Recheck the affected gates
on the reviewed head using the verification reuse rules. An explicit request for
an earlier native run takes precedence. Release checks remain mandatory.

### Complete the increment

Require all [independent reviews](#review-the-integrated-diff), the
[Definition of Done](../../../AGENTS.md#definition-of-done) and
[cross-component checks](../../../development/ROADMAP.md#every-increment).
Inspect reports and artifacts. Missing, skipped, placeholder or failing required checks
keep delivery open. Fix failures, run targeted regressions and repeat affected gates.

Refresh affected `$compliance` findings with final evidence before updating records.
Record commands, environment, revision, inputs, skips and results in `verification.md`.
Update LANGUAGE, both COMPLIANCE tables, changelog, roadmap and dashboard together.
Combine evidence-only edits in one commit if needed. Follow the [protected push procedure](#protected-push).
Repeat review and inspect applicable checks on the new head. Reuse matching local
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
PR link, final commit, fixes, no-change decisions and remaining blockers.

Only with explicit user authorization, merge the verified head using an
expected-head SHA guard. If the head or base changes, repeat the affected
checks and review first. Confirm integration and refresh the target before
continuing within the requested range.
