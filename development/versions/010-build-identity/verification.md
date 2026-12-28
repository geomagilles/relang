# 010 — Verification

## 2026-12-28 — Review candidate

Base `bbf392e` on macOS arm64 with GraalVM Community 25.6.5.1 and the Gradle wrapper.
The [pinned scope](README.md) applies. Later numeric and absence plans do not affect matching-build recovery.
[RFC 004](../../decisions/004-matching-build.md) has conditional approval for the runner format.
The canonical runtime contract remains a separate maintainer update.

- On 009 a warm runner resumed to 42 after removal of its compiled module.
  The reference host also called the handler with missing code. CheckIdentity
  compares bytes and invocation counts across refusal and restoration.
- Focused StepProgramTest failures reproduced bad live slots, duplicate resolution
  orders and overflow with a pending handle. CheckVersions reproduced a mislabeled
  runtime accepted during patch selection.
- DurableWorkerTest reproduced fractional JSON version acceptance and a future
  protobuf version being masked by an unknown handle status. All 74 worker tests
  passed after checking versions first. ModuleLauncherTest and compiler tests
  exercised source selection and embedded execution.
- Independent reviews covered the loaders, worker, saved state, native dispatch,
  regression coverage and documentation. No syntax, editor protocol, tokenization
  or diagnostic range changes are required for host admission.

The initial combined run compiled the new pending-handle regression before
the bound fix and reported that single failure. On input SHA-256
`6c5849fcb91f2bc6e7795f7973e655334ff0ede6dee8bb2f4df03e858d25e7af`
(sorted paths and content digests excluding development records and specifications),
`./gradlew --continue verifyFast :relang-native:runnerTest :relang-compiler:test`
passed in 2m52s. All 146 JVM cases, 1,667 core, 68 documentation, 46 LSP
and 17 compiler tests passed with no JUnit skips. The native runner checked
fresh JVM recovery and mismatched pins. Relabeled libraries test routing only.

The runner pins language identity at start. Verifying the compiler identity
of an externally supplied module at first load remains a separate decision.
Full verification, packaging, editor hosts and final native checks remain pending.

## 2026-12-28 — Review of 0065159

Reproduced selection of another host's higher patch and the incorrect
`IncompatibleCode` for a missing target. Partitioned the catalog by exact
semantics. The new native fixture reports a different identity. CheckIdentity
rejects its installation and its use as a saved pin, keeps both catalogs
independent and resumes the original once. The unknown execution goes through
ReferenceRunner. The native -7 case exercises error translation directly
without exhausting a real isolate.

Independent re-review found no outstanding defect. On input SHA-256
`69cbf079ae2efd2b524e0a5298921560ca16a5c82ba062243a40bea15d17772b`,
`./gradlew --continue :relang-native:runnerTest` passed in 1m35s.
Full local verification and native qualification remain pending.

## 2026-12-28 — Review of 1fb120c

The historical qualification script compiled the current host against
archived libraries without validation exports and opened runner/1 records.
Restored the original experiment and checked the entire qualification
directory except its README against `30c1e4a` with `git diff --exit-code`.
The historical matrix was not run and provides no current qualification.
The runtime guide now directs publishers to `ready(id)` before sending.
`./gradlew --continue :relang-docs:build` passed in 41s on input SHA-256
`98f126dfeb853acb7a8cfc3bf0f0da763bc01586cf41cc295db79225ef59cda3`.

## 2026-12-28 — Review of 0f6d910 and local qualification

The review summary identified a stale worker diagnostic. Matched all three
`[RL3006] IncompatibleCode` prefixes against ResumableState and SnapshotException.
ModuleLaunch also hashes the selected entry and raw argument JSON.
The correction was made during the host checks before the documentation
tests and staging. Compared the staged Writerside topic with the final source
byte for byte. The only changed suite input was that topic.

`./gradlew --continue verifyAll verifyNative` passed in 9m28s.
Final input SHA-256 excluding specifications and development records was
`2c5505cebd5e4f90f12d5b66c8e0d6703c4602ce7b20280af38a4a0f745aa93f`.

- 1,812 standard JUnit tests. Gradle reused current core, LSP, compiler and
  IntelliJ results and ran the 68 documentation tests. Both VS Code host modes,
  packaging, grammar, examples and Writerside passed.
- 47 native JUnit tests ran across compiled programs, bytecode and interpreter.
  JVM and native launchers passed 146 cases each. Native runner tests recovered
  the imported call once after refusals without premature sends.
- No JUnit skips, errors or failures. IntelliJ's conditional Kotlin configuration
  and searchable options tasks were skipped. Release qualification and historical
  reader comparisons are outside scope.

First-load compiler identity remains open. Any change to compiled artifacts
requires renewed verification before completion.

## 2026-12-28 — Approved first-load check

The maintainer approved ReLang-step/6. The new StepProgramTest failed on /5.
Both that test and CheckEvents now change only the compiler fingerprint and
require rejection before first start. Independent review found no open issue.
`./gradlew --continue verifyFast :relang-native:runnerTest` passed in 3m12s
on input `c775f82e63709d912ff997cf9952915b82837342a956056dc28f83b910e231eb`.
For this SHA-256, concatenate each sorted Git path in UTF-8, a zero byte and
the raw SHA-256 of its content (link target for symlinks). Include tracked
and nonignored untracked files except specs/ and development/.
Full verification of this format remains pending.

## 2026-12-28 — Final qualification of step/6

Tested `4fe0795` with the native README and embedding guide clarification
requested by review. Final input digest per the procedure above was
`ed4b4b07492461924a2d2817cc8acff4a9612485523499a601793aac3b43e663`.
The two documents changed during host checks before the documentation
tests. The staged Writerside topic matched the final guide byte for byte.
Independent review confirmed the load error and recovery advice.

`./gradlew --continue verifyAll verifyNative` passed in 9m39s on the same
macOS arm64 toolchain. All 1,813 standard and 47 native JUnit tests passed
without skips. Gradle reused current core, LSP and IntelliJ tests. The
conditional Kotlin configuration and searchable options tasks were skipped.
Both VS Code modes, packaging, documentation build, grammar checks, 146 cases
per launcher, standalone compilation, native bytecode, interpreter and
runner recovery passed. The native host refused a changed fingerprint and
completed the restored imported call once. No historical qualification
or release build was requested. RFC 004 conditions are met for 010.
Canonical contract 10 updates remain separate.
