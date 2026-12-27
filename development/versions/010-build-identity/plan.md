# 010 — Resume the matching build

- [ ] Start from [CheckVersions](../../../experiments/native-runtime/tests/CheckVersions.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Bind compiled modules, linked action signatures and language semantics to codeVersion. Test old, future and corrupt state, rollback and binding retention in both loaders.
- [ ] Run `./gradlew :relang-native:runnerTest` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
