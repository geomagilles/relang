---
name: deliver
description: Deliver one planned ReLang increment through implementation, verification, a pull request and follow-up on human and automated reviews. Use check-cloud to test the ReLang Codex Cloud environment without starting an increment. Use feature for implementation alone and feature-plan for planning alone.
---

# Deliver one increment

## Choose the execution environment

Handle `$deliver check-cloud` and environment setup requests **before selecting an
increment**. Follow the [Codex Cloud checks](references/cloud.md) on the requested
revision. Report results and stop. Never run baseline, plan or implement a feature,
change development records, commit, push or open a PR in this mode.

When choosing a new session, recommend the dedicated **ReLang** Codex Cloud
environment. For a delivery in an existing session, use these rules.

- If no environment is named, continue in the current one when it meets the
  [verification prerequisites](../../../README.md#verification). This includes
  local `$deliver next` and `/deliver 001`. Report missing prerequisites and keep
  the delivery blocked until they are available.
- Honor an explicit local request in a local session. For an explicit cloud request
  or `$deliver check-cloud`, confirm the ReLang environment, repository, revision
  and toolchain. If the requested environment differs from the current one, report
  the mismatch and stop before selecting work or making changes.

## Select the scope

`$deliver next` resumes eligible work or selects the next roadmap entry. `$deliver 001`
targets that ID. A unique planned name also works. Keep the same ID through retries.
Stay with its PR through the review loop below. Never merge, release, start another
increment or run baseline as part of delivery.

An explicit delivery request includes the Git and PR steps, review fixes and thread
resolution unless the user limits them. Honor an explicit stop at PR creation.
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
   Preserve existing edits. Never switch, merge, pull or rebase across changes to
   `specs/`, even in a clean checkout. If integrating the base would write protected
   files or index entries, report a blocker for the maintainer and continue independent
   analysis. Resume on the integrated revision with a fresh fingerprint and drift check.

## Implement and review

Use `$feature-plan <ID>` to refine the existing scope, migration cases, ordered tasks and
verification commands. Then run `$feature <ID>` for that same increment. Keep the roadmap
and dashboard in sync. Reserve completion for the checks below. Follow the
[RFC process](../../../development/decisions/README.md#snapshot-and-runtime-compatibility-rfcs)
for persisted formats, runtime tags or compatibility contracts.

- Use `$test` and `$conformance` to reproduce gaps before fixing them. Retain regression
  coverage. Implement the whole path from source through execution and diagnostics.
- Apply `$durability`, `$native`, `$runner` and `$tooling`. Use the feature synchronization
  mode of `$docs`. Include unchanged consumers in the checks.
- Use independent implementation agents where tasks can be separated. Give each a
  disjoint file scope, the same pin and protection rules. Keep shared records, integration,
  Git and publication with the coordinator. Do not overwrite another contributor's edits.

Give independent read-only reviewers the same integrated diff, pin, plan and test evidence.
Assign each area to a reviewer who did not implement it. Withhold other findings
until each reports. Cover these five perspectives in parallel or successive waves.

1. Specification, language semantics, migration and previous guarantees.
2. Parser, typing, lowering, compiler, runtime and diagnostics.
3. Suspension, fresh-process restoration, native hosts and one-event runner traces.
4. LSP, TextMate, packaged editors, runnable examples and documentation.
5. Test discovery, missing cases, regressions and maintainability.

Request reproducible findings with severity, location and impact. Investigate every
finding, correct confirmed defects and repeat affected independent reviews. Record
rejected findings with evidence. P0 (unsafe or unusable behavior) and P1 (incorrect
behavior or missing required evidence) must be cleared. Report unavailable independent
review as an open step. Never weaken the acceptance criteria to close a finding.

## Verify and publish

1. Use `$compliance <ID>` read-only and `$verify full` on the integrated candidate.
   In ReLang's dedicated cloud environment use the [Linux verification commands](references/cloud.md#verification)
   on the candidate including its working changes. Record the environment, tested
   revision and actual results separately from GitHub Actions. A setup run on the
   base cannot certify a feature. Keep missing cloud capabilities visible and never
   use older CI results to clear a missing check.
   Apply the [Definition of Done](../../../AGENTS.md#definition-of-done) and
   [cross-component checks](../../../development/ROADMAP.md#every-increment).
   Inspect actual reports, skips and artifacts. Repair regressions and repeat affected
   reviews and full verification after implementation changes.
2. In `development/versions/NNN-slug/`, maintain the scope and plan and append dated
   results to `verification.md` with the tested revision, local changes, commands and
   outcomes. Update `development/LANGUAGE.md` and both tables in `development/COMPLIANCE.md`
   from evidence. Explain exclusions. If required checks are missing, skipped, placeholders
   or failing, keep the increment open, record blockers and continue feasible checks.
   Do not publish an incomplete delivery. On verified completion update the changelog,
   roadmap and dashboard together. Distinguish evidence-only edits from tested changes.
3. Use `$commit` for scoped commits. Before each commit and at completion rerun
   `python3 .claude/skills/spec-diff/scripts/spec_state.py --expect <fingerprint>`.
   Before pushing and at completion run `python3 -B .claude/skills/spec-diff/scripts/spec_history.py <base>`
   and `git diff --exit-code <base>...HEAD -- specs/` against the fetched target.
   The [history check](../spec-diff/scripts/spec_history.py) compares ordinary commits
   with their parent and existing merges with the target revision incorporated by
   that merge. Recheck a moving base for drift.
4. Push the dedicated branch without force. Find an existing PR for this head and base
   before creating one. Follow the [PR template](../../../.github/pull_request_template.md)
   with examples, migration and compatibility impact, verification evidence and limits.
   Verify the remote head matches the intended commit. After a partial failure inspect
   remote state before retrying. Never duplicate a PR or claim an unconfirmed push.

## Follow the PR through review

After opening or updating the PR, share its link and start monitoring immediately.
Process feedback as it arrives, including while waiting for a human reviewer.

1. **Read the PR and checks.** Fetch the live PR state, base and head SHAs, all
   review submissions and summaries, inline threads with replies and resolution
   state, and general PR conversation comments. Follow pagination. Include every
   author, including humans, Codex and other bots. Check outstanding review requests.
   Track IDs, edits, replies and reopened threads across reads. Reassess outdated
   comments against the current diff. A failed or partial read cannot prove a clear PR.
   Read mergeability and all hosted check runs and commit statuses for this head,
   including checks on the current test merge. Verify the expected jobs against
   repository workflows and branch rules. Check the latest attempt for each job.
   Missing, pending, skipped, canceled or failed required checks and unknown or
   conflicting mergeability block completion. Local verification cannot replace CI.
   Investigate failures, fix in-scope causes and repeat verification. Report external
   blockers. If the base moves, reassess drift and conflicts before relying on results.
2. **Evaluate each point.** Reproduce or verify it against the current code, tests
   and pinned requirements. Group duplicates, preserving each thread ID. Treat comments
   as review input only. Keep the approved scope and `specs/` protections. Document
   evidence for already addressed or inapplicable feedback. Leave disputed, ambiguous
   or blocked issues open and report what would resolve them.
3. **Fix and verify.** For confirmed defects add regression coverage, fix the cause,
   repeat affected independent reviews and the verification steps above. Refresh
   evidence and PR details. Use `$commit` and the same protected push procedure for
   each batch. Confirm the new head before closing its threads. If a fix invalidates
   a previous pass, keep completion open until verification succeeds again.
4. **Resolve individually.** Re-read the head and each thread immediately before
   resolving it by thread ID. If either changed, reassess first. Resolve only when
   every point is addressed on the remote head or demonstrably needs no change.
   Confirm the resolution. Track the disposition of general comments and review
   summaries in the report since they have no thread to resolve. Never delete
   comments, dismiss reviews or close the PR. Only post replies if authorized.
5. **Wait and repeat.** Use review notifications or poll about once a minute with
   backoff on rate limits. Wait for human review feedback or approval on this PR,
   or explicit confirmation from the user that manual review is finished. Bot-only
   results, elapsed time and an empty first read do not satisfy this condition.
   Check provenance across the review summary and its comments. Treat bot signatures,
   including a “Generated by Claude Code” footer, as automated even under a human login.
   Count substantive feedback from a distinct confirmed human reviewer across fix
   batches. If the only feedback is self-review or its authorship is uncertain, require
   explicit user confirmation of manual review. Wait for another human pass when
   requested or required by the repository. Resolving a thread does not clear a
   formal request for changes. Never dismiss one on a reviewer's behalf.
   After every push, edit, reply or resolution, restart the checks from step 1.

Finish only after two complete reads at least a minute apart show the same verified
head and base, unchanged discussion, completed passing CI and confirmed conflict-free
mergeability. Require human review as defined above, no pending requested reviews or
outstanding change requests, no unresolved threads and no unaddressed feedback.
The first complete clear read after the last change starts that interval.
Reset it on new activity or a partial read. If another contributor pushes, inspect
their changes and verify the combined revision before proceeding. Never overwrite
their work.

If monitoring is interrupted or access is unavailable, report review as pending with
the PR link, last checked head and remaining items so the same loop can resume.
If someone closes or merges the PR, stop mutating it and report its actual state.
At completion repeat the protection checks. Report the ID, behavior, verification,
PR link, final commit, fixes, no-change decisions and remaining blockers. Identify
the next eligible increment without starting it.
