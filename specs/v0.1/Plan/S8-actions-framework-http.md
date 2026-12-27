# S8 - Action Framework and HTTP Family

## Objective

Deliver the first complete external effect family on top of a robust action-family foundation.

## Scope

IN:

- shared action-family infrastructure.
- family-level error contract.
- complete HTTP action family for v0.1.
- idempotency key support.
- best-effort cancellation.

OUT:

- gRPC/OpenAPI/shell/container families (S9-S10).

## Spec References

- `relang-actions-proposal.md`
- `action-http.md`
- `relang-failures-proposal.md`

## Implementation Sequence

1. Define internal `ActionExecutor` interface:
   - validate input,
   - execute,
   - map error,
   - produce awaitable result.
2. Define action-family registry.
3. Implement family error mapping -> sealed `ActionError`.
4. Implement HTTP API:
   - methods,
   - options,
   - auth,
   - output modes.
5. Implement HTTP error mapping:
   - timeout,
   - DNS,
   - status,
   - protocol.
6. Reuse the original key on allowed retries. Require guaranteed provider
   deduplication or explicit repeatability before retrying uncertain requests.
   Otherwise reconcile or park in `Suspended(OutcomeUnknown)`.
7. Integrate best-effort cancellation (observable state).
8. Add latency + attempts instrumentation.
9. Honor [dispatch reservations](../relang-spec-v0.1-canonique.md#610-limiting-action-dispatch) before sending. Retain one slot per admitted logical action in every applicable group across retries and reconciliation.

## Explicit Error Management and DevEx Tasks

1. Define a clear action-family error taxonomy:
   - timeout,
   - DNS,
   - HTTP status,
   - protocol/auth.
2. Expose actionable diagnostics with:
   - endpoint,
   - method,
   - attempt count,
   - idempotency key (when present).
3. Add class-specific `help:` guidance:
   - verify credentials,
   - tune timeout,
   - use retry/fallback.
4. Add stable mapping from family errors to diagnostic codes.
5. Add HTTP error DX tests:
   - readable message + essential technical details, without noise.

## Deliverables

- Extensible action framework.
- HTTP family usable in pilot production.

## Mandatory Tests

- HTTP 2xx success.
- Exercise `await urls.map { http.get(it) }.concurrency(3)` with a controlled provider. Verify the cap across restarts and the positional outcomes. Cancel queued work before a refill and verify zero sends for withdrawn IDs.
- Send a JSON POST with the four-argument [generic request](../action-http.md#post-with-status-as-data). Check the body, 201 and 402 responses, and a transport failure. Confirm the three-argument form sends no body.
- verb helpers map non-2xx responses to `ActionFailed.actionError` with
  `HttpStatus` except manual redirects. `http.request` preserves status as data.
- distinguish a timer win, a failed race and a runtime `ActionTimedOut`.
- after a lost reply, validate keyed deduplication with a supporting provider.
  Verify an unprotected, non-repeatable request parks for reconciliation.
- Hold a request across a negative lookup and verify no unprotected resend. Exercise [the delayed delivery, invalidation and timer scenarios](Governance/03-golden-resume-tests.md#scenarios-and-checks).
- runtime cancellation before completion yields `ActionCanceled`.

## Risks and Safeguards

Risk: making HTTP a special case and breaking extensibility.

Safeguard:

- enforce common family contract first, HTTP implementation second.

Risk: poor diagnostics on action failures.

Safeguard:

- link runtime attempt reports to `failure.meta.id` without changing the language value.

## Definition of Done

- HTTP family complete per v0.1 spec.
- Action infrastructure reusable for S9/S10.

## End-of-Sprint Governance Gate

Mandatory before closure:

- `spec-delta` report: `Governance/04-spec-delta-review.md`.
- Conformance matrix update (status for touched requirements).
- Open-risk validation (accepted/replanned/fixed).
