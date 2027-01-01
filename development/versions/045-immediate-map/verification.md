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
