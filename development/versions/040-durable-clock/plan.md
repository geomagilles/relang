# 040 — UTC reads and absolute timers

- [ ] Start from [NativeInterpreterTest](../../../relang-native/src/test/java/com/relang/NativeInterpreterTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Drive a deterministic host clock across JVM and native restarts. Add typed timer events to supported runner paths, exercise withdrawal and expose the stored deadline.
- [ ] Run `./gradlew :relang-native:test` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
