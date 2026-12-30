# 027 — Verification

See the [plan](plan.md) for the required checks.

## 2026-12-30 · Initial probes

At c15de90 on Linux with JDK 21, ReLangTypeChecker accepted !Int and
let catch = 1. It rejected read() catch 0 with RL1002 and await a or b
over timers with RL2006. Step, runner and continuation tests rejected
the new fallback syntax before the grammar change.

## 2026-12-30 · Focused checks on c15de90 plus local 027 changes

- The initial integrated core run exposed two failures in 2,159 tests.
  Grouped an awaited arithmetic operand and checked the known alternatives
  of opaque fallbacks before deferring the runtime operator check. The
  combined LSP, documentation and selected runner tests passed.
- Reproduced acceptance of a redundant second catch, rejected Boolean
  and unary uses of valid opaque successes, and an invalid assignment to
  a success-only slot. The final isolated type run passed 463 cases.
- A direct bang on an opaque reply would panic on an invalid none. The
  queued echo fixtures therefore group each wait, check a !Int temporary,
  then project its success. The two reply orders give 705. Each failure
  position preserves identity. Both Float and none are rejected before
  retry, which issues the dependent command exactly once.
- Independent review found that erasing the success-only slot type in
  compiled modules allowed a handled failure back into the slot. Reproduced
  on /11. Stopped the first verifyFast run to update the descriptor.
  [RFC 015](../../decisions/015-catch-success.md) is pending acceptance.
  The /12 focused Gradle run passed all 158 tests in StepProgramTest,
  Fallible*, BytecodeBackendTest and ExecutionSemanticsTest with zero skips.
  Loading /11 is refused. The corrected step checks refuse an incompatible
  success slot and preserve none and nested failures across reload.
- Isolated worker tests covered both codecs, a fresh JVM in the fallback
  and retry after admission. The 54 Python unit tests, tokenizer and copy
  checks passed. Native and installed-wheel execution remain deferred.
- The first complete fast run found a stale /11 expectation in
  OrderedProductTest. Updated the current version and refusal matrix
  (/10, /11 and /13). All 13 focused cases passed. Four inferred success
  slot checks covered fresh JVM restoration with JSON and Protobuf.
- Corrected verifyFast passed, including 238 JVM cases, 2,976 JUnit
  tests across core, runner, LSP and docs with zero skips, 54 Python
  tests, 13 adapter checks and tokenizer coverage. Independent language,
  recovery and tooling review corrections are included. Full verification
  and PR review remain open. Native execution awaits the complete series.

### Review and integration with 068

- Integrated main at 12f749c. Kept both sets of editor probes and
  continuation tests. Corrected the LSP document version sequence.
- Addressed all three initial review findings. Accept compatible caught
  replies as bounds and record receivers, distinguish failure-free
  unknowns in diagnostics and require grouping on both range endpoints.
  The runtime location includes the new parentheses.
- Independent follow-up review covered compound operators. Retain the
  known result type alongside the opaque success. Reject incompatible
  timestamp subtraction, keep derived and negated assignments usable
  and check incompatible default types. Corrected the test declaration
  order, field and bound spans and the ordinary request fixture.
- ./gradlew --max-workers=4 --continue verifyFast passed in 31m 03s.
  241 JVM cases and 3,032 JUnit tests (2,219 core, 606 runner, 59 LSP,
  148 docs) passed with zero JUnit skips. Python passed 54 tests and
  the adapter passed 13. All nine focused fallback typing tests passed
  separately. Full verification and final review remain open.

### Second review

- Preserved known numeric alternatives through negation and Bool through
  logical operations. Regression cases now reject mixed arithmetic and
  incompatible Bool and String assignments at compile time. Documented
  grouping for range and slice bounds. Independent re-review found no
  remaining issues in these changes.
- ./gradlew --max-workers=4 --continue :relang-core:test :relang-docs:test
  :relang-lsp:test passed all 2,426 tests without skips in 1m 11s.
