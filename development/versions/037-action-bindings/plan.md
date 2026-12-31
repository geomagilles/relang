# 037 — Typed actions and captured delivery policy

- [x] Supply each CLI input explicitly through [075](../075-explicit-cli-events/README.md). Use the 072 trace and 073 read-only summary to compare command identities and delivery status across a retry. Keep arguments out of diagnostics.
- [x] Start from [StepProgramTest](../../../relang-core/src/test/java/com/relang/bytecode/StepProgramTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Distinguish deployment errors from program-supplied deadlines. Use a deterministic binding that rejects zero, negative and unrepresentable caller deadlines as a local family validation failure without any provider attempt.
- [x] Repair the policy and resume once. Retain oversized replies before acknowledgment, deduplicate deliveries, migrate and consume once without repeating the action. Test late evidence after closure.
- [x] Use a controlled creation time. Reach the maximum timestamp exactly and exceed it by one millisecond. Verify the latter creates no provider attempt or timeout and cannot dispatch after restart.
- [x] Link typed signatures. Capture argument values, binding version, policy, budget and deadline at creation. Show family, operation, total attempts, delays, history and retry conditions.
- [x] Repeat the 010 pre-dispatch signature mismatch test with the real linked action. Persist policy at creation, change host configuration during restart and prove the original effective budget and binding still apply.
- [x] Keep S6-FAMILY open until wrong field types, missing fields and unknown members under a correct family name fail static checks where possible and always fail at ingress, encoding and decoding. Compare legitimate business refusals with malformed provider records.
- [x] Record each attempt before invoking the provider and retain results awaiting delivery. With outstanding A and B, drive next A then next B and crash between them. Count one authorized attempt and one effect per successful operation. Do not run B again just to expose its reply. Limit this step to deterministic replayable fixtures. Require 038 before enabling a non-repeatable provider.
- [x] Apply argument checks to linked actions. Reject numeric coercion before dispatch. Compare positional AccountId arguments separated by another type with a named recipient and distinct nominal types. Apply [067](../067-positional-names/README.md) with one warning for unmatched repeated groups and silence for exact bare names. Check one committed intent with the original argument order. Exercise a bound Declined arm after awaiting the action, with a separate Failure path.
- [x] Load the same versioned binding signatures in the compiler, execution hosts, examples and LSP workspace. With source unchanged change the second AccountId parameter to PaymentId. Reload and verify the repeated-type warning becomes a type error with no stale label suggestion in CLI, LSP and installed VSIX. Reject before dispatch.
- [x] Run `./gradlew :relang-core:test --tests '*.StepProgramTest'` and the new focused tests.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

## 2026-12-31 — Integration decisions

Use [RFC 020](../../decisions/020-payment-actions.md) for the new contract.
Keep the original pin and apply the current §11 union and record syntax
with 067 name matching from main at `34a4e6b`. Use a linked payments module
to supply named functions and nominal records to every importer. Test
a malformed reply against the same action before and after restart.
Native execution is deferred to 044.
