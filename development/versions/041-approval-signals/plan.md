# 041 — Durable signals and approval deadlines

- [ ] Start from [NativeInterpreterTest](../../../relang-native/src/test/java/com/relang/NativeInterpreterTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Validate qualified payloads against the target build. Match the oldest message and committed eligible receiver per channel. Commit one consumption with the resumed step and replay crashes around the acknowledgement.
- [ ] Queue two messages. Wake the first receiver and withdraw the second before the next match. Restart at the withdrawal commit and show that the unused message is still available to a new receiver.
- [ ] Accept a fresh signal while a timer winner is blocked by an unrelated unknown charge. Acknowledge it durably and deliver nothing, even on a different channel. Restore the winner, clear the final uncertainty and withdraw the receive before matching.
- [ ] Run `./gradlew :relang-native:test` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
