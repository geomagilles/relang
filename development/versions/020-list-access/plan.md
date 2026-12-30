# 020 — List construction, indexing and slices

- [x] Start from [collections/find](../../../conformance/collections/find/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Use a nonempty list where truncation to index zero would succeed. Test both endpoints separately, negative normalization, inclusive and open slices, suspension between bounds and recovery without repeating effects.
- [x] Extend the list and field access paths in `ReLang.g4` and `ReLangTruffleParser`. Parse `?[` as one same-line token. Test `items?[i]?.name`, `items[i]?.name`, `items?[i] ?? 0` and chained slices. Reject `items? [i]`, a line break before `?[` and the old suffixes at the offending marker.
- [x] In `ReLangTypeChecker` and `ReLangTypeCheckerTest`, cover optional receivers and selectors, normalized result types, strict access diagnostics and untyped empty lists. Check every selector statically, including those skipped at runtime.
- [x] Reject an Int element under a Float element annotation and vice versa. Preserve numeric alternatives under an explicit union element type across index and slice restoration.
- [x] Migrate the accepted 000 literal `[1,]` to `[1]`. Reject the old spelling without dropping field-declaration commas.
- [x] In `BytecodeLowering` branch on the saved receiver before evaluating selectors. Emit the branch in `BytecodeCompiler`. In `DurableRoot` distinguish invalid bounds from a panic during selector evaluation. Compare absent, empty and populated lists and count calls in source order.
- [x] Test `BytecodeProgram` restoration through the step API and worker. An absent receiver produces no selector command or suspension. For a present list suspend inside the index and each bound in separate cases. Save the receiver, earlier bounds (including `none`) and selector continuation. When `lo()` returns `none` and `hi()` suspends, commit one request, restart in a fresh process and deliver one correlated reply. Expect `none` with no duplicate calls or commands. Compare uninterrupted execution and reject incompatible builds before effects.
- [x] Check LSP diagnostics and ranges, TextMate and packaged editor handling of `?[` alongside `?.` and `??`. Update collection examples and migration guidance.
- [x] Run the focused tests, `./gradlew conformanceJvm` and `./gradlew --continue verifyFast`. On request and before release, compare native results with `./gradlew conformanceNative` and record native recovery separately.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and run `./gradlew --continue verifyAll`. Record the revision, results and remaining gaps in [verification](verification.md).

## Implementation notes

- Normalize negative bounds first. A reversed range is invalid. Equal exclusive
  bounds are empty, even at the end. An explicit inclusive end must name an
  element. Treat an omitted end as the exclusive length in both spellings.
  The pinned guides leave these boundary cases implicit.
- Reuse the parser entry point and binary instruction emitter. The grammar
  supplies selector nodes and BytecodeLowering emits the branch and operands
  using existing instructions. No new saved fields or runtime versions.
- The [RFC 010 amendment](../../decisions/010-panic-record.md#list-bounds-in-020)
  defines the terminal code and span. Native checks are grouped in
  [025](../025-transfer-boundary/plan.md) by maintainer request.
