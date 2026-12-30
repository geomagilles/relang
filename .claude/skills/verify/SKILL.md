---
name: verify
description: Run and report ReLang verification in fast, full, native, release, tooling, durability or named component scope. Use for checks without implementation changes.
---

# Run reproducible verification

Keep `specs/` strictly read-only. Use the root protection check before running builds. Isolate
checks that could write specification files. Return evidence in chat by default. When recording
results for an explicit increment or a calling implementation workflow, append dated evidence to
`development/versions/NNN-slug/verification.md` with exact revision and local changes. Preserve prior
runs and leave completion decisions to the calling workflow.

Use the current session by default. If the user names an environment, check
the session against it before any writes. Stop on a mismatch without falling
back to another machine. Local verification has no dependency on Codex Cloud.

On the dedicated ReLang Codex Cloud machine, follow the
[environment instructions](../cloud/references/cloud.md#environment) before task
discovery. Use the [cloud commands](../cloud/references/cloud.md#verification)
for the requested scope only. Run the full block once for full scope, including
working changes for a delivery candidate. Read the guide directly without
invoking the calling skill or provisioning tools.

Use the requested scope, defaulting to full for repository-wide verification. Inspect `settings.gradle`, module build files, `./gradlew tasks --all`, npm scripts and CI. Prefer `verifyFast` or `verifyAll` only if defined and inspect their coverage. Fill gaps with available checks. Keep implementation changes outside a verification-only request.

- **Fast**. Run `./gradlew --continue verifyFast` with JDK 21. If unavailable, run `./gradlew :relang-core:test`, quick conformance and affected module tests where possible. State omissions.
- **Full**. Run `./gradlew --continue verifyAll` with JDK 21, Docker and a display. Include JVM restart and step API scenarios, JVM compiler validation, both editor host and packaging tests, and a real Writerside build.
- **Native**. Use [`$native`](../native/SKILL.md) and `./gradlew --continue verifyNative` for native compilation and execution checks.
- **Release**. Run `./gradlew --continue verifyRelease` on the release candidate with JDK 21 and the matching GraalVM toolchain. Follow [`$release`](../release/SKILL.md) for release evidence.
- **Tooling**, **durability** or another component. Use the matching skill and actual module tasks. Keep the requested scope.

For increment and documentation verification, check [guide coverage](../../../relang-docs/AGENTS.md#language-guide) against each reader question in the plan. Report missing sections separately from test and build outcomes.

Inspect task outcomes and test reports for exclusions, skips, disabled tests, empty suites and missing prerequisites. Distinguish reused outputs from fresh runs. Check evidence matches the working revision, including local changes. Continue independent checks after failures.

During `$deliver`, use focused checks for intermediate fixes and fast checks for integration.
Reserve one local `verifyAll` pass for the reviewed candidate before merge or handoff.
A later change to standard suite inputs requires a new full pass on the revised candidate.
Follow the [merge candidate rules](../deliver/SKILL.md#verify-the-final-candidate)
for native qualification, including reruns after native inputs change. Explicit verification
requests retain their requested scope. Before reusing local evidence, check that the suite's source,
fixtures, build configuration, artifacts, toolchain and environment still match. Record the comparison
and rerun if it cannot be established. For example, an editor-only test edit can retain applicable
native results when native inputs match. Run the [local audits](../../../CONTRIBUTING.md#github-actions) before pushing.
PRs and branch pushes do not start CI. For a required or requested hosted check,
verify the run succeeded on the requested revision.

Report scope, environment, commands, results, executed and skipped counts where available, artifact locations and specific blockers. Use the status definitions in the compliance skill without triggering a new audit. Never claim full success from a partial run, a placeholder, or an aggregate exit code alone.
