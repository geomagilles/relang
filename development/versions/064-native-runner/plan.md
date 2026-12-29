# 064 — Core and runner in one librelang

- [ ] Review the [RFC process](../../decisions/README.md) before allocating runner symbols or changing compatibility contracts. Specify capabilities, handle and thread lifetimes, buffer ownership, errors and how to retrieve a result without repeating a mutating call. Keep the step ABI independent.
- [ ] Extend the shared library build and generated headers. Adapt the 063 runner for open, start, resume, status, cancellation, polling, success, failure, reconciliation and close. Map supported program inputs explicitly for each API.
- [ ] Add a standalone C example and compare JVM and native traces. Repeat the [063 crash tests](../063-runner-module/README.md#acceptance) across the C boundary, including interrupted writes, competing writers and lost acknowledgements.
- [ ] Update embedding documentation, examples and coverage records. Run full repository verification and qualify the packaged library with the native workflow. Record platform, revision, artifacts and any unsupported operations.

Apply the [delivery checklist](../../ROADMAP.md#every-increment) and explain inapplicable checks.
