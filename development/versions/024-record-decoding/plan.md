# 024 — Decode JSON into typed records

- [ ] Start from [types/record](../../../conformance/types/record/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Derive decodability recursively, use the numeric range checks and compare native and JVM results after a suspended JSON producer.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
