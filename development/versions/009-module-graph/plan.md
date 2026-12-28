# 009 — Imports, visibility and re-exports

- [x] Start from [FunctionRecursionTest](../../../relang-core/src/test/java/com/relang/functions/FunctionRecursionTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Build a deterministic dependency closure shared by compilation and LSP definition lookup. Change an imported body and prove stale callers are invalidated.
- [x] Restore a suspended cross-module call on the unchanged bundle. Refuse a changed dependency before dispatch, then resume on the original bundle.
- [ ] Bundle every import in a relocatable artifact and repeat the output-collision test against imported sources. Teach conformance and documentation fixtures to supply multiple files. Reject cycles and ambiguities before creating output.
- [x] Negotiate LSP definitions and record every diagnostic location with its own URI and per-file UTF-16 offsets. Change and close an unsaved imported buffer after an emoji and CRLF. Verify dependent diagnostics and definition navigation refresh.
- [ ] Qualify symbols and resumable sites by module across BytecodeLowering, BytecodeCompiler and ModuleFile. Review the bundle format before shipping. Import two modules with private load helpers and the same local site index. Suspend in each, then restore the right frame and URI through the external consumer.
- [x] Reject conflicting imported declarations. Check explicit numeric types of scalar constants and preserve the original type in re-exports. Reuse this lookup for constructors at 016.
- [x] Repeat the 005 inference checks through a re-export, changing the dependency without changing the caller. Reject constants whose values require conversion. Preserve constant expressions within the scalar grammar.
- [x] Validate host inputs against the linked declarations. Test same-named records in two modules with different field types. A worker must not reparse one source and accept the wrong declaration.
- [x] Run `./gradlew :relang-core:test --tests '*.FunctionRecursionTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

See [RFC 003](../../decisions/003-linked-module-bundles.md) for the source table, entry selector and resume identity. Full verification and native recovery remain open until the reviewed candidate passes.
