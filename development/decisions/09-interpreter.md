# ADR 09 — Use the Truffle Bytecode DSL as ReLang's only interpreter

**Status** — Selected for the implementation. Production rollout remains subject
to [RFC 08](../../specs/v0.1/contracts/08-snapshot-v1.md), provider validation and operating measurements.

## Decision

Use one interpreter for the CLI, embedded programs, JVM workers and Native Image.
Parse and type-check once. Lower the checked program to a typed plan and emit
Truffle operations with explicit resume labels. Remove the executable AST,
the backend option and duplicate test tasks. Keep the shared parser, typed
values, diagnostics, debugger, durable worker and storage protocol.

A suspended execution belongs to the exact build that created it. There is no
automatic conversion between builds or fallback interpreter.

## Why this implementation

ReLang needs to preserve partially evaluated expressions and caller state across
processes. In the AST implementation every control-flow construct had to record
and replay a path through its nodes. The bytecode compiler instead describes
the live operands and lexical slots once per site. The same description drives
capture and restoration. The heap driver can preserve 3,002 frames without
depending on that many host stack frames. The [restart suite](../../relang-runner/src/test/java/com/relang/bytecode/DurableContinuationTest.java)
compares each suspension and effect with an uninterrupted continuation.

Keeping two implementations would require every new construct, error location
and checkpoint change to be specified and tested twice. Keeping just the AST
would retain the distributed resume logic and its dependence on the host stack.
Bytecode adds a lowering pass and a generated interpreter. It keeps the durable
control flow in a single compiler and supports explicit verification of the
caller chain before resumption.

## Evidence and limits

- Before removal, both implementations passed 1,162 core tests and 19 native
  interpreter tests each. The 14 recovery tests include 11 scenarios with 36
  resumes per mode across separate JVMs, native processes and mixed runs.
  The [crash tests](../../specs/v0.1/conformance/03-golden-resume-tests.md) cover 16 failure boundaries with
  a controlled provider. Real providers must still reconcile uncertain sends.
- The [qualification report](../../benchmarks/qualification.md) records
  warmed JVM throughput, file restore latency and snapshot sizes. Bytecode reached
  Tier 2 on every workload and improved throughput in all seven comparable cases.
  The AST could not compile the 48-handle program. The while restore p95 missed
  the proposed 10% limit in the first comparison. A longer paired run
  measured an 8.4% increase. Recheck on deployment hardware before release.
- The JVM distribution includes Truffle's optimizing runtime. Native executables
  retain the ahead-of-time interpreter. Adding runtime guest compilation to
  the native build exposed blocklisted methods during image generation.
  JVM throughput measurements do not establish native throughput.
- The debugger exposes read-only lexical bindings. Instrumented resumable calls
  retain up to 16 nested calls on the VM stack for stepping. Deeper frames can
  be absent from the live debugger. All suspended callers remain durable.

The consolidated build passed 1,160 core, 19 native interpreter, 14 mixed
recovery, 9 LSP and 18 compiler tests. A separate process check warmed a
recursive function with a loop and two waits for 25,000 invocations. Both
guest roots reached Tier 2. A native launcher restored the first wait and
a fresh JVM completed the second. The snapshot held five frames at each wait
and exactly two handles at completion. The result was 42.

## Embedding changes

Java integrations that directly referenced AST node classes, the function
registry or the AST builder must move to polyglot evaluation. The worker
and state verification APIs no longer take a backend argument. Treat each
frame's execution path as read-only. The Protobuf field numbers, format 1
header and existing bytecode frame layout are unchanged.

## Compatibility and rollback

1. Before deployment, inventory active execution IDs. Preserve the exact runnable
   native artifact or JVM distribution and JDK, the original source, launch
   options and versioned host bindings. Keep the mapping in the deployment
   system. The local file worker does not distribute or fetch executables.
2. Start new executions on the selected build with a new state file. Remove
   `relang.Backend` from context options and `-Dpolyglot.relang.Backend` from
   launch commands. Embedded hosts now construct `DurableWorker(store, source)`
   or pass bindings, clock and event hook after the source.
3. Route every subsequent operation, including replies, to the original build.
   Format 1 still includes the backend and layout. The selected build only
   accepts `bytecode`, `named-sites-v2` and matching build, source and bindings.
   On `RL3006`, preserve the file and recover its owner. Never rewrite a header,
   retry with another interpreter or rerun the source from the start.
4. To roll back, change the destination of **new starts only**. Keep the current
   build for its in-flight executions. Retire a build after its executions and
   pending provider outcomes have been settled. Preserve one authoritative file
   per execution throughout the transition.

The rollback check used both interpreters from revision `cfef29b` on JVM and
native targets. The new launchers rejected all four Protobuf checkpoints with
`RL3006` and left each file byte-for-byte unchanged. The four original launchers
resumed the same files to the expected result of 42.

The [migration plan](../history/bytecode-dsl-migration.md) lists the continuing checks.
