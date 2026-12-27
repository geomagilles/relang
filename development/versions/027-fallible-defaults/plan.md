# 027 — Fallible signatures and lazy catch

- [ ] Start from [TypeAnnotationTest](../../../relang-core/src/test/java/com/relang/types/TypeAnnotationTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Expand prefix types, require exhaustive Failure coverage and narrow only top-level alternatives. Suspend inside a backup. Resume it once without restarting the primary.
- [ ] Run `./gradlew :relang-core:test --tests '*.TypeAnnotationTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
