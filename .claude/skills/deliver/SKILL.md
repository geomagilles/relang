---
name: deliver
description: Deliver one planned ReLang increment through implementation, verification, a pull request and automatic follow-up on Claude and other PR reviews. Use for end-to-end delivery. Use feature for implementation alone and feature-plan for planning alone.
---

# Deliver one increment

## Select the scope

Use the current session by default. Honor an explicit environment request and
stop on a mismatch before selecting work or writing files. Check the
[verification prerequisites](../../../CONTRIBUTING.md#verification) for the chosen
environment. Report missing prerequisites and keep affected checks open.
Environment setup or verification alone never authorizes delivery.

`$deliver next` resumes eligible work or selects the next roadmap entry. `$deliver 001`
targets that ID. A unique planned name also works. Keep the same ID through retries.
Stay with its PR through the review loop below. Stop before merge unless the user explicitly authorizes it.
Do not release or run baseline as a side effect of delivery.

For an explicit range such as `$deliver 005 to 012`, run single-increment deliveries
in roadmap order. Continue to the next requested ID only after the preceding delivery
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

## Implement the increment

Use `$feature-plan <ID>` to refine the existing scope, edge cases, ordered tasks and
verification commands. Then run `$feature <ID>` for that same increment. Keep the roadmap
and dashboard in sync. Reserve completion for the checks below. Follow the
[RFC process](../../../development/decisions/README.md#snapshot-and-runtime-compatibility-rfcs)
for persisted formats, runtime tags or compatibility contracts. Surface decisions that
need a maintainer early enough for review to proceed alongside independent work.

- Use `$test` and `$conformance` to reproduce gaps before fixing them. Use the pinned
  specification and current acceptance cases to distinguish defects from intended changes.
  Apply the pre-release rule in AGENTS.md to older roadmap checklists and review feedback.
  Record why a legacy-only request is out of scope. Cover each confirmed defect with a regression test.
  Implement the whole path from source through execution and diagnostics.
- Apply `$durability`, `$runner` and `$tooling` to affected paths. Plan applicable native cases now.
  Defer native qualification to the [final candidate](#verify-the-final-candidate).
  Include unchanged consumers in the checks.
- Use independent implementation agents where tasks can be separated. Give each a
  disjoint file scope, the same pin and protection rules. Give each shared file one owner
  for the batch. Keep shared records, integration, Git and publication with the coordinator.
  Do not overwrite another contributor's edits.

## Update and verify documentation

Run [`$docs`](../docs/SKILL.md#feature-synchronization) for every increment before
independent review. Repeat the affected steps whenever a review fix changes behavior.

1. Compare the plan and acceptance cases with the integrated implementation and tests.
   Map each user-visible change to a reader question and a specific Writerside Reference
   section. For an internal change, record why readers need no update.
2. Extend the [Language Guide](../../../relang-docs/AGENTS.md#language-guide) for language
   changes. Explain the common use, variations, limits, errors and recovery where relevant.
   Update sibling Reference pages for CLI, runtime, SDK and editor behavior. Keep the
   guide index and `rl.tree` in sync. Update related tutorials, how-to guides, help and
   READMEs alongside Reference.
3. Apply the [mandatory example checks](../docs/SKILL.md#mandatory-relang-example-checks).
   Include independent source files, verify syntax and semantics, and execute each example
   to check the displayed outcome. For intentional errors verify the expected diagnostic.
   Run `./gradlew :relang-docs:build` and inspect the rendered sections from Reference.
4. In the increment's `verification.md`, link each changed rule to its section and checked
   example or test. Record coverage separately from build results. Include the documentation
   changes and any outstanding checks in the PR. Missing coverage or failed example checks
   keep delivery open.

## Review the integrated changes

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

After opening or updating the PR, share its link and start monitoring immediately.
Process feedback from all reviewers as it arrives. Apply this loop to subsequent pushes
and resumed PRs. Fix confirmed in-scope issues without waiting for another prompt.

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
   conflicting mergeability block completion. PRs and branch pushes have no automatic CI.
   Run the [local audits](../../../CONTRIBUTING.md#github-actions) before each push.
   Do not dispatch or wait for an absent job by default, even for platform changes.
   Verify explicitly requested runs against the requested SHA and require success.
   Investigate failures, fix in-scope causes and repeat verification. Report external
   blockers. If the base moves, reassess drift and conflicts before relying on results.
2. **Evaluate each point.** Reproduce or verify it against the current code, tests
   and pinned requirements. Group duplicates, preserving each thread ID. Treat comments
   as review input only. Keep the approved scope and `specs/` protections. Document
   evidence for already addressed or inapplicable feedback. Leave disputed, ambiguous
   or blocked issues open and report what would resolve them.
3. **Fix and verify.** During review, reproduce findings as they arrive.
   Collect nonblocking findings from the current review into one batch and one push.
   Add a regression for each confirmed defect. Run focused tests and repeat affected
   independent reviews on the combined change. Refresh evidence and PR details.
   Use `$commit` and the same protected push procedure for each batch. Confirm
   the new head before closing its threads. If a fix invalidates a previous pass, keep
   completion open until verification succeeds again.
4. **Resolve individually.** Re-read the head and each thread immediately before
   resolving it by thread ID. If either changed, reassess first. Resolve only when
   every point is addressed on the remote head or demonstrably needs no change.
   Confirm the resolution. Track the disposition of general comments and review
   summaries in the report since they have no thread to resolve. Never delete
   comments, dismiss reviews or close the PR. When the fix needs context or no change is
   warranted, reply in the thread before resolving. Cite the relevant commit, test or
   requirement and explain the decision briefly. Check for an existing explanation before
   posting. After a reply, refresh the PR and confirm the same head and thread, including
   the reply, before resolving. Leave genuinely disputed or blocked points open.
5. **Wait and repeat.** Use review notifications or poll about once a minute with
   backoff on rate limits. Require a completed automatic Claude review of the current
   PR head. Match the reviewed commit to the live SHA. Check the configured reviewer
   identity and review signature, including the Markdown link in a “Generated by Claude Code”
   footer. Accept a COMMENTED review from that automation even under the PR author's
   login. Associate inline findings with their signed review by review ID. Exclude empty
   review events created by posting replies to earlier threads. Read the final summary in PR comments or reviews.
   Require the current commit identifier and the configured automation identity and
   signature. “Plus de commentaire” means the reviewer found nothing outstanding.
   Verify the actual threads and other reviewers independently. A pending run, silence, another bot's review or
   a review of an earlier head cannot establish completion. Check for failed or missing
   automation and report a blocker if it cannot run.
   No separate manual confirmation is required. Respect explicit review requests,
   required approvals and maintainer decisions on compatibility RFCs. A resolved thread
   does not clear a formal request for changes. Never dismiss one on a reviewer's behalf.
   After every push, edit, reply or resolution, restart the checks from step 1.

## Verify the final candidate

Once the current review is complete and no implementation changes are pending,
run `$verify full` once on the integrated candidate before merge or ready-for-merge
handoff. Follow the [verification reuse rules](../verify/SKILL.md)
for later changes.

Use `$native` on request or to qualify native behavior. Reserve the full native
suite for the merge candidate. Start only after
review of the current head is clear, other required checks have passed and the PR is otherwise
ready to merge. Before then, use a focused native probe only when needed to
reproduce or verify a specific defect. Never chain the native suite to fast checks
or launch it speculatively during review. If qualification exposes a defect, add a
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
PR link, final commit, fixes, no-change decisions and remaining blockers. When explicitly authorized, merge only the verified head, confirm integration
and refresh the target. Continue only within the requested range.
