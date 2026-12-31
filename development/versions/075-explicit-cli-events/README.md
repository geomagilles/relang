# 075 — Require explicit CLI events

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§3.5](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations) · [§6.5](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#65-timers-and-deadlines) · [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) · [RFC 008](../../decisions/008-unified-execution.md)

**Requires** 073

**Inventory** [HOST, WORK, STEP, SAVE](../../LANGUAGE.md)

## Scope

The managed file launcher currently chooses an input on restart and can even
preview a transition with only `--state-in`. Require the caller to supply
exactly one event per invocation on the JVM launcher, native interpreter
and managed standalone programs. Loading a checkpoint must never advance
execution, even in memory. An external host owns the clock, scheduling,
provider I/O and selection of the next event.

Use `--input` for Start and `--event` for subsequent events. Each accepts
a file path or an inline JSON object. Both forms carry one envelope with
`executionId`, `eventId`, an explicit UTC millisecond `timestamp` and a typed
event. Preserve the existing protocol's event identities and payload checks.
Require explicit Start for new managed runs, including deferred and named
starts. Require the caller to select every later input, including Resume,
Cancel, blocker changes, timer firings, signal acceptance and matching,
and supported provider outcomes. Never synthesize a follow-up event.
Keep host-only evidence checks and reject events unsupported by the selected
execution mode. Do not allow arbitrary provider confirmations to bypass
attempt correlation.

Plain source evaluation without a managed store, the REPL, raw one-event
step formats and embedded scheduler APIs remain separate. No new guest
syntax, timer overload, persisted format or offline history. This CLI
proposal is outside the canonical language specification.

## File and inline forms

Choose one command in each pair. The files contain the same JSON as the
inline arguments. Replace `timer-id` with the registered operation ID.

```bash
relang timer.re --input start.json --state-out run.json
relang timer.re --input '{"executionId":"order-1","eventId":"start","timestamp":1000,"type":"Start"}' --state-out run.json

relang timer.re --state-in run.json --event event.json --state-out run.json
relang timer.re --state-in run.json --event '{"executionId":"order-1","eventId":"fire-1","timestamp":2500,"type":"TimerFired","operationId":"timer-id","firedAt":2000}' --state-out run.json
```

Treat an argument beginning with `{` after whitespace as inline JSON.
Report malformed inline JSON directly. Never retry it as a file path.
Use a path prefix such as `./` for a file whose name starts with `{`.
Reject repeated options and combinations of `--input` and `--event`.

## Acceptance

Save this program as `timer.re`.

```relang
await timer(1s);
40 + 2;
```

1. Supply Start at 1000 ms with `relang timer.re --input start.json --state-out run.json --trace`.
   Expect exit 75, Suspended at revision 1 and one RegisterTimer command.
   Expose its operation ID and absolute deadline of 2000 ms to the scheduler
   in machine-readable output without exposing guest values in the trace.
2. Advance the host clock beyond 2000. Run `relang --inspect-state run.json`
   twice. Expect the same pending timer and revision. Reject `--state-in run.json`
   without an event, with or without `--state-out`, before opening a writer.
   Reject a new managed run with no Start. No implicit Resume, preview,
   journal repair, lock creation, guest evaluation, provider call or commit.
3. Run `relang timer.re --state-in run.json --state-out run.json --event event.json --trace`
   in a fresh process. Supply a distinct event ID, the same execution ID,
   timestamp 2500 and TimerFired for the registered operation with
   `firedAt` 2000. Expect one commit, Completed at revision 2, result 42,
   no commands and the same timer resolved in history. No extra Resume.
4. Check firing just before, at and after the deadline. Early or unrelated
   input cannot resolve the timer. A late firing resolves to the supplied
   firing time. A generic Resume cannot stand in for TimerFired. With two
   due timers deliver the second first and leave the other pending.
5. Reject missing fields, multiple inputs, malformed payloads, wrong execution
   IDs and conflicting reuse of an event ID. Preserve the committed state.
   An identical retry must never repeat an effect or advance twice.
   Diagnostics identify the option or field without printing private values.
6. Repeat in JSON and Protobuf with buffered signals, an admitted input
   interrupted before commit, and a request awaiting a reply. Loading alone
   must leave each untouched. Retry the original envelope under the journal
   rules. Verify a partially evaluated operand survives restoration and its
   first effect occurs exactly once.
7. Compare file and inline inputs from identical initial states. Expect the
   same event identity, trace, commands and result. Retry a file event inline
   and confirm the revision stays fixed. Reject malformed JSON, unreadable
   files and conflicting flags before any store mutation.
