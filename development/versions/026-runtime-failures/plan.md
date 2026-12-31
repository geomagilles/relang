# 026 — Runtime-owned failures and root outcomes

- [x] Start from [DurableWorkerTest](../../../relang-runner/src/test/java/com/relang/nodes/DurableWorkerTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Use typed failed action fixtures from separate origins. Check each failure ID after fresh-process restoration. Keep the optional unwrap panic test separate.
- [x] Test all ten sealed variants in host fixtures and both codecs. Validate unique failure IDs, required sourceId, execution and failedAt. Preserve nested metadata. Keep telemetry outside user data.
- [x] Introduce the runtime-owned declarations and constructors, validate host ingress and classify explicit and implicit returns by their active alternative. Exercise a real failing request as well as fixtures for future producers.
- [x] Preserve the old worker and step examples with typed host fixtures before retiring user-created failures. Reject old state missing an authentic operation ID without replacing it.
- [x] Update live AndFailed and OrFailed producers together with the codecs. Use the actual decisive cause or ordered causes, never placeholders. Check a real join failure with a pending sibling and an all-failed race across restart.
- [x] Preserve the 000 internal `sibling` reason while the corresponding automatic cancellations still exist. Identify this transitional exception in the format RFC and compliance register. Keep it out of new host input, remove each producer with its migration in 034 and 035, then refuse incompatible legacy state. Do not relabel an automatic cancellation as an explicit request.
- [x] Retire the source-less ValueFailed producer **before** switching codecs. Keep the typed optional panic distinct from a rejected None-only operand. Migrate StepProgramTest identity fixtures to two real failed actions with distinct origins. Rewrite DurableWorkerTest dynamic slots with truthful types. Keep propagation of existing failures and successful absence in a fallible value through 028. Verify archived state refusal without fabricating a source ID.
- [x] Preserve contiguous chain boundaries in lowering, including grouped and previously bound intermediates. Persist aggregate causes with the decision. Round-trip a failed `a or b or c`, `(a or b) or c`, `a or a` and a failed join before its sibling finishes. Test closure fencing with pending unsent work on Failed.
- [x] Link optional reports by `report.failureId = failure.meta.id`. Remove report data and distinguish an unavailable runtime record from a pending sibling. Preserve matching, nested causes and required dispatch evidence. Assert default redaction and no reliance on a report for recovery.
- [x] Repeat the 010 refusal test for golden line 66 with a missing source deep inside a nested failure. Preserve the intact original bytes. Use typed host fixtures until 042 supplies real child reports.
- [x] Validate each present source against the originating operation and execution at creation, ingress and decoding. Test a substituted sibling or foreign source in a trace with known origins, a conflicting duplicate failure ID and a cycle. Refuse unsupported evidence before dispatch and preserve original bytes. Distinguish shared references from cycles. Repeat with live `x = a or a`, `y = x or x` in 035 and a swapped compensation call and correction source in 053.
- [x] Compare contiguous, explicitly nested and previously bound composite operands in live causes. Preserve the boundary of a previously named operation, even under a hidden source annotation. Encode edges by direct identity and reject unsupported legacy graphs through the compatibility process.
- [x] Run `./gradlew :relang-runner:test --tests '*.DurableWorkerTest'` and the new focused tests.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

- [x] Replace the dynamic guest-error fixture from 018 (`Failure("bad").cause`
  checked as Int) in runner tests, RunnerFixtures.java and Python's parked timer
  test when removing user-created failures. Retain the distinction between an
  uncommitted guest error and a committed panic.

## 2026-12-30 implementation pass

The explicit range starts at 026. Its dependencies 022 and 025 have dated
verification. The later specification at a700508402c11a1c85e2f95a0015fa9b30837121
replaces sealed declaration syntax with runtime-owned tags and requires
validation during transfer and restoration. Preserve the original pin and
exercise the current syntax. 067 and 068 are independent.

1. Reproduce message-only decoding and acceptance of a malformed HostError in
   FailureSchemaTest. Reject both before dispatch. A guest call to `Failure("x")`
   must point at the forbidden constructor.
2. Check existing host and dispatch families, fixed metadata and exact records.
   Round-trip nested failures, shared causes and compensation entries in both
   codecs. Exercise a timeout via `await request("stock", 1, 1, 1ms)`.
3. Run the focused worker, step, type, documentation and tooling suites.
   Check the root outcome against a list containing the same value after restart.
4. Require the reviewed snapshot RFC, verifyFast, Claude review and verifyAll.
   The [combined native checks](../036-positional-await/verification.md#combined-native-qualification) passed after 036 merged.
