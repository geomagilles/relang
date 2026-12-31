# 037 — Verification

## 2026-12-31 UTC — Integrated payment binding

Implementation `6a9bab60b4fa0c4798906aa92bf5c3d81cbc71eb` against
`34a4e6ba79ef26ebf0c10d4b02c6ab68f8d92b2a` (merged 075).
Prerequisites 000, 033, 067 and 075 have dated passing records.
Compared `3195b864788809ef6384afd13fcf26a0c424f2ac` to main.
Use the current §11 record and union syntax, 067 positional rule and
existing module imports. No new grammar, token or retry syntax.
[RFC 020](../../decisions/020-payment-actions.md)
cover matching-build rejection, host projections and outcome validation.

### Focused checks

- New tests on the isolated baseline reproduced RL2004 for boundAction,
  failure metadata rejection and missing linked diagnostics. The first
  local integration compile was missing the extended External constructor.
  Fixed that and Truffle test source construction, then corrected the
  expected positional code and separated static and dynamic rejection.
- Ran `./gradlew --continue :relang-core:test --tests '*ActionBindingTest' --tests '*PaymentBindingTest' --tests '*StepProgramTest' --tests '*RuntimeFailureTypeTest' --tests '*FunctionEffectsTest' --tests '*ModuleLinkerTest' --tests '*StepDeadlineTest' --tests '*StepProtocolTest' :relang-runner:test --tests '*PaymentWorkerTest' --tests '*ModuleLauncherTest*' --tests '*JournalCodecTest*' --tests '*PaymentProcessTest'`
  on the integrated worktree. 192 core and 38 runner tests passed at that
  stage. PaymentScenario checks three outcomes from a saved wait using a
  fresh JVM per input. StepActionBindingTest verifies deadlines at the
  timestamp limit, no-effect and caller errors, captured policy, unknown
  and missing metadata and changed module rejection. PaymentBindingTest
  checks malformed family members and both wire codecs.
- PaymentWorkerTest checks both checkpoint formats, blocker repair, changed
  signatures, late evidence, resource migration, retained receipts and
  process death between two deliveries. ModuleLauncherTest checks ordered
  transfer fields, reload, trace, explicit events and redelivery. The LSP
  session reload case and Python unit suite passed.
- Independent reviews covered all five perspectives. Reproduced early
  timeout injection, grouped and constant reserved-name bypasses and loss
  of typed evidence on exhaustion. The new tests failed before the fixes
  and passed after them. Clarified adapter signatures, the committed trace
  and provider failures. Rechecks cleared these findings.

### Guide coverage

[Typed payments](../../../relang-docs/topics/reference-operations.md#typed-payment-actions)
covers business data, caller validation and transfers. Both copies of
`bindings/checkout.relang` with `payments.relang` execute the decline
trace. See [policy](../../../relang-docs/topics/reference-step.md#payment-commands),
[recovery](../../../relang-docs/topics/reference-recovery.md#recovering-a-payment),
[reload](../../../relang-docs/topics/reference-editors.md#reloading-an-action-signature)
and [CLI inputs](../../../relang-docs/topics/reference-cli.md#managed-events).
Checked local links and includes. `:relang-docs:checkExamples` passed.

### Fast verification

Used macOS arm64, JDK 21, Node 24 and Python 3.13. An isolated copy
of indexed files excludes unrelated untracked delivery examples.
`./gradlew --no-daemon --continue verifyFast` passed before review fixes
in 12m 58s and after them in 13m 22s. Final reports show 2,398 core, 790
runner, 343 docs, 63 LSP, 275 JVM conformance, 13 adapter and 59 Python
cases without failures or skips. TextMate and VS Code client checks passed.
Skill and roadmap audits and 37 audit tests passed. PR review, Writerside,
packaged hosts and full verification pending at publication.

## Native qualification

UNVERIFIED until 044. Run `./gradlew --continue verifyNative` on the
combined reviewed candidate. Include PaymentScenario via both interpreter
and compiled linkedPaymentRestarts, the native compiler, shared library,
CheckReference.linkedActions (restart and queued delivery), C runner,
native bytecode and the installed SDK payment reopen test. No native
execution in 037. No live or non-repeatable provider support.

## 2026-12-31 UTC — Review of f7b690e

The managed branch for caller deadlines lacked direct coverage. Added
`PaymentWorkerTest.callerDeadlineRejectsLocallyAcrossAnIndependentWait`.
`./gradlew :relang-runner:test --tests '*PaymentWorkerTest.callerDeadline*'` passed on JSON and Protobuf with
zero, negative and overflowing durations. No dispatch or attempt was
possible, including after reopening the checkpoint. An independent timer
resumed the owner with the original InvalidRequest. No runtime change
was needed. RFC 020 records why the final fence must accompany verified
family evidence. Independent rechecks cleared the decision and tests.

On the same indexed environment `verifyFast` passed again in 12m 34s
(13 executed, 35 up-to-date), including all 275 JVM conformance cases.

## 2026-12-31 UTC — Reviewed full verification

[PR 114](https://github.com/geomagilles/relang/pull/114) cleared review
on `cafa0b5c6f7fb60814f0c83efac6f3661b453646` with no outstanding questions.
The same indexed inputs as the review fast run passed
`./gradlew --no-daemon --continue verifyAll` in 4m 56s (44 executed,
51 up-to-date). No failures or skips in 2,398 core, 792 runner, 19
compiler, 343 documentation, 63 LSP and 40 packaged IntelliJ tests.
All 275 JVM conformance, 13 adapter and 59 Python checks passed.
Verified the installed VSIX signature reload, packaged IntelliJ ZIP,
TextMate payment tokens, client checks and real Docker Writerside build
with 181 inspections and zero warnings or errors.

Gradle skipped optional Kotlin configuration and searchable options.
TextMate uses dedicated checks. The generic native test task has no
sources. Native behavior stays UNVERIFIED per the [044 hold](#native-qualification).
The records-only update does not change suite inputs. Release checks
apply before publication. RFC 020 remains outside canonical contracts.
S6-FAMILY stays partial pending other bindings.
