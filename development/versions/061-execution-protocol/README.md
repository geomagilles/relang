# 061 — Unified execution protocol

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md) · [RFC 008](../../decisions/008-unified-execution.md)

**v0.1 specification** `3195b864788809ef6384afd13fcf26a0c424f2ac`

[§9.1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§3.2](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#32-execution-state) · [§3.4](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#34-code-and-snapshot-compatibility) · [§3.5](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations) · [§9.4](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#94-runtime-diagnostics)

**Requires** 012

**Inventory** [WORK, STEP, HOST, SAVE](../../LANGUAGE.md)

Define typed events, commands and outcomes for the worker and compiled step API. Publish executable contract fixtures. Keep existing execution paths and wire formats in place.

## Acceptance

Use the [queued programs and both reply orders](../../../conformance/events/queued/scenario.json).

- Map `dispatch("echo", 7)` and `request("echo", 7, 1, 10s)` to one action intent each. Compare action and value while retaining the distinct effective policies.
- Reject a completion for an unknown operation and a second Start on a live root. Preserve the prior state and issue no commands.
- Defer Start under two blockers. Round-trip entry, arguments, creation time and ID. Clearing one blocker emits nothing. A redacted description exposes neither argument nor reply payload.

- Confirm a request whose awakened guest fails. Check EvidenceCommitted with the receipt, original continuation, consumed input, diagnostic and no new work. For a failed continuation after `await (a or b)`, preserve only cleanup of existing siblings withdrawn by the verdict. Release a timer or receive and request cancellation of a losing request. Restart and verify no second send. For the raw compiled API, check PROGRAM_FAILED, unchanged prior state and retained host reply. Test the logical evidence-only result independently of that transport limitation.
- Withdraw an unsent attempt while a wait becomes ready. Publish the resulting work on success. On guest error commit the removal without a verdict. Reject a repeated withdrawal as stale.
- Replay the CheckJournal retry case. A structurally valid but unverified `"wrong"` reply fails with −4. Keep it first, correct it with `correctNext` at the original clock and commit once before the second reply.
- Model a resource breach while evaluating Start. Consume Start, persist its validated record with ResourceLimit and diagnostic, and emit nothing. Reopen, describe, reject duplicate Start and test cancellation. In a separate trace clear the blocker under a compatible profile and Resume from the saved identity, arguments and creation time.
- Model a blocked transition on a subsequent event. Assert only the blocker and diagnostic commit, the input remains queued and no command escapes. Actual integer budget enforcement belongs to 013.

## Time, blockers and delivery keys

Use the [expanded traces](plan.md#event-time-and-runner-responsibilities).
A one-hour timer emitted at 14:00 UTC stays due at 15:00 after a 16:00
restart. Distinguish firing from delivery. Reuse an incoming identity on
replay and number outgoing commands before routing. Two identical payments
in one event must have distinct keys. Compare real adapter behavior with
the documented journal and policy models.

Keep the language surface at 012. Portable timers and signals remain in 040 and 041.
Use current-build recovery and reject invalid state before effects. No legacy upgrades.
