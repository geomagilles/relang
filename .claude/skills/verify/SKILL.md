---
name: verify
description: Run and report ReLang verification in fast, full, native, tooling, durability or named component scope. Use for checks without implementation changes.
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
- **Native**, **tooling**, **durability** or another component. Use the matching skill's verification guidance and actual module tasks. Keep the requested scope.
- **Full**. Cover every applicable root Definition of Done item. Run the Gradle build and tests, including the separate `./gradlew :relang-core:nativeBytecodeTest` task, shared corpus, restart and runner scenarios, native consumer and executable checks, LSP protocol and tokenizer suites, both editor host and packaging tests, executable examples and a real Writerside build. Check `relang-vscode` separately as an npm project. Inspect `relang-docs:buildDocs` before relying on it because it may only print instructions.

Inspect task outcomes and test reports for exclusions, skips, disabled tests, empty suites and missing prerequisites. Distinguish reused outputs from fresh runs. Check evidence matches the working revision, including local changes. Continue independent checks after failures.

Report scope, environment, commands, results, executed and skipped counts where available, artifact locations and specific blockers. Use the status definitions in the compliance skill without triggering a new audit. Never claim full success from a partial run, a placeholder, or an aggregate exit code alone.
