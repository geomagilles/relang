# 005 — Verification

## 2026-12-28 — Reproduction and initial tooling checks

Started from `b5d5261c57f64c2e65267e9f63fae6d324fbf163` on macOS arm64 with
JDK 21, Node 24.22.1 and Python 3.13.9. The base and full specification pin
contain the same committed `specs/` tree. Candidate changes remain in the
working tree of the dedicated branch.

- The pre-fix focused `FunctionContractTest` run found five failures in seven
  cases. It reproduced sparse default rejection, unchecked forward and block
  results, unknown annotations and a missing positional warning. The
  optional-required and invalid-call silence controls passed.
- The base did not reject an integer initializer in the new
  `LetTypeAnnotationTest` case. The test run also encountered a concurrent
  Gradle binary report write. Use integrated results for counts after the fix.
- Sparse binding and recursive recovery cases initially failed with `RL2020`.
  The new worker fixture initially accepted a Long into a Float signal slot in
  JSON and Protobuf. The isolated `DurableWorkerTest` suite passed after the
  ingress fix, before integration with the checker.
- `./gradlew --continue testVSCode verifyIntelliJ` passed TextMate tokenization
  and grammar refresh and loaded the packaged IntelliJ plugin. All ten IntelliJ
  tests passed without skips. This run covered the shared syntax and package,
  including the new functions fixture. The installed VS Code diagnostic test
  and full integrated checks are pending.

## 2026-12-28 — First integrated standard run

`./gradlew --continue verifyAll` exercised the working candidate above the same
base. JVM conformance passed all 91 cases, including exact warning diagnostics
and five fresh-process suspensions in sparse default binding. All 35 bytecode
and continuation tests passed. Both VS Code host phases passed, including the
installed VSIX. LSP passed 33 tests, runnable documentation passed 40 examples,
IntelliJ passed 10 tests and Writerside passed 181 inspections. There were no
skips in those suites.

The aggregate failed five of 1,503 core tests. Those controls expected invalid
function return annotations to be reported at a subsequent conversion. The
checker now reports the Boolean expression that conflicts with the Int result
annotation. The updated controls assert that first mismatch. A repeat on the
reviewed candidate is required.

The base and preliminary candidate JVM launchers each resumed two default
checkpoints and returned `223` with their matching builds. Each refused the
other build's checkpoint with `RL3006` without modifying it. The archived base
also completed the implicit Float script with `42` after recovery. The candidate
rejects that program on startup with `RL2001` and rejects its old checkpoint
before writing state. Repeat against the final installed artifact.

## 2026-12-28 — Review corrections and second integration run

Independent review reproduced missed warnings for equivalent optional and union
types, valid operations on numeric alternatives, and return checking for
reachable block results and legacy Failure propagation. New CLI controls
verified typed numeric lists, common record fields, awaitable branches, and
literal-true blocks that return from the function.

The focused aggregate using GraalVM Community 25.6.5.1 passed all 94 JVM
conformance cases, the LSP suite and 40 runnable documentation examples. The
core suite reported nine failures in 1,508 tests. The failing fixtures exposed
an inferred legacy handle whose reply provenance was lost and prior `Int`
annotations that excluded a Failure exit. A further review probe delivered a
malformed Float reply for an Int binding through the step API. The candidate
accepted the reply and emitted a dependent command. The fixes require an
integrated rerun, including the native ABI contract and the executable warning
and recovery cases.

## 2026-12-28 — Passing standard run before follow-up review fixes

`./gradlew --continue verifyAll` passed in 2m31s using GraalVM Community
25.6.5.1 and the JDK 21 Gradle toolchain. The tested implementation digest was
`64d764eb48b2e60049b3efb8f49f4f69aee302a0eb9fabaca3fa8881accc501e` for 556
paths by the [baseline digest method](../000-baseline/verification.md). All
1,609 JUnit executions passed without skips. The installed and unpacked VS Code
hosts, 94 JVM conformance cases, and 181 Writerside inspections passed.

The rebuilt runtime `61ed31de50fedb61f3316da29504df82a570878b00c3bcbc8b586a9a7b10e3e3`
passed the exact-base exchange tests again. Follow-up review confirmed the
original warning normalization and default-recovery results. It identified
additional paths for malformed dynamic values through a declared return,
record field or collection, and a declaration-order dependency in a default
that only calls a function. Those findings require another run before
publication. The native aggregate has yet to run on the final candidate.

See the [delivery plan](plan.md) for the remaining checks.

## 2026-12-28 — Corrected candidate and standard verification

The candidate before the native test fixture correction, above `b5d5261c57f64c2e65267e9f63fae6d324fbf163`, has
implementation digest `c48eeda5c3deddc9ebb9141ae6a70c371d9dd88db0cf77908c76a6c298e4d301`
for 561 paths and runtime identity
`40e157ef6cdcb0f0905d45f233abf716916aa67d9bd525cde34936fe019a2c6e`.
`./gradlew --continue verifyAll` passed in 2m22s with 39 tasks executed and
39 up to date. The macOS arm64 run used GraalVM Community 25.6.5.1, the JDK 21
Gradle toolchain, Node 24.22.1 and Python 3.13.9.

| Check | Evidence |
| --- | --- |
| Core test suite | 1,530 passed. Includes 20 function contract tests, 34 step tests, 60 worker tests and 18 execution-semantics tests. |
| JVM conformance | 96 passed, including five sparse-default restarts, grouped terminal blocks, handle coordination, typed propagation and both visible warning outcomes. |
| Tooling | 33 LSP tests, two TextMate tests and 10 IntelliJ tests passed. Both unpacked and installed VS Code host phases passed. |
| Documentation and compiler | 40 executable examples and 181 Writerside inspections passed. The JVM compiler passed 10 tests. |
| Compatibility | Both JVM builds restored their own suffix-default snapshots to `223`. Each rejected the other build's snapshot with `RL3006` without writing output or modifying the input. The older build restored its implicit Float script to `42`. The candidate rejected that source on startup and its checkpoint on restore. The matching loader accepted a module with `CHECK_BINDING`. The older loader rejected that operator before executing the module. |

All 1,623 standard JUnit executions passed with zero skips. The Gradle Kotlin
configuration guard and IntelliJ searchable-option tasks were skipped as in
the previous increment. The standard aggregate compiles native test sources.

Independent review rechecks cleared the reproduced blocker cases, including
declared return and compound type admission, typed handle observation after
restore, nested loop headers, dependency order for default expressions and
optional Failure propagation. The step tests confirm a rejected waited-for
reply leaves the previous state available for a valid retry. A reply already
committed early remains immutable under the existing generic step protocol.
See the [compatibility RFC](../../decisions/001-typed-function-and-signal-compatibility.md).

## 2026-12-28 — First native verification run

`./gradlew --continue verifyNative` used the same runtime and initial input
digest as the passing standard run. It passed 96 native conformance cases, 10
standalone compiler tests, 15 native bytecode tests, native compiler checks and
the external runner. The runner preserved commands and state across fresh
processes and matched the JVM in both queued event orders.

The aggregate failed only the native interpreter fixture
`sharesSignalAndTimerStateAcrossJvmAndNativeWorkers`. Its function declared
`Int` while both typed awaits could propagate `Failure`. The fixture now
declares `Int | Failure` and still checks the successful result `42` in both
hosts. The expanded case retains the signal and timer transitions and the
replay assertions.

## 2026-12-28 — Final revision verification

`./gradlew --continue verifyAll verifyNative` passed in 4m17s on the same
macOS arm64 host. Gradle executed 20 tasks and reused 75 outputs. The final
561 implementation and test inputs had digest
`a3a4b6be77ab6eaa6cf0f4335c58c793538d7534d0e26a2700336de5d8ec0` before and
after verification. The native fixture migration was the only change to
tested inputs after the preceding standard run.

| Boundary | Result |
| --- | --- |
| Standard tests, tooling and docs | 1,623 JUnit tests, both VS Code host phases, IntelliJ packaging, 181 Writerside inspections and 96 JVM conformance cases passed. |
| Native interpreter | 20 tests and 96 conformance cases passed. The migrated signal fixture exchanged state between JVM and native workers and observed `42` after resume and replay. |
| Compiled programs and recovery | 10 compiled-program tests and 15 native bytecode tests passed, including sparse defaults across five standalone-process restarts. The native compiler passed execution and diagnostic controls. |
| Library and reference runner | The runner matched JVM transitions in both queued event orders, preserved state and outbox for an invalid current reply, accepted a valid retry and restored five sparse-default checkpoints. It recovered a Float argument with its Double tag and completed the archive-only runtime checks. |

All 1,668 JUnit executions passed without skips. The applicable Gradle suites
ran. Native artifacts include `relang-native/build/native/nativeCompile/relang`,
`relang-native/build/native/stepLibrary/librelang.dylib` and
`relang-compiler/build/native/nativeCompile/relangc`. The installed JVM artifact
passed the matching-build and incompatible-build checks above.

The production grammar already parses these function forms. The increment
changes binding, static checking, lowering and runtime validation. IntelliJ
evidence covers its declared TextMate, delimiter and folding behavior. Modules,
spawning, target failure syntax, provider-specific action signatures and
release publication belong to subsequent scope. Hosted CI and maintainer
review of the [compatibility RFC](../../decisions/001-typed-function-and-signal-compatibility.md)
are recorded at the delivery pull request.

## 2026-12-28 — Hosted review on PR #42

The [first hosted run](https://github.com/geomagilles/relang/actions/runs/52197916512)
on `89c5d92` failed in the unpacked Linux VS Code host. The extension test
runner reported internal cancellation before Electron exited with code 1.
The same 1.151.1 build showed the failure on
[merged 004](https://github.com/geomagilles/relang/actions/runs/52190953345)
and completed both phases on the
[target base](https://github.com/geomagilles/relang/actions/runs/52193268445).
The next review-fix head reruns the same hosted check.

The three automated review findings reproduced on the published JVM artifact.
Calls included Failure from a supplied default when another default was
omitted. A string whose first interpolation exits the function gained an
unreachable String result. A typed terminal binding supplied an Unknown block
result after the binding checked its value. The follow-up tracks exits per
omitted parameter, preserves termination through interpolation, and uses the
checked destination type for a terminal dynamic binding or assignment.

The first follow-up passed `verifyAll` and all 98 JVM conformance cases.
Independent re-review also reproduced an order dependency in mutually
propagating defaults on both the published head and that candidate. An
in-progress exit summary could be cached before another default discovered
Failure. The planned native run was interrupted before testing because the
candidate needed this follow-up correction.

## 2026-12-28 — Review follow-up verification

The stabilized follow-up above `89c5d92d19b6468e877558a5901b55d784385905`
used 565 implementation and test inputs with digest
`6742e5a39934f91f943df15ba14535378b90ec39110fd6e40808cebfc5357faa`
and runtime identity
`df9fbaaf6a7a3a789f8e1a34586aab4c8a3f9f973050579e532a164515b2b01f`.
`./gradlew --continue verifyAll` passed in 2m16s with all 1,628 standard
JUnit executions and 98 JVM conformance cases. The compatibility exchange
passed again on the rebuilt JVM launcher.

Independent review verified both declaration orders for nested and mutually
dependent defaults with and without Failure. A supplied parameter bypassed
its default, and an omitted fallible parameter contributed its Failure exit.
The interpolation recheck distinguished expressions that always return from
expressions that can finish constructing a String. The terminal-binding
recheck preserved a known Int assigned to an optional binding and verified
runtime rejection of a wrong dynamic value. A valid retry from serialized
step state preserved the Long tag and emitted exactly one dependent command.

`./gradlew --continue verifyNative` passed in 6m47s on the same input digest.
All 98 native conformance cases, 10 compiled-program tests, 15 native
bytecode tests and 20 native interpreter tests passed. The native compiler
passed its executable and diagnostic controls. The runner matched JVM and
native event transitions in both queued orders, recovered through five
sparse-default checkpoints and passed archive-only recovery. All 1,673
standard and native JUnit executions passed without skips.

## 2026-12-28 — Interpolation loop exits

The next review reproduced an `RL2001` error on `bd5bcea` when a `break`
inside an interpolation made a literal-true loop fall through to an Int
result. The loop analysis now follows interpolated expressions in order. It
counts only reachable breaks and preserves the ownership of a nested loop's
body. A separate baseline comparison showed that the initial fix treated the
right side of a short-circuited Bool expression as reachable. The final change
checks left operands first and respects literal `false and` and `true or`.

Independent JVM tests reproduced the error before the correction and verified
reachable and skipped breaks with the changed checker. They confirmed `RL2001`
when a reachable break gave an Int function a Unit result. The terminal-block
and interpolation-break conformance cases returned `210` and `84` respectively.

The [next hosted run](https://github.com/geomagilles/relang/actions/runs/52200694971)
on `bd5bcea` passed the unpacked Linux VS Code phase and saw the same editor
cancellation in the installed phase. The retry passed the entire hosted
Verification job on that same commit. An independent Linux amd64 run using
the same 1.151.1 archive (`286f582d285a0bc8cb4c5cf3217fc5811544b39a`) also
passed both host phases. The VS Code harness now reports the active phase and
API operation on error and preserves the original exception. It runs both
phases with the existing assertions and version selection.

The rebuilt JVM runtime
`47265da75c789b4261f6ba3b1fa236fb979a2faf8f21d23eb8ffad845b0f8813`
and the archived baseline each restored their own suffix-default checkpoint
twice and returned `223`. Each rejected the other build's checkpoint with
`RL3006` without changing the saved input or creating an output. The archived
implicit Float script still returned `42` when restored by the matching
baseline. The new build reported `RL2001` on a fresh start and `RL3006` on
cross-build restore.

`./gradlew --continue :relang-core:installDist verifyAll verifyNative` passed
in 9m02s on macOS arm64 with GraalVM Community 25.6.5.1 and the JDK 21 Gradle
toolchain. The run covered the working changes above `bd5bcea` and recorded
the same digest for 567 implementation and test inputs before and after the
build, `e544fa790e811bc737280da54fdae686bbbd583e02c31e664aa0ebace187c634`.
Gradle executed 55 tasks and reused 40 outputs.

| Boundary | Result |
| --- | --- |
| Standard verification | 1,628 JUnit tests, 99 JVM conformance cases, both VS Code host phases, IntelliJ packaging, 40 executable examples and 181 Writerside inspections passed. |
| Native verification | 99 native conformance cases, 10 compiled-program tests, 15 native bytecode tests and 20 native interpreter tests passed. The native compiler passed standalone execution and diagnostic controls. |
| Reference runner | JVM and native transitions matched byte for byte in both queued event orders. Fresh-process recovery, archive-only recovery and both runtime load orders passed. |

The 1,673 JUnit executions passed without skips. The Gradle Kotlin
configuration guard and IntelliJ searchable-option tasks retained their
existing skip conditions.

## 2026-12-28 — Loop branch and assigned-list review follow-up

Hosted Verification passed on `62608a8`. The next review reproduced two
regressions against that head and the archived `specs` baseline. An `if` or
`match` branch that broke or continued contributed Unit to the expression
type. A list inferred from `[]` lost its eligibility for checked typed use
after assignment. The review also reproduced Java class names in typed
binding diagnostics.

- Valid `break` and `continue` statements end their branch without a value.
  The owning loop can still complete when it breaks or exhausts its range.
  Independent rechecks covered both exits in `if` and `match`, a typed call,
  a Boolean operand, nested `while` headers and range bounds, and a wrong
  type on a completing branch.
- Reassignment preserves deferred validation for an inferred empty-list
  binding. The same check applies after fresh-process restoration. An inferred
  return retains that eligibility when a different path returns `[]`,
  including a path from an omitted default. A mutated unknown list cannot
  select a runtime overload through the contextual-empty exception.
- Typed-binding errors identify ReLang type names and short declared record
  names. A bounded list preview identifies homogeneous or mixed element
  types. A record named `Int` remains distinguishable from the primitive.
  Other runtime diagnostics retain their previous wording.

The optional report about an always-exiting failure propagation in a typed
initializer also reproduced on the baseline. This follow-up preserves its
existing rejection. Accepting an expression whose every path exits in an
operand position is outside this regression fix.

The rebuilt JVM runtime
`781c961542aa1c336b1ef917fcd1b6413a157bd4f6e47e226c5a1ec6f2fc77e6`
passed the archived checkpoint exchange. Matching builds recovered twice and
returned `223`. Cross-build loads failed with `RL3006` without changing the
saved input or writing output. The archived implicit Float source completed
with `42` on the matching build. The candidate rejected that source and
its old checkpoint as expected.

The first frozen candidate passed the expanded JVM and native conformance
suites. The new overload assertion used a package-private String type
constant, which blocked the core JUnit build. The assertion now uses the
public type constructor and passed an isolated run on the rebuilt JVM.

`./gradlew --continue :relang-core:installDist verifyAll verifyNative` passed
in 5m25s on the same macOS host. The 574 implementation and test inputs had
digest `48432ecc85353c12f0502392c9fed179e7b5806d4419591f88677e44506c31f3`
before and after verification. Gradle executed 22 tasks and reused 73 outputs.

| Boundary | Result |
| --- | --- |
| Standard | 1,630 JUnit tests, 102 JVM conformance cases, both VS Code phases, IntelliJ packaging, 40 executable examples and 181 Writerside inspections passed. |
| Native | 102 conformance cases, 10 compiled-program tests, 15 native bytecode tests and 20 native interpreter tests passed. The native compiler passed standalone execution and diagnostic controls. |
| Reference runner | JVM and native transitions matched byte for byte in both queued event orders. Restart and archive-only recovery passed. |

All 1,675 JUnit executions passed without skips. The Gradle Kotlin
configuration guard and IntelliJ searchable-option tasks retained their
existing skip conditions.

## 2026-12-28 — Record field exits, typed block results and editor host review

The next review on `449e838` reproduced a record initializer that always
returns before construction. The archived baseline returned `1`. The PR head
reported `RL2001` for the apparent record result. The checker now accounts
for exits from field initializer expressions.

The review also identified a redundant `CHECK_BINDING` when the checker
already knows a block result has the declared type. On the published JVM
launcher, a 200,000-call identity probe with a 4,000-element list took 2.97s
with the block body and 0.41s with the expression body. The block result
now carries its checked type into lowering. A dynamic block result still
uses the runtime check. The same probe on the changed JVM lowering took
0.43s for each form. The structural regression test checks guard counts for
both forms, including mixed result paths and checked terminal stores. It
also verifies rejection of an invalid result after Protobuf restoration.

[Hosted Verification](https://github.com/geomagilles/relang/actions/runs/52207550975)
passed the unpacked editor phase and then failed in the installed phase.
The test labels identified an editor cancellation in
`vscode.executeCodeActionProvider` for the `RL2023` request. The earlier
Linux experiment reproduced the same stack when the editor's code-action
providers changed during a request. The host test repeats only that read-only
request once for the exact editor cancellation. A Linux run reproduced two
successive cancellations with an immediate retry. The final harness waits
100 ms and checks the document version before and after retrying. A second
cancellation, another error, or a document edit still fails. Independent
request probes verified all of those cases and preserved the original
assertions. The final harness passed both phases on the matching Linux
VS Code 1.151.1 archive without a retry. An injected burst of provider changes
also completed both phases with one retry in each phase.

The rebuilt JVM runtime
`546b7791730cf21cf1364ac338e5abd3b5da4e7ccd948c9226c9ec4ec8696fdf`
passed the archived checkpoint exchange. Matching builds recovered twice and
returned `223`. Cross-build loads failed with `RL3006` without changing the
saved input or writing output. The archived implicit Float source completed
with `42` using its matching build. Independent lowering review also compared
the saved frame paths, slot keys and Long element values of a statically
checked list returned after a checkpoint. Each matching module resumed to `[1]`.

`./gradlew --continue :relang-core:installDist verifyAll verifyNative` passed
in 11m49s. It started with digest
`f6c898a9664a182a1254120e41dc7d9463e8413fe0fcf310b97d171d66444c4b`
for 577 inputs. The editor-only retry delay changed during the native run.
Substituting the earlier editor test file reproduced that digest exactly.
The native interpreter passed all 103 conformance cases. The native suite
also passed the 10 compiled-program, 15 bytecode and 20 interpreter JUnit
tests, standalone compiler controls, fresh-process recovery, and both queued
event orders through the reference runner.

`./gradlew --continue verifyAll` then passed in 1m42s on the final editor
harness. The 577 inputs had digest
`bda26ea50c8220c5046c734e90ddf752b36074f151007268658531ba3fc8029f`
before and after the command. Both VS Code phases, IntelliJ packaging,
the 103 JVM conformance cases, 1,633 standard JUnit tests, 40 executable
documentation examples and 181 Writerside inspections passed. The combined
standard and native total was 1,678 JUnit tests without skips. The Gradle
Kotlin configuration guard and IntelliJ searchable-option tasks retained
their existing skip conditions.

## 2026-12-28 — Traversal items and match guard review

[Hosted Verification](https://github.com/geomagilles/relang/actions/runs/52210478434)
passed on `f54e8e2`. The unpacked phase retried one canceled `RL2023`
quick-fix request, and both VS Code phases completed.

The next review reproduced two more strict-checking regressions. The archived
baseline accepted a typed call from `any` on a reassigned empty list and an
optional typed result from an inferred function using `find`. The PR head
reported `RL2001` for the unknown item or optional result. It also rejected
a function whose first match guard always returned before the match could
produce a value. The same issue reproduced in a subject match pattern and
in a loop whose apparent break was in an unreachable arm.

Traversal item bindings inherit the receiver's applicable validation
provenance. A `find` result uses the receiver's element provenance, including
when a predicate is dynamic and an inferred function returns the optional
result. Independent checks verified typed calls on pristine, reassigned,
nested and legacy host lists. A restored Float was rejected before the
predicate helper could checkpoint. An inferred `find` returning a Float
also failed after restore at an `Int?` binding. Host overloads still require
statically admissible argument types.

Match result inference now follows pattern evaluation and reachable arms.
An earlier arm may still produce a value when a later guard always exits.
Unreachable arms contribute neither a value nor a loop exit. Direct probes
verified subjectless `none`, subjectful `none`, literal `if` branches,
Boolean operators whose right operand must run, and eager awaitable
coordination. A return in a statically skipped logical right operand can
still affect inferred returns, as observed on both the archived baseline and
the candidate.

The first aggregate reproduced `RL2006` in the existing
`interpolation-break` and `terminal-blocks` cases. The new literal-branch
analysis excluded the only syntactic Boolean result from a right operand
whose reachable branch transferred control to the loop. Verification was
interrupted before native compilation to preserve those operands and rerun
the affected suites.

A terminal operand no longer counts as a Unit value in the Boolean check.
An otherwise terminal branch expression can retain a type for lowering
without contributing a value to return inference. Independent review found
further examples where the archived build allowed the exit and the working
checker still validated that type as a real value. Typed destinations,
arithmetic, negation, `not`, `await`, casts and range bounds now check
types on paths that produce a value. If a logical left operand exits, the
right operand supplies no value. Awaitable operators still evaluate their
right operand when the left is a handle and the right always exits. List
items and field receivers follow the same rule. The terminal-operand fixture
covers 13 cases. The formerly rejected typed initializer that always
propagates a `Failure` now returns that `Failure` directly. Runtime
overloads still require a unique static match before lowering.

`./gradlew --continue :relang-core:installDist verifyAll` passed in 2m31s
with the final 585-input digest
`40b88966a1ea1f926290015d38450f9c7308499627042b369ebba68b162627b7`.
It passed all 107 JVM conformance cases, 1,633 standard JUnit tests,
both VS Code phases, IntelliJ packaging, 40 executable documentation
examples and 181 Writerside inspections.

The rebuilt JVM runtime
`341beebf7662c2a3d5e330b1a4622333188d90a130b1aec0288ba350d435adf1`
passed the archived checkpoint exchange. Matching builds recovered twice and
returned `223`. Cross-build loads failed with `RL3006` without changing the
saved input or writing output. The archived implicit Float source completed
with `42` using its matching build. All function conformance cases also
passed against the rebuilt JVM launcher.

`./gradlew --continue verifyNative` passed in 7m11s with the same 585-input
digest after standard verification. All 107 native conformance cases passed,
along with 10 compiled-program, 15 bytecode and 20 interpreter JUnit tests,
standalone compiler controls and reference-runner recovery. JVM and native
transitions matched in both queued event orders. Across both aggregates,
1,678 JUnit tests passed without skips. The Gradle Kotlin configuration
guard and IntelliJ searchable-option tasks retained their existing skip
conditions.

## 2026-12-28 — Inferred mutable binding review

[Hosted Verification](https://github.com/geomagilles/relang/actions/runs/52260897490)
passed on `e19b244`. The follow-up review showed that reachability analysis
also narrowed unannotated mutable bindings initialized from a literal `if`
or `match`, ruling out later assignments the archived baseline accepted.
That also reproduced with a conditional nested inside a list initializer.

[PR #43](https://github.com/geomagilles/relang/pull/43) proposes a separate
retry for the same VS Code operation. It targets `specs` and overlaps the
verified host test changes in this PR. It was open at this check. If it
lands first, reconcile the harness against the new target and rerun hosted
verification before relying on the result.

An unannotated binding that is reassigned keeps the types of producing arms
for assignment. Expression checks still use reachable values. Unchanged
bindings retain precision, as do reads before a first write when execution
order establishes it. Independent checks covered writes in interpolations,
shadowing, reads in an assignment's own right operand, and locals
reinitialized by a loop. Writes from deeper repeated scopes keep those
reads conservative. A skipped opaque value does not supply an unrestricted
assignment type.

`./gradlew --continue :relang-core:installDist verifyAll` passed in 2m23s.
It passed all 108 JVM conformance cases, 1,633 standard JUnit tests, both
VS Code phases, IntelliJ packaging, 40 executable examples and 181 Writerside
inspections. The reconstructed 587-input digest for the delivery commit was
`3e7285012d08c8a95091b24acd7b8e064dfbc8d5bbf1039ca01c13649d668a1a`.
The working checkout digest was
`777a702828aeb316b87335da315086db7148fa3cf999365ff7e53981b31ab82c`.
Only the separate, unstaged workflow instructions differed between these
input sets. Gradle did not consume those instruction files.

The rebuilt JVM runtime
`8ecc6ebb9ec51f96efd96e6249c424c1a66bc1d8e3a76c4773074a120142177c`
passed the archived checkpoint exchange. Matching builds recovered twice and
returned `223`. Cross-build loads failed with `RL3006` without changing the
saved input or writing output. The archived implicit Float source completed
with `42` using its matching build. All function conformance cases also
passed against the rebuilt JVM launcher.

`./gradlew --continue verifyNative` passed in 7m13s with the same tested
inputs. All 108 native conformance cases, 10 compiled-program tests, 15
bytecode tests and 20 native interpreter tests passed. Standalone compiler
controls, matching JVM and native transitions in both queued event orders,
and fresh-process reference-runner recovery also passed. All 1,678 JUnit
executions across standard and native verification passed without skips.

## 2026-12-28 — VS Code startup cancellations

Integrated the retry from [PR #43](https://github.com/geomagilles/relang/pull/43)
on top of `fdb44e3`. The tested `relang-vscode/test/run.cjs` blob was
`55e74b9aa948130088473a509a8a298065b8123e`. Eight controlled probes
covered immediate success, three cancellations followed by success, edits
during cancellation, delay, initial success and retry, an unrelated error
and persistent cancellation. The last case stopped at 20 seconds with
100 ms between attempts. Every edit invalidated the request.

`./gradlew --continue verifyAll` passed in 1m42s, including both VS Code
host phases and 108 JVM conformance cases. The earlier native results apply
because only the VS Code test harness and this record changed.

## 2026-12-28 — Literal conditions and reassignment

The archived launcher from `924092c0` (same core sources as `b5d5261`)
accepted all four review examples. On `f5c93de`, copying an `if` result,
calling a function with an inferred result, and skipping either `[]` or
an untyped `await` each led to `RL2001` on reassignment. A copied `match`
result behaved like the copied `if` result. Explicit binding types restored
the expected values in all five cases. Non-literal conditions also worked
in the four original cases.

The [upgrade notes](../../../SCRIPTING.md#upgrading-scripts) document this
compatibility limit. With the README change above `f5c93de`,
`./gradlew --continue verifyDocs` passed in 40s, including the Writerside
build and 41 examples with zero skips. The earlier standard and native
results cover the other suites. Only the README and this record changed.

## 2026-12-28 — Dynamic numeric and timer arguments

Compared seven JVM probes on the archived launcher and `a0c8dbe`. The
implicit Int assignment to Float now fails with `RL2001`. Both versions
reject `as Float` on dynamic inputs through bindings, parameters and
function results with `RL2022`. Multiplying the checked Int by `1.0`
returned `1.0`, `2.0` and `1.0` respectively.

The three timer calls accepted by the archive now fail with `RL2024`.
A Duration binding worked for both positional and named arguments. Calling
timer separately in each branch worked for a Duration or Timestamp choice.
These examples follow the existing ScalarTypeTest and FunctionContractTest
rules for static conversions and overload selection.

`./gradlew --continue verifyDocs` passed in 38s with the upgrade notes
and reference edits, including the Writerside build and 43 examples with
zero skips. Only documentation and this record changed, so the previous
standard and native evidence covers the other suites.

## 2026-12-28 — Required families and unreachable returns

The archived launcher accepted block and conditional returns of concrete
variants to a sealed family, while `b640a9b` rejected them. The updated
checker also accepts direct returns, unlike the archive. Family membership
now applies to required and optional slots. Independent review caught the
list check bypassing family membership. Tests cover both element orders,
siblings, unrelated records, absence and invalid downcasts.

The archive also accepted unreachable returns of another type in inferred
functions. The current build again returned `1` for both a literal branch
and a return after another return. Explicit annotations and incompatible
callers still produced `RL2001`, and an undefined name produced `RL2002`.

On the combined changes above `b640a9b`, `./gradlew --continue verifyAll verifyNative`
passed in 9m24s. Reports covered 1,643 standard and 45 native JUnit tests
without skips, including the up-to-date IntelliJ suite. Both VS Code phases,
43 documentation examples, Writerside, 109 JVM and 109 native conformance
cases, standalone compilation and runner recovery passed. The 589 delivery
inputs excluding development records and specifications had digest
`b7eaa14c719d87a81692ed4e04b40d025c48255ba0d2a76d1078362391292a0f`
before and after verification, using committed instructions for the separate
local workflow edits. Matching runtimes recovered twice and returned `223`.
Cross-build loads failed with `RL3006` without modifying saved state.

### 2026-12-28 — Joined handles, reachable operands and nested families

The focused run passed 174 tests. Replacing the candidate checker and runtime
type check with those from `d0db0a6` reproduced five failures in six JUnit cases.
Both timer restore codecs failed, as did skipped Boolean propagation, breaks
after terminal operands and nested family inference. All six passed with the
fixes. The control rejected a mistyped sibling with `RL3001` on both builds.
The shared `handles/returned-join` case covers calls, branches, data access
and a race whose nested result must survive. The README shows how to check
an inferred await result at the helper boundary.

On the changes above `d0db0a6`, `./gradlew --continue verifyAll verifyNative`
passed in 9m34s. Reports covered 1,651 standard and 45 native JUnit tests
without skips, including the up-to-date IntelliJ suite. Both VS Code phases,
Writerside, 110 cases on each launcher, standalone compilation and runner
recovery passed. All 14 function fixtures passed. Matching runtimes restored
twice and returned `223`. Cross-build loads failed with `RL3006` without
modifying saved state. The 591 delivery inputs had the same digest before
and after verification, excluding development records and specifications
and using committed instructions for separate local workflow changes.
Digest `2c91e121eddb49af07e5c9955aff90ce52e42fc3591b5f7ee69b36818dd69755`.

### 2026-12-28 — Unreachable while bodies

On `0e24647`, `onlyReachableWhileBodiesContributeExits` failed with `RL2001`
for propagation inside `while false`. The base returned `1`. The corrected
launcher returned `1` for that case, a skipped return and a condition that
returns before entering the loop. The latter two extend the base behavior.
All 28 FunctionContractTest cases passed, including diagnostics for undefined
names in skipped bodies and failures in reachable loops.

With the checker and regression test above `0e24647`, independent review
found no blocker. `./gradlew --continue verifyAll verifyNative` passed in
9m41s with 1,652 standard and 45 native JUnit tests, no skips, 110 cases on
each launcher, both VS Code phases, IntelliJ, Writerside and runner recovery.
Matching builds restored twice and returned `223`. Cross-build loads failed
with `RL3006` without modifying saved state. The same 591 delivery inputs
as defined above yielded `8c01cd3e19079784d1c3f17f5988871eb0c66c5a95b6d568ec020ee9df54fdd0`
before and after verification.

### 2026-12-28 — Range bounds that return early

Claude and Codex identified the same issue. On `e0da96d`,
`rangeBoundsStopInferenceInEvaluationOrder` failed with `RL2001`.
The base returned `1` for six combinations of an early return in either bound,
a skipped failure in the upper bound and both range operators. The corrected
launcher matched all six. All 29 FunctionContractTest cases passed, including
undefined names in skipped bounds and bodies and reachable failures.

Independent review cleared the shared visitor and test above `e0da96d`.
`./gradlew --continue verifyAll verifyNative` passed in 9m46s with 1,653
standard and 45 native JUnit tests, no skips, 110 cases on each launcher,
both VS Code phases, IntelliJ, Writerside and runner recovery. Matching
builds restored twice and returned `223`. Cross-build loads failed with
`RL3006` without modifying saved state. The same 591 delivery inputs as
defined above yielded `ad82302df4ff0c9dfa2e726dff86f6e1c39cf283554ca11acaf2b92ca3f8928c`
before and after verification.

### 2026-12-28 — Integrated specification layout and call reachability

`c7619c0` integrated `f46a818` with `2bdf331`. GitHub Verification passed
on that merge in run 52283902889. The original pin `1a2bbc0` and delivery
base `b5d5261` share a specification tree. The new pin `2f7998c` preserves
the canonical text and grammar while reorganizing files. The later optional
navigation changes at `f46a818` and the target's singleton None rules at
`9268952` leave the order of supplied arguments and defaults unchanged.
This run makes no claim of implementing the later optional type rules.

On `c7619c0` both new FunctionContractTest cases failed with `RL2001`.
With the checker changes, all 31 cases passed. The three predicate examples
and the omitted-default example returned `1` on both the archived launcher
and the candidate. Supplying the first argument still exposed the second
default's failure. Independent review found no blocker.

On this integrated candidate, `./gradlew --continue verifyAll verifyNative`
passed in 9m37s with 1,659 standard and 45 native JUnit tests, no skips,
110 cases on each launcher, both VS Code phases, IntelliJ, Writerside,
standalone compilation and runner recovery. Matching builds restored twice
and returned `223`. Cross-build loads failed with `RL3006` without modifying
saved state. Before and after verification the SHA-256 digest of tracked
paths and content hashes outside development records and specifications was
`f9e889f618ee019c99348c24164f430de5bf6dea4dee06b017657555e09dd007`.

### 2026-12-28 — Contextual lists with a terminating first element

On `b189696`, `listsThatExitBeforeProducingAnElementAcceptContextualTypes`
failed with `RL2001` for a typed predicate parameter. The archived launcher
returned `1` on all five probes, as did the corrected candidate. All 32
FunctionContractTest cases passed, including a control rejecting a concrete
Boolean where the predicate expects an integer. Independent review cleared
the change. All 14 function fixtures passed. Matching runtimes restored twice
and returned `223`. Cross-build loads failed safely with `RL3006`.

On the checker and test changes above `b189696`, the command
`./gradlew --continue verifyAll verifyNative` passed in 9m04s with 1,660
standard and 45 native JUnit tests, no skips, 110 cases on each launcher,
both VS Code phases, the up-to-date IntelliJ suite, Writerside, standalone
compilation and runner recovery. The tracked input digest defined above was
`278bdb7ed7580ec188e6afae75f5a18764aba6fd1e7d094b4e9cebb62813b804`
before and after verification.

### 2026-12-28 — RFC acceptance and mixed reply migration

The maintainer accepted RFC 001 in `aea00a2`. GitHub Verification passed
on that commit. The previous launcher accepted an inferred integer or host
reply in arithmetic. The current checker reports `RL2006`. The new README
example checks the binding as `Int` and returns `3`. A string reply failed
at the binding with `RL3001`. All 45 documentation tests passed with
`./gradlew :relang-docs:checkExamples :relang-docs:test`. The only changes
since `deae08e` are the root README and development records. The remaining
standard and native suite inputs are unchanged.

The follow-up to `c5b8cf3` covers untyped Failure fields and mixed lists
in the same migration guidance. The three annotated probes returned
`true`, `q` and `true` on both launchers. The combined README example
passed with all 46 tests under `:relang-docs:checkExamples :relang-docs:test`.
Only the README and this evidence changed.
