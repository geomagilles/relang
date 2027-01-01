# 039 — Verification

## 2026-12-31 UTC — HTTP GET

Implementation `5678e163294890b97c71fd77bff8f81cc0674532` on
`d587e8fdc7e1cd67c503d16fd5290ed476127e05`. Use the
[039 pin](README.md) for action outcomes and the GET guide. Apply
current declaration syntax and 067 named arguments. Existing grammar,
boundAction lowering, resume sites and tagged value encodings suffice.
See [RFC 023](../../decisions/023-http-get.md). No HTTP client, network
access, generators, redirects or response helpers are claimed.

- CheckReference.httpGet first failed linking the two strings with RL2024.
  A temporary JVM StepProgram and StepWire adapter passed 13 reference probes
  including 200, final 404, malformed response, local rejection, cutoff,
  lost replies and replay. No native execution.
- HttpBindingTest, StepHttpBindingTest and HttpProcessTest cover direct
  and imported calls, exact field types, strict headers, policy, older and
  newer binding refusal and fresh processes per event. Compare typed
  success and HttpStatus with the payment adapter's Declined data.
  HttpWorkerTest and ModuleLauncherTest check the explicit event, captured
  bytes and headers, no second send, uncertainty, invalidation and restart
  with JSON and protobuf. The parser warning and LSP definition test
  initially failed. Named arguments and a location inside the identifier
  passed on rerun.
- Five independent review perspectives cleared after reproducing and
  fixing lenient header validation, repeated keys in Python, direct
  module response identity, impossible URL outcomes and incomplete
  exhaustion guidance. A caller deadline mismatch was ruled out because
  the GET signature accepts only a URL. Header tests failed before the
  strict reader and passed afterward. The direct entry previously
  rejected the qualified reply. Forged success now fails even with a
  fresh checksum. Python's duplicate-key regression failed before the
  fix and all 63 SDK tests passed afterward.
- [Language Guide](../../../relang-docs/topics/reference-operations.md#http-get),
  [failures](../../../relang-docs/topics/reference-failures.md#failure-variants),
  [step](../../../relang-docs/topics/reference-step.md#http-commands),
  [worker](../../../relang-docs/topics/reference-runner.md#local-http-replies),
  CLI, Python, state and recovery pages cover the local limits.
  `:relang-docs:checkExamples` passed including fetch.load and pages.check.
  TextMate grammar tests passed.

## Native qualification

039 UNVERIFIED through 044 by request. Run `./gradlew verifyNative`
including `:relang-native:runnerTest`, CheckReference.httpGet, interpreter
and compiled HttpScenario, shared library and installed wheel success
and failure replay on the final candidate.

## Standard checks before publication

macOS arm64, Gradle 9.9.4, Java 25 toolchain, Node 24, Python 3.13.
Ran `./gradlew --no-daemon --continue verifyFast` twice, passing
again on 5678e16 after the Python fix. Used indexed inputs to exclude
unrelated untracked delivery examples. 2,420 core, 838 runner, 63 LSP,
19 compiler, 347 documentation, 63 Python tests and 275 JVM conformance
cases passed. Skill and roadmap audits, 37 automation tests and protected
specification checks passed. PR review and verifyAll pending.

## 2026-12-31 UTC — PR #117 review

Claude P2 reproduced with an ordinary http.relang taking Item. The CLI
expected http.Item before the fix. Detect the actual adapter call in
the parsed tree and retain local tags for unrelated modules. The CLI
regression includes a misleading comment. Document direct adapter tags
and the 60-second default cutoff with a fixed-clock walkthrough (P3).
ModuleLauncherTest and both HTTP binding suites passed, then verifyFast
passed again in 13m37s with 275 JVM conformance cases. Indexed inputs
excluding development records had SHA-256
`d377a4e5a41454e9e05d9cc395126fac621550a84bcbd7ff17e300b033297f2a`.

Claude reported zero pending findings on 66924e3. The first verifyAll
failed only testVSCodeHost. Its HTTP scope list put Int last. Corrected
the expected source order while retaining every token check. Independent
editor review cleared it and testVSCodeHost passed in 53s.

## 2026-12-31 UTC — Reviewed candidate

Claude reported CLEAN on `68b293bbdd98968b58be6ab998ffbc866238201a`.
The full `./gradlew --no-daemon --continue verifyAll` passed in 4m47s
with 95 tasks on the same isolated setup. Indexed input digest excluding
development records was `6b1ae00ea6103cd1be070f06f65bc7224ca805973305018944cb5c3589fc4761`.
2,420 core, 839 runner, 19 compiler, 63 LSP, 347 documentation,
41 IntelliJ, 63 Python tests and 275 JVM conformance cases passed.
Gradle reused unchanged results. The packaged VSIX installed and ran,
the IntelliJ distribution ZIP built and Writerside reported 181/181
with zero warnings and errors. Optional Kotlin configuration and searchable
options tasks skipped. Empty default TextMate and native test tasks give
no additional coverage. Grammar and packaged host checks passed.
Native qualification remains pending as above. Only delivery records
changed after verification.

## 2027-01-01 UTC — Reference example build

Claude found that reserving http.get broke the generic events.re fixture.
StepProgramTest.compilesReferenceRunnerExamples reproduced RL2024 and
now compiles and loads all five programs. Use fetch for the two generic
paths. CheckEvents expects the same action. Independent host review and
verifyFast passed in the isolated setup with 275 JVM conformance cases.
This supersedes the earlier candidate. Repeat full verification after
review. Native execution stays UNVERIFIED through 044.

## 2027-01-01 UTC — Final standard verification

After correcting the fixture and its README, Claude reported CLEAN on
`ad840d64645cc0a6317e801cc4631c24911a552f`.
`./gradlew --no-daemon --continue verifyAll` passed again in 5m13s
on that revision. Same isolated environment, input digest
`a74208d7cbd33d6ebd79822e20410973056e611afa75f67b3916c5a2ac0c0483`.
2,421 core tests including compilation of every reference example passed.
All other counts, packaging outcomes, skips and the native deferral
above remain unchanged. Only development records changed afterward.
