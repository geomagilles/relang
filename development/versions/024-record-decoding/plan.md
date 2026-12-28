# 024 — Decode JSON into typed records

- [ ] Start from [types/record](../../../conformance/types/record/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Decode raw JSON Float fields with ties to even. Check 1e400 succeeds as positive infinity under both casts, exact zero becomes positive zero and −1e−400 rounds to negative zero.
- [ ] Compare uninterrupted evaluation with fresh-process restore from raw JSON input. Check fractional rejection, integral exponent notation and integers above 2⁶⁴ without binary64 rounding.
- [ ] Derive decodability recursively, require exact integrality without machine bounds for integer fields and round Float fields to nearest binary64 with ties to even and compare native and JVM results after a suspended JSON producer.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
