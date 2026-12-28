# 006 — Verification

## 2026-12-28 — Immutable let and mutable var

Tested on macOS arm64 with GraalVM Community 25.6.5.1 and the Gradle wrapper.
The candidate includes the working changes above `a5e9bfc`, integrated into
`specs` by `2b3b8b1`. The two trees differ only under the protected
specifications. The approved binding rules at `2f7998c` still apply.
No changes to the specification tree, persisted layout or runtime tags.

### Focused checks

- The initial five BindingMutabilityTest cases failed on 005. The new
  declaration form, immutable writes, nearest binding, conditional writes,
  shadowing, defaults, interpolation, traversal captures and numeric types
  pass in the core suite. Both variable samples return the expected 1 and 55.
- `control/mutable-conditional` yields 2 without a warning. The
  `diagnostics/immutable-local` and `diagnostics/immutable-loop` cases report
  RL2026 at 2:1 and 2:5. `diagnostics/unwritten-var` warns with RL2027 at
  1:5 and returns 7. Immutable function parameters retain RL2012.
- The parser shares StatementLet between declaration forms. The checker
  resolves writes by declaration range. Existing local slots and resume
  sites implement the behavior without a new bytecode operation.
- `durability/mutable-slots` suspends twice and returns 12 in fresh
  processes. StepProgramTest reloads the compiled module at each boundary
  and observes zero commands. DurableWorkerTest checks both open checkpoints
  and the closed result in JSON and Protobuf. The suspended assignment case
  dispatches one load with argument 2, correlates reply 40 and returns 42
  without dispatching again. The existing runner tests cover failed replies.
- The editor fixture is `relang-textmate/test/bindings.re`. The LSP tests
  cover UTF-16 ranges, declaration hover and stale edit rejection. A review
  case for a valid fix alongside an unrelated warning failed before the
  correction and now passes. IntelliJ covers packaged highlighting. It has
  no semantic client. Hover is limited to declarations in valid documents.
- Independent reviews covered semantics, lowering, recovery, diagnostics,
  examples and hosts. Follow-ups verified the worker assertions, Gradle
  fixture inputs and warning handling. Historical qualification inputs
  remain unchanged. The maintainer scoped pre-release work to current programs.
- Syntax reserves `var` as a keyword. Typing rejects writes to `let`,
  parameters and iteration variables. Execution updates the nearest writable
  binding and preserves its slot across suspension. Checkpoints retain the
  existing format. Recovery tests use the same build.

### Standard verification

`./gradlew --continue verifyFast` passed. The first combined run exposed
encoded spaces in VS Code hover text. The assertion now reads the rendered
spaces and still checks the exact declaration type. Both extension phases
passed on rerun. `./gradlew --continue verifyAll` passed in 3m10s with 1,683
JUnit tests and no skipped cases. XML reports under each module's
`build/test-results/test` cover core (1,575), compiler (10), documentation
(51), IntelliJ (11) and LSP (36). All 115 JVM conformance cases, seven
adapter checks, TextMate tokenization and copy checks, VSIX, IntelliJ
packaging and Writerside passed.

The SHA-256 digest of sorted paths and content hashes outside development
records and specifications was
`b53d818e06281e37de2465d42bc3cc4db4397ec5613bf432c3d397cb698a5125`
before and after the standard rerun.

### Native verification

The `verifyNative` task passed within `./gradlew --continue verifyAll verifyNative`.
The combined command failed only in the VS Code test described above. The
subsequent README and VS Code test changes did not alter native inputs.
All 115 native conformance cases passed, including both fresh-process restores.
Native reports cover 10 standalone compiler, 15 native bytecode and 20
interpreter tests with no skips. Compiled Fibonacci and the nested checkpoint
use mutable locals. The graph round trip and eight bytecode scenarios passed.
The external runner matched JVM steps in both event orders and passed restart
checks. See the module reports in `build/test-results/compiledProgramTest`,
`build/test-results/nativeBytecodeTest` and `build/test-results/nativeInterpreterTest`.

## 2026-12-28 — Review of 0bba272

- Three core and three LSP tests reproduced missing or inconsistent fixes
  before the patch. All 100 focused core and 39 LSP tests then passed.
  Independent review found conflicting advice on an undefined self-read.
  The additional regression failed against the earlier checker. The first
  combined run was interrupted after that failure and restarted on the fix.
- RL2002 recommends a mutable binding for a write and its self-reads.
  RL2012 recommends copying a parameter into a mutable local.
  Both VS Code phases applied one declaration edit for repeated writes
  (RL2026) and changed an unwritten mutable local to `let` (RL2027).
  LSP tests retain stale-document and unrelated-error checks.
  CLI probes returned RL1001 for `var` as a local, parameter, field or label.
- Independent follow-up reviews found no blockers. A large selection can
  still show several similarly titled edits, one per distinct declaration.
- `./gradlew --continue verifyAll verifyNative` passed in 9m11s.
  Reports cover 1,690 standard and 45 native JUnit tests with no skips
  or failures. Both launchers passed all 115 conformance cases.
  Input SHA-256 excluding development records and specifications was
  `a540fe506c882e47df6c836f49ef72f1e49971ded4147a407f7e41027bb0429c`.

## 2026-12-28 — Review of 54e8ed5

The duplicate semicolon action was absent on `var n = 1;;` before the fix.
All 40 LSP tests passed after sharing the corrected-source error check.
The regression covers a warning at the declaration or elsewhere in the
document and rejects a remaining undefined name. Independent review found
no blockers. `./gradlew --continue verifyAll` passed in 1m38s, including
both VS Code phases, 115 JVM conformance cases and 1,691 standard JUnit
tests with no skips. Only LSP inputs changed, so the native results above
still apply. Input SHA-256 using the same exclusions was
`4e4009565f04a7ccb036325ad6a09e2a042f3cec928f5bb0d3d5b51770ca8e8e`.
