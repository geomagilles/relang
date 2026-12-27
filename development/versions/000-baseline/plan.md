# 000 — Work plan

[Scope](README.md) · [Verification](verification.md)

## Establish the starting point

- [ ] Record the specification revision, implementation revision, environment and local changes.
- [ ] Capture initial audit and full verification results, including unavailable checks.
- [ ] Populate the language inventory and both compliance tables. Identify gaps and dependencies.

## Consolidate current behavior

- [ ] Add shared positive, negative, boundary and regression cases.
- [ ] Reconcile grammar, typing, bytecode, runtime and diagnostics.
- [ ] Check snapshot compatibility, fresh-process recovery, evaluation order and effect counts.
- [ ] Exercise the native library, interpreter and standalone compiler against JVM behavior.
- [ ] Check the runner with deterministic commands, individual events, failures and restarts.
- [ ] Test LSP, TextMate, VS Code and IntelliJ, including packaging and hosts.
- [ ] Synchronize user documentation, validate examples and build the documentation.
- [ ] Establish reproducible fast and full checks with CI coverage.

## Close the increment

- [ ] Rerun affected checks and full verification. Record the exact tested inputs and remaining gaps.
- [ ] Review the Definition of Done and confirm specification protection.
- [ ] Refresh development records and mark Done only if all applicable criteria pass.

## Blockers

Unassessed. Record each blocker, its impact and the condition required to resolve it.
