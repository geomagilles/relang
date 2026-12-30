# 068 — Work plan

[Scope](README.md) · [Evidence](verification.md)

- [x] Mirror the reference grammar in the production parser. Check source spans, flow narrowing, assignment domains, unused-var warnings, syntax highlighting and IDE diagnostics.
- [x] Trace `BytecodeLowering`, `BytecodeCompiler` and `DurableRoot`. Capture the old local before the operand. Check the optimized local-update path against explicit arithmetic and a suspended operand.
- [x] Run 068-R1 with an inline `if` expression so both writes target the same binding without capturing a caller local in a named helper. Exercise both outcomes and verify the saved left operand independently of the current local.
- [x] Compare uninterrupted, JSON, Protobuf and compiled-step runs. Inject interruptions around the commit. Reuse existing operand slots where possible. Require a reviewed RFC before any persisted invariant changes.
- [x] Run the [cross-component checks](../../ROADMAP.md#every-increment). Record the tested revision, commands, results, skips and host limitations. Update current examples, the dashboard and both coverage tables on delivery.

## Verification sequence

1. Reproduce the parse error on `var total = 10; total += 2; total` with the installed runner.
2. Run `./gradlew :relang-core:test :relang-runner:test :relang-lsp:test` with focused filters.
   Compare literal updates with explicit arithmetic, a call, and a right operand that writes the target.
   Verify the panic spans both operator characters and preserve a nested failure's location.
3. For 068-R1 inspect the saved operand and the live local separately before resuming.
   Reuse binary operand slots and ordinary checked stores. No new persisted field is planned.
4. Run `./gradlew --continue verifyFast` and after review the cloud `verifyAll` block.
   Use native conformance and standalone execution on request.
