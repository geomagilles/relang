# 040 — Verification

## 2026-12-31 UTC — Durable clock and explicit events

Implementation `7cc0207bf7f927cfa7ccb37c709bbacbe9405819` on
`47455a4681dd8009857d7baa6e4486a5f80c0099` after 037. Baseline
and 035 verified. Compared the pin `3195b864788809ef6384afd13fcf26a0c424f2ac`
with main for §§6.5, 8.1 and 9.2. Both timer overloads, now(), lowering,
source locations, highlighting and signatures already exist. The change
removes the step restriction and adds the [timer ledger](../../decisions/021-step-timers.md).
No syntax or editor feature changes. Signals remain separate in 041.

### Evidence

The first StepTimerTest compilation failed on missing protocol types.
StepTimerTest, StepProgramTest, StepProtocolTest and EngineReplayTest now
cover raw firing, eligibility, owner closure, panic, cancellation, alias
reads, captured UTC and replay. DurableClockTest and DurableWorkerTest
exercise both codecs, signed endpoints and overflow before registration,
forged deadlines and firing times, overdue ordering and withdrawals.
TimerProcessTest repeats one script across new JVM processes with both
managed and raw inputs. A temporary JVM StepWire adapter exercised
CheckReference timers and 18 recovery fixtures including lost writers.

Validation exposed two direct test resolutions and a second clock
read on the unmanaged path. Use the deadline in BytecodeBackendTest
and freeze one instant throughout resolution. Overlapping builds caused
class loading errors. A sequential `:relang-core:test :relang-runner:test`
rerun passed in 12m 1s with 2408 and 800 cases respectively.

All five independent review perspectives cleared after rechecks.
Reproduced missing depth reservation on timer-only publication and
contradictory wire commands in StepJoinTest and StepTimerTest before
fixing them. Added ordered firing diagnostics and reused the checked
example in the reference runner. The updated JVM timer probe passed.

### Guide and host coverage

[UTC reads](../../../relang-docs/topics/reference-time.md#reading-the-clock-after-a-restart)
runs [the three-event clock trace](../../../relang-docs/examples/time/step-clock.re)
with delayed delivery, a ready alias and a separate past deadline.
[Timers](../../../relang-docs/topics/reference-operations.md#timers)
covers ordering and overflow. [Raw steps](../../../relang-docs/topics/reference-step.md#delivering-a-timer),
[runner](../../../relang-docs/topics/reference-runner.md#scheduling-a-timer)
and [Python](../../../relang-docs/topics/reference-python.md#firing-a-compiled-timer)
cover scheduling, refusals and withdrawals. checkExamples passed.

### Fast verification

macOS arm64, indexed inputs in an isolated build excluding three unrelated
untracked example paths. `./gradlew --no-daemon --continue verifyFast`
passed before and after the fixes. Final run 13m 34s, 25 tasks executed,
23 up to date. 275 JVM conformance cases, 60 Python tests and 344 docs
tests passed. Full verification, Writerside and packaged hosts pending review.

## Native qualification

UNVERIFIED through 044. Run verifyNative on the reviewed range endpoint
for interpreter and standalone TimerScenario in both protocols, bytecode,
C and reference runner CheckReference.timers, shared library and installed
Python test_timer_after_reopen. Track any failures here and on the dashboard.

## 2026-12-31 UTC — Review of f118245

Reproduced RL3006 on cancellation with an advancing clock. Freeze the clock
for the whole withdrawal set including propagation. The JSON and protobuf
round trips now pass. EngineReplayTest, StepTimerTest and the compiler
identity test passed 36 cases including both mismatch directions described
in RFC 021. Both affected independent reviewers cleared the change.

Repeated verifyFast in 12m 53s on indexed implementation inputs
`a86b65a951de1984b8802c31cdaf3a6b1abaaddfa20e075c86c109f3f330f369`
excluding development records. 2410 core, 800 runner, 344 documentation
and 275 JVM conformance cases passed. Full verification pending re-review.

## 2026-12-31 UTC — Reviewed full verification

Claude cleared `f1510bd4d89ac59498d21e2c925d3996045f307b`
on [PR 115](https://github.com/geomagilles/relang/pull/115) with zero
findings and pending decisions. Same indexed environment and input hash.
`./gradlew --no-daemon --continue verifyAll` passed in 4m 32s,
32 tasks executed and 63 up to date. JUnit reports show no skips or
failures across core 2410, runner 800, compiler 19, docs 344, LSP 63
and IntelliJ 40. Reused the packaged IntelliJ test result. TextMate,
VSIX packaging and host checks passed. Docker Writerside passed 181/181
inspections without warnings. Optional Kotlin configuration and searchable
options tasks skipped. Empty native and TextMate JVM test tasks have no
sources. Dedicated editor tasks cover TextMate. Native remains deferred.
Skill, roadmap and specification audits passed. Only development records
changed after verification.

## 2026-12-31 UTC — Evidence corrections

Separated the deferred native restart check from the verified JVM plan.
Verified the withdrawal assertions in DurableWorkerTest and StepTimerTest
and corrected the compliance index. No build inputs changed since f1510bd.
