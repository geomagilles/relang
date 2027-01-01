# 045 — Verification

## 2027-01-01 — Implementation

Working changes on `7d333274648dfa8f3c44bf84fb611be9ec9364be`, macOS arm64.
The [scope](README.md) retains 036, 038 and 068. The four-transport regression
belongs to [088](../088-worker-recovery/plan.md). No change to its worker qualification schedule.

The initial JVM launcher rejected the implicit item at 3:14 with RL2002 in
`collections/immediate-map`. The initial conformance pass also encountered
a missing DurableSession class during a concurrent launcher rebuild. Discard
that run for qualification and repeat with a stable install.

JDK 21 focused Gradle runs covering `*Map*Test` and `*SequentialRequestsTest`
passed on the initial implementation. The [runner command](plan.md#delivery-checks)
passed 36 tests with no skips including four ImmediateMapRecoveryTest cases.
The shared [scenario](../../../conformance/events/immediate-map/scenario.json)
feeds one echo response at a time. StepMapRecoveryTest checks each serialized
prefix and duplicate reply. The worker tests cover confirmation and retry of
the fourth operation under the original policy.

The prefix uses a local slot in the existing checkpoint. The module supplies
its position relative to the receiver, cursor and size. No new serialized tag,
format version or host protocol is required. Each append copies the immutable
prefix, so total copying grows quadratically with input length.

Independent review found missed interpolation and binding-flow warnings.
Recheck these fixes and the expanded invalid-state and suspended return cases
before publication. Full verification and packaged host checks remain open.

## Native qualification

UNVERIFIED through 055. Run `./gradlew --continue verifyNative` on the reviewed
055 candidate. Include `conformanceNative` for collections/immediate-map and
diagnostics/{serial-map,existing-map}, compiled execution, the installed
shared library and managed C recovery replay of events/immediate-map, and
`:relang-native:runnerTest` for four correlated replies and result 20.

## Language Guide review

[Lists](../../../relang-docs/topics/reference-lists.md#mapping-each-item) explains
result typing, order, scope, optional access, empty input, suspension and the
sequential request warning. The guide index links Lists and the sections on
[functions](../../../relang-docs/topics/reference-functions.md),
[loops](../../../relang-docs/topics/reference-loops.md) and
[list waits](../../../relang-docs/topics/reference-list-await.md) describe
the corresponding control and type boundaries. The initial DocumentationTest
run passed 361 cases including map.re, map-total.re and map-requests.re.
The installed CLI emitted RL2031 at 2:24 for diagnostics/serial-map and stayed
silent for diagnostics/existing-map. The language server tests verify the
diagnostic range, helper hover and absence of an automatic concurrency edit.
IntelliJ supplies local lexical and delimiter checks. Semantic warnings require
a connected language server.

## 2027-01-01 — Integrated recheck

Fast-forwarded to `e985eeda9c1640b542f1f01c81478523422fc5db` (080).
No protected changes since the initial base. The first fast run passed
276 JVM cases and 924 runner tests. A new nested-return test used an
ungrouped await in an addition and correctly failed with RL1001.
Grouped the await and supplied a fallback. The focused core command
in the plan then passed 23 tests without skips on the integrated worktree.

Independent review covered semantics, compiler and diagnostics, recovery
and host traces, editor and guide coverage, discovery and maintainability.
Fixed origin tracking through templates, shadowing, products, conditionals,
match arms, loops, literal indices and returning paths. The recheck cleared
all reported warning cases. Added the explicit suspended return and
CLI warning pair. Parenthesized lambda arguments remain outside the
trailing-body scope. The immutable prefix cost remains a performance limit.

`JAVA_HOME=$(/usr/libexec/java_home -v 21) ./gradlew --continue verifyFast`
passed in 15m 13s on the integrated changes above, 25 tasks executed and
26 up-to-date. All 278 JVM conformance cases passed. XML totals showed
2,488 core, 924 runner, 64 worker, 366 docs and 63 LSP tests without
failures or skips. Python, TextMate and VS Code client checks passed.
Full verification, packaged editors and Writerside remain pending review.

## 2027-01-01 — PR #128 review

[Initial review](https://github.com/geomagilles/relang/pull/128#pullrequestreview-6585751775)
identified lost request origins. The returning handler and conditional assignment
tests reproduced missing warnings on the original code. Commit `00d06d66`
preserves the path around skipped handlers and Boolean operands, projects
record and product fields and tracks loop assignments. Typed fixture handles
use the step dispatch signature. The child case in
[Lists](../../../relang-docs/topics/reference-lists.md#what-survives-a-wait)
runs two children in order. The warning remains specific to action requests.
All 16 focused warning tests passed. Integrated the 081 worker changes from
`e1182ca7ce68f911f2ccd0af3ba9172c3b1d96ac` without changes under specs.

`./gradlew --continue verifyFast` on `798242919be142bc9450d608013ac41497abdbac`
passed in 15m 52s on JDK 21, 27 tasks executed and 24 up-to-date. All 278
JVM conformance cases passed, including the CLI warning and silence pair.
The step example map-children.re passed in DocumentationTest.

[Follow-up review](https://github.com/geomagilles/relang/pull/128#pullrequestreview-6585872446)
found a nonterminating analysis and three origin-tracking defects.
The recursive helper reproduced a stack overflow. The nested binding and slice
tests also failed before the fix. Separate unknown-length lists from the
empty join and bound recursive origin shapes. Track individual positions
up to length eight at helper and loop boundaries, combining larger inputs
conservatively. Unwind bindings on loop exits, test the condition again
after continue, and distinguish a list slice from the result of find.
`./gradlew :relang-core:test --tests '*ConditionalRequestTest' --tests '*SequentialRequestsTest'`
passed 19 tests without skips on the revised worktree, including the two
list-growth regressions under a five-second timeout.

Independent recheck confirmed the four fixes and found a precision gap on
mixed lists. Literal slices and unconditional find now retain the selected
positions. Six mixed-record probes and all 19 focused tests passed. Stopped
an earlier fast run after the change and restarted from the updated source.
`./gradlew --continue verifyFast` on these changes over `79824291` passed
in 14m 40s, 23 tasks executed and 28 up-to-date, 278 JVM cases passed.

## 2027-01-01 — Worker integration and helper analysis

On `6a1c6367d38ceef0d2baf54c0e3f9121acfea934` the 082 merge changed
worker code and tests, its suite registry, worker docs and development
records. Ran `./gradlew --continue :relang-worker:test verifyExecutionGraph :relang-docs:test :relang-docs:checkExamples`.
All passed in 1m 28s. Other fast inputs matched `d9b32950`.

[Follow-up review](https://github.com/geomagilles/relang/pull/128#pullrequestreview-6585995069)
identified a recursive call with three growing accumulators and lost field
origins after typed map access. Both reproduced, including a StackOverflowError.
Use a work queue for helper summaries, join inputs on recursive edges and
preserve distinct argument origins through forwarding functions. Track keys
separately from value fields, including updates, empty strings and negative
zero. Rechecked the 21 focused warning tests without failures or skips.

Independent recheck cleared the recursion and map findings, including
forwarding, dynamic overwrite, negative zero and empty keys. On these
changes over `6a1c6367`, `./gradlew --continue verifyFast` passed in
15m 36s with 23 tasks executed, 28 up-to-date and 278 JVM cases passing.

## 2027-01-01 — Pending helper results

[Review of ba2b336a](https://github.com/geomagilles/relang/pull/128#pullrequestreview-6586098543)
identified a false warning for an existing handle after appending a new
request to a helper result. The forwarding example reproduced the false
warning. Defer that path until a result is available, preserving explicit
return paths and recursive base cases. All 22 focused tests passed.
Independent recheck confirmed both positions directly and through one
and two wrappers. No change to execution, editor protocols or saved state.
On the changes over `ba2b336a`, `./gradlew --continue verifyFast` passed
in 16m 15s with all 278 JVM cases passing.

## 2027-01-01 — Recursive failure propagation

[Review of c0583c50](https://github.com/geomagilles/relang/pull/128#discussion_r5119024101)
found a missing RL2031 after a recursive helper with only a propagated
failure as its base case. The new test reproduced zero warnings with
`catch return` and one with `catch { f -> return f }`. Record the failure
as a possible return while continuing on success. Both forms now warn.
All 23 tests in SequentialRequestsTest and ConditionalRequestTest passed.

Independent review reproduced a related false positive for a fallible
list helper. Its failure path could publish an unknown shape before the
successful return supplied the original positions. Defer that result
while other calls can progress. When only recursive dependencies remain,
resume from a known return. The new warning and silence pair failed
before the fix and passed afterward for both handler forms. All 24 focused
tests passed. Stopped the superseded fast run and restarted on both fixes.
Eight independent probes passed, including mutually recursive helpers.
On these changes over `c0583c50`, `./gradlew --continue verifyFast` passed
in 15m 59s with 278 JVM cases passing.

## 2027-01-01 — Integrated worker and host checks

Integrated 083 at `67769179f4935063418dc7ef7f0fe23f1a3e2326`.
Ran `./gradlew --continue :relang-worker:test verifyExecutionGraph :relang-docs:test :relang-docs:checkExamples`.
Three Kafka timeouts occurred with 470 MB free in Docker. After reclaiming
1.6 GB of build cache, the same command passed with 114 worker tests.

[Claude cleared this revision](https://github.com/geomagilles/relang/pull/128#pullrequestreview-6586343003).
RL2031 may conservatively warn when mutually recursive helpers build lists
and propagate failures. This approximation affects diagnostics only.

The first `./gradlew --continue verifyAll` failed in `testVSCodeHost`.
The CRLF document placed the second-line call one character beyond its LF
fixture offset. The independent recheck confirmed offset 66 instead of 65.
With the test using the live buffer, `./gradlew --continue testVSCodeHost`
passed in development and installed VSIX modes. Only the host test and this
record changed. Fast inputs and toolchain are unchanged. Standard verification
remains open pending review and a full rerun.

## 2027-01-01 — Standard verification

[Claude cleared](https://github.com/geomagilles/relang/pull/128#pullrequestreview-6586386916)
`9b9d1d57f444819500bf1f89b0fac146e53f7268` against `3c9a9e7c`.
On macOS arm64 with JDK 21, Node 24 and Docker,
`./gradlew --continue verifyAll` passed in 5m 19s. Gradle executed 15 tasks
and reused 84 unchanged outputs. Development records alone follow this run.

- JVM conformance passed 278 cases. The adapter passed 13 tests and the
  Python host passed 73. Both development and installed VSIX sessions exited
  successfully. Dedicated TextMate checks passed.
- Inspected XML in each module's `build/test-results/test`. Unchanged JUnit
  inputs, artifacts and toolchain allowed reuse of 2,505 core, 924 runner,
  114 worker, 19 compiler, 63 LSP, 367 docs and 44 IntelliJ tests. No failures,
  errors or skips. The packaged plugin in `relang-intellij/build/distributions`
  passed its archive integrity check.
- Writerside rebuilt `relang-docs/build/writerside/output/webHelpRL2-all.zip`.
  All 181 inspections passed without warnings or errors. Verified archive
  integrity, published examples and RL2031 in the Lists chapter.
- Optional Kotlin configuration and searchable options tasks skipped.
  TextMate and native default test tasks have no sources. Native execution
  remains [UNVERIFIED through 055](#native-qualification). No release check.
