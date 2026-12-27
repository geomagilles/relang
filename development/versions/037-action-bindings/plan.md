# 037 — Typed actions and captured delivery policy

- [ ] Start from [StepProgramTest](../../../relang-core/src/test/java/com/relang/bytecode/StepProgramTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Link typed signatures. Capture argument values, binding version, policy, budget and deadline at creation. Show family, operation, total attempts, delays, history and retry conditions.
- [ ] Repeat the 010 pre-dispatch signature mismatch test with the real linked action. Persist policy at creation, change host configuration during restart and prove the original effective budget and binding still apply.
- [ ] Keep S6-FAMILY open until wrong field types, missing fields and unknown members under a correct family name fail static checks where possible and always fail at ingress, encoding and decoding. Compare legitimate business refusals with malformed provider records.
- [ ] Record each attempt before invoking the provider and retain results awaiting delivery. With outstanding A and B, drive next A then next B and crash between them. Count one authorized attempt and one effect per successful operation. Do not run B again just to expose its reply. Limit this step to deterministic replayable fixtures. Require 038 before enabling a non-repeatable provider.
- [ ] Run `./gradlew :relang-core:test --tests '*.StepProgramTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
