# 032 — Verification

## 2026-12-31 UTC — Starting point

Started at c2b436b after 029 and 031 merged. Compared pin 2f7998c
with the current specification. The two prefix rules and the same-line
try restriction agree. The current grammar also restricts bare return
and includes later assignment changes, neither changed by this increment.
The 031 JVM treated `wait h` as adjacent statements (RL1002) and
rejected collection of an optional handle (RL2008). Renamed the old
script local in ExecutionSemanticsTest before reserving wait.

Primitive selection uses the existing await suspension site and a
retained compiler local. Successful absence selects the handle. Failure
and absent acquisition pass through. The interpreter checks the retained
ID against the awaited operation before resuming. No new persisted field,
runtime tag or wire format is needed. Direct composition and positional
collection follow in 034–036.

## Pending native qualification

UNVERIFIED until the combined check on merged 036. Include the new
compiler rejection, standalone restore, C and Python managed reply-order
cases and shared fixtures. No native probe ran during this increment.

## 2026-12-31 UTC — Focused verification and independent review

- On macOS arm64 with GraalVM 25.0.1, the initial compile exposed two
  inaccessible type constants. Used constructors and reran
  `./gradlew --no-daemon --continue :relang-runner:installDist :relang-core:test --tests "*.StepProgramTest"`.
  All 104 initial step cases passed. Further step and bytecode coverage
  checks failed acquisition, mismatched replies, typed absent data,
  partially evaluated operands, a forged selection and nested handles
  inside business data. The integrated core suite passed 2,320 cases.
- Six focused worker tests passed in DurableWorkerTest and GoldenRecoveryTest.
  The JVM conformance harness returned 42 after two suspensions for
  durability/wait-await, matched all six failure identities in
  handles/wait-failure and reported the exact expected RL2008 span in
  diagnostics/hidden-wait. Both orders in events/wait-await returned
  42 with observations 2 and 1 across JSON and protobuf restarts.
- The LSP test caught a second parser error on the closing parenthesis
  of a member call. Consumed the obsolete call and reported one error
  at its keyword. Reran `:relang-core:test :relang-runner:installDist
  :relang-docs:checkExamples :relang-lsp:test` successfully. All 63 LSP,
  307 documentation and 35 IntelliJ tests passed. Both VS Code host runs
  passed including the installed VSIX. Verified packaged grammar bytes
  and two tokenizer tests. Copied and compared the grammar twice in
  isolation after changing the temporary source copy.
- The [guide checks](plan.md#language-guide-coverage) include eleven
  runnable examples under awaitables. Checked selection, saved-selection,
  absent-selection, failed-acquisition, failed-selection, hidden-wait,
  wait-member, await-member, try-call, try-wait and step-selection
  including expected errors and host traces. Verified 25 paths and links.
- Independent reviews covered all five perspectives. A mixed opaque
  reply could hide a known incompatible timestamp or absence. Reproduced
  both cases and preserved the alternatives for direct and nested
  collection. Corrected unwrap guidance for selection and added the
  missing predicate and bounds restrictions to the guide. Independent
  rechecks cleared the fixes. Recovery and host review found no issues.

## 2026-12-31 UTC — Fast verification

`./gradlew --no-daemon --continue :relang-core:test verifyFast` passed
in 10m 26s. Core 2,320, runner 629, LSP 63 and documentation 307
passed with no JUnit skips. All 265 JVM fixtures, 13 adapter checks,
54 Python tests and grammar validation passed. Full standard verification
and PR review remain pending at publication. Native checks remain on hold.

## 2026-12-31 UTC — PR 104 review

Reproduced both findings on c6c9f8e. Require at least one handle in a
known operand type. Both prefixes now report RL2008 for None, Failure,
ActionFailed and Failure | None alone. Optional and fallible handles
retain pass-through behavior. A wait on an opaque reply now points to
the original operation handle. WaitSelectionTypeTest checks the location
and advice. Updated the guide and repeated independent review.
The focused core pass and JVM probes confirmed both fixes.
`./gradlew --no-daemon --continue verifyFast` passed again in 10m 20s,
reusing the corrected 2,322 core tests.

## 2026-12-31 UTC — Full standard verification

Claude confirmed both fixes and reported no outstanding findings at
`936b1a991e5ef3160ad7daae0e6e228f464b6da1`. Both threads were resolved.
Codex review was clean. On a clean checkout with macOS arm64, GraalVM 25,
JDK 21 for IntelliJ, Node 24, Python 3.13 and Docker,
`./gradlew --no-daemon --continue verifyAll` passed in 4m 22s.
Gradle reused matching results for unchanged inputs including IntelliJ.

- Core 2,322, runner 629, compiler 19, LSP 63, documentation 307 and
  IntelliJ 35 passed without JUnit failures or skips. All 265 JVM cases,
  13 adapter checks, 54 Python tests, grammar tests, client checks and
  packaged VS Code host tests passed.
- Writerside passed 181 inspections without errors or warnings. Verified
  the rendered Awaitables and Step API chapters in webHelpRL2-all.zip
  for saved selections, failure, absence and the dispatch trace.
- Gradle skipped the conditional Kotlin configuration error check and
  three searchable-options tasks. All required standard checks passed.
  Native execution remains [pending](#pending-native-qualification).
  The completion update changes only development records.
