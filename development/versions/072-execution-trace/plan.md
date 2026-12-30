# 072 — Work plan

[Scope](README.md) · [Evidence](verification.md)

- [ ] Define a CLI flag and output stream separate from the result. Consume existing protocol observations in the runner. Do not introduce I/O in core.
- [ ] Compare normalized JVM and native traces with deterministic clocks. Check disabled tracing, sink failure, cancellation and restart. Document trace gaps and distinguish observation from an authoritative event history.
- [ ] Run the [cross-component checks](../../ROADMAP.md#every-increment). Record the tested revision, commands, results, skips and host limitations. Update current examples, the dashboard and both coverage tables on delivery.
