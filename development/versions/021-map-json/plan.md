# 021 — Immutable maps and JSON object literals

- [ ] Start from [NewPrimitiveTypesTest](../../../relang-core/src/test/java/com/relang/primitives/NewPrimitiveTypesTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Resolve String and Int map contexts including optional fields and empty objects. Preserve ordered value evaluation, escaped dollar keys and nested values through both codecs.
- [ ] Reject an Int value in a Float-valued map and vice versa. Distinguish typed map construction from Json decoding in 024. Preserve evaluated key order and value types on restore.
- [ ] Run `./gradlew :relang-core:test --tests '*.NewPrimitiveTypesTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
