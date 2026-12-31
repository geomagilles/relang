# 027 — Fallible signatures and lazy catch

- [x] Start from [TypeAnnotationTest](../../../relang-core/src/test/java/com/relang/types/TypeAnnotationTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Expand prefix types, require exhaustive Failure coverage and narrow only top-level alternatives. Suspend inside a backup. Resume it once without restarting the primary.
- [x] Adopt the low-precedence await prefix before parsing catch. Migrate old `await h!` to `(await h)!` before regrouping. Preserve `x + (await h)` and `(await a) or (await b)` as parse controls. Typed awaits admit failure. Execute `x + (await h catch 0)` and `(await a catch false) or (await b catch false)` with a skipped right side. Test `await a or b` over handles. Group `await a catch b` as `(await a) catch b`. Check suspended operand order in DurableContinuationTest and BytecodeBackendTest.
- [x] Rename existing identifiers that collide with catch before reserving it. Compare `!T?` with an explicit optional plus Failure in match and fallback typing.
- [x] Keep the three `(await h)!` projections in the typed 005 and 011 echo fixtures explicitly grouped across the prefix change. Require the same failures and 705 result before moving to catch return in 028.
- [x] Run `./gradlew :relang-core:test --tests '*.TypeAnnotationTest'` and the new focused tests.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md) including the integrated Language Guide and Writerside build.

## 2026-12-30 · Implementation pass

Baseline c15de907249e8f437c0aec07697ef65b74e5bffd includes the verified
026 dependency. The 2f7998c grammar and §6.2 agree with the current
precedence of await and catch. Apply the current runtime-owned failure
variants and transparent union rules to §4.4. Reuse the existing !T expansion
and bytecode branch, type test and continuation operations. The new success-only slot descriptor
requires [RFC 015](../../decisions/015-catch-success.md). Matching-build checks continue to fence
older continuations. Merged 068 during review and checked compound updates with caught replies.

1. Reproduce the separator diagnostic, the incorrect grouping of await and
   the acceptance of catch as an identifier. Cover backward-compatible use
   of default as an ordinary name and give a rename hint for catch.
2. Check fallback typing, single evaluation, successful absence, repeated
   fallbacks, a failed handle acquisition and recovery inside the backup.
3. Exercise both worker codecs, step delivery, script and module checks,
   editor hosts and executable examples. The [combined native checks](../036-positional-await/verification.md#combined-native-qualification)
   passed after 036 merged. Handler blocks and catch return belong to 028.
