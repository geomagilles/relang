# 074 — Work plan

[Scope](README.md) · [Evidence](verification.md)

- [ ] Inventory [`Ledger.consumed`](../../../relang-runner/src/main/proto/managed_inbox.proto), pending and superseded inputs, envelope IDs and emission times, publication order and acknowledgments. Check coverage per host against the inputs and expected outputs needed at each replay boundary. Distinguish recorded facts from outputs recomputed by the core.
- [ ] Document missing evidence before proposing more storage. Compare reusing the ledger, extending it and any separate capture format. Justify duplication of sensitive inputs and measure retention and rewrite costs. Define replay roots for the 060 reclamation tests.
- [ ] Resolve the capture boundary, retention, access, sensitive values, completeness checks, storage cost and rollout in the RFC before implementation. Define the build and host binding checks. Keep trace output redacted even when replay requires full inputs.
- [ ] Drive the deterministic core with recorded inputs in a separate process. Compare recorded and recomputed outcomes across interruption and reopen. Prove the original journal and provider counters are unchanged.
- [ ] Run the [cross-component checks](../../ROADMAP.md#every-increment). Record the tested revision, commands, results, skips and host limitations. Update current examples, the dashboard and both coverage tables on delivery.
