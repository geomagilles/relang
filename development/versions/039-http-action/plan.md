# 039 — HTTP request and business response

- [x] Start from [CheckReference](../../../experiments/native-runtime/tests/CheckReference.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Expose a minimal linked HTTP signature and typed fixture through the runner and native consumer. Test CLI and editor argument help using the same definitions.
- [x] Replay the saved successful GET and compare its status and decoded fields with the original. Limit conformance claims to the chosen binding. Add client generators and production integrations only under a separately approved scope.
- [x] Run the focused JVM tests.
- [ ] Run `./gradlew :relang-native:runnerTest` with 044.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
