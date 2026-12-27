---
name: verify
description: Run and report ReLang verification in fast, full, native, tooling, durability or named component scope. Use for checks without implementation changes.
---

# Run reproducible verification

Use the requested scope, defaulting to full for repository-wide verification. Inspect `settings.gradle`, module build files, `./gradlew tasks --all`, npm scripts and CI. Prefer `verifyFast` or `verifyAll` only if defined and inspect their coverage. Fill gaps with available checks. Keep implementation changes outside a verification-only request.

- **Fast**. Run `./gradlew :relang-core:test` and available quick conformance and affected module tests. State omissions.
- **Native**, **tooling**, **durability** or another component. Use the matching skill's verification guidance and actual module tasks. Keep the requested scope.
- **Full**. Cover every applicable root Definition of Done item. Run the Gradle build and tests, including the separate `./gradlew :relang-core:nativeBytecodeTest` task, shared corpus, restart and runner scenarios, native consumer and executable checks, LSP protocol and tokenizer suites, both editor host and packaging tests, executable examples and a real Writerside build. Check `relang-vscode` separately as an npm project. Inspect `relang-docs:buildDocs` before relying on it because it may only print instructions.

Inspect task outcomes and test reports for exclusions, skips, disabled tests, empty suites and missing prerequisites. Distinguish reused outputs from fresh runs. Check evidence matches the working revision, including local changes. Continue independent checks after failures.

Report scope, environment, commands, results, executed and skipped counts where available, artifact locations and specific blockers. Use the status definitions in the compliance skill without triggering a new audit. Never claim full success from a partial run, a placeholder, or an aggregate exit code alone.
