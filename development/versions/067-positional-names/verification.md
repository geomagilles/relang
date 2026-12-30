# 067 — Verification

## 2026-12-30 — Review candidate

Linux x86-64, ReLang Cloud, JDK 21, Node 24, activated via
`source /workspace/relang-env/activate`. Base `a700508`, specification
`c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`, no specification drift.

- On the base, `./gradlew :relang-runner:installDist` and the installed launcher
  on `conformance/diagnostics/positional-price/program.re` returned 2500 with RL2023.
- With the initial grouping change, `./gradlew --continue :relang-core:test --tests '*FunctionContractTest' :relang-compiler:test --tests '*CompilerTest' :relang-lsp:test --tests '*ReLangLspSessionTest'`
  passed 36 core, 19 compiler and two session tests. 067-D1 exercises matching,
  reversed and unrelated names on Transfer and an inline function with a nonadjacent alias.
  Current calls and constructors are covered. Spawn and actions await 042 and 037.
- Independent review found a null dereference resolving a label after an unnamed
  runtime parameter. Reproduced with `probe(first, last, tail: 3)`, fixed lookup,
  and checked both valid and unknown labels. Re-review cleared the finding.
- `./gradlew --continue verifyFast` with the implementation and test inputs committed
  as `8addba39eefb7ee241bf23ab5a4613a77c9b71e5` passed (30 tasks executed, 17 up-to-date).
  JVM conformance passed 232 cases, including positional-price. JUnit reports show
  2,114 core, 571 runner, 139 documentation and 59 LSP tests with no skips or failures.
  The installed runner returned 2500 silently for the price example and 2500 with
  one RL2023 for the swap. LSP flagged positions 2 and 4 and suggested labels 2–4.
  The revised missing-name case passed. Python, TextMate validation and VS Code client checks passed.
- Parser, execution, worker protocol and saved formats are unchanged. Existing recovery
  and step tests cover these paths. No snapshot RFC or native qualification is needed here.
  Hosted review and full verification including both packaged hosts and Writerside remain pending.
