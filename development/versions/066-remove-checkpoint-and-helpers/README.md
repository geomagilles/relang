# 066 — Remove `checkpoint`, `resolved(value)` and `pending()`

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `3195b864788809ef6384afd13fcf26a0c424f2ac`

[§6.1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#61-effect-boundary) covers handles created by operations. Retiring the two implementation helpers here is a project decision.

**Requires** 063

**Inventory** [SRC, HANDLE, WORK, STEP, SAVE, DIAG, EDIT](../../LANGUAGE.md)

## Acceptance

- Remove the `checkpoint` statement and release the keyword. Reject unbound `checkpoint` and `checkpoint;` at the identifier. Accept `let checkpoint = 1; checkpoint` in a function body.
- Remove both built-ins from source resolution and execution. Report an unknown function at each unbound call in `resolved(1)` and `pending()`. Keep both names available for ordinary user declarations.
- Replace synthetic handles in existing examples and positive fixtures. For example, observe an unresolved `timer(5s)`, suspend, deliver its firing once and inspect the same handle through an alias. A second await returns immediately without another command.
- Preserve successful, failed and pending observations, evaluation order and recovery coverage. Keep `isResolved()` and internal runtime state operations available.
- Remove built-in completions, signatures, snippets and documentation from all hosts. [059](../059-source-migration/README.md) repeats the regression checks during final migration.

Preserve automatic checkpointing at durable boundaries under [§9.1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries). A crash after commit must resume from the saved continuation without replaying the consumed event. Keep the existing wire layouts. Reserve the ReLang-step/6 resume-point boolean (always false for new programs) and the contract 08 CHECKPOINT lifecycle. Reject inconsistent manual resume points before effects. New programs never produce manual stops. The explicit checkpoint rule in RFC 007 therefore has no reachable manual stop in 013. Keep retries of blocked transitions separate. Removing either field requires a reviewed format decision.
