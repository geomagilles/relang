# 068 — Work plan

[Scope](README.md) · [Evidence](verification.md)

- [ ] Mirror the reference grammar in the production parser. Check source spans, flow narrowing, assignment domains, unused-var warnings, syntax highlighting and IDE diagnostics.
- [ ] Trace `BytecodeLowering`, `BytecodeCompiler` and `DurableRoot`. Capture the old local before the operand. Check the optimized local-update path against explicit arithmetic and a suspended operand.
- [ ] Run 068-R1 with an inline `if` expression so both writes target the same binding without capturing a caller local in a named helper. Exercise both outcomes and verify the saved left operand independently of the current local.
- [ ] Compare uninterrupted, JSON, Protobuf and compiled-step runs. Inject interruptions around the commit. Reuse existing operand slots where possible. Require a reviewed RFC before any persisted invariant changes.
- [ ] Extend [Variables and scope](../../../relang-docs/topics/reference-bindings.md) and [Operators and comparisons](../../../relang-docs/topics/reference-operators.md). Which value is used if the right operand changes the variable or suspends? Walk through 068-R1, a simple update and an invalid target with its correction.
- [ ] Run the [cross-component checks](../../ROADMAP.md#every-increment). Record the tested revision, commands, results, skips and host limitations. Update current examples, the dashboard and both coverage tables on delivery.
