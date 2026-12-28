# 038 — Reconcile uncertain external outcomes

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5`

[§3.3](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#33-resume) · [§9.1](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) · [§9.3](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#93-policy-visibility) · [§9.4](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#94-runtime-diagnostics)

**Requires** 037, 040

**Inventory** [WORK, HOST, JOIN, SAVE](../../LANGUAGE.md)

## Acceptance

- Start two authorized attempts on distinct operations, then lose both provider replies before recording either result. Record a timer winner while `Suspended(OutcomeUnknown)`. Resume once after both IDs resolve, respecting the earlier decision.
- A key, missing record, deadline or cancellation alone permits no unsafe resend. Test late evidence after closure and a stale writer trying to send.

## Compatibility and limits

While any ID remains uncertain keep workflow code paused, even if the uncertain handle was discarded. Record incoming evidence. When an otherwise ready continuation is blocked, defer **all** signal matching and slot refills until the continuation runs or the owner closes. Preserve acceptance of new signals.
