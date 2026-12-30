# 073 — Inspect saved executions without effects

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§3.5](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) · [UX discussion #91](https://github.com/geomagilles/relang/issues/91)

**Requires** 072

**Inventory** [HOST, SAVE, WORK](../../LANGUAGE.md)

Expose a read-only summary of a saved execution. Keep this separate from source debugging with `--inspect` and from opening a worker for recovery.

## Acceptance

- Inspect `Running` and `Suspended` fixtures, including simultaneous blockers and an uncertain delivery. Distinguish all terminal outcomes (`Completed`, `Failed`, `Canceled`, `Panicked`). For a top-level failure show its category and ID without revealing provider payloads, messages or nested causes. A failure nested in a successful result remains `Completed`. Report build identity, revision, blockers, outstanding operations and delivery status without displaying raw values.
- Repeat inspection on a read-only copy. Compare all file contents before and after. No guest evaluation, journal repair, input consumption or provider calls may occur.
- Diagnose an incompatible build, damaged input and an inconsistent concurrent read. An interrupted write must never appear as an accepted commit.
