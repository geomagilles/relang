# 031 — Verification

## 2026-12-31 UTC — Starting point

Started at 5c46a0f after the verified merge of 030. The pinned 2f7998c
handle contracts and equality rules apply with two later naming updates.
[8ba68fa](https://github.com/geomagilles/relang/commit/8ba68fa24b995b2782750c7cf6b95ea0fc73f04a)
uses `value()` and [7c8dd23](https://github.com/geomagilles/relang/commit/7c8dd232aada40b77486b3adcd071290089ac659)
uses `hasSucceeded()` and `hasFailed()`. These agree with the plan
and current runtime. Direct wait and composite source contracts follow
in their own increments.

The 030 JVM rejected a two-argument Awaitable with RL1001, direct
identity comparison with RL2006 and a hidden handle's id with RL2010.
Distinct JVM objects for the same operation compared unequal.
The first integrated run caught a cast fixture still assuming the
primitive had a hidden source, a redundant unwrap on a strict index
and a regression allowing payload widening in a type test.

## Pending native qualification

UNVERIFIED until all eleven merges through 036. Include all identity
cases and observation methods, restored alternatives, source diagnostics
and ordinal checks in the combined native qualification.

## 2026-12-31 UTC — Focused checks and independent review

- JDK 25.0.1 on macOS arm64. The first core compile used an unnamed
  variable unavailable under the Java 21 target. Named the variable and
  reran compilation. The corrected core suite passed with
  `./gradlew --no-daemon --continue :relang-core:test :relang-runner:installDist`.
- Seven focused worker tests and eight JVM fixture checks passed. The two
  delivery orders for events/handle-identity both returned 42. The worker
  restored aliases, ordinals and observations from JSON and protobuf.
  StepProgramTest rejects a swapped ordinal. BytecodeBackendTest restores
  the active handle, product, list and absent alternatives before equality.
  StructuralEqualityTest checks logical IDs independent of object identity.
  No new opcode or snapshot field is needed. The compiler erases the static
  source when encoding a runtime binding. Existing slot and operation IDs
  preserve identity.
- Reviewed the pinned semantics and compiler, restoration and host traces,
  editor and guide coverage, discovery and maintainability independently.
  Fixed secondary diagnostics on malformed arity, loss of a source through
  type tests, and source recovery through reassigned empty lists. One
  additional JVM probe assigned a pair containing a hidden handle and an
  empty list to an initially empty list. The checker accepted the concealed
  source before the fix and returned RL2001 after it. HandleSourceTypeTest
  includes both this case and a valid contextual empty component.
- 296 documentation tests, 63 LSP tests and 34 IntelliJ tests passed in
  focused runs. Escaped the Markdown star in the VS Code hover expectation
  and reran the packaged test successfully. Added incomplete type argument
  completion probes in both script and module mode after editor review.
  The shared handle-sources fixture exercises TextMate and both hosts.
  Copied the grammar twice in a temporary directory, changing the source
  between runs, and compared the resulting grammar and language settings.
- The [guide checks](plan.md#language-guide-coverage) use the awaitables
  examples source, identity, alternatives, resolution-time, hidden-source,
  merged-source, arity and structural. All eight passed the JVM worker
  harness including expected failures. Checked 20 added links and paths.
  Positional await and optional input rules remain with 036.

## 2026-12-31 UTC — Fast verification

The first `./gradlew --no-daemon --continue verifyFast` passed 262 JVM cases
and the updated LSP suite. It compiled the new list regression against
the previous checker class and reproduced the error. DurableWorkerTest
also expected metadata access to fail on an erased or reassigned handle.
Split that case into a positive identity test and RL2010 assertions on
operand inspection. Independent review cleared both fixes.
Rebuilt the checker and ran `:relang-core:test` and the two focused
DurableWorkerTest cases successfully.

The integrated rerun passed in 10m 8s. Gradle reused the corrected 2,288
core tests. All 625 runner, 63 LSP and 296 documentation tests passed,
as did 262 JVM cases, 13 adapter checks, 54 Python tests and grammar
validation. Full standard verification and PR review remain pending at
publication. Native qualification remains on hold as described above.

## 2026-12-31 UTC — PR 103 review

Both findings reproduced on eb61943. A loop read could use empty-list
context after a previous iteration populated the list with an erased
handle. Invalidate that context at repeated writes. HandleSourceTypeTest
covers both loop forms, product rows and an unchanged list. The original
example now fails with RL2001.

The optional alias of an element in a mixed handle list incorrectly gave
RL2006. Compare success type overlap independently of source visibility.
An opaque request reply can match because identity reads no reply.
The focused probes now infer Bool. Independent recheck also identified
two aliases widened to different unions sharing one type. Both operand
orders now pass while disjoint alternatives remain rejected.

After the focused core pass, stopped an intermediate fast run to include
the overlapping-union case. Independent recheck cleared the final edit.
`./gradlew --no-daemon --continue :relang-core:test verifyFast` passed
in 10m 19s, including the updated guide and checker regressions.

Claude confirmed the earlier fixes at 53f0a1d and identified two loop
regressions. Reproduced acceptance of an untyped append and nested loop
and rejection of an empty product reset. The checker now retains the
untyped receiver diagnostics while tracking literal resets separately
for each product component. For and while tests assert RL2001 at the
receiver and accept literal resets. Independent review caught a valid
destructured assignment and a source leak through a sibling branch.
Reproduced both, propagated component information and restricted
contextual inference to proven empty lists. Independent recheck cleared
the changes. The focused core suite passed. The integrated
`./gradlew --no-daemon --continue verifyFast` passed in 10m 16s.

At c51b604 the previous examples passed, but a reset before append or
iteration could still suppress RL2001. A concrete sibling also interfered
with inferred product returns. Reproduced both. Distinguish potential
writes on an earlier iteration from actual fills and ignore concrete
components when inferring empty positions. Tests cover branches, aliases,
resets and inferred returns. Independent review identified an additional
pair of lists where only one component was filled. The new case now
fails at the untyped receiver. Recheck found no remaining issue.
`./gradlew --no-daemon --continue :relang-core:test verifyFast` passed
in 10m 45s with 2,291 core tests and the same remaining suites.

Claude confirmed the blocking issues were fixed on f4ae303. An inferred
return still rejected a conditional reset. Combined reset information
from each result branch, accepting two empty resets and rejecting a
hidden handle in either branch. A carried alias still needs an annotation
when emptiness cannot be proved. Tested both forms and documented the
limit in [Lists](../../../relang-docs/topics/reference-lists.md#when-inference-has-to-wait).
Independent checker and guide reviews cleared the fix. Clarified the
opaque request wording. The focused core tests and
`./gradlew --no-daemon --continue verifyFast` passed (10m 18s).

## 2026-12-31 UTC — Full standard verification

Claude reported no outstanding findings at
`c6fd6e6d06afd1febf8ab1f619d2000854731380`. All six threads were
resolved. Codex review was clean. On a clean checkout with macOS arm64,
GraalVM 25, JDK 21 for IntelliJ, Node 24, Python 3.13 and Docker,
`./gradlew --no-daemon --continue verifyAll` passed in 4m 27s.
Gradle reused matching results for unchanged inputs including IntelliJ.

- Core 2,292, runner 625, compiler 19, LSP 63, documentation 296 and
  IntelliJ 34 passed without JUnit failures or skips. All 262 JVM cases,
  13 adapter checks, 54 Python tests, grammar tests, client checks and
  packaged VS Code host tests passed.
- Writerside passed 181 inspections with no errors or warnings. Checked
  the rendered Awaitables and Lists chapters in webHelpRL2-all.zip for
  annotations, identity, alternatives, opaque replies and the loop limit.
- Gradle skipped the conditional Kotlin configuration error check and
  three searchable-options tasks. All required standard checks passed.
  Native execution remains [pending](#pending-native-qualification).
  The completion update changes only development records.
