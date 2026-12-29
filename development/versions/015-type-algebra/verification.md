# 015 — Verification

## 2026-12-29 · Initial reproduction

Using the verified 014 launcher from `6461e08` (merged as `62caac9`),
`relang-runner/build/install/relang-core/bin/relang-core test.re` returned
true for both the shared pair equality case and the unequal trees
`((1 & 2) & 3) == (1 & (2 & 3))`. Bare `let p = 1 & 2` also ran.
A Pair alias and a product loop binding both triggered RL1001. These
gaps require implementation and verification under [012](../../decisions/012-ordered-products.md).

## 2026-12-29 · Review candidate

Based on `62caac9`, macOS arm64, JDK 21. The 854 non-tracking files
outside development and specs had the same SHA-256 aggregate before and
after verifyFast, `374316eff64f695c858603080700ad9d9d678ebb5024f65d6202eba7b050e902`.
Hash sorted repository-relative paths, a NUL and the SHA-256 bytes of each
tracked or non-ignored file (link text for symlinks).

- Initial integration failed on five core cases, two worker expectations
  and handles/returned-join. Preserve script constructors distinct from
  intrinsic annotations, resolve alias casts, validate altered frame slots
  and group opaque joins correctly. The rerun of core, ModuleLauncherTest,
  DurableWorkerTest and RunnerSessionTest passed. The returned join passed
  in isolation and in the full JVM corpus.
- Independent review reproduced lost correlation in optional pairs, missing
  per-binding warnings, a stale default argument flag during a later
  suspension and exponential expansion through aliases and inferred pairs.
  Regression tests cover each. Rechecking the 35-level examples now reports
  RL2020 at the twelfth doubling. The checker caps expanded types and join
  metadata at 4,096 nodes and 128 levels. The editor suppresses the shared
  var replacement when another component is assigned.
- `./gradlew --continue :relang-runner:test --tests '*GoldenRecoveryTest'`
  passed 46 cases including process interruption and fresh reads in JSON
  and Protobuf. The worker retains a pair while pay suspends and a nested
  product through signal and timer delivery. The final tree, sends, provider
  effects and consumed results match across interruptions.
- `./gradlew --continue :relang-lsp:test :relang-intellij:test :relang-docs:test testVSCodeHost`
  passed before the final inferred-type guard, including installed and
  unpacked VS Code. Repeat editor qualification on the final candidate.
- `./gradlew --continue verifyFast` passed in 5m57s. Core 1,766, runner 513,
  LSP 49 and documentation 98 JUnit tests, zero failed or skipped.
  JVM conformance 164/164 including diagnostics, ordered pairs, two
  suspensions and imported types. Adapter 13 and Python 42 passed.
  Unchanged tasks could reuse outputs.
- Skill and roadmap structure passed, as did 28 supporting script tests.
  Specification fingerprint and history checks passed. The protected
  conformance matrix is unchanged.

Full verification, CI, PR review and native qualification remain open.
Cross-type equality restrictions belong to 022. The new products compare
by tree shape under the current equality rules.

## 2026-12-29 · First review fixes

On top of `b53323c`, 854 files outside tracking records, aggregate
`12cac6d9cc3f24bdd85d54c78e9fda5552b485a7110cc9e773f36571ecc4efb8`
using the same method. The first head passed CI. Its reviews identified
three issues and a question about product equality in match arms.

- Preserve empty list inference separately for each projected component,
  including loops, dynamic siblings and reassignments. Resolve aliased
  sealed parents before validating family membership and re-exports.
  Suggest an annotation for unknown product bindings and retain the
  grouping diagnostic for an incompatible known shape.
- A resumed match on `(1 & (2 & 3))` fell through to arm 3 instead of
  selecting arm 2. OrderedProductTest now passes after matching product
  expressions with the same equality as `==`. Pattern syntax stays in 018.
- A three-timer JVM probe after three restarts originally returned the
  same left fold for all spellings. Only a contiguous and-chain now does.
  Parenthesized and named right operands keep the inner pair. The full
  selection and failure contracts remain in 034 and 035.
- `./gradlew --continue :relang-core:test :relang-runner:installDist :relang-lsp:test :relang-docs:test`
  passed. The JVM conformance adapter passed handles/returned-join and
  types, modules and durability ordered-pairs. The earlier focused runner
  run passed ModuleLauncherTest, DurableWorkerTest and RunnerSessionTest.
  Full, native and new-head remote gates remain open.

## 2026-12-29 · Second review fix

On top of `49cea3c`, 854 files using the same method,
`d2f4b7cccff0c519d4b6a551de6bda53b8070cfa448fb6b1b114d41a0b65bee2`.
The extended TypeAlgebraTest.reassignmentPreservesEachUnfilledListInAnInitiallyEmptyProduct
failed with RL2001 on the populated list in `[([] & [1])]`.
Descend through list elements before checking each product position.
After the fix `./gradlew --continue :relang-core:test :relang-lsp:test :relang-runner:installDist`
passed. Both concrete and dynamic cases preserve the diagnostic on the
empty sibling. New-head review, CI, full and native checks remain open.

## 2026-12-29 · Third review fix

On top of `915a1dd`, 854 files using the same method,
`8fe6c92a7aa7533b45404b22bba074c8c74c64da966c176ee697df5b4a4a1469`.
TypeAlgebraTest.reassignedRowsCombineEvidenceForEachListAcrossAlternatives
reproduced RL2001 on populated columns in heterogeneous rows and again
when a dynamic response filled the opposite column. Both row orders
pass after merging each position across alternatives and retaining
dynamic evidence. An entirely empty column still gets RL2001.
`./gradlew --continue :relang-core:test :relang-lsp:test :relang-runner:installDist`
passed. New-head review, CI, full and native checks remain open.

## 2026-12-29 · Fourth review fixes

On top of `b41b9e2`, 854 files using the same method,
`d27980e09af49ae50f02567f47c1f264114365e6371dc27ada7912c752cc88cb`.
Reproduced RL2001 on populated lists with unions in the target variable
and on assignment of an inferred alternative after destructuring.
The new TypeAlgebraTest cases exercise both row orders, dynamic and
concrete siblings, conditional lists and an incompatible assignment.
OrderedProductTest.savesAReassignedComponentWithItsInferredAlternatives
now observes the integer sum before the write and the string and
untouched second component after module and checkpoint reload.
`./gradlew --continue :relang-core:test :relang-lsp:test :relang-runner:installDist`
passed. The JVM launcher also summed the filled columns to 7.
New-head review, CI, full and native checks remain open.

## 2026-12-29 · Fifth review fixes

On top of `3bb155e`, 854 files using the same method,
`d9b0665d7334cb7dd7d87148b6ca317a8b2e22242fac3cd3b8e8df81cbef2a8c`.
The new OrderedProductTest initially reported two RL2001 errors.
A sibling row overrode the declared element type of an empty list.
A written component also retained a union of lists that could not
be iterated. Preserve context on expressions and project alternatives
before applying ordinary mutable binding rules. Test declared returns,
calls, match arms, lists, annotations, incompatible rows and skipped
branches with partially known products. The compiled reload test now
checks the original empty list, the reassigned list and iteration count.
`./gradlew --continue :relang-core:test :relang-lsp:test :relang-runner:installDist`
passed. Arithmetic on an uncertain list element still needs a typed
local, as for ordinary variables.
New-head review, CI, full and native checks remain open.

## 2026-12-29 · Sixth review fixes

On top of `2733842`, 854 files using the same method,
`e11c068374c5ba3a71e83b495635cc1c43aba33c400708fd8bb9796b77483cff`.
OrderedProductTest.nestedProductAndTheFirstReadOfAMutableChoiceSurviveReload
reproduced both RL2001 errors. The test now evaluates a nested row
returned by a function and passes the original empty row to a typed
parameter after reload, before a later write. TypeAlgebraTest covers
both product positions, loops, aliases, dynamic siblings, list variables
and rejection of incompatible updates.
`./gradlew --continue :relang-core:test :relang-lsp:test :relang-runner:installDist`
passed.
New-head review, CI, full and native checks remain open.

## 2026-12-29 · Seventh review fix

On top of `8181758`, 854 files using the same method,
`f689a419ddbe7cada9dd8b43b1eb0b4bcdc865144f6513a4ab98525d94ea3298`.
TypeAlgebraTest.laterWritesDoNotSpecializeEarlierEmptyRowReads
reproduced RL2001 before a write when a constant condition skipped a
branch that could not supply an element type. Keep the contextual
initial shape for both if branches and match. Check the original read,
a destructured read and rejection of incompatible reads after a write.
`./gradlew --continue :relang-core:test :relang-lsp:test :relang-runner:installDist`
passed.
New-head review, CI, full and native checks remain open.

## 2026-12-29 · Initial qualification before direct standalone coverage

Tested `4c8494796d5b1d6c08faec79a488603a0e2967f4` on macOS arm64,
JDK 21 and GraalVM Community 25.6.5.1. The aggregate for the 854 files
was `f689a419ddbe7cada9dd8b43b1eb0b4bcdc865144f6513a4ab98525d94ea3298`
before and after qualification using the method above. Later records in
development do not change these inputs.

- All 12 review threads on [PR #75](https://github.com/geomagilles/relang/pull/75)
  were resolved with regression coverage. The separate match question
  led to a reload regression and fix. The final implementation review
  reported no outstanding findings. Hosted Verification passed before
  native qualification.
- `./gradlew --continue verifyAll` passed in 7m34s. 36 tasks ran and 57
  reused matching outputs, including core, LSP and IntelliJ tests. All
  2,481 standard JUnit cases passed without skips (1,785 core, 513 runner,
  18 compiler, 49 LSP, 18 IntelliJ, 98 documentation). JVM conformance
  passed 164/164, adapter 13/13, Python 42/42. TextMate, examples and VS
  Code client checks passed. Unpacked and installed extension hosts exited
  zero despite MCP discovery warnings. Writerside built the site and
  search index. Both archives contain the grouping tutorial and product
  reference. IntelliJ skipped the conditional configuration-error check
  and three searchable-options tasks. These do not run editor tests.
- `./gradlew --continue --parallel --max-workers=4 :relang-native:runnerTest verifyNative`
  passed in 9m09s. 24 tasks ran and 35 reused outputs. All 50 native
  JUnit cases passed without skips (22 interpreter, 15 runner bytecode,
  13 compiled programs). Native conformance passed 164/164. Standalone
  compiler fixtures, graph round trips, external reference runner,
  managed C recovery and all 74 installed Python tests passed.
- [RFC 012](../../decisions/012-ordered-products.md) recovery gate passed.
  EngineReplayTest rejects worker 3 and 5, exercises three timer deliveries
  out of order and retains the direct child order across codecs.
  OrderedProductTest rejects compiled /7 and /9, corrupted saved values
  and malformed replies. GoldenRecoveryTest covers fresh processes and
  interrupted commits with both codecs. RunnerSessionTest checks depth
  before admission. CheckIdentity rejects incompatible reference records.
  CheckReference exercises the grouping and suspension fixtures. The SDK
  rejects a flat triple before admission and reloads a nested result.
  Use only a matching build and store for rollback. No legacy upgrade
  path or release qualification was exercised.
- Skill and roadmap structure passed along with 28 script checks. The
  protected fingerprint and branch history were unchanged.
- Coverage is for these hosts and fixtures. Managed composition remains
  distinct from direct step support planned in 034 and 035. Typed match
  patterns and cross-type equality restrictions remain in 018 and 022.
  Historical 000 fixtures are not a compatibility guarantee. No change
  to specs, its conformance matrix, ABI 2 or RLS2.

## 2026-12-29 · Standalone scope correction

The review of `40e6697` identified a gap in the previous qualification.
The standalone programs at `4c84947` did not exercise the new 015 forms.
Their green result covered existing fixtures only. Reopen completion
until the native compiler builds types/ordered-pairs and the JVM
compiler builds durability/ordered-pairs for two fresh-process resumes.
The language inventory describes the candidate syntax and snapshot
version. Full, native and new-head remote checks are pending.

With both fixtures registered on top of `40e6697`, the 854-file digest
was `ed956fa9994d94953bff008edb9b79b61fe5c060d806675c5e4979a938f4af28`.
`./gradlew --continue :relang-compiler:test :relang-compiler:installDist`
passed. A dry run confirmed Gradle task selection without executing
the pending standalone binaries.

## 2026-12-29 · Final qualification including standalone programs

Tested `c61f3d154e6cdcb741c9e996476ae68284afb1ff` on the same host and
toolchains. The 854-file digest remained
`ed956fa9994d94953bff008edb9b79b61fe5c060d806675c5e4979a938f4af28`
before and after both suites. Only development records follow this run.
The thirteenth thread on PR #75 is resolved. Review and hosted Verification
cleared this revision before native execution.

- `./gradlew --continue verifyAll` passed in 2m39s. 14 tasks executed,
  79 reused outputs. The six standard JUnit suites reused matching
  results (2,481 tests, zero skipped or failed). JVM conformance 164/164,
  adapter 13/13, Python 42/42 and both VS Code hosts passed. The same
  four conditional IntelliJ tasks were skipped as above.
- `./gradlew --continue --parallel --max-workers=4 :relang-native:runnerTest verifyNative`
  passed in 8m54s. 10 tasks executed and 49 reused outputs. All 51
  native JUnit cases passed without skips, including 14 standalone
  cases and matching results for 22 interpreter and 15 bytecode cases.
  Native conformance passed 164/164. Managed recovery, the reference
  runner, graph checks and 74 installed Python tests passed.
- Native relangc built and executed types/ordered-pairs. The result was
  `nested/((1 & 2) & 3)/(1 & (2 & 3))/false/1/2/3/2/7`, matching the
  shared JVM and interpreter fixture. The JVM compiler built
  durability/ordered-pairs. CompiledProgramTest.resumesAcrossProcesses
  verified two suspensions, fresh executable processes and the final
  `42/2.5/1` from the saved operand and a single evaluation. This closes
  the standalone gap. The other scope limits above still apply.
