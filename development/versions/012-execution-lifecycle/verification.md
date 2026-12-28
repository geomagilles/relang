# 012 — Verification

## 2026-12-28 — Focused checks

Base `636fc5e` with local 012 changes, macOS arm64, GraalVM Community
25.6.5.1 and the Gradle wrapper. [Scope and pin](README.md) at `3195b86`.
[RFC 006](../../decisions/006-execution-lifecycle.md) has conditional maintainer
approval. The canonical contracts remain with the maintainer. No migration
or historical build comparisons. No numbered roadmap audit scenario is
assigned exclusively to 012.

- The 011 JVM reported RL2002 on both new self fixtures and the reference
  host rejected describe. The first worker tests lacked a durable start API.
  A pending step resume previously failed with a missing action result.
- Focused `:relang-core:test` runs covered ExecutionSelfTest, LauncherProcessTest,
  GoldenRecoveryTest, StepProgramTest, NamedEntryTest, LinkedEntryTest,
  DurableWorkerTest, ReLangResumabilityTest and WorkerLifecycleTest.
  The initial 142 worker and resumption cases passed. The two new JVM fixtures
  passed after installation. The two focused LSP classes passed all nine tests
  after reproducing a missing field hover. Both TextMate tests passed with
  `node --test relang-vscode/test/grammar.test.cjs`.
- Independent review found an input-only launcher bypass, a missing frame
  before the first transition and a direct Polyglot bypass. LauncherProcessTest
  reproduces these. WorkerLifecycleTest exposed terminal replacement, a public
  code identifier that varied with private arguments and a released timer
  shown as pending. The recovery hash still checks the exact launch.
- A clock callback canceled immediately before a send. A policy change and
  subsequent repair left a known unsent attempt in OutcomeUnknown. Confirmed
  with both codecs, including a second revision during invalidation. Retire
  only the sender's own unsent attempt and preserve a competing receipt.
  A send admitted before cancellation remains best effort.
- StepProgramTest reproduced admission without space for both host reasons.
  Reserve that space at the 16 MiB limit. CheckReference also tests cause
  references absent in the original failure description. The 011 inventory
  already enabled successful late delivery and suppressed failed owners.
  In the new schedule A resolves before acknowledgement, then B is sent
  once after restart without another guest transition.
- Two intermediate combined runs caught the clock and policy regressions
  and a runner test compiled against a description predating the new fields.
  Repeated direct test methods against the corrected worker with javac and
  java on the Gradle test classpath. Policy repair and competing receipt
  checks passed in JSON and protobuf.

## 2026-12-28 — Review candidate

Ran `./gradlew --continue verifyFast :relang-compiler:test :relang-native:runnerTest`
in 3m52s on the integrated tree based on `636fc5e`. All 1,893 JUnit cases
passed (1,759 core, 18 compiler, 47 LSP and 69 executed examples), no skips.
See each module's `build/test-results/test`. The JVM passed 148 conformance
cases. CheckReference passed restart, failure redaction, blocked admission,
cancellation and delivery checks. Java and native event transitions matched
byte for byte. The independent rechecks found no outstanding blocking issue.

Implementation digest
`438792ce3e5139825687a2cafa19234abb0ff53787afd6939016c1ba6e7e12fb`.
Compute SHA-256 over sorted repository paths excluding development/ and
specs/. Feed the UTF-8 path, NUL and binary SHA-256 of each file or symlink
target. The input digest matched before and after the successful run.

Full standard and native verification, including both packaged editors,
Writerside and standalone lifecycle traces, remain pending.

## 2026-12-28 — Review corrections

Review of `07c7227` exposed exhaustion of a one-send budget after an unrelated
signal or policy revision, loss of launch whitespace on CLI resume (RL3006)
and missing binding and clock overloads. Reproduced those gaps. The original
host also refused a committed dispatch during policy suspension. Per §§3.5
and 9.2, keep committed external work eligible while guest code is blocked.
CheckReference verifies publication and queued delivery across that boundary.

DurableWorkerTest uses a one-attempt budget with both codecs. Withdraw an
unsent intent only when its originating sender can prove it never called the
provider. The first combined run caught a timer that stayed ready after
the last uncertainty cleared. Recheck that decision in the same transaction.
WorkerLifecycleTest checks version refusal and the host clock. The launcher
uses the original spaced JSON after restart. Independent review repeated.

Reran `./gradlew --continue verifyFast :relang-compiler:test :relang-native:runnerTest`
in 3m55s on `07c7227` plus these fixes. All 1,901 JUnit tests passed with no
skips (1,767 core, 18 compiler, 47 LSP and 69 docs), all 148 JVM cases passed
and native events matched byte for byte. Implementation digest before and
after the run was `467a93359eb30bf3d07a619860943bb55c590097b6f4b6a1e744cef455f2f46d`.
Full standard and native checks remain pending.
