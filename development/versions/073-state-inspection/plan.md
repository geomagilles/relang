# 073 — Work plan

[Scope](README.md) · [Evidence](verification.md)

- [ ] Specify the CLI and the supported storage formats. Inspect a consistent committed snapshot without the normal writer-open reconciliation. Document what cannot be inferred.
- [ ] Exercise JSON and Protobuf with fresh processes, an active writer and a prepared event. Assert zero writes and sends with test doubles. Cross-check operation identifiers against 072.
- [ ] Run the [cross-component checks](../../ROADMAP.md#every-increment). Record the tested revision, commands, results, skips and host limitations. Update current examples, the dashboard and both coverage tables on delivery.
