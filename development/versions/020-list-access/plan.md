# 020 — List construction, indexing and slices

- [ ] Start from [collections/find](../../../conformance/collections/find/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Save the receiver and evaluated bounds, including an absent one. Distinguish strict `xs[i]?.name` from `(xs[i]?)?.name` and reject untyped empty lists.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
