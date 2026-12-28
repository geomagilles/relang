# Phase 4 review of S6

2026-12-26 · ReLang runtime

[Coverage](../../specs/v0.1/conformance/conformance-matrix-v0.1.csv) includes source-ordered branch inspection,
failed joins, timer races, late successes, committed reads, signal buffering,
typed failure propagation and provider reconciliation.

Keep the following differences open for the language and integration work.

- The existing message-only `Failure("...")` constructor remains available.
  The runtime validates structured variants and their metadata. External action
  families still require concrete error schemas and adapters in S8. A supplied
  binding version identifies the host contract. The host must change it when
  linked signatures or provider semantics change.
- The current language retains its existing integer arithmetic diagnostics and
  lacks the full conversion library. Qualifying durable failure values does
  not close those language requirements.
- Local timers advance on worker entry or an explicit host tick. The host must
  supply a clock and schedule wake-ups. Signal declarations belong to the
  current source module. Distributed signal transport and child execution
  routing are outside this local recovery protocol.
- No irreversible retry is permitted on a negative lookup. Invalidation evidence
  is a provider assertion that must cover stale sends and delayed requests.
  A production connector must enforce that assertion. The controlled provider
  verifies the protocol, not an external system's guarantees.

The S6 recommendation to keep bytecode opt-in was superseded by
[ADR 09](../decisions/09-interpreter.md). RFC review and production qualification remain open.
