# 015 — Aliases, unions and ordered products

Follow [012](../../decisions/012-ordered-products.md). Keep direct graph identities stable, reserve depth per projected leaf and verify JSON, Protobuf, native hosts and Python pairs. Run native qualification only after review and CI clear.

- [x] Start from [types/product](../../../conformance/types/product/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Reject `type None { reason: String }` and aliases named `None` at the binding. Test the shared name check for variants, signal payloads and import aliases. Replay all collision cases with the complete module graph in 059. Preserve qualified values such as `ShellOutputMode.None`.
- [x] Canonicalize aliases and type sets separately from value trees. Test product precedence over union, source-order operands and reconstruction of duplicate slots.
- [x] Extend the required-slot checks from 002 through nested aliases, unions and products. Repeat the ExecutionSemanticsTest rejections. Check typed absence in restored slots.
- [x] Update ReLangProduct and matching checker rules together. Test each nested shape and matching binding, retain earlier effects through a checkpoint in the final component and reject an incompatible saved shape.
- [x] Preserve the distinction between `*T?` and `*(T?)` in parsing, type resolution and saved values. Replace the UnionType implementation-class test in BytecodeLowering with an explicit propagation versus unwrap decision before normalization. Regress both old `none!` failure and successful absence returned by a fallible call.
- [x] Retest warning groups after alias expansion and normalization. Two aliases of Int still warn, two distinct nominal records stay silent. Retain both alternatives of `Int | Float` through a suspended call without coercion.
- [x] Require parenthesized value products. Migrate `getPair(1 & "hello")` to `getPair((1 & "hello"))` and `let pair = label & 2s` to `let pair = (label & 2s)`. Reject both old expressions. Keep bare type products. Update ProductUnionTypeTest, StepProgramTest, ExecutionSemanticsTest and DurableContinuationTest together. Check wire shape, suspended operands and nested-vs-flat equality.
- [x] Test a managed three-timer join across restore. Left-fold the legacy projected handles and successful values consistently with the checker, independent of graph arity. Compare ReLangProduct, AwaitableHandle and AwaitableTable. Destructure the collected value under the then-current unwrap syntax. Keep direct operand identities separate from value shape.
- [x] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
