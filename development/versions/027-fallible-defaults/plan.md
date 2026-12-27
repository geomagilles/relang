# 027 — Fallible signatures and lazy catch

- [ ] Start from [TypeAnnotationTest](../../../relang-core/src/test/java/com/relang/types/TypeAnnotationTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Expand prefix types, require exhaustive Failure coverage and narrow only top-level alternatives. Suspend inside a backup. Resume it once without restarting the primary.
- [ ] Adopt the low-precedence await prefix before parsing catch. Migrate old `await h!` to `(await h)!` before regrouping. Preserve `x + (await h)` and `(await a) or (await b)` as parse controls. Typed awaits admit failure. Execute `x + (await h catch 0)` and `(await a catch false) or (await b catch false)` with a skipped right side. Test `await a or b` over handles. Group `await a catch b` as `(await a) catch b`. Check suspended operand order in DurableContinuationTest and BytecodeBackendTest.
- [ ] Rename existing identifiers that collide with catch before reserving it. Compare `!T?` with an explicit optional plus Failure in match and fallback typing.
- [ ] Keep the three `(await h)!` projections in the typed 005 and 011 echo fixtures explicitly grouped across the prefix change. Require the same failures and 705 result before moving to catch return in 028.
- [ ] Run `./gradlew :relang-core:test --tests '*.TypeAnnotationTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
