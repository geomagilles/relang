# 036 — Verification

## 2026-12-31 UTC — Starting point

On main 54e50da after PR 107 the JVM checker rejected both a list
of repeated handles and a typed empty list with RL2008. [RFC 019](../../decisions/019-positional-await.md)
covers the retained list, cursor and step tag 16. Worker snapshot 7
keeps its existing named locals. Canonical updates to contracts 08
and 10 remain separate maintainer work.

## Pending native qualification

The [combined run](#combined-native-qualification) closed this pre-merge hold.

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

## Combined native qualification

**Passed on 2026-12-31 UTC** at [a6a790f3f7cfebb08cc2719185cb01b998ad3b9b](https://github.com/geomagilles/relang/commit/a6a790f3f7cfebb08cc2719185cb01b998ad3b9b),
the main merge of [PR 108](https://github.com/geomagilles/relang/pull/108).
This closes the earlier native holds for all eleven increments.
The working tree was clean. The specification fingerprint, history and
range checks passed before and after the run.

On macOS arm64, set JAVA_HOME and GRAALVM_HOME to GraalVM Community
25.6.5.1 and put its bin directory first on PATH. Native Image reported
25.0.5.1. Gradle also had Corretto 21.0.6 available.
`./gradlew --no-daemon --continue verifyNative` passed in 35m 47s
with 26 tasks executed and 33 up to date. No native test was skipped.

| Origin | Passing cases on this revision |
| --- | --- |
| 026 | The C client verified typed failure identity against the JVM. The installed SDK checked failure encodings and nested causes. CheckReference and interrupted C recovery checked ABSENT_OPTIONAL. |
| 027 | types/fallible-defaults, durability/lazy-catch, modules/lazy-catch and grouped awaits exercised fallible replies, lazy backups and restart. Both queued orders returned 705. See the format refusal check below. |
| 028 | durability/bound-handler resumed in a standalone program. The interpreter ran handler absence, panic and catch-return diagnostics. C recovery interrupted the primary failure before a suspended backup. |
| 029 | durability/optional-unwrap, handles/unwrap-failure and unwrap diagnostics checked optional success, failure as data and invalid operands. The external runner checked the panic site. |
| 030 | durability/transitive-calls resumed nested frames and an omitted default. The managed C trace returned 42 with two command keys in either order. |
| 031 | handles/inspect, durability/handle-identity and source diagnostics exercised observations, aliases and restored identity. The shared trace returned 42 in either order. |
| 032 | durability/wait-await, handles/wait-failure and hidden-wait covered selection, collection and refusal. Both C and installed Python replayed either reply order. |
| 033 | durability/explicit-cancel and invalid-cancel ran. The external runner checked withdrawal. C recovery interrupted admission and the installed SDK reopened after withdrawal with one send. |
| 034 | The direct-join standalone program resumed four times. CheckReference, C and installed Python covered join recovery and both reply orders. |
| 035 | The direct-race executable resumed three times. The native compiler rejected removed-awaitables. The runner and SDK preserved the winner and accepted the losing reply. |
| 036 | positional-await and optional-positions resumed two and four times respectively. Both queued and positional-await appeared in runnerTest. The C trace returned 42 with two keys in either order. SDK and C checks covered withdrawal before collection. The native compiler rejected wait-list. |

The sorted 275 passing conformanceNative case names exactly matched
the JVM list from verifyAll. nativeInterpreterTest passed 22 tests,
:relang-runner:nativeBytecodeTest 23 and compiledProgramTest 35, including all 24
parameterized restart cases and the standalone event suite.
nativeCompilerTest built and ran programs and checked rejection spans.
managedRunnerTest passed the ABI and journal interruptions. runnerTest
exercised the external consumer against the shared library, including
all nine event scenarios, restart and byte-for-byte Java/native transitions.
pythonNativeTest passed 117 installed-wheel tests without skips.
Both isolated examples returned 705.

An additional Java host probe loaded the production library with
experiments/native-runtime/Runner.java. In memory, it changed only
the module tag of copies of the positional-await fixture. Tags 11–15
and 17 each returned −1 for incompatible format. The original tag 16
loaded and unloaded in the same isolate. This checks refusal on the
combined runtime. It does not claim support for older modules.

Local outputs were `relang-native/build/native/nativeCompile/relang`,
`relang-compiler/build/native/nativeCompile/relangc`,
`relang-native/build/native/stepLibrary/librelang.dylib` and
`relang-python/build/dist/relang-0.1.0.dev0-py3-none-macosx_26_0_arm64.whl`.
No release or other platform was qualified. Contracts 08 and 10
remain separate maintainer work.
