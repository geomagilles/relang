# 036 — Verification

## 2026-12-31 UTC — Starting point

On main 54e50da after PR 107 the JVM checker rejected both a list
of repeated handles and a typed empty list with RL2008. [RFC 019](../../decisions/019-positional-await.md)
covers the retained list, cursor and step tag 16. Worker snapshot 7
keeps its existing named locals. Canonical updates to contracts 08
and 10 remain separate maintainer work.

## Pending native qualification

UNVERIFIED until the combined verifyNative run on merged 036. Include
conformanceNative, the positional-await standalone executable with two
restarts, the wait-list compiler diagnostic, queued and positional-await
in :relang-native:runnerTest, reference cancellation and both event
orders, C recovery and the installed SDK including unsent withdrawal.
No native probe ran during implementation.

## 2026-12-31 UTC — Focused checks

- On macOS arm64 with GraalVM 25 the JVM launcher passed durability/positional-await
  and diagnostics/wait-list, optional-position and catch-list. The step
  adapter returned 42 in both orders. The isolated JVM reference harness
  passed all nine event cases and positional cancellation. RunnerFixtures
  generated the positional module.
- Independent review found an oversized join could block an earlier
  receipt, an active list needed two more levels in managed reply
  admission, and a deferred event could bypass cursor validation.
  Added compiler preflight, depth accounting and validation on snapshot
  load. Repeated positions share one depth reservation. Updated the
  [host limits](../../../relang-runner/README.md) and step guidance.
- Gradle with --no-daemon --continue passed :relang-runner:installDist,
  202 selected runner tests in DurableWorkerTest, ManagedProtocolTest,
  LauncherProcessTest and GoldenRecoveryTest.replaysEveryQueuedEchoOrder.
  The latter reported queued and positional-await orders 0 and 1 under
  JSON and protobuf with fresh processes. :relang-lsp:test passed 63,
  :relang-intellij:test 39, :relang-docs:checkExamples 341 and pythonTest 57.
- The initial run caught escaped parentheses in a VS Code hover and
  a missing compile dependency on the Truffle API for the JVM failure
  fixture. Updated the hover comparison and both consumer test classpaths.
  The rerun passed :relang-core:test (2,384), :relang-compiler:test (19),
  :relang-runner:test (58 selected in RunnerSessionTest and the corruption
  case in DurableWorkerTest), testVSCodeHost and the tokenizer checks.
  Both extension hosts ran despite unrelated marketplace messages.
  Rechecked the list expression with a visible counter across two restarts.

## 2026-12-31 UTC — Fast verification

`./gradlew --no-daemon --continue verifyFast` passed in 12m 9s.
The reports include 2,384 core, 683 runner, 19 compiler, 63 LSP,
341 documentation, 274 JVM conformance, 13 adapter and 57 Python
checks. GoldenRecoveryTest covered both event orders for queued and
positional-await in both codecs. All five independent perspectives
cleared on recheck. Skill and roadmap structure passed alongside
24 audit tests. Full verification and PR review remain open.

## 2026-12-31 UTC — Optional and union operands

PR 108 review found that static checks alone covered the runtime list
branch for optional and union inputs. Added [optional-positions](../../../conformance/durability/optional-positions/program.re).
The conformance adapter passed. Ten fresh JVM launches returned four
suspensions and true under each of JSON and protobuf. They exercise
absence, a repeated handle and both branches of a scalar or list operand.
The compiler tests and Java test compilation passed. The standalone
optional-positions binary remains UNVERIFIED until merged 036.

## 2026-12-31 UTC — Full standard verification

On macOS arm64 with GraalVM 25, after Claude confirmed the new case
and no remaining findings, `./gradlew --no-daemon --continue verifyAll`
passed in 12m 47s on `43676a80b036f2dda4ba5289aac098ea37254b4e`.

- 2,384 core, 683 runner, 19 compiler, 63 LSP, 341 docs, 39 IntelliJ,
  275 JVM conformance, 13 adapter, 57 Python and two tokenizer tests.
  No JUnit skips or failures. The editor checks include installed VSIX
  and IntelliJ host tests. Packaging passed.
- Writerside passed 181 inspections without warnings or errors. Checked
  the list collection, step limit and saved positions in webHelpRL2-all.zip.
- Existing prefix syntax, names and tokens need no new grammar rules.
  The runtime reuses ordinary handle observations. No new worker command,
  event or wire field applies. No release or migration was requested.
- Gradle skipped the conditional Kotlin configuration error check and
  three searchable-options tasks. All required standard checks passed.
  Native execution remains [pending](#pending-native-qualification).
  The completion update changes only development records.
