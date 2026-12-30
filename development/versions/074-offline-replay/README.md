# 074 — Replay recorded executions offline

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) · [UX discussion #91](https://github.com/geomagilles/relang/issues/91)

**Requires** 055, 073

**Inventory** [WORK, SAVE, HOST, STEP](../../LANGUAGE.md)

Blocked pending a reviewed [history RFC](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs). Assess the [managed journal](../../../relang-runner/README.md#managed-journal-format) first. Its ledger retains consumed entries with original inputs and ordered publications. This tooling extension needs a complete input history. A checkpoint, a trace or replay of one pending event alone cannot establish that history.

## Acceptance

- Replay a matching recorded run with original event IDs, timestamps, replies and external decisions. Compare ordered commands, state and terminal result at each committed boundary. Report the first divergent event.
- Refuse a missing event, incomplete capture, incompatible build or corrupt history without fallback to live providers. Isolate replay from the original store and all command publishers.
- Cover a retry, an uncertain delivery, a child timeout and compensation. Verify zero external effects, including corrections and cancellation sends.
