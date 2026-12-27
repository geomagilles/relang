# 015 — Aliases, unions and ordered products

- [ ] Start from [types/product](../../../conformance/types/product/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Canonicalize aliases and type sets separately from value trees. Test product precedence over union, source-order operands and reconstruction of duplicate slots.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
