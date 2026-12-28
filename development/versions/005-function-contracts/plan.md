# 005 — Typed functions and ordered defaults

- [x] Start from [functions/named](../../../conformance/functions/named/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Unify signature lookup and invocation lowering. Suspend inside a default after two named arguments and count evaluations through recursive calls.
- [x] Replace required-prefix assumptions in ReLangTypeChecker and BytecodeLowering with required slots. Check sparse named calls, default evaluation after supplied arguments and a restart partway through binding. Verify return types for block fallthrough and explicit exits.
- [x] Remove implicit numeric assignment from ReLangType and the checker. Audit all callers including defaults, branches and inferred returns. Retain the two numeric alternatives in unions. Test mixed arithmetic and direct comparisons independently until 013 and 022. Migrate accepted Float slots by author choice before rejection. Test a suspended argument and verify the callee receives a Float, including on the external ABI.
- [x] Warn once per valid call after signature substitution, even for multiple repeated groups or nonadjacent positions. Exclude receivers, named arguments and omitted defaults. Include inline functions and built-ins. Assert warning ranges and silence on invalid calls. Test suggestions with a trailing positional argument and side effects. Never reorder or silently apply labels.
- [x] Replace the implicit assignment test in LetTypeAnnotationTest. In SignalPayload and DurableWorkerTest reject a Long in the Float field of Reply before queue mutation. Also reject a Double for Int. Use 1.0 in the valid Float case. Test both worker codecs, keeping original tags after restore. A valid payload containing Float fields 7.0 and 2.0 must divide to 3.5 after recovery. Preserve matching builds for archived inputs.
- [x] Resolve inferred forward returns before validating callers. Compile `fn f() = g() fn g() = 42 fn h(): Float = f()` in both declaration orders. Reject both, then accept `f() as Float`. With a Bool g and Int h reject both orders too. Preserve explicit exits and distinct alternatives. Never let an unknown type bypass a required check. Migrate StepProgramTest transfer fixtures off undeclared Any without losing the handle rejection.
- [x] Audit host-only signatures before rejecting unknown results. Give the local echo fixtures concrete parameter and result types on the managed and step paths. Keep dynamic host input outside ordinary checked expressions until validated. A typed await already returns `Int | Failure`. In events/queued validate all three awaited results at `Int | Failure` bindings and unwrap their successes before arithmetic. Preserve failure exits in the script. The named entry migration follows in 008. Verify both orders still yield 705 before 011 extends the adapter.
- [x] Run `./gradlew :relang-core:test :relang-lsp:test conformanceJvm`. Check the argument warning and its silence control in the same source over the CLI and LSP. Verify the TextMate scopes for defaults and labels in the packaged editors.
- [x] Run `verifyNative` to qualify the native interpreter, compiled programs, step ABI and reference runner on the candidate. Confirm the pre-change recovery policy and numeric tags in [the compatibility RFC](../../decisions/001-typed-function-and-signal-compatibility.md).
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) with `./gradlew --continue verifyAll` and record results in [verification](verification.md).

The original delivery base `b5d5261` matched the specification tree at
the original pin `1a2bbc0`. The current pin `2f7998c` preserves the canonical
text and grammar across the layout change. Integration with `f46a818`
also brought in the later optional navigation rules. These leave argument
and default evaluation order unchanged for 005.

Lowering keeps positional
value slots followed by omission flags in declaration order. Check that callers
and callees agree when required slots follow an omitted value. Exercise supplied
expressions, earlier defaults, later supplied values and recursive defaults
across separate processes with distinct results and an effect trace.
