# 074 — Work plan

[Scope](README.md) · [Evidence](verification.md)

- [ ] Resolve the capture boundary, retention, access, sensitive values, completeness checks, storage cost and rollout in the RFC before implementation. Define the build and host binding checks. Keep trace output redacted even when replay requires full inputs.
- [ ] Drive the deterministic core with recorded inputs in a separate process. Compare recorded and recomputed outcomes across interruption and reopen. Prove the original journal and provider counters are unchanged.
- [ ] Run the [cross-component checks](../../ROADMAP.md#every-increment). Record the tested revision, commands, results, skips and host limitations. Update current examples, the dashboard and both coverage tables on delivery.
