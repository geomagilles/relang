# 072 — Trace execution events and commands

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§3.5](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations) · [UX discussion #91](https://github.com/geomagilles/relang/issues/91)

**Requires** 035, 036, 063

**Inventory** [WORK, STEP, HOST](../../LANGUAGE.md)

Expose an opt-in trace of a live execution before testing external action bindings. The cited sections constrain observation. The CLI interface is an implementation extension.

## Acceptance

- Compare a timer and two independently completed operations with tracing on and off. Show execution and event IDs, event time, command IDs in order, operation IDs, suspension reasons and terminal outcome.
- Distinguish an attempted dispatch from a committed transition. Replay a duplicate input and interrupt publication. Never show a second logical effect for a retry.
- Keep ordinary output, saved bytes and scheduling unchanged. Omit payloads, arguments and secrets by default.
