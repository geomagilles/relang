# 018 — Verification

## 2026-12-29 · Baseline

On macOS arm64 with the installed 017 JVM launcher (base `6100b1c`),
`match 1 { 2 -> 0 }` still reached runtime RL3003. A typed arm on
`Int | String` failed parsing with RL1001 and `let x = 1; x is not String` failed
with RL1002. Native execution is scheduled for the final 025 candidate.

## 2026-12-29 · Integrated checks

Base `6100b1c` plus 931 inputs, SHA-256
`8ea47636046d65edcee40a0e78249dc84601660d2373bb42239077e990a1dc09`.
Hash sorted tracked and non-ignored untracked paths outside development and
specs, each path followed by NUL and the binary SHA-256 of its contents.
Use the link target for symlinks. Local macOS arm64, JDK 21 and GraalVM 25.

- The installed JVM CLI reproduced audit 31. With A and B the explicit arms
  returned 42. Adding C produced RL2028 listing only C. The whole-family
  fallback still returned 42. For audit 32 a computed record bound before
  field extraction returned 42. Top-level and nested field patterns both
  produced RL2015. The module linker also checks coverage after a member is added.
- The two-suspension product test exposed a lost binding after restart.
  The restored values 40 and 2 now sum to 42. Tests cover loop and guard
  writes, exits inside interpolated patterns, sibling refinements, dynamic
  list elements and ambiguous empty lists and handles. Whole-union tests
  remain valid when no payload distinction is needed.
- The old RL3003 fallthrough can no longer reach execution. The guest-failure
  tests now exercise a dynamic field value rejected by an Int guard.
  Compiling and running RunnerFixtures with the installed JVM jars also
  produced fault.rbc. See 026 for the transitional Failure constructor.
- The first verifyFast run caught the changed RL1001 position on a braced
  constructor (opening brace at 2:3) and compiled the new nested-list regression
  against pre-fix classes. Updated the expected span and repeated on fixed inputs.
- A parallel verifyFast rerun passed the tests but failed the Gradle graph
  check because the compiler classpath lacked an exclusive lock.
  With the same inputs `./gradlew --continue verifyFast` passed in 1m45s
  (36 tasks up to date), including 191 CLI cases, 13 adapter checks, 43 Python
  checks, 1,870 core, 526 runner, 57 LSP and 112 documentation tests.
  No JUnit skips in those suites. Full checks follow PR review. The maintainer
  scheduled native qualification once at 025. See its plan for registered cases.

## 2026-12-29 · PR #81

Over `0bd2db7`, 931 inputs, SHA-256
`10050992e25323a4c88cd0cd6d0c1282128da10f0c6c22b9e7e1481796109c53` before and after.
`./gradlew --continue :relang-runner:installDist :relang-core:test --tests '*.ExhaustiveMatch*' --tests '*.TypeAlgebraTest' --tests '*.StatementBoundaryTypingTest' :relang-lsp:test :relang-docs:checkExamples` passed with 68 focused core,
57 LSP and 112 documentation tests, no skips. Five installed CLI probes passed.

- The only surviving path retains narrow types after early exits, including
  nested blocks and Boolean guards. A write invalidates the previous fact.
  The Failure guard followed by addition returns 5.
- A wider target preserves the intersection with the known subject. The
  Approved or Other example passes its argument check and returns 1.
- Reject ambiguous narrower list or handle payload tests with RL2015.
  Test a list union, sealed members and a list inside a handle.
- An untyped binding still accepts every value. Warn with RL2029 when
  later arms are hidden. The editor highlights the binding without an edit.
  A subjectless true condition still requires its final wildcard.
- Both inventories distinguish JVM evidence from pending native qualification.

## 2026-12-29 · Second review of #81

Over `f1e58ff`, 932 inputs, SHA-256
`1b9bb260bdf2e6987d254b6b134e78c538be5aa93ebd9cc1193473abf60d9db9`.
`./gradlew --continue :relang-runner:installDist :relang-core:test --tests '*.ExhaustiveMatch*' --tests '*.TypeAlgebraTest' --tests '*.StatementBoundaryTypingTest' --tests '*.MatchPatternExitTest' --tests '*.ModuleLinkerTest' :relang-lsp:test :relang-docs:checkExamples` passed with 105 focused core,
57 LSP and 112 documentation tests. No JUnit skips in those suites.
Six installed JVM CLI probes reproduced the three findings before correction
and verified the fixes and negative controls.

- An interpolated pattern returning 42 excludes unreachable bodies. Earlier
  components can still fail before the return. Check nesting, reachable breaks,
  previous type arms and remaining sealed variants in MatchPatternExitTest.
- RL2029 also covers binding products when the shape accepts the whole subject.
  The hint preserves local names and is conditional. Testing both types explicitly
  selects the fallback in the reversed decision example.
- The complete family test returns true for empty and populated lists, including
  product elements. Partial coverage still reports RL2015. The handle fixture
  initially omitted beginStep. After initializing the step it passed with both
  pending and resolved handles. Handle payloads require equivalence in both directions.

## 2026-12-29 · Third review of #81

Over `a76550e`, 932 inputs, SHA-256
`bd21da329cacececb122fa4c015480832060f05ce8d61b3c84369c0209702126` before and after.
Repeated the second review Gradle command. All 108 focused core, 57 LSP
and 112 documentation tests passed with no skips. Four installed JVM CLI
probes first failed with RL2006 twice, RL2015 and RL2010. After correction,
both negative family guards returned 5, the split union of product elements
covered the family and returned true, and the unreachable write left the
reviewer field readable with value "ok". The negative controls preserve
errors for partial coverage and invalidate facts after reachable writes.

## 2026-12-29 · Full verification

Reviewed revision `8ae3268e988cc6951058bebe62956546942647b2`, macOS arm64,
JDK 21, GraalVM 25 on PATH. The preceding 932-input digest matched before and
after verification. The closing commit changes development records only.

- `./gradlew --continue verifyAll` passed in 8m44s. Gradle executed 36 tasks
  and reused 57. Both unpacked and installed VS Code hosts exited 0.
  IntelliJ packaging, TextMate, examples and Writerside passed. Gradle skipped
  the conditional Kotlin configuration check and searchable-options tasks.
- The six build/test-results/test suites reported 1,889 core, 526 runner,
  18 compiler, 57 LSP, 22 IntelliJ and 112 documentation tests. No JUnit
  failures or skips. All 191 JVM conformance cases, 13 adapter checks, 43 Python
  unit tests, both structure audits and 22 audit and workflow tests passed.
- Native qualification remains scheduled for 025 by maintainer request.
  No native run, release, migration or automatic hosted CI was attempted.
  Ambiguous payload tests remain restricted as documented in the syntax reference.
  Typed action integration follows in 037 and object controls in 021.
