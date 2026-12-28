# 040 — UTC reads and absolute timers

- [ ] Start from [NativeInterpreterTest](../../../relang-native/src/test/java/com/relang/NativeInterpreterTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Verify the panic remains terminal after recovery and an in-range past deadline is eligible only after commit.
- [ ] Test both timestamp endpoints and one millisecond beyond with a controlled clock. Verify a rejected timer leaves no firing or command after restart. Restore valid endpoint deadlines exactly without repeating the addition.
- [ ] Drive a deterministic host clock across JVM and native restarts. Add typed timer events to supported runner paths, exercise withdrawal and expose the stored deadline.
- [ ] Test two overdue timer events at equal UTC readings in opposite queue orders. Persist the first resolution. Reserve source-position tie breaking for branches decided by a single event.
- [ ] Advance UTC between creation and submission. A relative timer must retain the original absolute deadline through delayed submission and process replacement.
- [ ] Run the new focused JVM tests. Use `./gradlew :relang-native:nativeInterpreterTest` when qualifying native recovery.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
