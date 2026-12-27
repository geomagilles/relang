# 000 — Work plan

[Scope](README.md) · [Verification](verification.md)

## Establish the starting point

- [x] Record the specification revision, implementation revision, environment and local changes.
- [x] Capture initial audit and full verification results, including unavailable checks.
- [x] Populate the language inventory and both compliance tables. Identify gaps and dependencies.

## Consolidate current behavior

- [x] Add shared positive, negative, boundary and regression cases.
- [x] Reconcile grammar, typing, bytecode, runtime and diagnostics.
- [x] Check snapshot compatibility, fresh-process recovery, evaluation order and effect counts.
- [x] Exercise the native library, interpreter and standalone compiler against JVM behavior.
- [x] Check the runner with deterministic commands, individual events, failures and restarts.
- [x] Test LSP, TextMate, VS Code and IntelliJ, including packaging and hosts.
- [x] Synchronize user documentation, validate examples and build the documentation.
- [x] Establish reproducible fast and full checks with CI coverage.

## Close the increment

- [x] Rerun affected checks and full verification. Record the exact tested inputs and remaining gaps.
- [x] Review the Definition of Done and confirm specification protection.
- [x] Refresh development records and mark Done only if all applicable criteria pass.

## Blockers

None for the current local profile. See [verification](verification.md) for the initial failures,
retests and limits. Target differences are tracked in [compliance](../../COMPLIANCE.md).
