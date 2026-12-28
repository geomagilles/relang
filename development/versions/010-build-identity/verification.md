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
