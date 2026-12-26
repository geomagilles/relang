# Migrating ReLang to the Truffle Bytecode DSL

**Recommendation.** Proceed with an opt-in bytecode backend alongside the AST interpreter.
The compiler can now resume nested calls without inspecting Truffle instructions.
The next decision is whether the backend preserves ReLang semantics and can meet the
[durable runtime contract](Governance/01-runtime-contract.md). Keep the AST as the
default until the release criteria below pass. This is an implementation proposal.
The [canonical draft](../relang-spec-v0.1-canonique.md) and
[failure model](../relang-failures-proposal.md) govern observable behavior.

## What the experiment established

[PR #19](https://github.com/geomagilles/relang/pull/19) replaces the instruction
scan from [PR #18](https://github.com/geomagilles/relang/pull/18). Phase 2 moves the backend into
`relang-core`. [Select it per polyglot context](../../../relang-core/README.md#experimental-bytecode-dsl-backend)
with `relang.Backend=bytecode`. The interpreter, launcher and compiler default to the AST.
The external effect probe stays in the test source set.

| Question | Evidence | Remaining limit |
|---|---|---|
| Can the compiler select a resume point itself? | Each call and `await` gets a generated save operation and matching restore label. | IDs depend on the source and the compiler's slot layout. |
| Can a caller survive a second suspension in a callee? | Recursive tests retain the unresumed callers. The combined range and recursion example suspends four times and returns 110. | Deep stacks, failures, cancellation and collection traversals need separate coverage. |
| Can another process restore the checkpoint? | Eight scenarios exercise 25 resumes per mode across fresh JVMs, native processes and alternating JVM/native processes. | Tested locally on macOS arm64 with GraalVM CE 25.6.5.1. The native runner is experimental. |
| Are earlier effects repeated? | Each restart matches the live continuation's effect log at every suspension and the expected final sequence and value. | The probe appends to a file. It cannot establish delivery guarantees for an external service. |
| What gets rejected? | Three tests cover modified source, a legacy caller frame and a resume site from the wrong function. | Complete schema, type and build compatibility checks remain open. |

Run from the repository root with the [matching toolchain](../../../README.md#prerequisites).

```sh
./gradlew :relang-core:test --tests 'com.relang.bytecode.*' \
          :relang-core:nativeBytecodeTest :relang-native:test
```

The [test suite](../../../relang-core/src/test/java/com/relang/bytecode/DurableContinuationTest.java)
uses live `continueWith` calls as its reference. Both core tasks run its 11 tests.
The JVM task also covers the language entry point. The native bytecode task runs eight
scenarios both entirely in native processes and alternating between a JVM and the native
runner. The [native interpreter suite](../../../relang-native/src/test/java/com/relang/NativeInterpreterTest.java)
also runs the typed two-wait program through the actual `relang` executable.

## How a checkpoint works today

1. **Compile.** [BytecodeLowering](../../../relang-core/src/main/java/com/relang/bytecode/BytecodeLowering.java)
   uses checked types and function signatures to plan evaluation and saved slots.
   [BytecodeCompiler](../../../relang-core/src/main/java/com/relang/bytecode/BytecodeCompiler.java)
   emits Truffle roots from that plan. Token index plus one
   identifies each call or await. Zero means normal entry. Negative program counters
   select loop headers internally. For each site the compiler records its function,
   expected callee and slot count. One ordered set of in-scope variables and pending
   operands drives both save and reload instructions. It includes earlier arguments,
   intermediate results and loop counters. It can include unused variables.
2. **Suspend.** [DurableRoot](../../../relang-core/src/main/java/com/relang/bytecode/DurableRoot.java)
   yields a `Suspension(site, pending, slots)`. A caller yields its own record around the
   child's continuation. The innermost record points to the pending handle.
3. **Encode.** [BytecodeProgram.capture](../../../relang-core/src/main/java/com/relang/bytecode/BytecodeProgram.java)
   follows that chain from caller to callee. Each frame has `execution_path = [-1, site]`
   and a map of string slot numbers to typed values. Here `-1` is a frame layout marker.
   Handle values reference entries in a shared table by ID. The
   [existing Protobuf schema](../../../relang-core/src/main/proto/resumable_state.proto)
   also stores the source hash and awaited handle ID. The
   [runner](../../../relang-core/src/test/java/com/relang/bytecode/BytecodeRunner.java)
   writes `ResumableState.toProtoBytes()` to `state.pb`. The source stays in `program.re`.
   Truffle objects, bytecode, the effect log and the compiler's site table stay outside the snapshot.
4. **Restore.** A new process recompiles the same source and decodes the snapshot.
   [ResumableState](../../../relang-core/src/main/java/com/relang/nodes/ResumableState.java)
   registers the handles before decoding references to them. The adapter verifies the
   source hash, frame layout, caller chain, slot counts, known slot types and awaited handle.
   A pending handle leaves the checkpoint unchanged. The host or test runner resolves the
   handle with an integer answer before resumption. The deepest frame receives its saved slots
   and that answer at its generated label. Its return value resumes its caller. A new
   suspension retains callers still waiting on the stack.

### Inspect a real checkpoint

After building the native runner, use a temporary directory and the Protobuf CLI.
The `effect` function is a test probe that appends its argument to a log and returns it.

```sh
work=$(mktemp -d)
runner=relang-core/build/native/bytecodePoc/runner
cat > "$work/program.re" <<'PROGRAM'
fn pay(n: Int): Int {
    let h = pending();
    return effect(n) + await h;
}
effect(effect(2) + pay(3));
PROGRAM
"$runner" "$work" start
protoc --proto_path=relang-core/src/main/proto \
  --decode=com.relang.proto.ResumableStateProto resumable_state.proto < "$work/state.pb"
"$runner" "$work" 7
cat "$work/effects.log"
```

The observed snapshot was 302 bytes. Its contents explain why the two earlier
effects do not run again. IDs below are specific to this source and compiler build.

| Frame | Path | Saved values |
|---|---|---|
| Entry, waiting for `pay` | `[-1, 35]` | Slot 0 holds the earlier result of `effect(2)`. |
| `pay`, waiting for `h` | `[-1, 24]` | Slot 0 holds `n = 3`, slot 1 references `h`, and slot 2 holds the result of `effect(n)`, also 3. |

The initial log is `2, 3`. With answer 7, `pay` returns 10 and the caller computes
`2 + 10`. Only 12 is appended. The final result is 12. Snapshot size varies with the saved values.

## Migration sequence and decision criteria

### 0. Establish the baseline — in progress

Keep the existing JVM and native suites. Add an AST regression for `let x = await pending(); x;`
alongside `let h = pending(); let x = await h; x;`. With a recorded result of 42, the
former recreated a pending handle on the AST while the latter returned 42. The bytecode
POC consumes the answer directly. Track this discrepancy independently of the migration.
Compare both backends with the specification when they disagree.

Record cold startup, steady throughput, peak memory, snapshot bytes, native binary size
and p95 time from reading a checkpoint to the first resumed instruction. Compare
equivalent saved work, including deep recursion, long loops and many live handles.
No performance advantage has been measured yet.

### 1. Generate resume points — feasibility demonstrated

Keep the eight restart scenarios and three rejection tests as regression coverage.
Move the native and mixed checks into a dedicated CI job with a pinned GraalVM.
Add a test that varies bytecode instrumentation while preserving the logical layout.
Revisit the design if resumption ever requires scanning instructions or persisting VM objects.

### 2. Share the frontend — implemented for the experimental subset

[ReLang.parse](../../../relang-core/src/main/java/com/relang/ReLang.java) parses and checks the
source once. The AST builder consumes the checked tree by default. Bytecode lowering uses
the same tree, resolved signatures and expression types. The [typed plan](../../../relang-core/src/main/java/com/relang/bytecode/BytecodePlan.java)
records evaluation order, branches, source spans and the slots saved at each suspension.
Unsupported constructs, including those in unused functions, produce `RL2019` before any
code runs. There is no per-function fallback.

**Exit criterion met.** [Integration tests](../../../relang-core/src/test/java/com/relang/bytecode/BytecodeBackendTest.java)
compare syntax and type diagnostics including source locations. A typed function calls
`twice` and awaits twice in one expression. With inputs 5 and 11 the outer call returns 42
across fresh polyglot contexts and Protobuf round trips, using only ReLang builtins.
Three separate native interpreter processes give the same result.
Both backends reject the other backend's checkpoint layout. The bytecode host currently
accepts integer resolutions. Failure propagation and snapshot compatibility remain open.

### 3. Reach language parity — S4 decision

Port synchronous features in groups. Start with primitives, scope and control flow,
then add named and default arguments, short-circuiting, records, products, pattern matching
and builtins. Exercise suspension in operands, helper calls and traversal state as those
features become available. Add recursion depth limits or a runtime-managed call stack
if stress tests exhaust the Java stack.

**Exit criterion.** Run the shared corpus on both backends. Resolve every unexplained
difference in values, failures, evaluation order, effect traces or diagnostics. If parity
or maintenance costs are unacceptable, retain AST and reuse the expression tests.

### 4. Qualify durability — S5 and S6

- Publish a [snapshot RFC](Governance/05-snapshot-rfc-policy.md) before changing
  production storage. Specify an explicit backend and format version, exact compiled
  module and binding identity, frame layout, logical site and typed slots. Keep legacy
  AST snapshots on their matching builds. Reject incompatible input before workflow
  execution or dispatch, preserving the original state. Test JSON and Protobuf readers.
- Replace direct file overwrites with atomic, versioned storage. Fence stale writers.
  Persist operation identity, evaluated arguments, policy, deadline, pending record and
  continuation together before dispatch. Commit a resolution before exposing it.
  Resuming without a resolution must leave the wait pending.
- Extend the integer answer path to success and typed `Failure`, alias preservation and
  failure propagation. At S6 include committed race winners, timers and signals. Track
  unknown external outcomes independently and reconcile them before any unsafe retry.

**Exit criterion.** Pass the [golden recovery tests](Governance/03-golden-resume-tests.md)
with crashes before and after each commit, dispatch and acknowledgement. Count physical
attempts, provider effects and consumed results separately. Block release on duplicate
committed effects, lost state, blind retries or silent acceptance of incompatible snapshots.

### 5. Verify tooling and operating costs

Exercise the real CLI, `relang-native`, `relangc`, LSP, debugger stepping, variable scopes
and source mappings on the new backend. Benchmark the generated dispatch and saved slots
before optimizing. The POC scans labels on entry and records all in-scope variables.
Measure the benefit of omitting synchronous call sites and dead slots.

**Exit criterion.** Require functional parity on JVM and native targets. Proposed initial
regression budgets against phase 0 are 10% for p95 restore latency, 20% for snapshot and
binary sizes, and 15% for throughput loss. Review the measured trade-offs before adoption.

### 6. Roll out and retain a rollback path

Enable bytecode for selected new executions, then expand only after the preceding checks
pass. Compare traces with controlled providers in CI. Never run both backends against
real effects for comparison. Roll back by routing new executions to AST and retaining
the exact build for each in-flight execution. Retire a build only after those executions
finish or an explicit migration produces separately validated compatible state.
