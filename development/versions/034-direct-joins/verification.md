# 034 — Verification

## 2026-12-31 UTC — Starting point

Started at ae467d3 after 032 and 033 merged. Compared pin 2f7998c
and the current §6.4 and failure §4.6. Later blocker changes leave
direct join identities, source order and decisive cause rules intact.
The 033 JVM reported RL2008 for `wait (a and b)`. A managed failure
requested cancellation of the other request or withdrew a receive.
Migrated callers needing cleanup to explicit cancellation and tested
both traces across restart. The step validator previously rejected
every handle join.

Use the existing member and infix syntax. A successful wait projects
a left-associated product of the original direct handles. A failed
join stores one decisive cause. Explicit cleanup and terminal owner
closure are separate. A managed race can still request cancellation of
unshared leaves. Step rejects races before dispatch, including ambiguous
dynamic disjunctions. Give opaque Boolean operands an explicit Bool
annotation when needed. See [RFC 017](../../decisions/017-step-composites.md)
for module tag 14, join history and terminal panic recovery. Canonical
updates to contracts 08 and 10 remain separate maintainer work.

## Pending native qualification

UNVERIFIED until the combined run on merged 036. Include conformanceNative,
the direct-join compiled program and its four restarts, both event
orders through the step library and worker, CheckReference.joinRecovery,
C worker recovery and the installed SDK tests. No native probe ran.

## 2026-12-31 UTC — Focused verification and independent review

- On macOS arm64 with GraalVM 25.0.1, the installed JVM conformance
  harness passed handles/join, handles/returned-join and
  durability/direct-join. EventScenario returned 42 in both orders.
  A JVM adapter using StepProgram passed the reference host's
  joinRecovery, explicitCancellation and queued cases for all seven
  fixtures. This exercises the journal independently of native loading.
- Ran `:relang-runner:test` for DurableWorkerTest, ManagedProtocolTest,
  LauncherProcessTest and GoldenRecoveryTest.replaysEveryQueuedEchoOrder.
  All 190 tests passed. Checked fresh-process identity, multiple joins
  sharing a receive, explicit graph and private cancellations, a managed
  race sharing a join operand, late success and owner closure.
- All 323 documentation, 63 LSP and 37 IntelliJ cases passed, as did
  both VS Code hosts including the installed VSIX. Verified two isolated
  grammar copies. Checked 13 coordination examples and the step join
  trace returning 4. The [guide](plan.md#language-guide-coverage) links
  the new examples and restrictions.
- The initial core suite exposed the obsolete dynamic join rejection
  test. The next run showed that reassigned opaque operands could still
  hide a race. Count all assignment writes before trusting a reply alias.
  Independent review also found two joins for one dynamic chain and a
  rejection of nested Boolean disjunctions. Reproduced both on the
  JVM, lowered one chain and propagated admitted Boolean results.
- Independent review found an oversized panic could lose decisions
  and a corrupt terminal state could omit a pending join. Require complete
  history and replay settlements with their resolution clock before
  closing the ledger. Document the two hosts' treatment of discarded joins.
  All five review perspectives and affected rechecks cleared the fixes.
  `./gradlew --no-daemon --continue :relang-core:test :relang-runner:installDist pythonTest`
  passed 2,355 core tests and 56 Python tests. Rechecked the JVM traces.

## 2026-12-31 UTC — Fast verification

`./gradlew --no-daemon --continue verifyFast` passed in 10m 50s.
Core 2,355, runner 657, LSP 63 and documentation 323 passed without
JUnit skips. All 268 JVM fixtures, 13 adapter checks, 56 Python tests,
grammar validation and the client checks passed. Both local audits and
24 audit tests passed. PR review and full standard verification remain
pending at publication. Native execution remains on hold.

## 2026-12-31 UTC — Review corrections on PR 106

Reproduced both reports on dd43121. The 49th operand could exhaust
checkpoint nesting after dispatch. The step compiler also rejected a
Boolean disjunction over two fields of a reply. The corrected compiler
rejects excessive static depth at the join and preserves Boolean reads.
Admission reserves space for products of pending joins under RFC 017.

The focused StepProgramTest and StepJoinTest Gradle run passed. After
independent rechecks found a later join could invalidate a queued reply,
an isolated javac run passed all nine affected JVM cases, including
wait and await across 48 distinct replies, 49-position refusal, nested
graphs, a closed owner, Boolean fields and three-command queue recovery.
The Java reference checks compiled. Run the new CheckReference restart
case during the held native qualification. A newly formed product must
still fit whenever the program saves it. All affected reviewers cleared
the corrections.

## 2026-12-31 UTC — Redelivery and admission

The next review confirmed both original fixes. Identical queued and
settled replies now keep their original admission after another join
forms. Admission cannot predict whether a pending product will be
saved. The step guide and a last-reply test make this conservative
limit explicit. The reference check exercises three
commands with retries on both sides of settlement.

An overlapping verifyFast run compiled the new queue test against
classes built before validateQueuedReply was added. Rebuilding the
updated tree with ./gradlew --no-daemon --continue :relang-core:test
:relang-docs:checkGuideExamples :relang-runner:installDist passed all
2,364 core tests and guide checks. The Java reference tests compiled.
The focused JVM probe, affected independent reviews and local audits
passed. Full standard verification remains pending.

## 2026-12-31 UTC — Full standard verification

Claude cleared the four points on PR 106 at
`8a6dbebcc5f2059b1a5b241a77abb9b133e440ad` after reviewing RFC 017.
The final review was by inspection. Codex reported no findings.
Local checks on macOS arm64 with GraalVM 25, JDK 21 for IntelliJ,
Node 24, Python 3.13 and Docker passed. The review corrections passed
`./gradlew --no-daemon --continue verifyFast` in 10m 50s.
`./gradlew --no-daemon --continue verifyAll` passed on the clean reviewed
commit in 4m 25s, reusing unchanged results.

- Core 2,364, runner 657, LSP 63, compiler 19, IntelliJ 37 and
  documentation 323 passed without JUnit failures or skips.
  All 268 JVM fixtures, 13 adapter checks, 56 Python tests, grammar,
  client and packaged VS Code checks passed.
- Writerside passed 181 inspections without warnings or errors.
  Confirmed direct and nested joins, the depth bound and
  join_resolution_time in the rendered webHelpRL2-all.zip chapters.
- Gradle skipped the conditional Kotlin configuration error check and
  three searchable-options tasks. All required standard checks passed.
  Native execution remains [pending](#pending-native-qualification).
  The completion update changes only development records.
