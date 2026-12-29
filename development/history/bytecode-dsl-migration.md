# Migrating ReLang to the Truffle Bytecode DSL

**Decision.** Use the Truffle Bytecode DSL for all new executions. The
[architecture decision](../decisions/09-interpreter.md) records the qualification,
tradeoffs and rollback procedure. The runtime has one compiler and one checkpoint
layout. Keep existing executions on their original binaries. Require [snapshot review](../../specs/v0.1/contracts/08-snapshot-v1.md) before
merging the format change. Production providers still need to demonstrate how they
reconcile uncertain outcomes under the [durable runtime contract](../../specs/v0.1/contracts/01-runtime-contract.md).
The [canonical draft](../../specs/v0.1/relang-spec-v0.1-canonique.md) and
[failure model](../../specs/v0.1/relang-failures-proposal.md) govern observable behavior.

## What the experiment established

[PR #19](https://github.com/geomagilles/relang/pull/19) replaces the instruction
scan from [PR #18](https://github.com/geomagilles/relang/pull/18). Phase 2 brought bytecode lowering into
`relang-core`. The interpreter, launcher and compiler now share the same pipeline.
The external effect probe stays in the test source set.

| Question | Evidence | Remaining limit |
|---|---|---|
| Can the compiler select a resume point itself? | Each potentially suspending call, `await` and checkpoint gets a generated save operation and matching restore label. | IDs depend on the source and the compiler's slot layout. |
| Can a caller survive a second suspension in a callee? | Recursive tests retain the unresumed callers. The combined range and recursion example suspends four times and returns 110. | A separate Protobuf test restores 3,002 bytecode frames. Spawn recovery remains open. |
| Can another process restore the checkpoint? | Eleven scenarios exercise 36 resumes per mode across fresh JVMs, native processes and alternating JVM/native processes. | Tested locally on macOS arm64 with GraalVM CE 25.6.5.1. The effect probe is test-only. |
| Are earlier effects repeated? | Each restart matches the live continuation's effect log at every suspension and the expected final sequence and value. | The probe appends to a file. It cannot establish delivery guarantees for an external service. |
| What gets rejected? | Tests reject modified source, legacy or future formats, wrong builds, bindings and backends, corrupt state and stale writes. | Each execution needs its original build. Host adapters must version their own bindings. |
| What if a worker dies during a send? | Across 16 crash boundaries a controlled provider records one physical send, one effect and one result consumed. | Recovery can wait indefinitely if the provider cannot confirm a receipt or invalidate an attempt. |

Run from the repository root with the [matching toolchain](../../CONTRIBUTING.md#prerequisites).

```sh
./gradlew :relang-core:test :relang-native:test :relang-core:nativeBytecodeTest \
          :relang-lsp:test :relang-compiler:test
```

The [restart suite](../../relang-runner/src/test/java/com/relang/bytecode/DurableContinuationTest.java)
uses live `continueWith` calls as its reference. The separate `nativeBytecodeTest` task
runs its 14 tests, including native-only and alternating JVM/native restarts. The
[native interpreter suite](../../relang-native/src/test/java/com/relang/NativeInterpreterTest.java)
also checks checkpoint compatibility through the actual `relang` executable.

## How a checkpoint works today

1. **Compile.** [BytecodeLowering](../../relang-core/src/main/java/com/relang/bytecode/BytecodeLowering.java)
   uses checked types and function signatures to plan evaluation and saved slots.
   [BytecodeCompiler](../../relang-core/src/main/java/com/relang/bytecode/BytecodeCompiler.java)
   emits Truffle roots from that plan. Each call, wait or checkpoint gets a positive
   module-wide ID, including sites inside interpolations. Zero means normal entry.
   Structured Truffle loops handle back edges. Proven synchronous calls retain
   their numbers during lowering and need no restore label. For each resumable site the compiler records its function,
   expected callee and slot count. One ordered set of in-scope variables and pending
   operands drives both save and reload instructions. It includes earlier arguments,
   intermediate results and loop counters. It can include unused variables.
2. **Suspend.** [DurableRoot](../../relang-core/src/main/java/com/relang/bytecode/DurableRoot.java)
   yields a `Suspension(site, pending, slots)`. The driver stacks caller continuations on
   the heap for resumable calls. A return resumes its caller. An unresolved wait or
   manual checkpoint returns control to the host. A managed worker also commits
   completed handle creations and observable reads before evaluating dependent code.
3. **Encode.** [BytecodeProgram.capture](../../relang-core/src/main/java/com/relang/bytecode/BytecodeProgram.java)
   walks the callers from outermost to innermost and saves the suspended frame last.
   Each frame has `execution_path = [-2, site]` and a map from binding names or temporary
   keys to typed values. The layout marker rejects phase 2 snapshots (`-1`).
   Handle values reference entries in a shared table by ID. The
   [versioned Protobuf schema](../../relang-core/src/main/proto/resumable_state.proto)
   also stores the source hash, awaited handle ID, header, operation history, buffered
   signals, terminal result and integrity checksum. The
   [runner](../../relang-runner/src/test/java/com/relang/bytecode/BytecodeRunner.java)
   commits `state.pb` via [CheckpointStore](../../relang-runner/src/main/java/com/relang/nodes/CheckpointStore.java).
   The source stays in `program.re`.
   Truffle objects, bytecode, the effect log and the compiler's site table stay outside the snapshot.
4. **Restore.** A new process recompiles the same source and decodes the snapshot.
   [ResumableState](../../relang-core/src/main/java/com/relang/nodes/ResumableState.java)
   registers the handles before decoding references to them. The adapter verifies the
   source hash, frame layout, caller chain, slot keys and counts, saved values and awaited handle.
   Capture and resume both require persistable values and handles owned by the execution.
   A declared type cannot predict every runtime value, including a failed action.
   A pending handle leaves the checkpoint unchanged. The deepest frame receives its saved
   slots and the handle result at its generated label. A manual checkpoint receives `unit`.
   When the frame returns, the driver resumes its caller with the return value. A new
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

The observed format 1 snapshot was 563 bytes, up from 304 bytes for the same Phase 3
probe. The additional 259 bytes include execution and build identity, integrity checks
and handle metadata. This small example exceeds the proposed 20% size budget
across format versions. Phase 5 compares backends using the same format.
IDs below are specific to this source and compiler build.

| Frame | Path | Saved values |
|---|---|---|
| Entry, waiting for `pay` | `[-2, 6]` | `$3` holds the earlier result of `effect(2)`. |
| `pay`, waiting for `h` | `[-2, 4]` | `n` holds 3, `h` references the pending handle and `$6` holds the result of `effect(n)`, also 3. |

The initial log is `2, 3`. With answer 7, `pay` returns 10 and the caller computes
`2 + 10`. Only 12 is appended. The final result is 12. Snapshot size varies with the saved values.

## Migration sequence and decision criteria

### 0. Establish the baseline — historical measurements unavailable

The interpreter returns 42 for `let x = await pending(); x;` and
`let h = pending(); let x = await h; x;` when the host supplies 42. A regression test
covers the AST bug that previously recreated the inline handle.

Phase 0 recorded no performance numbers. The [first comparison](../../benchmarks/results.md)
used Phase 4. Phase 5b repeated the workloads with Truffle guest compilation enabled.

### 1. Generate resume points — feasibility demonstrated

Keep the eleven restart scenarios and three rejection tests as regression coverage.
Move the native and mixed checks into a dedicated CI job with a pinned GraalVM.
The [debugger tests](../../relang-core/src/test/java/com/relang/DebuggerTest.java)
now vary instrumentation across Protobuf restarts in both directions.
Revisit the design if resumption ever requires scanning instructions or persisting VM objects.

### 2. Share the frontend — implemented

[ReLang.parse](../../relang-core/src/main/java/com/relang/ReLang.java) parses and checks the
source once. Bytecode lowering uses
the same tree, resolved signatures and expression types. The [typed plan](../../relang-core/src/main/java/com/relang/bytecode/BytecodePlan.java)
records evaluation order, branches, source spans and the slots saved at each suspension.
The checker validates argument bindings and parses embedded expressions in strings
before lowering.

**Exit criterion met.** [Integration tests](../../relang-core/src/test/java/com/relang/bytecode/BytecodeBackendTest.java)
verify syntax and type diagnostics including source locations. A typed function calls
`twice` and awaits twice in one expression. With inputs 5 and 11 the outer call returns 42
across fresh polyglot contexts and Protobuf round trips, using only ReLang builtins.
Three separate native interpreter processes give the same result.
The current interpreter rejects the old AST layout.

### 3. Reach language parity — shared corpus passes

The interpreter implements primitives, lexical scope, control flow, named and default
arguments, short-circuiting, records, products, pattern matching and builtins. The
[execution tests](../../relang-core/src/test/java/com/relang/bytecode/ExecutionSemanticsTest.java)
check values, evaluation order, failure messages and locations. They also restore
interruptions inside loops, arguments and nested calls. Invalid dynamic operands produce guest diagnostics.
The bytecode driver handles recursive calls on the heap.
A test suspends `sum(3000)`, serializes 3,002 frames and resumes with 1 to return 4,501,501.

**S4 decision.** Both interpreters passed the shared corpus before consolidation.
Restart probes check effect order across suspended defaults, records, products
and interpolations.

### 4. Qualify durability — S5 and S6, local worker implemented

- [RFC 08](../../specs/v0.1/contracts/08-snapshot-v1.md) defines the JSON and Protobuf contract.
  Keep earlier executions on their original builds. The worker refuses incompatible
  checkpoints before executing workflow code or sending a request.
- [DurableWorker](../../relang-runner/src/main/java/com/relang/nodes/DurableWorker.java)
  atomically commits the pending operation and continuation, then a send intent.
  It commits a resolution before acknowledgement or consumption. Unresolved waits
  retain their revision. A stale writer must reload the authoritative file.
- [Recovery tests](../../relang-runner/src/test/java/com/relang/nodes/DurableWorkerTest.java)
  cover aliases, suspended predicates, failure propagation, deadlines, signals, ordered
  branches, committed observations and winners. An unknown outcome blocks the workflow
  even after another branch wins. Reconciliation can settle a canceled owner's request
  without reopening the owner.

**Exit criterion.** Pass the [golden recovery tests](../../specs/v0.1/conformance/03-golden-resume-tests.md)
with crashes before and after each commit, dispatch and acknowledgement. Count physical
attempts, provider effects and consumed results separately. Block release on duplicate
committed effects, lost state, blind retries or silent acceptance of incompatible snapshots.

**Local results.** The [crash harness](../../relang-runner/src/test/java/com/relang/nodes/GoldenRecoveryTest.java)
compares fresh JVMs against a [versioned trace](../../relang-runner/src/test/resources/recovery/golden-v1.tsv).
It exercises a nested payment and an approval with a controlled clock. The test
provider retains receipts and can fence delayed sends. Preserve a single authoritative
file per execution. Review [S5](spec-delta-S5.md) and [S6](spec-delta-S6.md)
before expanding these results to distributed storage or real providers.

### 5. Verify tooling and operating costs — implemented, rollout on hold

**Tooling.** The [launcher](../../relang-core/README.md#debugging-a-program)
starts the Chrome inspector on a local port for JVM and native executables. Source statements
report the function, UTF-16 position and visible lexical bindings. Tests cover
shadowing, stepping into an expression body, stepping over a nested call, attaching
after a checkpoint and resuming a 22-frame recursive wait after detaching. The
[LSP session test](../../relang-lsp/src/test/java/com/relang/lsp/InterpreterDiagnosticsTest.java)
compares a diagnostic and its position with the interpreter and checks that an edit
clears the error. Tests run the actual JVM and native launchers and the
[binaries generated by relangc](../../relang-compiler/src/test/java/com/relang/compiler/CompiledProgramTest.java).
Compiled programs persist terminal state after a Protobuf resume.

**Debugger limits.** Source tags and local indexes serve live inspection only.
Checkpoint reconstruction still uses compiler-assigned IDs and named slots.
While instrumented, bytecode keeps up to 16 nested resumable calls on the VM stack
so stepping over a call can follow the source. Actual suspension converts them
to the usual durable frames. Deeper calls use the heap driver. The live debugger
may therefore show only part of a deep stack. Lexical scopes are read-only.

**Compiler changes.** Normal entry skips dispatch. A balanced tree selects validated
resume targets. The compiler eliminates continuation sites for functions
proven synchronous through at most 32 levels, including their parameter defaults.
Recursive cycles, waits and automatic commits retain their sites. The [isolated
experiments](../../benchmarks/BytecodeExperiment.java) compare synchronous calls
with heap yields and measure the cost of retaining unused bindings. Keep all
in-scope names in production so a debugger can inspect them after restore.

**Exit criterion.** Require functional parity on JVM and native targets. The proposed
limits are a 10% increase in p95 restore latency, 20% increases in snapshot and native
binary sizes, and a 15% throughput loss. The [initial results](../../benchmarks/results.md)
use the Phase 4 AST as a substitute baseline. Both sample sizes showed throughput
losses above 15% on loops and dispatch despite gains on recursion.

**Loop and dispatch follow-up.** The compiler now groups nested resume sites by
loop. Each enclosing block routes a restored ID to one child and the destination
clears the ID before normal iteration continues. Adjacent single-use values can
feed the next operation directly. The compiler resolves binary operators once
and retains the original location for dynamic errors. The [follow-up benchmark](../../benchmarks/loop-dispatch.md)
compares the same eight programs with Phase 5. While loop throughput rose
4.14× and median time to enter one of 96 resume sites fell 50.8%. Range
throughput still trailed the AST by 27.1% and restoring 48 handles
took 11.4% longer at p95. These runs used the fallback runtime.

### 5b. Qualify compiled execution — complete locally

The [warmed measurements](../../benchmarks/qualification.md) use the optimizing
runtime. Truffle compilation traces distinguish the guest from the host driver.
All eight bytecode workloads reached Tier 2. Seven AST workloads qualified.
The 48-handle AST exceeded the code size limit. All comparable bytecode throughput
medians improved. The while restore p95 exceeded the proposed regression budget
in the first run. A longer paired comparison measured an 8.4% increase.
Repeat on deployment hardware before rollout.

### 6. Select one architecture — Bytecode DSL

[ADR 09](../decisions/09-interpreter.md) selects bytecode based on explicit operand
capture, bounded host stack usage, durable recovery and guest compilation.
It separates the code decision from production deployment approval.

### 7. Consolidate — implemented

The AST builder, executable AST nodes, function registry, backend option and
second test matrix are gone. The parser, checker, compiler and worker share a
single execution path. The format 1 header retains the interpreter and layout
fields so incompatible snapshots fail closed. There is no checkpoint translator.

### 8. Stabilize — ongoing release checks

- Run the full corpus, native launchers, mixed-process recovery, debugger and
  controlled crash checks on each release candidate.
- Rerun the warmed benchmarks. Investigate compilation failures and latency
  regressions before expanding deployment.
- Keep the exact original executable, source and host bindings for each active
  execution. Verify that the new build refuses an older snapshot without writing
  to it and that the original build can finish it.
- Complete snapshot review and provider reconciliation checks before production
  rollout. Never duplicate external effects for a comparison.
