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
  remain unchanged. No extra upgrade guide is required during development.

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
