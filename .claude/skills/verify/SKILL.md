---
name: verify
description: Run and report ReLang verification in fast, full, native, release, tooling, durability or named component scope. Use for checks without implementation changes.
---

# Run reproducible verification

## Select the scope and environment

Keep `specs/` strictly read-only. Use the root protection check before running builds. Isolate
checks that could write specification files. Return evidence in chat by default. When recording
results for an explicit increment or a calling implementation workflow, append dated evidence to
`development/versions/NNN-slug/verification.md` with exact revision and local changes. Preserve prior
runs and leave completion decisions to the calling workflow.

For increment and documentation verification, check [guide coverage](../../../relang-docs/AGENTS.md#language-guide) against each reader question in the plan. Report missing sections separately from test and build outcomes.

Use the current session by default. If the user names an environment, check
the session against it before any writes. Stop on a mismatch without falling
back to another machine. Local verification has no dependency on Codex Cloud.

On the dedicated ReLang Codex Cloud machine, follow the
[environment instructions](../cloud/references/cloud.md#environment) before task
discovery. Use the [cloud commands](../cloud/references/cloud.md#verification)
for the requested scope only. Run the full block once for full scope, including
working changes for a delivery candidate. Read the guide directly without
invoking the calling skill or provisioning tools.

## Run the requested checks

Default to full for repository-wide verification. For a named case or component,
select the smallest task that exercises it. Confirm task coverage in `settings.gradle`,
module builds, `./gradlew tasks --all`, npm scripts and CI. Check aggregate tasks
exist and fill coverage gaps with available checks. Leave implementation unchanged.

- **Fast**. Run `./gradlew --continue verifyFast` with JDK 21. If unavailable, run `./gradlew :relang-core:test`, quick conformance and affected module tests where possible. State omissions.
- **Full**. Run `./gradlew --continue verifyAll` with JDK 21, Docker and a display. Include JVM restart and step API scenarios, JVM compiler validation, both editor host and packaging tests, and a real Writerside build.
- **Native**. Use [`$native`](../native/SKILL.md) and `./gradlew --continue verifyNative` for native compilation and execution checks.
- **Release**. Check [execution holds](#find-pending-native-cases) first. When eligible, run `./gradlew --continue verifyRelease` on the release candidate with JDK 21 and the matching GraalVM toolchain. Apply the [release evidence rules](#release-evidence).
- **Documentation**. Use `./gradlew --continue verifyDocs` for examples and Writerside. For the site alone use `:relang-docs:buildDocs` and inspect the rendered output.
- **Tooling**, **durability** or another component. Use the matching skill and actual module tasks. Keep the requested scope.

### Find pending native cases

For delivery and release checks, reconcile the [dashboard](../../../development/README.md)
with explicit deferrals in Done increments' `development/versions/*/verification.md`
and `development/COMPLIANCE.md`. Include missing entries even if the dashboard
has no list. Exclude cases meeting their specific closure rules. An out-of-scope
run alone creates no obligation.

Return each outstanding case, originating ID, record link and timing constraint.
The delivery or release owner adds missing links at the next authorized dashboard
update. Read-only calls report them in chat. Honor explicit deferrals such as
026's installed wheel and external consumer after eleven merges. If the trigger
cannot be confirmed, keep the case pending and report the missing evidence.
Apply the [hold recovery rules](../deliver/SKILL.md#native-qualification) for
unreachable triggers, initial post-merge runs and corrected revisions.

### Release evidence

Check [all pending native cases](#find-pending-native-cases)
against local or CI reports for the exact release revision. Require a passing
result for each case, including cases outside the aggregate. During verification,
run eligible uncovered cases separately. Respect outstanding execution holds
before launching any suite that would exercise those cases. Report case-level results to the release owner.
Missing or failed cases and unresolved post-merge obligations block readiness.
Release evidence can also serve as initial or corrective evidence only if it meets
the same revision, coverage and integration requirements in the hold recovery
rules. Leave dashboard updates to the owner.

## Coordinate delivery checks

During `$deliver`, follow the [candidate rules](../deliver/SKILL.md#verify-the-final-candidate).

| Stage | Checks |
| --- | --- |
| Implementation or review fix | Reproduce the case and run affected regressions. |
| Initial integrated implementation | Run fast verification. |
| Review batch | Rerun affected checks. Refresh fast verification when its inputs change or equivalence is uncertain. |
| Documentation or evidence only | Check changed links and examples as applicable. Preserve matching suite results. A changed Writerside input invalidates full verification. |
| Reviewed candidate for each PR | Run full verification once, including a real Writerside build. |
| Native scope | Apply [delivery timing](../deliver/SKILL.md#native-qualification) before any probe or suite. |

Every push still requires [protected push checks](../deliver/SKILL.md#protected-push).

Keep explicit verification requests within their requested scope.
A later change to standard suite inputs requires a new full pass on the revised candidate.
Recheck native qualification after native inputs change on the eligible candidate.

## Validate and report evidence

Before reusing local evidence, check that the suite's source,
fixtures, build configuration, artifacts, toolchain and environment still match. Record the comparison
and rerun if it cannot be established. For example, an editor-only test edit can retain applicable
native results when native inputs match.
PRs and branch pushes do not start CI. For a required or requested hosted check,
verify the run succeeded on the requested revision.

Inspect task outcomes, reports and artifacts. Check discovery, exclusions, skipped
or disabled tests, empty suites and missing prerequisites. Continue independent
checks after failures. Distinguish fresh runs from reused outputs. A successful
aggregate exit or placeholder cannot establish full coverage.

Report the revision and local changes, environment, scope and commands. For each
check give its [evidence status](../compliance/SKILL.md#evidence-statuses),
executed and skipped counts where available, artifact location and any blocker.
For a failure include the smallest reproducing command. When called by an audit,
return evidence in chat without writing records or starting another audit.
