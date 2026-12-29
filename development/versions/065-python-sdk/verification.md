# 065 — Verification

## 2026-12-29 · Integrated SDK

Base `7ed5772`, macOS 26.5.1 arm64, CPython 3.9.6, JDK 21 and GraalVM Community
25.6.5.1+2.1. The 789 sorted non-ignored paths and contents outside development
and specs retained digest `5635c9d3e4c6ea36eab9abb23c871071eb5da9888c0cd79cc18f6f48fe9b4ad6`.

- `./gradlew --continue verifyFast pythonNativeTest` passed in 1m20s with
  13 tasks executed and 37 reused. Core 1573, runner 391, LSP 48 and docs 75.
  JVM conformance 155/155. Both structure audits and 28 Python audit tests passed.
- Fast checked 24 SDK unit tests. Installed all 46 SDK tests in a fresh venv
  outside the checkout with Java removed from the environment. No failures or
  skips. Both examples printed 705. The wheel under `relang-python/build/dist/`
  targeted macosx_26_0_arm64 and measured 10,528,235 bytes in this run.
  The [documented compiler command](../../../relang-python/README.md#build-and-install)
  matched the 3,653-byte queued fixture byte for byte.
- Both reply orders matched the eight 064 reference responses. Core snapshots
  use deterministic map ordering and restore in a fresh process. Managed recovery
  retained the original execution and command keys and delivered three distinct
  attempts per order. A handler exited with code 86 after recording the provider
  result. A new process reconciled the exact receipt without sending again.
- Earlier checks caught Python 3.9 async mock detection, unreadable managed
  handle references and stale pre-send expiry evidence. Regression tests also
  cover timer and cancellation races with a live handler, competing isolates,
  refusal after a simulated PID change and invalid nested failures.
- Limits include local platform wheels, trusted matching libraries and the
  managed ABI 1 script restrictions from [064](../064-native-runner/verification.md).
  No package index publication, Linux native qualification or release run.
  Hosted checks, automatic review, full verification and native qualification pending.

## 2026-12-29 · Review regressions

Hosted verification and `./gradlew --continue verifyNative` (4m04s) passed on
`fd62386`. Review nevertheless identified a Python encoding error and a potential
unreadable store. A standalone native probe confirmed that a 49- or 50-list
receipt returned −5 and subsequent status also failed on that implementation.

- On the revised implementation, `./gradlew --continue :relang-runner:test --tests "*.RunnerSessionTest"`
  passed all 39 tests. A rejected reply now leaves checkpoint and inbox bytes
  unchanged. Verified late evidence after cancellation, retained receipts when
  guest code adds wrappers and cancellation of losing requests across shared
  joins. Newly created joins are checked before their commands can escape.
- `./gradlew --continue verifyFast pythonNativeTest` passed in 3m50s, 16 tasks
  executed and 34 reused. Core 1573, runner 398, LSP 48, docs 75, JVM
  conformance 155/155. Fast SDK 26, installed SDK 51, both examples 705.
  No test failures or skips. Checked native refusal and reopen, excessive
  nesting in lists, products and records, and early step replies on resume.
  The same 789 input paths retained digest
  `c28e4a24c5fae006e2f5ab16520e197668f7c6485a68a36a88fcc6834a2a994f`.
- Core source edits change the matching build identity. Use the rebuilt wheel
  and matching compiled artifacts. No stored allocation or ABI changed.
  Full, native and hosted rechecks pending.

## 2026-12-29 · Direct start argument bounds

On `50609e3`, hosted verification and `./gradlew --continue verifyNative`
passed (10m50s). A new named entry reproduced a malformed response for 32
linked records on immediate start and an unusable deferred start.
The same input limit now applies before either start or completion.
With 31 records both starts suspend, validate, resume and return the input.

`./gradlew --continue verifyFast pythonNativeTest` passed in 1m21s
(13 executed, 37 reused), including 26 fast and 52 installed SDK tests,
both examples and 155 JVM conformance cases. No failures or skips.
The 789 inputs retained digest
`ab24777f568910c58e1f4c023ac42fe97dee129f9ac677ddbb404b8e47866b75`.
Full, native and hosted rechecks pending.

## 2026-12-29 · Final candidate

On `523a8f0` with the toolchain above, review and hosted checks passed.
The 789 non-tracker inputs outside specs retained digest
`ab24777f568910c58e1f4c023ac42fe97dee129f9ac677ddbb404b8e47866b75`
before and after both suites.

- `./gradlew --continue verifyAll` passed in 2m28s, 23 tasks executed,
  70 reused. Core 1573, runner 398, compiler 18, LSP 48, IntelliJ 16 and
  docs 75. Fast Python SDK 26 and JVM conformance 155/155. VS Code host and
  Writerside completed. Gradle skipped the IntelliJ Kotlin configuration
  diagnostic and three searchable options tasks.
- `./gradlew --continue verifyNative` passed in 4m04s, 9 tasks executed,
  50 reused. Compiled programs 13, interpreter 22, bytecode runner 15 and
  native conformance 155/155. Both C clients, the reference runner and
  all 52 installed Python tests passed. Both examples returned 705.
  The wheel under `relang-python/build/dist/` measured 10,533,236 bytes.
  No JUnit or SDK test skips, failures or errors in either suite.
- A direct program can still construct an output deeper than the step
  transport can parse. The input check bounds host-supplied values only.
  Retain the last accepted state on a direct API error. Earlier platform
  limits still apply. No release suite or package publication.

## 2026-12-29 · SDK documentation check

On the installed wheel from `523a8f0` with protobuf 6.33.5, passed twelve
synthetic StepResponse messages (47–50 lists around an integer in each of
three positions) through `core._response`. Saved locals were readable through
47 levels, terminal results and command arguments through 49. Larger cases
raised LibraryError. The SDK guide now states these bounds and explains
which state to retain. Since the full and native runs only tracker files and the
SDK guide changed. The 789-path digest now starts with `e0e7eaef02b9` because
it includes that guide. The SDK guide is an input to the documentation
suite. Native source, fixtures, build, binary and toolchain match the
qualified revision. The guide and tracker are outside the wheel.

`./gradlew --continue verifyAll` on `cae6cf6` plus this guide and record
passed in 2m22s (15 tasks executed, 78 reused), including a fresh run of
the 75 documentation tests. Counts and skips match the full run above.
Before and after, the complete digest was
`e0e7eaef02b97ee78d728b53da7654f23561ee3ce89f7935c5457d53ee32baaf`.

## 2026-12-29 · Correction to the synthetic command probe

The preceding synthetic command put the argument only in the outgoing
list. It omitted the copy in the saved operation table. That probe therefore
overstated the usable command depth by one. On the same installed wheel and
protobuf 6.33.5, compiled six real scripts with the documented Compile
entry point and executed `Module.start`. Saved locals passed at 47 lists
and failed at 48, new command arguments passed at 48 and failed at 49,
and terminal results passed at 49 and failed at 50. All three over-limit
cases raised LibraryError. Updated the SDK guide with these observed limits.

`./gradlew --continue verifyAll` on `19a052a` plus this correction passed
in 2m22s with 15 tasks executed, 78 reused and a fresh documentation suite.
Counts and skips match the prior full run. Digest before and after
`47a4ffb45b78f66d29dd5f787b1f6455af4dbf9559b3be5461f68849e6a64563`.
The native inputs remain identical to `523a8f0`.

## 2026-12-29 · Reproducing the six boundary checks

Hosted Verification passed on `0190400`. The local input digest on this
commit matches the corrected guide run above. For each row substitute
`E` with `"[" * n + "1" + "]" * n` using Python, compile each script
separately with `com.relang.bytecode.Compile`, open the resulting bytes
in a fresh `core.Module` and call `start("example")` once.

| Script template | Readable n | LibraryError n |
| --- | ---: | ---: |
| `let x = E; await dispatch("echo", 1); x;` | 47 | 48 |
| `await dispatch("echo", E);` | 48 | 49 |
| `E;` | 49 | 50 |

No host action is needed to reproduce any row. These thresholds apply to
the specific message shapes and protobuf version above.
