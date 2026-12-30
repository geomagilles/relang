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

## 2026-12-30 — Linked constants

On `e1ca2e9` the installed launcher with `main.relang --root <dir> --entry main.main`
returned 2500 with a redundant warning for imported prix and quantite (PR #94,
comment 5099698938). With the source spelling comparison and ModuleLinkerTest
changes in this commit, the same invocation returned 2500 silently.
`./gradlew --continue :relang-core:test --tests '*ModuleLinkerTest' --tests '*FunctionContractTest' :relang-runner:installDist`
passed 68 tests, no skips. Direct, aliased and local constants stay silent,
including interpolation. Swapped and qualified references retain the warning.
Independent re-review found no further issues. Full verification remains pending.

## 2026-12-30 — Full verification

Claude review 6562346525 cleared `14ba6620b16f19e04cedf992ad83605009ad2a4a` on
[PR #94](https://github.com/geomagilles/relang/pull/94). Ran the cloud full block
on that clean checkout with Temurin 21.0.13, Node 24.22.3 and Docker 29.9.2.
`xvfb-run -a ./gradlew --continue --no-build-cache --rerun-tasks verifyAll`
passed in 32m18s (94 tasks executed). Local log in
`/workspace/relang-verification.ccVM2pmC/full.log`.

- All 232 JVM conformance cases passed. XML reports show 2,115 core, 571 runner,
  19 compiler, 139 documentation, 59 LSP and 28 IntelliJ tests, no failures or skips.
  This includes step, worker and fresh-process recovery regressions.
- VSIX packaging, installation and the extension host passed. IntelliJ built
  and tested the unpacked plugin ZIP. TextMate validation passed. Gradle skipped
  the conditional Kotlin configuration error task and three disabled searchable
  options tasks. None is a required test.
- Writerside passed 181 inspections with no warnings or errors. Verified RL2023
  in the rendered syntax page in webHelpRL2-all.zip.
- The completion commit changes only development records. Suite inputs, toolchain
  and tested artifacts are unchanged. Native and release suites were outside scope.
