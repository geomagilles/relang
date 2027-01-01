# 041 — Durable signals and approval deadlines

- [x] Start from [NativeInterpreterTest](../../../relang-native/src/test/java/com/relang/NativeInterpreterTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Deliver a fresh signal with a nested 2¹⁰⁰ under a 64-bit magnitude profile. Expect a field-specific rejection without acceptance, suspension or ID reservation. Restart with a larger default and retry that ID with 42. Acknowledge and consume once, including duplicate delivery.
- [x] Validate qualified payloads against the target build. Match the oldest message and committed eligible receiver per channel. Commit one consumption with the resumed step and replay crashes around the acknowledgement.
- [x] Queue two messages. Wake the first receiver and withdraw the second before the next match. Restart at the withdrawal commit and show that the unused message is still available to a new receiver.
- [x] Accept a fresh signal while a timer winner is blocked by an unrelated unknown charge. Acknowledge it durably and deliver nothing, even on a different channel. Restore the winner, clear the final uncertainty and withdraw the receive before matching.
- [x] Construct Approval with positional and named arguments. Compare the serialized fields, channel and acknowledgement after restart. Verify host deduplication uses the payload and ID independently of argument spelling.
- [x] Repeat the 005 wrong-tag test before acknowledging a signal. A refused input must leave its ID available for a valid retry and must not consume a waiting receiver.
- [x] Run the new focused JVM tests.
- [x] Use `./gradlew :relang-native:nativeInterpreterTest` with 044 when qualifying native recovery.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
