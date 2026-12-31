# Executable ReLang cases

Each directory has a stable ID of the form `feature/case`. Run from the repository root.

| Command | Boundary under test |
| --- | --- |
| `./gradlew conformanceJvm` | Installed JVM application |
| `./gradlew conformanceNative` | Native interpreter |
| `./gradlew :relang-compiler:compiledProgramTest` | Standalone compilation, including [nested recovery](durability/nested) |
| `./gradlew :relang-compiler:nativeCompilerTest` | Native compiler and standalone [minutes](primitives/minutes-separated) and [conversion](primitives/int-to-float) |
| `./gradlew :relang-native:runnerTest` | JVM step API, native library and reference runner, including [queued events](events/queued), [minutes](primitives/minutes-separated) and [conversion recovery](durability/int-to-float) |
| `./gradlew :relang-lsp:test testVSCodeHost` | Shared [type error](diagnostics/type), [minute overflow](diagnostics/minute-overflow) and live edits |

[Wait and await](durability/wait-await) saves a selected primitive across
a second timer, compares direct and stored collection and passes through
an absent selection. The [event case](events/wait-await) delivers two
replies in either order. The selected handle stays live across a restart
when its reply arrives first. [Failed selection](handles/wait-failure)
checks the same failure ID through direct collection, nested prefixes and
failed acquisition. A [hidden source](diagnostics/hidden-wait) rejects
`wait` at the complete expression.

[Handle identity](durability/handle-identity) saves explicit and hidden
sources, an extracted alias, distinct timers and each active source
alternative before comparing them on resume. The [event case](events/handle-identity)
compares aliases and pre-resolution observations after both reply orders.
Reject a [missing source argument](diagnostics/handle-arity),
a [cast restoring a hidden source](diagnostics/handle-hidden-cast),
an [expected source after reassignment and merge](diagnostics/handle-hidden-merge) and
structural comparisons of [lists](diagnostics/handle-list-equality) and
[products](diagnostics/handle-product-equality) containing handles.

[Transitive calls](durability/transitive-calls) preserve recursive callers
across a timeout and a timer in the fallback. Observing that timer again
completes immediately. The [event case](events/transitive-calls) waits in an
omitted default, unwinds part of the call stack and issues the next echo.
The step and worker tests also fail the first echo to resume inside the default's fallback.

[Optional unwrap](durability/optional-unwrap) unwraps a timer handle before
waiting and resumes a chain of member access and unwraps. A
[failed reply](handles/unwrap-failure) reaches its handler unchanged, while
[absence](diagnostics/unwrap-absent-fallback) panics at the bang before the
fallback can run. Reject a [timer](diagnostics/unwrap-handle), [dynamic request](diagnostics/unwrap-request),
[plain value](diagnostics/unwrap-present-only) or
[nonoptional fallible result](diagnostics/propagated-failure).

[Bound handlers](durability/bound-handler) carry a failure through two suspended
handlers and compare its ID after restart. [Successful absence](types/handler-absence)
skips both handlers. [Early return](handles/propagate) skips the rest of the
function on timeout. Check the [extra operand](diagnostics/catch-return-value),
[incompatible return type](diagnostics/catch-return-type) and
[uncaught panic](diagnostics/handler-panic) at their source locations.

[Lazy catch](durability/lazy-catch) resumes a suspended backup while preserving
an earlier operand. [Successful absence](types/fallible-defaults) skips a
suspending backup and keeps `default` available as an identifier. Reject
[plain values](diagnostics/catch-infallible) and explain the
[reserved name](diagnostics/catch-reserved). The [race](handles/race)
checks that `await a or b` observes the combined handles. The [module case](modules/lazy-catch)
recovers from a timeout in an imported function.

[Direct joins](durability/direct-join) compare chains, nested and named
groups, hidden source operands and duplicate positions across restarts.
The [two-command trace](events/direct-join) checks both reply orders.
[Optional lists](durability/optional-positions) exercise absence and both
branches of a handle or list union across four restarts.
[List collection](durability/positional-await) checks a typed empty list
and repeated timers across two restarts. The [event case](events/positional-await)
delivers two replies in either order. The item marked `fail` receives an
action failure. Both alias positions retain the other reply.
[Direct races](durability/direct-race) preserve the winning handle across
three suspensions. The [shared race and join](events/direct-race) checks
both reply orders and uses the late success to complete the join.

[Explicit cancellation](durability/explicit-cancel) checks repeated withdrawals
through aliases and a graph across suspension. Reject [lists of ordinary values](diagnostics/invalid-cancel).

[Compound assignment](variables/compound-assignment) checks all five operators.
[Division by zero](diagnostics/compound-zero) points to the full operator.
The [timer case](durability/compound-assignment) compares completion with early
return. The [event case](events/compound-assignment) checks the saved operand
across a reply after an inner write.

[Optional navigation](types/optional-navigation) checks chained fields, guards,
zero and false. [Three waits](durability/optional-navigation) distinguish a
skipped fallback from a selected one and restore a guarded read. The
[module case](modules/optional-navigation) uses an imported optional alias.
Check [unknown members](diagnostics/optional-member), [writes after guards](diagnostics/optional-write)
and [unreachable defaults](diagnostics/optional-fallback) before execution.

The [union alias](types/sealed-variants) has a fieldless and a data-bearing member.
[Restore the second member](durability/sealed-variants) after a timer and
[retain its module identity](modules/sealed-variants) through an imported alias.

The [constructor cases](types/constructor-calls) check field names, omitted values and loop bindings.
[Two waits](durability/constructor-defaults) separate arguments from defaults.
The [import case](modules/constructor-alias) calls a constructor under a local alias.

The [numeric cast cases](primitives/numeric-casts) cover identity, absence and exact binary64 conversion.
The [recovery case](durability/numeric-casts) resumes a pending conversion and retains prior rounding.

The [ordered product cases](types/ordered-pairs) distinguish both groupings,
preserve duplicates and exercise loop bindings. The [resume case](durability/ordered-pairs)
retains integer and floating-point tags across two suspensions. A [module entry](modules/ordered-pairs)
binds a pair through an imported alias.

[List access](collections/list-access) checks immutable append, both slice
forms, negative indices and large bounds. [Imported lists](modules/list-access)
retain their element identity through optional append and access. [Four waits](durability/list-access)
check skipped selectors and an absent lower bound followed by a suspended
upper bound. The list diagnostics cover strict overflow, skipped selector
types, a missing element type and the obsolete trailing question mark.

[Transfer](modules/transfer-boundary) accepts nested Float fields through a named
entry. [Local recovery](durability/transfer-boundary) preserves two references
to one timer alongside the nested data. The [negative case](diagnostics/transfer-boundary)
rejects a request even when its active alternative contains no handles.

[Record decoding](types/record-decoding) builds typed nested lists.
[Restart](durability/record-decoding) checks exact integers and Float
extremes. [Mismatch](types/record-mismatch) distinguishes missing fields
from a fractional optional integer.

[Structural equality](types/equality) compares records, maps, list elements,
numeric variants and nested NaN. [Suspended comparisons](durability/equality)
keep exact JSON numbers and distinguish explicit numeric conversions.

[Map access](collections/map-access) preserves typed keys and stored absence.
[Five waits](durability/map-access) exercise the receiver, key and value
paths across restart. [JSON construction](collections/json-object) checks
signed zero, exact integers and nested decimals.

## File launchers

[check.py](check.py) runs each file case against one executable. It excludes the event fixtures and their Java adapter in `src/`.
Provide either `program.re` or a tree of `.relang` files. The case directory is the
source root. Put the entry file directly in it. Imports may use sibling files
and subdirectories. When several files sit at the root, specify `entry` to select
one, as in [imports and re-exports](modules/imports). The `entry` and `args` fields
select a [qualified function](modules/named) and its [positional JSON arguments](modules/resume)
on every launch, including resumes. They default to `<module>.main` and `[]`. A module case with `"launchError":"Argument 1 requires Int"`
requires exit 1, the specified error, empty stdout and no published state.
For all other cases, `expected.json` describes one of these outcomes.

- `{"result":"3","suspensions":2}` requires two exits with status 75 and nonempty protobuf state,
  followed by exit 0 with exactly one result line, `Result: 3`. Each transition starts a new process.
  The first process saves a fresh snapshot with `--input` and a Start event.
  Each subsequent process restores and updates that same file using `--event`.
  The adapter tracks registered deadlines in the trace and sends one TimerFired
  at a time for timers and unanswered requests. Equal deadlines use registration order.
  A zero count runs without state options. A failure returned as a value is a normal result.
- Add `"warnings":[]` to a result to require [silence](diagnostics/silent). A nonempty array
  checks the exact warnings in order across the run, including any restarts. Each entry
  uses the diagnostic fields below and requires warning severity. The adapter tests use
  a synthetic warning to exercise this path independently of language warning rules.
- `{"diagnostic":"RL2001","at":"1:14","width":6}` requires exit 1 and an error on stderr matching
  both the code and the one-based line and UTF-16 column. RL1xxx denotes parsing and RL2xxx denotes
  static checking. Add `"width":16` to check the exact number and position of carets in that
  error's single-line frame, as in [minute overflow](diagnostics/minute-overflow).
  Add `"file":"shop/items.relang"` to match a [dependency diagnostic](modules/import-type)
  using its path from the source root. Otherwise the file must match the entry.
  Supply `message`, `notes` and `help` to match the exact explanation, ordered related sites
  and guidance on the same error. Each note has a `message` and an `at` location.
  In module cases, a note defaults to the entry file. Supply its own `file` field for
  [a declaration in another module](modules/import-note). Scripts use line and column only.
  Compare [type](diagnostics/type) with [type after CRLF and an emoji](diagnostics/type-unicode).
- [Division by zero](diagnostics/divide-zero) checks a runtime error.
  [Incomplete match](diagnostics/match) and [missing variant](diagnostics/missing-variant)
  check static coverage at the match keyword. [Typed arms](control/typed-match)
  bind nested values. [Two waits](durability/typed-match) surround selection
  and field extraction. [Pattern recovery](durability/product-pattern) retains adjacent
  product components while interpolated literals wait. [Qualified patterns](modules/typed-match) use an imported family.

Run `python3 -B -m unittest discover -s conformance` to test the diagnostic matcher.
The adapters check displayed values. JVM unit tests also check types. The compiler builds a binary
per source, so its focused tests reuse the nested case and cover additional standalone programs.
The [safe arithmetic case](primitives/safe-arithmetic) checks wide integer parsing,
integer remainder and guarded time arithmetic. Its [restart case](durability/safe-arithmetic)
suspends after both an absent and a present left operand. The [nested panic](diagnostics/safe-inner-panic)
checks the exact location of a strict division inside a safe expression. The [mixed operands](diagnostics/safe-mixed)
case requires a static type diagnostic.
The [pure conversion](primitives/int-to-float) checks the launcher's scientific notation.
The [recovery case](durability/int-to-float) compares the original integer and the rounded
float together using string interpolation after a restart.
The [expected-type case](primitives/numeric-expected) rejects a computed integer
in a `Float` binding. The [conversion case](primitives/int-to-float) shows the
explicit conversion accepted by the checker.
The [verification record](../development/versions/000-baseline/verification.md) distinguishes the suites.

The [interpolation recovery case](durability/interpolation) increments a counter
while building the prefix, suspends in the second expression and reads the counter
after a restart. The result checks the prefix and a count of one. The
[invalid character case](diagnostics/interpolation-lexer) checks the position
of `@` after an emoji, which takes two UTF-16 code units.

The [list loop](durability/list-loop) suspends once while creating its
input and three times while computing a sum inside a nested range. The
result 113 checks duplicate positions, both loop targets and the saved
left operand. The [empty list](control/list-empty) skips the body.

## Command host

[EventScenario](src/com/relang/conformance/EventScenario.java) discovers every directory
under `events/`. Each has a `scenario.json`, a step `program.re` and a matching
`worker.re` with typed local requests. Empty discovery, malformed scenarios,
unknown actions and missing reply orders fail verification.

The JVM launcher, native interpreter and compiled program each submit one
binary `StepRequest` per process. Every `StepResponse` must match the JVM API
including state, command order, operation IDs and result. The next process
receives the previous response's state. Each launcher also exercises a blocked
start, policy repair, wait, cancellation, repeated cancellation and late reply.
The [identity case](events/identity) checks the root identity across a reply.
[GoldenRecoveryTest](../relang-runner/src/test/java/com/relang/nodes/GoldenRecoveryTest.java)
reopens the worker checkpoint and its `.inbox` journal in a fresh JVM for each
delivery. It checks command keys and acknowledgments after each reply.
Run it with `./gradlew :relang-runner:test --tests com.relang.nodes.GoldenRecoveryTest`.
The managed worker and
[CheckReference](../experiments/native-runtime/tests/CheckReference.java)
use the same schedules. See [queued](events/queued) for both orders of the
two initial replies and the final result 705. Each echo uses `catch return`
to propagate a failed reply before performing arithmetic.

The initial array identifies commands by unique echo arguments. Each order starts afresh. Each step
selects a single reply by argument, uses its operation ID and compares the outstanding commands
in order. The final step also checks the result. A new process reloads the committed state at each
transition. The raw step API returns newly emitted commands, while the host retains outstanding work.
See the [runner instructions](../experiments/native-runtime/README.md) for a manual run and clock settings.
