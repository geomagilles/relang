# 009 — One native library with independent step and managed APIs

**2026-12-29 · Accepted after [native and crash verification](../versions/064-native-runner/verification.md) · 064 and 065**

Amend only the native library edge of [008](008-unified-execution.md#module-boundary) after 063 and 066. Preserve the [snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md) and v0.1 [§§3.4–3.5 and 9.1–9.2 at 3195b86](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#34-code-and-snapshot-compatibility). No change to contracts 08 and 10, saved formats or compiled tags. Keep two separate Gradle modules and independently usable entry points. Measure the library size and record it with the qualification results.

## Ownership

Link librelang to core and runner. Runner depends on core. Core and its tests remain independent of runner. Preserve ABI 1 for step callers using matching compiled modules without any journal. Managed callers supply source, bindings and a checkpoint location. The native runner validates the build and owns admission, clocks, scheduling, persistence and recovery. C and Python perform external actions. An additional library would duplicate runtime packaging and isolate management. A host-side journal would duplicate recovery semantics across languages.

## C contract

Use one isolate and its attached platform thread. Each handle table has a separate numeric range and starts at a random 62-bit offset per isolate. This protects against accidental mix-ups, with a residual collision risk across isolates. Handles do not establish caller authorization. The caller must pass a valid GraalVM thread pointer and valid memory ranges. Never retain caller memory. Check the existing ABI and language identity plus a separate relang_runner_abi_version of 1 before opening. Reject missing capabilities before effects.

- Prefix all new exports with relang_runner_. Use open for a positive isolate-local signed 64-bit handle, close for release, and call for a single operation. Reject expired, wrong-kind and foreign handles. Never recycle a handle in the isolate. Closing neither cancels work nor changes unrelated handles.
- Pass bounded UTF-8 JSON objects by pointer and signed 32-bit byte count. Validate the entire operation and reject unknown fields, duplicates, malformed values and unsupported versions before effects. Encode identifiers as strings and language values as base64 of the current LocalValue protobuf. Use one operation per call. Support start, resume, status, cancel, poll, success, failure and reconcile. Include execution, operation, attempt and namespaced command identity in work and match them on replies.
- Return zero on successful call or close. Use negative codes for invalid handle, invalid input, incompatible build, conflict and storage failure. Store a per-thread diagnostic separate from step errors. Indicate indeterminate commits and require status or recovery before retry.
- Keep the latest response on its handle until the next call or close. A read-only result function returns the required byte length. Null or short buffers write nothing. Repeated reads copy identical bytes without performing work. Use the same rule for diagnostic reads. No trailing NUL.
- Persist an attempt before poll exposes it. Never assume a missing acknowledgement means the action failed. Preserve uncertainty across process death. Reconcile a receipt or require fenced proof of no effect before retry. Use the original command key, even for a new attempt. A definitive failure is distinct from an unknown outcome.

## Qualification and rollback

Run JVM and standalone C traces against the packaged library, including both reply orders yielding 705 with three logical dispatches. Check symbol discovery, short buffers, isolated handle lifetimes, malformed requests, stale writers, wrong builds and synthetic ABI versions 0 and 2. Require zero sends on rejection. Repeat the 063 crash matrix and kill after poll and after action before reporting. Confirm original keys and no blind resend in a fresh process. Install the Python wheel without a JDK in 065. Roll back library, SDK and matching stores together. No upgrade path is required.

## Managed ABI 1 fields

The library exports relang_runner_abi_version(thread) returning int 1 on the owner thread (−1 otherwise), relang_runner_open(thread, bytes, length) returning a positive int64 handle or a negative error, relang_runner_call(thread, handle, bytes, length), relang_runner_result(thread, handle, output, capacity), relang_runner_close(thread, handle) and relang_runner_last_error(thread, output, capacity). All except open return int. Errors are -1 handle, -2 invalid input, -3 incompatible, -4 conflict, -5 storage or indeterminate commit, -6 guest failure. Limit each input to 16 MiB. Managed handles use a separate numeric range from step handles. The first ABI check or handle operation claims the isolate owner thread for both APIs.

Open accepts exactly {"abi":1,"semantics":"<relang_runtime_semantics>","source":"<script>","bindings":"<binding identity>","path":"<protobuf checkpoint path>"}. Supply script source. Compiled modules use the step API and named starts remain on the JVM. Reject receive expressions before actions because ABI 1 has no signal delivery call. Opening validates the script and any existing store. The host checks both exported ABI versions and runtime version before use.

Call uses {"op":"start"} or {"op":"status"} without other fields. All other calls require "executionId" (string) and "revision" (decimal string) copied from the preceding response. Operations:

- resume processes one eligible event, cancel closes the owner, poll requires "operationId" from the pending requests. Only one uncertain attempt may be outstanding for a live execution. Choose the next request to control reply order.
- success, failure and reconcile require "operationId", "attemptId", "commandKey" and nonempty "evidence". Success requires "value" (base64 LocalValue protobuf). Failure requires "message" (string). Reconcile either reports an observed receipt via success or failure, or uses op reconcile with "noEffect":true and "fenced":true to invalidate the attempt. The caller must fence any delayed send before asserting absence of effect.

Return a JSON object with executionId, revision, createdAt (decimal milliseconds string), lifecycle (uppercase), requests (array) and, when available, result (base64 LocalValue). Each outstanding request includes operationId, commandKey, name, argument (base64 LocalValue), deadline (decimal milliseconds string), and attemptId only if uncertain. Poll additionally returns work with the same fields including attemptId only for a newly committed attempt. Never execute requests from status. After process loss, inspect status and reconcile uncertain work. An identical confirmation at the current revision acknowledges the original receipt without running guest code again. A result read never repeats a call. A new call on that handle clears the prior result, even if the request fails.

When present, `nextWakeAt` is the earliest eligible UTC deadline as a decimal
millisecond string. Schedule one resume then refresh status. Exclude uncertain
attempts. A successful owner may still have work with a deadline. An optional
`recovery` value takes priority over polling and suppresses this deadline.
Use START for an interrupted start, RESUME for an admitted event or ready
continuation, CANCEL for a parked input that ABI 1 cannot correct. After −6
inspect status because the receipt may have committed even if guest code failed.
This diagnostic does not allocate a panic record or change the journal.

If `start` returns −6, copy the script diagnostic from `relang_runner_last_error`
before calling `status`, which replaces it. If status returns −4 with “No execution”,
the failed start saved no execution and issued no work. Report the original
script error to the caller. Do not retry the same script unchanged.
