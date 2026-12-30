# ReLang v0.1 canonical specification

**Normative draft.** Read this document together with the [failure model](relang-failures-proposal.md) and the [source grammar](ReLangV01.g4). See the [index](README.md) for informative guides. The [decision record](design-decisions.md) gives the rationale for validated choices. Notes marked **Open** track the [three remaining questions](design-decisions.md#integration-checklist).

## 1. Objective

A durable orchestration creates explicit external effects, saves progress at defined boundaries and resumes from the latest committed state. Code since that boundary can run again. A restored result is reused. An external request with an uncertain outcome requires the recovery policy in §9.

## 2. Core choices

- `wait` selects direct handles and `await` collects outcomes. `earliest` selects an exact count of successes or predicate matches, or resolves with `none`. `!T` abbreviates `T | Failure`. Use `catch` to recover locally or `catch return` to propagate a failure. No surface `checkpoint` or `retry` construct exists.
- `tasks.concurrency(n)` limits active external actions while preserving the original list. The runtime checks the wait and any resumed caller's cancellations before refilling free slots (§6.10).
- The compiler infers which calls can suspend and which are pure. No source modifier declares either property.
- Records and collections are immutable. `let` bindings are fixed. `var` bindings may be reassigned with values of their static type.
- Modules contain declarations. The runtime starts a named function.
- `Failure` is the common type for unsuccessful orchestrated operations. A violated local invariant panics the execution. Expected business outcomes are ordinary domain values.
- The parser groups `and` and `or` independently of operand types. The type checker selects Boolean logic or coordination.
- `now()` reads the executing machine's UTC clock.

## 3. Execution model

### 3.1 Principles

Each execution follows one sequential control flow and has a single resumable continuation. A suspension saves all inline calls and immediate traversal frames together. Deferred callbacks run without suspending (§5.2). External operations can progress concurrently. Each spawned child has its own execution and continuation.

The runtime processes one event at a time per execution. On entry, and whenever an event enables resumption, run workflow code until the next suspension or terminal outcome. The event, the resulting continuation or outcome and the commands issued during that step form one transaction (§9.1). Only after commit may the runtime process the next event for that execution, even when several are queued.

### 3.2 Execution state

Each execution owns the following durable state.

- `self.id`, `self.parentId` (absent at the root) and `self.createdAt` (UTC creation time).
- Stack, typed locals (including enclosing bindings shared with an active traversal), partial expression values, loop and collection traversal positions, cached keys, accumulators and program counter. A partial safe operation includes its evaluated operands, even absent ones. Preserve the numeric type and value of each saved operand, including the result of any completed conversion (§4.1).
- The next creation ordinal, awaitable table with composite graph edges, pending dispatches, unresolved outcome IDs, resolutions and coordination decisions.
- Each dispatch group's limit, distinct member IDs, occupied slots and withdrawals. Preserve action creation ordinals and every group membership across recovery (§6.10).
- The durable resolution order of handles, distinct from their timestamps, and each selection’s ordered candidates, count, predicate and immutable captures, ordered acceptances, decision, direct handle identities and collection progress (§6.8).
- The selected `catch` branch, any live failure binding and fallback progress. Compensation registrations, target sets, protected winners and correction progress (§6.9, §9.1).
- Absolute deadlines, queued events and their processing order, accepted signal IDs and pending receives.
- Random counter, execution status, terminal outcome or panic record, `codeVersion` and snapshot format version.

A handle refers to a table entry in its originating execution. Aliases restore the same entry. A result shared by two references is consumed without repeating the work.

### 3.3 Resume

Check compatibility before executing any workflow code or dispatching outstanding work. Restore the last committed state, including recorded responses, then reconcile outstanding requests under §9. Resume at the saved continuation when its wait condition is met. Retry an interrupted event before later events can overtake it. A stale worker must be unable to commit a conflicting continuation.

### 3.4 Code and snapshot compatibility

`codeVersion` is an immutable runtime identifier for the exact compiled module set, including linked action signatures and the language semantics used at compilation. A change to any of these inputs requires a different identifier. Retain the matching build and bindings while live executions or surviving work depend on them. Unchanged source elsewhere offers no compatibility exemption.

| Requested restore | Required behavior |
|---|---|
| Same code version and supported snapshot format | Restore the saved continuation. |
| Different code version without an explicit migration | Refuse with `IncompatibleCode` and leave the original state intact. |
| Missing original build or unavailable migrator | Keep the snapshot and report the missing prerequisite. Redeploy the original build to resume. |
| Unsupported snapshot format | Refuse before executing code. Preserve the snapshot for a compatible runtime. |

The portable v0.1 profile requires exact-match recovery. Cross-version migration is an explicit runtime extension. A migration must produce a separately validated compatible state before switching versions. Check the format independently of the code version, including persisted failure metadata, handler captures, selection decisions, correction progress and surviving intents. A supported reader may decode a different representation of the same state. Refuse incompatible state before execution or dispatch. Preserve the original evidence. Refusal is a host diagnostic outside `Failure`. Restoring a compatible worker leaves terminal executions closed.

Use a single source dialect for v0.1. For each incompatible change, record the old and new behavior, affected examples and tests, and migration steps. Classify syntax, typing, observable execution and persisted state separately. The worker and the presence of a keyword never select a dialect. For example, replacing `T | Failure` with `!T` needs no state conversion, but portable resume still checks the exact build. See the [migration table](design-decisions.md#adr-141--classify-source-changes-independently-of-resume-compatibility).

#### Integer snapshot compatibility

Moving from checked signed 64-bit arithmetic to arbitrary precision changes `codeVersion` even for identical source and small saved values. A continuation about to add one to 2⁶³ − 1 would otherwise change from panic to success. Apply §3.4 in both directions. Keep old executions on their original build unless an explicit migration validates the change in future behavior.

Preserve time values as exact signed milliseconds and validate their bounds before restore. Reject incompatible time arithmetic semantics under the same code identity rule. Never recompute committed deadlines.

Version the snapshot format for arbitrary integers and the execution resource profile. JSON numbers compare by [exact mathematical value](relang-equality-proposal.md#6-json-equality) regardless of spelling. Every number within `Json` must preserve its exact mathematical value in snapshots, commands and replies, including fractions. Check that a saved computed `0.1` produces the same JSON number as a provider decimal 0.1 and that inserting a restored infinity still panics. Verify that a JSON field containing `1.00000000000000001` fails an optional record cast to an integer field both before and after fresh-process restoration. Every integer must round-trip exactly, including suspended operands, captured values, pending commands, replies and terminal results. Define one canonical encoding per value within each format. A compact signed 64-bit encoding may coexist with a disjoint large-value encoding. Reject malformed, noncanonical or unsupported values before execution or dispatch. Never substitute zero, truncate or decode through `Float`.

A format reader alone cannot authorize a semantics upgrade. Validate the entire candidate state, profile and identities before atomically switching to a migrated copy. Preserve the original on refusal or interrupted migration. After cutover resume only the committed successor, including its delivery history. On rollback retain compatible readers and workers for every live version. Never replay a stale predecessor to undo a migration.

Verify restoration in a fresh process with a suspended operand of 2⁶⁴ − 1 and a pending command. Resume with one, obtain 2⁶⁴ under a sufficient profile and check that recovery creates no duplicate intent. Repeat with a 64-bit magnitude budget and verify the host diagnostic (§9.3). Test old and new readers in both directions, including small-only state, unknown encodings and a crash on either side of migration cutover.

### 3.5 Execution lifecycle and host operations

The host addresses executions by ID. The following operations describe behavior independently of transport.

| Operation | Contract |
|---|---|
| `start(module, function, args)` | Validate transferable arguments, create a durable root in `Running` and return its ID. |
| `describe(executionId)` | Return identity, version, current state and, when suspended, the reason and outstanding wait IDs. Show committed decisions and outstanding work separately (§9.4). |
| `signal(executionId, signalId, payload)` | Accept a declared signal under §6.6 or reject with a reason. |
| `cancel(executionId)` | Request best-effort cancellation. Repetition has no additional effect. |
| `resume(executionId)` | Apply §§3.3–3.4. A pending wait remains pending. A terminal execution stays closed, including after a panic. |

`Running` can become `Suspended(reason)` on a wait, uncertain outcome, resource breach or invalid deployment policy. A suspended execution can also acquire another blocker. Persist and expose all blockers through `describe`, even when there are no wait IDs. Resume workflow code only when all host blockers have cleared, any wait condition is met and no `OutcomeUnknown` remains (§9.2). Accepted execution cancellation commits `Canceled`, even while suspended.

A blocked transition retains its last committed continuation or, before the first checkpoint, the durable start record and arguments. Commit the suspension reason and diagnostic independently of the rejected transition. A manual `resume` returns the unchanged suspension and diagnostic while blocked. `Suspended(ResourceLimit)` requires an explicit compatible profile migration (§9.3). `Suspended(InvalidPolicy)` permits revalidation on manual resume after configuration repair. Neither retries automatically. Accepted cancellation can close either suspension.

The terminal states are `Completed(value)`, `Failed(failure)`, `Canceled` and `Panicked(panicId)`. Serialize competing terminal transitions and commit exactly one immutable outcome together with any cancellation requests it requires (§6.7). Do not wait for outstanding external work to settle. Continue reconciling its evidence without running closed workflow code. No workflow code creates new work after closure. Closing an execution never invokes a registered compensation.

At a root or child boundary, a failure returned early by `catch return` **or a returned value whose active top-level variant is a Failure** commits `Failed(failure)`. This includes explicit and implicit returns from a function declared to return `T | Failure`. Any other return commits `Completed(value)`. A list, record or product containing failures is ordinary successful data. An inline return crosses no execution boundary, so its caller can inspect a returned failure as data.

Hosts reject unknown targets. Query handlers, debugger access to locals, transport protocols and retention periods remain runtime-specific.

### 3.6 Panic

A panic reports a violated local invariant. It terminates the current execution, including every inline caller, and commits `Panicked` with a durable panic record identified by `panicId`. It is not a `Failure`. `catch`, `match` and safe operators cannot intercept it. The runtime never retries a panicked execution automatically. Repair of a panicked execution is deferred beyond v0.1.

The following strict operations panic on invalid runtime input.

| Operation | Panics on |
|---|---|
| Integer `/` and `%` | A zero divisor |
| Inserting a `Float` into `Json` (§4.3) | Infinity or NaN |
| Strict time arithmetic (§4.1) | Division of a duration by zero or a result outside the destination range |
| Creating a relative timer | An absolute deadline outside the `Timestamp` range |
| List index or slice | A position or slice outside the list |
| A partial `as` cast | A value the supported conversion rejects (§4.7) |
| Postfix `!` | `none` |
| Constructing `earliest(count)` | A negative count, or one above the number of distinct handles (§6.8) |
| Configuring `concurrency(n)` | A zero or negative limit, including on an empty list (§6.10) |
| `compensateWith` | A second registration for the same operation (§6.9) |
| `compensateLosers()` | The receiver is not an `or` or has no committed decision at entry (§6.9) |

Reject statically invalid programs before execution, including provable violations of the compensation preconditions in §6.9. v0.1 provides no `panic()`, assertion primitive or panic handler. A panic in a spawned child leaves the child `Panicked` and reaches the parent as `FunctionPanicked` (§7.1).

## 4. Types

### 4.1 Values and literals

Core data types are `Int` (arbitrary-precision integer), `Float` (binary64), `Bool`, `String`, `Bytes`, `Duration`, `Timestamp`, `Json`, `Unit`, `None` and `Failure`. The lone `Unit` value is `unit`. The lone `None` value is `none`. Duration suffixes `ms`, `s`, `m` (also `min`) and `h` denote milliseconds, seconds, minutes and hours. `Int.parse(s)` returns `Int?`, with `none` for invalid text within the execution budget.

A numeric literal with a decimal point or exponent has type `Float` (`42.0`, `42e0`). An integer literal has type `Int` (`42`). Neither the expected type nor the value changes this choice. There is no implicit conversion between `Int` and `Float` in either direction, including for constants. Check initializers, reassignments, fields, collection elements and return values against their declared or inferred types. A union can admit either numeric type while preserving the original alternative (§4.7).

Both `Duration` and `Timestamp` use signed 64-bit milliseconds, inclusive from −2⁶³ through 2⁶³ − 1. Timestamps count from the Unix epoch in UTC. Scale a duration literal exactly before checking its range at compile time. Include a directly applied unary minus in this literal check so `-9223372036854775808ms` is valid. Reject an oversized literal even inside a safe expression. Negating an existing duration remains an operation.

[Time arithmetic](relang-operators-proposal.md#25-duration-arithmetic) has separate signatures. Add or subtract durations, negate a duration, or multiply or divide a duration by an `Int` to obtain a `Duration`. Adding or subtracting a duration from a timestamp produces a `Timestamp`. Subtracting timestamps produces a `Duration`. Compute the mathematical result before checking the destination bounds. Division truncates toward zero to whole milliseconds. Never narrow a factor first, wrap or saturate.

A zero divisor or an unrepresentable result panics at the strict operator (§3.6), only if evaluated, even after constant folding. The corresponding `+?`, `-?` (binary or unary), `*?` or `/?` accepts optional operands of its declared types and returns the optional result type. Evaluate once in source order even after absence. Only absence or that operation's own domain error yields `none`. Operand panics and host resource limits retain their effects. Internal arithmetic scratch values do not count as language `Int` results.

Binary numeric `+`, `-`, `*` and `/` require two `Int` operands or two `Float` operands and return that type. Use an explicit conversion (§4.7) to change the calculation. For example, `7 / 2` yields `3`, `7.0 / 2.0` yields `3.5` and `7 / 2.0` is a compile error.

Integer literals and arithmetic are exact at any magnitude. Integer division truncates toward zero. A nonzero remainder has the dividend's sign. A zero divisor for integer `/` or `%` panics (§3.6). For example, −2⁶³ divided by −1 yields 2⁶³ and the remainder is zero. Floating-point operations follow IEEE 754 binary64, including infinities and NaN. Remainder requires two integers.

Compare integers by mathematical value, including map keys and nested values. Check indexes, counts, time conversions and external field ranges before narrowing. A huge index follows the usual bounds rules. No conversion may silently wrap. [Integer resource limits](#integer-resource-limits) apply independently of operator validity.

For numeric operands the safe forms `+?`, `-?`, `*?`, `/?`, `%?` and unary `-?` accept operands of type `T` or `T?` for a single numeric type `T` and return `T?`. For `%?`, `T` must be `Int`. A mixed numeric pair is a compile error. A well-typed safe operation yields `none` if an operand is absent or the strict operator would panic on the evaluated operands. Evaluate every operand once from left to right, even after an absent one. The marker covers that single operator. A panic or early return inside an operand keeps its ordinary effect. On floats the result follows IEEE 754, so only an absent operand yields `none`.

### 4.2 Optionals

`None` is the built-in singleton type of the absence literal `none`. It is distinct from `Unit`. Write `None` in types and `none` in expressions and literal patterns.

Every module has `None` in scope. Reject a declaration or import that binds the type name `None`, including a type alias, union alternative, signal payload type or import alias. Report the collision at the binding. Qualified values such as `ShellOutputMode.None` remain valid.

`T?` expands to `T | None`. A type admits absence exactly when its normalized alternatives include `None`. Parenthesize repeated optionals as `(T?)?` because `??` is the default-value operator. The handle prefix binds more tightly than `?`. Use `*(T?)` for a handle returning an optional and `*T?` for an optional handle.

### 4.3 Collections

Lists `[T]` have a common element type and preserve order. For handles with different result types, infer a common handle type (§6.1). `sorted()` and `sortedBy` return new lists. Empty literals need a known element type. Indexing starts at zero and negative indices count from the end. `xs[i]` and `xs[a..b]` panic when the index or slice falls outside the list. Strict access requires a present list and `Int` indices or bounds.

Indexing and slicing are navigation steps. For a list of type `[T]` or `[T]?`, `xs?[i]` returns `T?` and `xs?[a..b]` returns `[T]?`. Both accept `Int` or `Int?` selectors. An absent receiver, an absent supplied index or bound, or an out-of-range access yields `none`. Omitted bounds keep their usual defaults. The same rules apply to inclusive and open-ended slices. Optionality applies to one step at a time, as in `matrix?[i]?[j]`.

`Map<K, V>` uses `String` or `Int` keys. A map context, including an optional map field, selects a map literal. Keys must be literals of the declared key type and unique by decoded value. Reject duplicate map keys at compile time, including different spellings of the same integer. Without a map context an object literal with string keys denotes `Json`. Integer keys require a map context. Use an annotation for ambiguous contexts.

When constructing `Json`, evaluate each numeric expression at its ReLang type first. Insert an `Int` exactly. For a finite nonzero `Float`, use the decimal value with the fewest significant digits that rounds back to the same binary64 under nearest, ties to even. Among candidates choose the closest to the exact binary value, breaking a tie with an even last significant digit. Both signed zeros become JSON zero. Thus a computed `1.0 / 10.0` and the literal `0.1` both produce the exact JSON number 0.1. A nonfinite value panics at insertion before any enclosing action is created. Apply these rules recursively to arrays and objects. Existing `Json` numbers, including those received from a provider, retain their exact value without this conversion.

Object literal keys, including JSON keys, cannot contain interpolation. `"\$x"` denotes the literal key `$x`. Use `m.put(x, v)` for a computed key. Values may still use ordinary interpolated strings.

`m[k]` requires a present map and a key of type `K`. `m?[k]` also accepts an optional map or key and yields `none` if either is absent. Both return `V?`. Both a missing key and a stored `none` yield `none`. `m.put(k, v)` returns a new map with the key inserted or replaced. Key order has no effect on equality. See [collection examples](relang-collections-proposal.md).

### 4.4 Products and unions

A product `A & B` preserves order and multiplicity. Construct and destructure it with `(a & b)`. A longer product associates left. The comma separates arguments or fields. Type `&` binds tighter than `|`.

In a type, `!T` abbreviates `T | Failure`. It adds no wrapper or implicit control flow. `!T?` admits a value, `none` or a failure. `!*T` allows failure when obtaining a handle, while `*!T` declares a handle whose result admits failure. Awaiting either `*T` or `*!T` yields `!T`. `[!T]` permits failure per item and `![T]` permits the whole operation to fail. For a fallible product write `!(A & B)`.

A union carries one alternative. Expand fallible types, optionals and aliases, flatten nested unions, remove duplicate alternatives and compare the resulting sets without regard to order. A singleton reduces to its only type. Thus `A | A` becomes `A`, `(T?)?` becomes `T?`, `None?` reduces to `None` and `T? | Failure` means `T | None | Failure`. Keep different numeric alternatives distinct. A `match` checks arms in source order and must cover every possible alternative or end in a wildcard. A subjectless `match` tests Boolean conditions and needs a final wildcard.

`Awaitable<T, S>` has a success type `T` and a type `S` describing the direct selection of `wait`. Apply product and union normalization independently to both parameters. `*T` exposes only the success type (§6.1). `*T?` is an optional handle and `*(T?)` is a handle with optional data.

### 4.5 Named data

`type` declares an immutable nominal record or a transparent alias. Construct records and signal payloads with ordinary call syntax (§5.1). Each field is a parameter in declaration order. Allow positional arguments, named arguments or a positional prefix followed by named arguments. A fieldless value uses `Marker()`. An omitted field takes its declared default, or `none` if optional without a default. Reject a missing required field. Construction preserves the declared field names regardless of argument spelling or order.

```relang program
type Point { x: Int, y: Int = 0 }
signal Move { destination: Point }

fn example(): Move {
    let origin = Point(0)
    let shifted = Point(origin.x + 1, y: origin.y)
    return Move(destination: shifted)
}
```

Resolve constructor calls through the same module and import rules as function calls (§5.3). Reject conflicting bindings. A constructor cannot be spawned. A union of distinct alternatives has no constructor of its own. Runtime-owned failures remain subject to §7.1.

A single-field record such as `type OrderId { value: String }` gives a domain value a distinct type. Construct `OrderId(raw)` and project `id.value` explicitly. A `PaymentId` record with identical fields remains a different type. A transparent alias such as `type Label = String` introduces no distinction. A record retains its field names on the wire.

`type S = A | B` is a transparent union alias. The nominal records `A` and `B` have no parent declaration. A record may occur in multiple unions, including unions in importing modules. Each alias fixes its alternatives without modifying the records. There is no inheritance. The former `sealed type` and `type A : S { ... }` declarations are invalid. `sealed` is an ordinary identifier.

Alias expansion stops at a nominal record or signal. Reject a cycle through aliases and structural types alone, including `type A = [A]` and `type A = A | Int`. A cycle through a record field is valid. For equality and transfer checks, visit each reachable nominal declaration once, checking every field and alternative. For example, the following declarations are valid.

```relang program
type Tree = Leaf | Node
type Leaf { value: Int }
type Node { left: Tree, right: Tree }
```

A public union may include a private record. The alias does not export that record's name. If module `lib` exports `S = A | B` with private `B`, a client matching only `A` must receive a missing-case diagnostic naming `lib.B`. The qualified name identifies the case without granting access. Cover it with a subsequent `is S` arm or a final `_`.

When saving or transferring a record, retain its concrete qualified type and fields. No union alias or membership tag is stored on the value. Validate the entire expanded type for transfer, then check the concrete alternative and its fields. A record with identical fields and an unrelated name cannot stand in for an alternative.

For exhaustiveness, expand aliases, optionals and `!T` and count each reachable union alternative once, even when both alias and alternative appear. A union arm covers its remaining variants. A `match` on `!Decision` must also cover `Failure`. A final `_` covers future variants deliberately. Only the runtime constructs `Failure` variants (§7.1).

A record binding `{ x, y }` in `let`, `var`, `for` or a nested product binding takes its type from the static type of the corresponding value, loop element or product component. Evaluate the source once. For `let` and `var`, a whole-binding annotation such as `let { x }: Point = reply` supplies the static type after checking the assignment. Reject incompatible assignments at compile time. An annotation never decodes `Json`. Use an explicit cast such as `reply as Point` (§4.7). Without an annotation, infer the type from the source. After resolving aliases and applying flow refinements, require a single concrete record or signal. Reject a type name before the braces. Never select a type by field shape or runtime tag. Refine optional or union values before extracting fields.

Select a nonempty subset of declared fields in any order. Each field binds a local of the same name and declared field type. Reject missing fields and duplicate names across the entire binding. Reassigning a `var` local leaves the source record unchanged.

In a `match` arm, `is Declined` narrows a named subject to `Declined` and `d: Declined` binds the complete record to `d`. Read fields through that value. A record binding such as `let { reason } = d` is valid in the arm body. Reject both `{ reason }` and `Declined { reason }` in pattern position, including inside a product pattern. See [ADR 11.2](design-decisions.md#adr-112--defer-record-destructuring-in-match-patterns).

### 4.6 Durability and transfer

Apply these checks recursively to every declared field, alternative, item type, key, value and tuple component, including inactive variants and empty collections.

| Value | Local checkpoint | External payload or child argument/result |
|---|---|---|
| Core data, records, signals and collections of transferable data | Save by value | Allowed when the signature matches |
| A handle or data containing a handle | Save references to the owning table | Compile error |
| A closure, function value or live host object | Compile error | Compile error |

Inline functions may accept and return handles. A child cannot receive a parent's `[*T]` or return a live `*T` to it. Validate host-provided inputs against the same constraints at the boundary.

### 4.7 Equality and conversions

Structural equality of data requires comparable values of the same normalized static type, except when one operand has type `None` and the other operand’s type admits absence (§4.2). Direct numeric `==`, `!=`, `<`, `<=`, `>` and `>=` require two operands of the same numeric type. Reject `42 == 42.0`, `42 == "42"` and comparisons between unrelated nominal types. Within a union compare the active alternatives first. Different variants are unequal, so two `Int | Float` values holding `42` and `42.0` compare unequal. Compare all record fields, including failure metadata and causes, and corresponding collection elements or entries.

For handles, `==` and `!=` compare logical identity. Aliases, collection extraction, selection and recovery preserve it. Separately created operations differ even when their inputs and results match, and so do separately created composites over the same operands. Compare any two handles directly, including handles with different success types or hidden sources. The resulting `Bool` does not narrow either type. When comparing an optional or union source to a compatible handle, compare a handle alternative by identity. An absent, product or list alternative compares unequal. Reject structural equality on a record, product or collection type containing handles.

| Operation | Result |
|---|---|
| Identity or `Int as Float` | Target type. Round to nearest binary64, ties to even. Overflow yields the corresponding signed infinity. |
| `Float as Int` | `Int`. Require a finite integral value and return the exact integer represented by the binary64 input. |
| `Json as R` for a decodable record | `R`. Decode by field name into strings, Booleans, numbers, Json, lists, optional fields and nested decodable records. For integer fields require an integral mathematical JSON number, without intermediate binary64 rounding. For a `Float` field, round the exact JSON number once to nearest binary64, ties to even. Exact zero becomes positive zero. Preserve the sign of a nonzero number on underflow to zero. Overflow yields signed infinity, so `1e400` succeeds as positive infinity even under `as?`. Ignore extra fields. Missing or null optional fields become `none`. Reject missing required fields and incompatible values. |
| Unsupported pair | Compile error for both cast spellings. |

Reject unsupported conversion targets such as records containing handles at compile time. For a supported pair, `as` panics when the value cannot be converted. `as?` returns an optional with `none` on a mismatch and also accepts an optional operand. A strict mismatch diagnostic includes the failing field path, expected type and observed kind when known. Omit raw payloads. An optional mismatch supplies no diagnostic value. Use an application decoder returning typed issues for recoverable validation details. A general decoder API is deferred. There is no other cast form. See [operators](relang-operators-proposal.md) for examples.

## 5. Functions and modules

### 5.1 Named functions

A top-level `fn` uses parameters and local variables. It may refer to declared functions, types, constants and built-ins. It cannot capture another call's locals. Closed functions may perform actions.

`let` introduces an immutable binding and `var` a reassignable one. Parameters and loop iteration bindings are immutable. Warn when a `var` is never reassigned. `const` remains a module-level compile-time constant (§5.3). An immutable handle binding always names the same operation, whose state can still change.

**Compound assignment.** The statements `x += e`, `x -= e`, `x *= e`, `x /= e` and `x %= e` follow the rules of `x = x op (e)` for the corresponding strict binary operator. The target must be a single identifier bound to a visible `var`. Count the read and reassignment for flow analysis and diagnostics. Apply the operator's usual operand types, result checks, resource limits and panic rules (§4.1). The result must be assignable to the variable. There is no implicit conversion. Like ordinary assignment, this statement yields no expression value.

Read the target once before evaluating the entire right operand in source order. Retain the original value even if that operand writes the same variable. On normal completion apply the operator once and store the result once. An early exit or panic before the store skips that store. This does not undo effects of evaluating the operand. Across suspension preserve the original value and the operand's progress. Recovery must neither repeat committed effects nor apply a committed update twice (§9.1).

```relang program
fn adjust(): Int {
    var total = 10
    total += 2 * 3
    total -= 1
    total *= 2
    total /= 3
    total %= 4
    return total
}
```

`adjust()` returns `2`. With `var total = 10`, if the right operand of `+=` assigns `40` to `total` and then yields `3`, the statement stores `13`. For a suspending operand that delivers `3`, resuming the saved addition also stores `13`. A duplicate delivery must leave it at `13`.

A function that can return a `Failure` has a return type that admits it, usually `!T` or equivalently `T | Failure`. Reject an annotation that excludes a failure the body can return. Without an annotation, infer the alternative from the body, including returns that exit the function through immediate collection lambdas (§5.2).

An ordinary call can suspend. Infer this property transitively through the call graph and expose it through tooling. There is no `suspend` or `sync` declaration, and a suspending call needs no `await`. If a callee suspends, preserve the continuation of every inline caller. Infer purity transitively in the same way (§6.8). There is no `pure` modifier.

A statement may discard any value, including a handle or a `Failure`, without a diagnostic. Discarding a handle preserves the queued command or running operation. Discarding a value never suppresses a panic.

An inline call `f(...)` runs in the caller's execution. `spawn f(...)` requires a named function, queues the creation of a distinct child and returns a handle. Record the transferable argument values at the call site (§4.6). Later reassignments in the parent cannot change those arguments. Reject a lambda as a spawn target even if it captures nothing. Functions in a module have unique names. User generics and user overloading are outside v0.1.

**Argument binding.** For functions and constructors, bind positional arguments to successive parameters in declaration order, then named arguments in any order. Reject a positional argument following a named one, an unknown name, a duplicate binding (including one already supplied by position) or an omitted required parameter. Only a declared default permits omission of a function parameter, even for an optional type. For fields apply §4.5. Check for repeated positional parameter types as specified in §10.3.

Check positional arguments, named arguments and defaults against their parameter types without numeric conversion (§4.1). This applies to constructors, inline calls, `spawn`, built-ins and actions. A `Float` parameter accepts `42.0` or `42 as Float`. Reject `42`.

Only the runtime library can supply multiple call signatures. Filter by argument names and arity, then require a unique match by static type. Discard any candidate requiring numeric conversion. Reject missing or ambiguous matches. An interface signature is descriptive notation, separate from a source declaration.

Evaluate the receiver and supplied arguments once in textual order, including named arguments. Then evaluate omitted defaults in declaration order. Apply this same order to record and signal payload fields and defaults. Evaluate list items, object entries, product elements and binary operands left to right. Evaluate both handles before coordinating them, even if the first is already resolved. Boolean `and` and `or` short-circuit. Evaluate the right side of `??` only for absence. Safe arithmetic and casts evaluate all operands. Optional navigation (`?.` and `?[`) evaluates the receiver once. If it is `none`, yield `none` without evaluating that step's arguments, index, key or bounds. Otherwise evaluate each supplied expression once in source order. Evaluate the upper bound even if the lower bound yields `none`. Only the access itself is protected. An early return through `catch return` or a panic prevents evaluation of later operands. Checkpoint the next position and all earlier values at every durable boundary (§9.1).

### 5.2 Inline lambdas

**Immediate invocation.** The bodies of `map`, `filter`, `find`, `any`, `all`, `reduce` and `sortedBy` run sequentially on the caller's control path. They may suspend directly at `wait` or `await` or through helpers, start actions, queue named child calls, cancel work and register or perform compensation. An outer context's effect restrictions still apply. Lambdas cannot be stored, returned, spawned or passed to user functions. `it` names the single implicit parameter. See [ADR 9.2](design-decisions.md#adr-92--allow-effects-in-immediate-collection-lambdas).

Visit input positions from first to last. Invoke the body once per visited position in the logical execution, including repeated elements. Each invocation must finish before the next begins. On normal traversal the operation determines when to stop.

| Operation | Rule | Empty input |
|---|---|---|
| `map` | Collect one result per input. | `[]` |
| `filter` | Keep each input for which the predicate yields `true`, in order. | `[]` |
| `find` | Return the first matching input, or `none` if none matches. | `none` |
| `any` | Stop at the first `true`, otherwise return `false`. | `false` |
| `all` | Stop at the first `false`, otherwise return `true`. | `true` |
| `reduce(initial)` | Start with `initial`. Pass the accumulator and each element to the body, replacing the accumulator with the result. | `initial` |
| `sortedBy` | Compute one key per position in input order. Compare only cached keys. Preserve input order for equal keys. | `[]` |

An empty input skips the body. Preserve observable key evaluations even on an already sorted input. Short-circuiting skips later invocations and the work they would have created. It leaves existing work subject to ordinary ownership and terminal rules (§6.7). A panic stops traversal and terminates the execution.

**Suspension.** Pause at the active expression. Save the input, position, locals, enclosing bindings, call frames and partial evaluation, including any result prefix, accumulator or cached keys. Later handles may settle and free dispatch slots (§6.10). Only the current invocation can advance the traversal (§3.1). On recovery, resume that invocation and reuse committed effects. Uncommitted computation may repeat (§9.1).

```relang statements
let tasks = urls.map { http.get(it) }.concurrency(3)
let pages = tasks.map { await it catch fallback }
```

Here `fallback` is an `HttpResponse`. The first `map` records all requests before the second starts. The first pending wait commits them together. The second `map` visits handles sequentially, including any that have already settled. It evaluates a fallback only when it reaches that failed input. An empty list invokes neither body.

**Enclosing bindings.** The body shares the enclosing lexical bindings. It may read `let` and `var` and reassign a visible `var` under §5.1. Later reads in the body, subsequent iterations and the caller see the updated value. Body-local declarations are fresh for each input. Nested bodies use the nearest binding, including when a local shadows an outer variable. Restore the same bindings with the traversal after suspension (§3.2). A write from an immediate collection lambda counts as reassignment for the compiler warning in §5.1.

An iteration may queue `spawn f(...)` using a variable's current value. The body stays in the parent execution. The child receives its own argument values and cannot access the parent's variables. See [ADR 9.1b](design-decisions.md#adr-91b--share-enclosing-bindings-with-inline-map).

**Return from a traversal.** The final expression supplies the result of an invocation. An explicit `return` targets the nearest lexically enclosing `fn` through any number of immediate collection lambdas. A named helper has its own return boundary. Evaluate the return operand to completion, preserving its progress if it suspends. Then abandon every intervening traversal without producing a partial result. Skip all remaining positions in those traversals. Already created work follows ordinary ownership and terminal rules (§6.7).

```relang program
fn loadAll(tasks: [*Profile]): ![Profile] {
    return tasks.map { await it catch return }
}
```

Here `catch return` propagates the first failure observed in input order (§6.2), even if a later request failed earlier. On success the list contains only profiles. To visit every position and keep each outcome, omit `catch return` and declare the result as `[!Profile]`. See [ADR 9.1a](design-decisions.md#adr-91a--let-return-in-map-exit-the-enclosing-function).

A `break` or `continue` must target an explicit loop without crossing a collection lambda boundary.

**Deferred invocation.** An `earliest` predicate (§6.8) and a `compensateWith` handler (§6.9) can outlive their defining call. Both must finish without suspending. The predicate must be pure and deterministic against the current snapshot. The handler may queue corrective actions, configure their dispatch or spawn a named child. It must yield a corrective awaitable or a list of them. Neither callback may return from its defining function, including through `catch return`. A named helper can return from its own body.

Capture only immutable, checkpointable bindings by value at registration. Retain handle identities for snapshot reads. Reject reading or writing an enclosing `var` even if it is never reassigned. An explicit `let` copy preserves the current value. Each invocation may declare and update its own local variables.

**Static checks.** Infer effects transitively through inline calls, recursive groups, nested immediate traversals and every fallback and handler. Reject an unproven or forbidden effect at the restricted call site. Both `wait` and `await` count as potentially suspending, even for settled operands. The same applies to `compensate` and `compensateLosers`. Check deferred bodies separately from registration. A `spawn` queues a child whose own body may suspend. See [ADR 9.3](design-decisions.md#adr-93--check-effects-through-helpers-and-captured-values).

**Diagnostics.** Warn when an immediate collection lambda creates a fresh request and waits for it before proceeding to the next input. Explain the sequential requests even through helpers. Observing an existing handle alone warrants no serialization warning. Effects and short-circuiting alone warrant no warning. Tooling may show the stopping rule as an informational hint. Never automatically introduce concurrency or pre-create work a traversal could skip.

In `inputs.map { fetch(it) }.concurrency(3)`, the traversal finishes before the limit applies. If a body can commit mapped actions before it returns their handles, point to the suspension and warn that those actions may escape the limit. Report a wholly ineffective limit only when proven (§6.10). Preserve evaluation order. See [ADR 9.1](design-decisions.md#adr-91--allow-ordered-effects-and-suspension-in-map).

### 5.3 Modules

One `.relang` file equals one module. A runtime supplies a source root. The path relative to it, stripped of the extension with path separators replaced by dots, is the module name. Each segment must be an identifier. Reject duplicate names, ambiguous bindings and cyclic imports. `import` and `export` require an explicit `from` path. Re-exporting does not grant access to private names. Declarations are public by default. `private` restricts them to the defining file. A `const` initializer is a scalar literal without interpolation. Package manifests, dependency resolution and top-level executable statements are outside the core.

## 6. Effects, awaitables and coordination

### 6.1 Effect boundary

Creating an action, timer, receive or spawned call allocates a first-class handle `Awaitable<T, *T>` and records a command locally. Creation alone sends no request, starts no child, arms no timer and consumes no signal. At suspension the runtime submits **all** accumulated commands in the transaction, including those outside the awaited expression (§9.1). A command can be committed and still waiting for a concurrency slot (§6.10). Scheduling and provider quotas can further delay physical dispatch. Successful execution closure also commits eligible background work (§6.7).

A primitive producing `T` has itself as its source. Built-in signatures written `*T` to describe the result of a primitive omit this detail. Inference preserves `S` through aliases, inferred returns and extraction from a list whose element type exposes it. An explicit `Awaitable<T, S>` parameter, binding or return preserves the declared contract. An explicit `*T` accepts any source type for `T` and hides it. A merge that loses the source contract exposes only the result type. A new composition determines its own direct source contract, even over `*T` operands (§6.4, §6.8). A cast or expected type cannot restore a hidden source contract. Identity and runtime behavior are unchanged.

**Mixed handle lists.** For a nonempty list literal of handles, infer one handle whose success type is the normalized union of the input success types. Apply the same rule to the arms of a transformation returning handles. If every source is visible, union the source types independently. If any input hides its source, expose only `*T` for the common success type `T`. Empty literals require an expected element type. A handle may widen from `*A` to `*(A | B)` because clients can only read its result. Unwrap or branch on an optional handle before including it.

```relang statements
let request = fetchUser(id)
let deadline = timer(30s)
let tasks = [request, deadline]
let first = wait tasks.earliest(1) catch return
if first != none {
    if first[0] == deadline {
        onDeadline()
    }
}
```

For primitive results `User` and `Timestamp`, the element type is `Awaitable<User | Timestamp, *User | *Timestamp>`. If `request` had been annotated `*User`, the element type would be `*(User | Timestamp)`. In either case `wait tasks.earliest(1)` selects original handles (§6.8), and `await request` still yields `!User`. Widening preserves aliases, metadata, dispatch memberships and registrations. A previously registered handler still receives its original success type.

### 6.2 Wait, await and propagation

For `h: Awaitable<T, S>`, `wait h` yields `!S` and `await h` yields `!T`. A primitive returns its own handle on a successful `wait`, even when its data is absent. Both prefixes observe the same top-level failure. Reject `wait h` if the static type hides `S`. `await h` still works through `*T`. Evaluate the operand once and suspend only if the requested observation is unavailable. Neither prefix cancels or compensates work.

For a primitive or composition, `await h` collects the result of `wait h`. The equivalence `await h` ≡ `await (wait h)` describes behavior, including when the intermediate selection is stored. For a fallible handle of type `!*T`, `await` yields `!T`. This also covers a failure obtaining a handle before an operation starts. Pass through a top-level failure unchanged or an absent selection as `none`. Collect an individual handle's declared payload, a product of handles in operand order or a list positionally. Never recreate the join, rewrap a failure or recursively await handles inside business data. A committed selection can still have pending members (§6.8).

```relang statements
let race = primary or backup
let winner = wait race catch return
let profile = await winner catch return
```

Both `catch return` clauses use the same early exit rule. If both requests fail, the first handler returns the recorded `OrFailed` from the enclosing function and skips the second observation. Without that handler, `wait race` simply yields the failure. See [ADR 3b.4](design-decisions.md#adr-3b4--preserve-early-return-across-wait-and-await).

For a list of handles with success type `T`, `await tasks` collects every input and yields `[!T]` in input order. Each position receives its outcome, including failure or cancellation. Repeat aliases at their original positions without repeating work. Empty input yields `[]` immediately. There is no outer failure on a positional list wait. For a threshold of successful results in durable order, first construct an `earliest` handle (§6.8).

Evaluate the left operand of `catch` once. Its normalized type must admit a top-level failure. A successful value, including `none`, passes through unchanged and skips the handler. For a `Failure`, use the selected form below. A local panic bypasses all three forms.

| Expression | On failure |
|---|---|
| `e catch fallback` | Evaluate the fallback lazily. `default` is an ordinary identifier and `none` an ordinary value. |
| `e catch { f -> ... }` | Bind the original failure to immutable `f` and yield the final expression. An explicit `return` exits the enclosing function. |
| `e catch return` | Return the original failure immediately, exactly as in `e catch { f -> return f }`. Preserve its identity, metadata and causes. |

Remove top-level failure alternatives from the continuing success type. Combine that type with the fallback result as for a `match`. A returning branch contributes no value. A fallible fallback can feed another `catch` without re-entering the same handler. Check both spellings of propagation against the same enclosing function, including inside immediate collection lambdas (§5.2). Reject propagation where an explicit return is forbidden or the function cannot return the failure (§5.1). No form automatically retries or compensates work.

```relang program
fn load(url: String, backup: String): !HttpResponse {
    let response = await http.get(url)
        catch await http.get(backup)
        catch return
    return response
}

fn loadOr(url: String, default: HttpResponse): HttpResponse {
    return await http.get(url) catch default
}
```

Only a failed first request starts the backup. A fallback can suspend wherever the enclosing code permits suspension. Restore the selected branch and its existing request after a crash (§9.1). `Suspended(OutcomeUnknown)` supplies no failure to handle.

Postfix `!` unwraps an optional and panics on `none`. It always applies to its immediate operand. `await task!` therefore unwraps an optional handle before waiting. Require the normalized operand type to include `None` and at least one other alternative. The result type removes `None`. Reject a plain handle and reject `None` alone (including `None?`), which would leave no result type. For `task: *(User?)`, use `(await task catch return)!` to propagate failure before forcing the optional success.

### 6.3 Startup and identity

Every handle, primitive or composite, exposes an immutable `id: String` and `createdAt: Timestamp`. Assign a unique creation ordinal within the execution and persist it with the handle. An execution ID and ordinal together identify a logical operation across attempts. A composite has its own identity and records when the composition was formed.

Parameters, annotations, aliases, reassignment, control-flow merges and collection extraction preserve identity and metadata access. Keep the original handles when individual branches matter. The runtime retains graph edges for coordination, dispatch limits, recovery, cancellation and compensation.

Use status and value reads for nonblocking observation (§6.7). A repeated `wait` on a decided handle reuses its recorded identities or failure. No public method enumerates all operands.

### 6.4 Composition

For `a: *A` and `b: *B`, infer the following contracts regardless of the visibility of their own sources.

| Expression | Handle type | Decision | Successful `wait` |
|---|---|---|---|
| `a and b` | `Awaitable<A & B, *A & *B>` | Both succeed, or the first failure produces `AndFailed` immediately. | `(a & b)` in operand order |
| `a or b` | `Awaitable<A \| B, *A \| *B>` | First recorded success wins. Total failure produces `OrFailed`. | `a` or `b` |

`wait (a or (b and (c or d)))` has type `!(*A | *(B & (C | D)))`. On success it returns `a` or the original join handle. Keep the inner handles to inspect deeper decisions with another `wait`. `await` still collects the winning value or product, including any pending selection payload.

A contiguous chain of the same operator on handles creates one composite. Keep its direct operands in source order, including repeated positions. For `a or a`, total failure records the same failure at both positions. Selection, dispatch limits and compensation each deduplicate by identity at their respective levels. Parenthesized subcompositions and previously bound intermediates keep their own identities. Thus `a or b or c` can fail with three direct causes, while `(a or b) or c` has two, including the inner `OrFailed`. A failed `and` at any arity has one decisive cause. A successful `and` follows the product rules in §4.4.

Resolve ties by durable resolution order, then by source position for a shared transition. Preserve the committed winning path on resume. The result alone carries no branch index. Use `wait race` for the direct winner or the recorded failure. For a list, `tasks.earliest(1)` also selects the first success. If all inputs fail, `or` yields `OrFailed` and the selection yields `none` (§6.8).

Neither decision requests cancellation or compensation. Pending operands can still start or finish and may satisfy another expression that shares them. When a decision wakes the caller, it can explicitly withdraw a pending receive before the next event (§6.7). Preserve their terminal outcomes as they arrive. The first recorded failure resolves a join immediately. Workflow observation remains subject to §9.2. Commit the causes of an aggregate failure with its resolution (§7.1).

The operators accept handles only. For dynamic batches, create a list of handles and use `await tasks` (§6.2), compose `tasks.earliest(k)` (§6.8) or await each handle inside a loop. Choose between retaining failures and propagating them.

### 6.5 Timers and deadlines

`timer(Duration)` and `timer(Timestamp)` return `*Timestamp`. For relative timers, check the creation timestamp plus the duration as strict time arithmetic. Overflow panics before creating the handle or queuing any command. Deployment-supplied deadlines follow §9.3. A representable past deadline follows the usual overdue rules. Determine `fireAt` once at creation and persist that absolute UTC deadline with the command batch. Resolve at or after the deadline with the firing timestamp. An overdue pending timer is eligible immediately after commit or recovery. A resolved timer keeps its result.

Use `task or timer(d)` for a deadline. Match success, `Timestamp` and `Failure` separately. A failed task cannot win. A later timer success can still win, and a failure of both branches yields `OrFailed`. See [timer examples](relang-timers-proposal.md). There is no `timeout` primitive.

### 6.6 Signals

`signal Name { ... }` declares a nominal transferable payload. `receive<Name>()` creates a durable handle for that channel. An external sender supplies the execution ID, a stable signal ID and the typed payload.

1. Validate the target, qualified signal type and payload against the target's version. Reject unknown targets and invalid payloads.
2. Deduplicate by execution ID and signal ID while the execution record is retained. The same type and payload return the original acknowledgement even after termination. Reject conflicting reuse and new messages to terminal executions.
3. Durably accept and enqueue the message before acknowledging. Acceptance alone never consumes it. Match the oldest buffered message to the oldest eligible receive in creation order for this execution and qualified type. Each channel has its own FIFO. Only committed registrations are eligible.
4. Process each match as one event under §9.1. Commit consumption, resolution and any resumed workflow step atomically. Recheck eligibility before the next match, including across channels and for messages already buffered. Withdrawal before a match leaves the message available. Cancellation cannot undo committed delivery. Closing an execution ends delivery of remaining messages.

See the [early approval example](relang-signals-proposal.md).

### 6.7 Ownership, cancellation and observation

An execution owns its handles until it closes. Inline calls share the owning execution. Returning from a function or leaving a block does not cancel work. v0.1 provides no lexical scope construct, detached spawn or shield.

`task.cancel()` requests cancellation of a handle and `tasks.cancel()` of every handle in a list. On a composite, traverse the entire graph, including all inputs of resolved `earliest` handles, and request cancellation of each distinct pending primitive once. Record the requests together in the current transaction. Repetition has no additional effect. Canceling a resolved primitive keeps its result. Composites resolve by their ordinary rules. There is no composite cancellation variant. A shared operand may affect its other consumers.

Withdraw a pending local receive in that transaction, before another signal can match it. This also covers a receive created and canceled in the same step. Withdraw external actions still waiting for a dispatch slot before any refill (§6.10). A withdrawal that prevents dispatch resolves as `ActionCanceled`. Cancellation of dispatched work remains best effort. A request alone leaves the handle pending until an outcome is recorded and never rolls back an external operation.

The terminal outcome of the owner determines what happens to its remaining work.

| Terminal outcome | Pending external actions and child executions | Local timers and pending receives |
|---|---|---|
| `Completed` | Previously created work may continue | Release |
| `Failed`, `Canceled` or `Panicked` | Request best-effort cancellation | Release |

Work that survives a successful owner can fail later without changing the owner's result. Successful completion does not guarantee its delivery. The losing external branch of an `or` also survives. Request cancellation before returning if that matters. A late success is still possible. To reverse registered losing effects, call `compensateLosers()` while the owner is live (§6.9).

An effective runtime cancellation of an action, timer or receive produces `ActionCanceled`. A deadline or cancellation request alone cannot resolve an uncertain action (§9.2). A provider-reported error uses the family error contract. A child cancellation report that resolves a pending spawn handle yields `FunctionCanceled` to its parent. See [cancellation reasons](relang-failures-proposal.md#41-leaf-failure-creation).

**Cancellation before child creation.** Serialize cancellation and creation under the spawn identity (§9.2). A cancellation blocks fresh creation attempts. If the runtime establishes durably that the child does not exist and no earlier attempt can still create it, atomically exclude stale creators and resolve the pending handle with `FunctionCanceled`. No child report is required. Reuse that resolution after recovery. If creation won, request cancellation of the existing child. While creation is uncertain, reconcile by identity without creating a replacement. A request alone cannot establish cancellation. Preserve any earlier terminal outcome, including `FunctionTimedOut`.

A runtime deadline on a spawned call competes with a child report and effective cancellation before creation to resolve the parent's handle. The first durable handle resolution wins. A child that commits `Panicked` resolves a pending spawn handle with `FunctionPanicked`. If the deadline wins, commit `FunctionTimedOut` on that handle and a request to cancel the child together. An existing child remains independently observable through `describe`. Preserve its own terminal state, including a late completion, failure, panic or cancellation. If no child exists, prevent creation without replacing the timeout. A late outcome cannot replace the parent's result. If a child report or pre-creation cancellation wins, ignore the deadline. A timer used in an `or` race follows §6.5 instead.

**Inspection.** Every handle exposes the fields in §6.3 and the following methods. Status reads observe the current transaction's state.

| Method | Result |
|---|---|
| `isResolved()` | `Bool`, true once a decision exists |
| `hasSucceeded()`, `hasFailed()` | `Bool`, both false while pending, then exactly one true |
| `resolvedAt()` | `Timestamp?`, absent while pending |
| `value()` | `T?`, the available success value or `none` |
| `failure()` | `Failure?`, present only on failure |

For a selection or a composition containing one, `isResolved()` and `resolvedAt()` describe the decision. `value()` returns `none` until the complete success value is available, and also for successful absence. A decided selection's `wait` result distinguishes `none` from selected handles still being collected. A read neither submits queued commands nor processes another event. Preserve any live observation and the resulting continuation at commit. A fresh read after resumption can see a later state.

### 6.8 Selecting from a list

`earliest` constructs a composite without suspending or dispatching work. The `Int` count defaults to the number of distinct input handles. Omit the predicate to select successes in durable resolution order. A supplied predicate defines the complete acceptance condition.

```text
[*T].earliest(count: Int)                          -> Awaitable<[!T]?, [*T]?>
[*T].earliest(count: Int, predicate: (*T) -> Bool) -> Awaitable<[!T]?, [*T]?>
```

```relang statements
let quorum = reviews.earliest(2) { it.value()?.approved ?? false }
let deadline = timer(24h)
let race = quorum or deadline
let winner = wait race catch return
if winner == deadline {
    return "escalate"
}
let accepted = wait quorum catch return
if accepted == none {
    return "impossible"
}
return "approved"
```

The race returns the quorum handle even if its decision is `none`. It can also return the deadline. The [worked example](design-decisions.md#adr-411--compose-temporal-selections-with-earliest) includes explicit cancellation for private inputs.

- **Count.** Count each logical identity once. Preserve first input positions for ties. A negative count or one above the distinct size panics at construction. Zero immediately selects `[]`, including on empty input, without calling the predicate.
- **Default.** Include earlier successes in durable resolution order, then new ones as recorded. Failures and effective cancellations consume a chance. Resolve with `none` immediately when successes plus pending candidates fall below the count.
- **Activation.** Record the predicate and its immutable captures at construction. Run the first pass when evaluating a wait that depends on the selection or when another suspension submits the queued work. In the example the deadline exists before the first pass. An immediately satisfied wait adds no commit boundary.
- **Predicate.** On the first pass and after each event while open, evaluate the predicate on every distinct unaccepted candidate against the current snapshot, in first input order. Include pending, successful, failed and canceled candidates. Revisit false results, including when an event changes a captured handle. Retain the first acceptance permanently. Order by acceptance pass, then first input position. When all candidates have resolved, finish the final pass and resolve with `none` on a shortfall. No outside dependency extends that deadline.
- **Effects.** Retain checkpointable immutable captures, including handle identities. Permit read-only observations of these handles and the candidate. Require deterministic, non-suspending evaluation through all calls. Reject `wait`, `await`, nonlocal return, external mutation, unrecorded inputs, creation or cancellation of work, compensation registration and dispatch changes. A panic terminates the execution. See [ADR 4.9](design-decisions.md#adr-49--reevaluate-unaccepted-candidates-on-each-event).
- **Decision.** Commit the first requested number of acceptances, or `none`. Never return a partial list. A selection can win `or` or satisfy its position in `and` as soon as decided, including on successful absence. Continue tracking open selections while waiting elsewhere. Preserve acceptances on recovery (§9.2).
- **Collection.** For `s = tasks.earliest(k)`, `wait s catch return` gives `[*T]?` and `await s catch return` gives `[!T]?`. Both have a top-level failure alternative before handling, as for any handle (§6.2). A shortfall and individual failures bypass `catch`. The default yields only successes. With a predicate, collection can suspend again for accepted pending handles. Preserve acceptance order even if they finish in reverse order. A failed member stays in its own position.

```relang statements
let pending = tasks.earliest(2) { not it.isResolved() }
let handles = wait pending catch return
let outcomes = await pending catch return
```

If two inputs are pending on the first pass, `wait pending` supplies `handles` without suspending. `outcomes` waits for both. With `tasks.concurrency(3).earliest(5)`, queued actions remain candidates. A threshold can exceed the dispatch limit (§6.10).

### 6.9 Explicit compensation

Use `task.compensateWith { undo(it.id) }` to associate a corrective action with the original operation. Registration returns the same handle and preserves its static type, including `S` when visible. The handler takes the successful payload as `it` or a named parameter and returns one corrective handle `*U` or a list `[*U]`. On explicit compensation, invoke eligible handlers in turn without suspending (§5.2). The compensation call waits for the returned handles. For a corrective workflow that needs to suspend, return a named child's handle with `spawn`. An inline helper may return the registered handle or request compensation through any alias. Handles cannot cross a `spawn` boundary (§4.6).

**One registration per identity.** Reject a second registration on the same logical operation, including through an alias, a helper, list extraction or recovery. Check at compile time when provable. Otherwise panic before changing the association. A single handler can return multiple corrections, including mixed result types (§6.1). Repeated compensation calls reuse the existing corrections.

```relang program
fn reserve(trip: Trip): !Booking {
    let flight = bookFlight(trip).compensateWith { cancelFlight(it.id) }
    let hotel = bookHotel(trip).compensateWith { cancelHotel(it.id) }
    let car = bookCar(trip).compensateWith { cancelCar(it.id) }
    let booking = flight and hotel and car
    let (f & h & c) = await booking catch { failure ->
        return booking.compensate(failure)
    }
    return await confirmBooking(f, h, c) catch { failure ->
        booking.compensate(failure)
    }
}
```

The first handler exits the function because the join failed. The second yields the resulting failure to the enclosing `return`. A plain `catch return` would propagate without requesting compensation.

| Call | Targets | Result |
|---|---|---|
| `target.compensate()` | Registered operations reachable from a handle or list | `!Unit`, with `unit` if all required corrections succeed or none apply |
| `target.compensate(f)` | Same targets | `Failure`, preserving the exact input `f` if no correction fails |
| `race.compensateLosers()` | Registered targets of a resolved `or` outside its protected winning path | `!Unit` |

Check `compensateLosers()` at entry. The receiver must be an `or` with a recorded decision. Reject a provable violation statically, otherwise panic on violation before issuing cancellations or corrections. Check the actual operation even if its source type is hidden. The call never waits for a decision. A failed `or` has no protected winner. Its failed branches can still contain successful effects. Use `compensate(f)` to preserve the original failure.

Each call can suspend. On correction errors return one [`CompensationFailed`](relang-failures-proposal.md#49-compensation-failures) for that call. Preserve `f` if supplied. Wait for each targeted outcome and each correction declared by the handler, even after another correction fails. Order errors by forward target in source order, then by position within each returned list.

**Handler results.** A single returned handle declares one correction. A list declares each distinct returned handle for that target, in first occurrence order. An empty list requires no correction. Observe each handle's ordinary outcome. The developer chooses which results to expose separately. Returning `[a, b]` preserves both failures. Returning `a and b` or `[a and b]` exposes one fail-fast `AndFailed` on failure. A returned `or` can succeed through an alternative. A successful `none` or a failure nested inside successful data remains a success. No implicit traversal of corrective operands or discarded requests adds further errors.

**Diagnostic.** Warn when a returned correction is statically known to be an `and` handle, including inside a list or through a known alias or helper. Explain that later failures can be missed and suggest separate handles when all outcomes matter. Allow the join. A product result type alone does not establish a join. See [ADR 6.4](design-decisions.md#adr-64--preserve-the-original-failure-when-compensating).

1. In the forward graph traverse all branches of `and`, `or` and `earliest`, including failed composites and race winners, deduplicating by logical identity. For loser-only compensation, first protect the recorded winning path. Use the saved graph and decisions because `wait` exposes only the direct winner of a successful race. Follow the selected operand of each winning `or` and every operand of a winning `and`. A shared flight in `(flight and hotelA) or (flight and hotelB)` stays protected. A full call includes that flight.
2. At entry, durably request cancellation of all pending registered targets together (§9.1). Unregistered primitives remain untouched. This differs from `cancel()`, which reaches every pending primitive. Neither request changes a committed outcome.
3. Start corrections for known successes immediately. Correct each late success as it arrives, even if other targets remain pending. Skip failed or effectively canceled primitives. Reconcile unknown outcomes under §9.2. A successful domain refusal is data, so choose a handler whose result confirms the intended correction.
4. Run independent corrections in parallel by default. Neither `compensate` nor `compensateLosers` accepts a concurrency argument. A limit on forward actions does not carry over to corrective actions. A `compensateWith` handler can apply `concurrency(n)` to the actions it creates, under the ordinary dispatch rules (§6.10). Separate invocations create independent groups.
5. Reuse the same logical correction, including a recorded error, through aliases, repeated calls and restarts. An ordinary `await` still observes the original operation.

For example, the [booking handler in ADR 6.7](design-decisions.md#adr-67--compensate-in-parallel-and-sequence-calls-explicitly) returns a list of three independent corrections with `concurrency(2)`. It admits up to two actions per booking. This limit leaves cancellation requests and other handlers independent.

Use successive calls to express dependencies. The second call requests cancellation only when it starts. Here even a failed refund permits both later corrections to run because the first result is discarded.

```relang statements
payment.compensate()
(shipment and insurance).compensate()
```

Add `catch return` to the first call to stop on a failed correction. To attempt both stages and retain their errors, pass the failure along.

```relang statements
let afterPayment = payment.compensate(failure)
return (shipment and insurance).compensate(afterPayment)
```

> **Open.** The protection boundary inside a winning `earliest` branch remains to be defined, including an impossible quorum. A composite and its members have distinct identities. How registrations on both interact remains open. A child can complete after the parent's spawn handle has permanently timed out (§6.7). The late report cannot trigger a success handler on that failed handle. Responsibility for reconciling such child effects remains open.

### 6.10 Limiting action dispatch

```text
[Awaitable<T, S>].concurrency(n: Int) -> [Awaitable<T, S>]
[*T].concurrency(n: Int)              -> [*T]
```

Require `n` to be a strictly positive `Int`. Check it before changing dispatch policy. Zero and negative values panic even on an empty list or a list of committed actions (§3.6). A limit above the number of actions is valid.

Each call adds an independent dispatch limit to the pending, uncommitted external actions reachable from the list. Return the original list with the same positions, aliases and source type visibility. The call has a scheduling effect even if its result is discarded. It creates no handles, sends no requests and never suspends.

```relang statements
let tasks = customers.map { fetchInvoices(it.id) }.concurrency(3)
let selection = tasks.earliest(5)
let firstFive = await selection
tasks.cancel()
```

Assume at least five distinct requests. On the fifth success or as soon as five successes become impossible, the caller can withdraw queued requests before the freed slot is reused. Without the final call, remaining actions stay eligible. To collect every outcome instead, use `await tasks` (§6.2).

- **Membership.** Traverse all inputs of `and`, `or` and `earliest`, including pending branches of resolved composites. Count each reachable external action once per group by logical identity. Keep all applicable limits, even when multiple groups share a leaf. Repeating a limit on the same members enforces the tightest cap. Composites, timers, receives and spawned calls consume no slots. A group never extends into another execution. Work outside the group follows its own policy.
- **Commit.** A real suspension or successful closure commits the commands and their limits together, even if the wait is unrelated. Leave already committed actions under their existing policies, including unsent actions. They occupy no slots in a new group. Resolved inputs have no work to schedule. Warn if the compiler can prove the entire call is too late. Keep the call valid. A synchronous `await` introduces no commit.
- **Admission.** Initially and on each refill (§9.1), choose the otherwise dispatchable action with the smallest persistent creation ordinal (§6.3) among those with capacity in every applicable group. Skip blocked actions. Reserve one slot in every applicable group atomically and admit the action once. Repeat until no eligible action remains. List positions, composite creation order and configuration order give no priority.
- **Composition.** A composite holds no slots. Each of its actions can be admitted independently. In `[a or b].concurrency(1)`, if A was created first, B can wait for A to settle. The outcome of a composite leaves its groups intact. Only an action's own outcome frees its slots. The ordinary rules for resolution, `wait` and explicit cancellation still apply (§§6.3–6.8).
- **Release.** On the first terminal success, failure or effective cancellation, release all the action's reservations together and exactly once. An attempt, a cancellation request or delivery uncertainty alone releases nothing. A permitted retry uses the same reservations. A queued action withdrawn before admission held none.
- **Lifetime.** Surviving actions retain all applicable limits after successful closure. Other terminal outcomes suppress further dispatch (§6.7). Provider quotas can delay physical sends after admission.

For example, consider A, B and C created in order. With `[b, a].concurrency(1)` and `[b, c].concurrency(1)`, admit A, skip B and admit C. B waits for both slots. Queued actions hold no reservations, so overlapping groups alone cannot prevent admission when all slots are free. External dependencies can still prevent an admitted action from completing. See [ADR 8.5](design-decisions.md#adr-85--validate-and-combine-dispatch-limits) for a cycle of overlapping composites.

## 7. Canonical failure

### 7.1 Unique type

The [union declarations and invariants](relang-failures-proposal.md#2-core-types) define the complete, runtime-owned `Failure` type. It covers unsuccessful orchestrated operations. Only the runtime constructs failures. User code may return, match, handle, discard or propagate existing failures. There is no `raise` statement. A local invariant violation panics instead (§3.6).

| Variant | Meaning |
|---|---|
| `ActionFailed` | Request-level failure with a validated `actionType` and family `actionError` |
| `ActionTimedOut`, `ActionCanceled` | Runtime deadline or effective cancellation |
| `FunctionFailed` | Spawned child failed. Its failure is the required `cause`. |
| `FunctionPanicked` | Spawned child panicked. It carries `functionName`, `childExecutionId` and `panicId`. |
| `FunctionTimedOut`, `FunctionCanceled` | Child boundary timeout or cancellation |
| `OrFailed` | Every branch failed. `causes` holds one failure per operand in source order. |
| `AndFailed` | A branch failed. `cause` holds the decisive failure. |
| `CompensationFailed` | At least one correction failed. Preserve the optional original failure and ordered errors (§6.9). |

Every new failure has a required `meta.sourceId: String` identifying the operation at this boundary. It names the action, timer, receive, parent-side spawn, composite or compensation call. `meta.id` identifies the failure itself. Preserve both IDs, `meta.execution` and `meta.failedAt` on forwarding. A wrapper or aggregate has its own metadata. Keep all nested metadata unchanged. In a compensation error, `operationId` names the forward target and `cause.meta.sourceId` names the failed correction. Several errors may identify the same target.

Match the variant directly. Inline propagation preserves the entire value. A child failure that resolves a pending spawn handle gets a fresh parent-side wrapper. An aggregate failure commits immutable causes with its resolution, preserves nested composites and crosses execution boundaries without live handles. Later branch outcomes cannot change it. A failure returned at the root, directly or through `catch return`, terminates as `Failed(failure)`. Reports may use `failure.meta.id` to associate attempts, hosts, raw exceptions and traces. Language behavior is independent of report retention.

### 7.2 Business and infrastructure outcomes

Expected business decisions belong to successful domain values, including declines and insufficient funds. Infrastructure and execution errors use `Failure`. An adapter maps documented provider responses to domain values before exposing the action result. See the [payment example](relang-actions-proposal.md).

## 8. Time and determinism

### 8.1 Natural clock

`now()` reads the executing machine's UTC clock. Restore captured values verbatim. A new read after resume can differ. The timer contract in §6.5 prevents an elapsed relative deadline from being restarted.

### 8.2 Randomness

`random*` uses the execution ID and a logical counter. Persist the counter with the continuation so that a restored call sequence uses the same seed positions.

## 9. Checkpoint and delivery rules

### 9.1 Atomic boundaries

1. On initial entry, run to suspension or termination. On subsequent steps, apply one event, such as a signal delivery, timer firing or action result, and propagate all resulting resolutions through the handle graph. Reevaluate open predicate selections against that event (§6.8). A decision satisfies `wait`. For `await`, also check whether the selected outcomes are ready. If the wait remains unsatisfied, keep the saved continuation.
2. When the wait is satisfied and §9.2 permits resumption, run the continuation **in the same transaction** until it suspends again or terminates. A wait inside an inline call, collection operation or compensation counts. Creating handles, composing them, reading status, calling `concurrency(n)` or `cancel()` and returning from an inline call do not themselves suspend.
3. Account for terminal outcomes once. Apply cancellations, withdrawals and closure rules before admitting any replacements. Fill available slots under §6.10 even when the wait remains pending. If §9.2 blocks an otherwise ready continuation, defer refill until it can run or the owner closes.
4. Atomically commit the consumed event, resolutions, winning paths, ordered acceptances, direct winner identities, collection progress, withdrawals, dispatch queues and reservations, all new commands and the checkpoint (§3.2) or terminal outcome (§3.5). For each new operation include its identity, evaluated arguments, binding version, effective policy, attempt budget, deadline if any and pending entry. Apply §6.7 at closure. Make only committed, eligible intents available for physical dispatch. The transaction ends before waiting for a response.

If a worker stops before commit, discard the entire uncommitted step and retry from the preceding checkpoint with the same event. No command from that attempt could have been dispatched. After commit, restore the resulting state without consuming that event again. A runtime may use incremental storage if it preserves these observations. Log and print output may repeat after recovery.

For a `catch` fallback, save the selected branch, any bound failure, partial evaluation and committed work. A resumed backup cannot start the primary again or issue a second logical backup.

For compensation, preserve the following state in these transactions.

1. Commit a handler attached at creation with the forward intent before dispatch. Store its unique association with the operation ID and the values needed after the registering helper returns. A later registration cannot protect an earlier dispatch retroactively.
2. Serialize entry to the compensation call with dispatch and resolution. Commit the compensation call's own operation ID (also for a list receiver), request, distinct targets, graph edges, protected winner IDs, source order, original failure if any and required cancellation requests atomically.
3. Save eligibility, which handlers have run and each handler’s ordered correction IDs. Distinguish an empty result from a handler yet to run. Commit each corrective intent with the enclosing call's continuation and any ordinary dispatch reservations (§6.10) before sending. Retain the outcome and any accumulated errors. Reuse both the forward and corrective identity after recovery.

### 9.2 Recovery by operation

Serialize dispatch, cancellation, resolution and owner closure. Dispatch or retry only pending, eligible operations. A prior committed cancellation blocks new attempts on the target. Closure as `Failed`, `Canceled` or `Panicked` blocks all new attempts. If dispatch won, retain evidence of uncertain delivery even after closure.

**Surviving work.** In the transaction that commits `Completed`, preserve eligibility for external actions and spawns committed before or with that outcome. Keep their original identities, arguments, binding versions, ordinals, group memberships and slot reservations, progress, policy, remaining budgets, deadlines and cancellation state. Release local timers and receives while retaining committed deliveries and deduplication evidence. Successful closure never revives a canceled, expired or resolved operation.

The runtime tracks and reconciles this finite set by operation ID, including across restarts. Apply the same admission order (§6.10), delivery evidence and retry rules as for a live owner. Retain the required evidence until delivery is resolved, independently of log retention. Never run another parent instruction, create a new parent intent or invoke an unused handler. Report any uncertainty against the surviving operation (§9.4). The parent stays closed with its original result.

| Operation or state | Required behavior after recovery |
|---|---|
| `concurrency(n)` | Restore action ordinals, all group memberships, limits, withdrawals and slot owners before scheduling. Never restore only some of an action’s reservations. A committed result cannot free slots twice. Preserve all caps across successful closure. |
| Committed action known to be unsent | Wait for admission if limited. Reuse any existing reservations together. Ensure no earlier worker can still send. Dispatch under the saved identity when eligible. Record the attempt before sending. |
| Sent or possibly sent, outcome unknown | Reconcile with the provider. Retry only with guaranteed deduplication under the same key or explicit permission to repeat the operation. Otherwise block a live owner with `Suspended(OutcomeUnknown)` or retain the closed owner's outstanding operation for reconciliation. |
| Durable success or failure | Reuse that resolution. Ignore duplicate acknowledgements. |
| `spawn` | Use the parent ID and creation ordinal as a stable child identity. For an eligible intent, atomically find or create that child. On cancellation reconcile without creation (§6.7). Preserve a running child's lifecycle and any existing deadline. |
| Timer | For a live owner restore the recorded deadline and at most one terminal result. Never rearm a released timer. |
| Signal receive | Restore deliveries under §6.6. Never reregister a released receive. |
| `and` or `or` | Restore the original branches and any committed aggregate decision and causes. |
| `await tasks` | Restore input positions, aliases and recorded outcomes. |
| Immediate collection traversal | Restore the active invocation with the saved position, bindings, partial result, accumulator or cached keys (§5.2). Preserve any earlier stopping decision. |
| `wait`, `earliest` and outcome collection | Restore the direct winner or product, original failure, distinct inputs, count, predicate captures and ordered acceptances. Distinguish undecided, `none`, `[]` and a full selection. Resume pending collection with its recorded positions and outcomes. |
| Compensation | Restore the call and registrations. Check late successes, reuse settled corrections and reconcile uncertain sends under their original IDs. A recorded cancellation blocks fresh attempts of the targeted forward operation. |

Treat any attempt whose delivery cannot be established as possibly sent. Reconciliation can supply a verified result under the original operation ID. Before redispatch without guaranteed deduplication or explicit repeatability, durably establish **both** that no earlier attempt took effect and that none can still take effect. Cover delayed requests and workers that may still send. For example, a provider can atomically invalidate all prior attempts and attest that none applied. A negative lookup, a worker lease expiry or a manual resume alone is insufficient. Every new attempt must respect the saved policy and remaining budget. If no safe attempt remains and the outcome is unknown, suspend a live owner for reconciliation.

Once an operation requires reconciliation, persist its ID in the owner's set of unresolved outcomes. While the owner is live and this set is nonempty, `Suspended(OutcomeUnknown)` takes precedence over ordinary waits. Continue recording external resolutions, race winners and cancellation requests. Do not advance workflow code, even when the unresolved handle was discarded. For example, if a timer wins while a charge is uncertain, persist the timer win. Neither the win nor a cancellation request clears the uncertainty.

If reconciliation blocks an otherwise ready continuation, continue accepting signals but defer further signal matching and slot refills until that continuation runs or the execution closes. This preserves the caller's opportunity to withdraw a pending receive or queued action (§6.7).

Remove each ID only after recording the verified result or a safe transition back to dispatch under the preceding rules. If all prior attempts provably had no effect and cannot still apply, but cancellation, deadline or exhausted policy prevents another attempt, commit the corresponding cancellation, timeout or terminal family failure. When the last uncertainty clears, recheck the saved wait and use any committed winner. A host may still cancel the execution. Preserve outstanding evidence after closure without resuming code. After an unsuccessful closure, send no new attempts either.

### 9.3 Policy visibility

The language defines observable ordering, cancellation, recovery and dispatch limits. Deployments choose providers, quotas, worker placement and retry policy within these constraints. The group limit in §6.10 applies independently of provider policy. The runtime resolves a per-action override before a family default and captures the effective policy at creation for inclusion in the command batch. Expose the family, operation, total attempt limit, delays, deadline and conditions permitting repetition through runtime diagnostics. Without explicit configuration use one attempt and no automatic repetition. A caller-supplied key alone does not establish provider deduplication. Require the guarantee to cover the same operation, key, payload and scope throughout the full delivery window, including delayed arrivals. No retry syntax is part of the language.

A deadline supplied by the program as an action argument follows the family's input validation rules. For example, an unrepresentable `GrpcOptions.deadline` resolves locally as `ActionFailed` with `InvalidRequest` and no RPC. Only deployment policy errors use `InvalidPolicy`.

Validate deployment-supplied relative action and child deadline policies before committing the operation. Reject invalid deployment settings at configuration time when possible. If the exact creation timestamp plus the configured duration falls outside the timestamp range, suspend the owner with `InvalidPolicy` (§3.5) and a host diagnostic identifying the policy. Commit no handle, intent or dispatch from that transition. After repair, revalidate uncommitted policy on manual resume. Never rewrite a deadline already committed. No language panic or timeout occurs for a configuration error.

#### Integer resource limits

Each deployment publishes finite limits for integer magnitude in bits, numeric input length in UTF-8 bytes and total encoded snapshot bytes. Pin the effective values and their accounting rules at admission. Persist them or an immutable reference with the execution. Validate the compiled module against the profile before start. Use the same limits for constant folding, execution and recovery. A worker unable to honor it must refuse before running code or dispatching work. Changing a default affects new roots only. A spawned child inherits the parent's pinned profile. Capture it with the spawn intent and use it at admission, including delayed creation and retries. Validate transferable arguments before committing the intent. A worker lacking that profile must retain the intent for compatible placement without starting a different execution. Test a 100-bit argument after the deployment default drops from 128 to 64 bits.

Count the bits in the absolute value, with zero taking zero bits. A limit of B admits both signs through `2^B - 1` inclusive. Count the entire supplied numeric token or parse string before discarding separators or leading zeros. Bound decoding, exponent expansion, arithmetic workspace and serialization before allocating unbounded buffers. Apply the magnitude check to each language value, including intermediate results. Bound parsing work for compact exponents without charging their expanded digits as input bytes. An implementation estimate alone cannot reject an in-budget result. For example, with B = 64, `18446744073709551615` fits, but adding one exceeds the budget even if the next operation subtracts one.

| Point of enforcement | Required outcome |
|---|---|
| Source literal or incoming start or signal argument | Reject before admission with a located or field-specific resource diagnostic. Defer quota checks on folded arithmetic until evaluation, respecting skipped branches. |
| Action reply or child outcome exceeding the receiving profile | Retain the correlated input or a durable reference outside the snapshot budget before acknowledgment. Block the open owner with `Suspended(ResourceLimit)` even when its wait is pending. Keep the handle unresolved and prevent redispatch. |
| Evaluation, including `Int.parse`, casts and safe operators, or snapshot construction | Suspend with `ResourceLimit`. Preserve the last committed state and pending input, publish no new commands and report a durable host diagnostic. Block automatic retries under the same profile. |
| Restore | Check sizes before materialization. Preserve incompatible state and report the unmet requirement under §3.4. |

Deduplicate the retained event by operation and delivery identity. Keep its original queue position. After compatible migration consume it once under normal resolution rules. Continue recording independent reconciliation evidence. For an already closed owner retain oversized evidence and the diagnostic without reopening the execution or redispatching the operation. Acknowledgment requires durable retention even for closed owners.

Report the limit kind, configured bound and available source location or field path without the raw value. Reserve space outside the snapshot budget for the diagnostic. A quota breach produces no language value, `Failure` or panic. In particular `none` cannot hide it. Recovery after a deterministic breach requires explicit migration to a sufficient profile or host intervention to end the execution. A transient worker shortage does not change the pinned limits.

### 9.4 Runtime diagnostics

Show execution identity, `codeVersion`, state, suspension reason, committed coordination decisions and outstanding operations separately. Include relevant operation IDs, cancellation requests and effective outcomes, saved policy and attempt history, and available cause or panic references. A timer can win while an uncertain charge still blocks resumption. A completed parent can still have a pending notification. Omit raw payloads by default.

Show each dispatch group's limit, occupied slots and waiting action IDs. For blocked actions, include the creation ordinal and every full group. Distinguish admission from waiting for a worker or provider capacity. For compensation, show protected IDs, pending cancellations, late successes awaiting correction, active corrections, and unresolved outcomes. Correlate each failed correction with its target, compensation call and any original failure (§7.1). Missing historical telemetry cannot affect the result or remove evidence required for safe recovery.

## 10. Source grammar

[ReLangV01.g4](ReLangV01.g4) is the normative ANTLR 4 grammar in extended BNF. `program` is the file entry. `statements` accepts fragments inside a function. The interpreter has a separate implementation grammar.

### 10.1 Statement and brace boundaries

- Each compound assignment operator (§5.1) is one contiguous token. Only a statement can use it. Reject chained assignments, field and index targets, and split operators such as `+ =`. Report an immutable target at the identifier and an invalid operator combination at the compound token. Locate a panic in the arithmetic itself at that token and preserve the original location of a failure within the right operand.
- Parse the longest expression allowed by the grammar. Call, index and slice suffixes (`(`, `[` and `?[`) must begin on the same line as the preceding token. A leading `-` on a new line begins a unary expression. The same line rule applies to `-?`. A return value must start on the `return` line. A new statement after a bare `return` must start on a later line. Reject a same-line assignment after `return` instead of treating it as unreachable code. A leading `.` or `?.` can continue a chain across lines. Put a binary minus at the end of the previous line when continuing a subtraction.
- Identifiers are case-sensitive. A control statement's body belongs to that statement. A trailing lambda is permitted only at a built-in lambda parameter. Parse `xs.map { it }` as a trailing lambda without name lookup. In expression position `Point { x }` has the same parse and must be rejected when `Point` resolves to a record. Use `Point(x: x)` to construct the record. The binding `let { x } = p` still extracts a field. Braces also remain valid for declarations, blocks and object literals.
- In a `match` arm an opening brace directly after `->` takes the block interpretation whenever both parses are possible. Thus `_ -> {}` yields `unit` regardless of expected type. Use `_ -> ({})` for the empty object expression and supply a map context for an empty map. A type mismatch never changes the parse.
- A block ending in an expression yields that value. Other blocks yield `unit`. An `if` without an `else` is a statement. Resolve `return`, `break` and `continue` lexically, applying the immediate and deferred lambda rules in §5.2. Bindings in a `for` iteration are fresh.

```relang statements
let t = http.get(url)
[1, 2].map { it + 1 }             // second statement
let copy = xs.map { it }
let counts: Map<String, Int> = match flag {
    true -> ({ "ready": 1 })
    _ -> ({})
}
```

```relang reject
fn chained() {
    var x = 1
    var y = 2
    x += y *= 3
}
```

```relang reject
fn indexed(xs: [Int]) {
    xs[0] += 1
}
```

```relang reject
fn split() {
    var total = 0
    total + = 1
}
```

```relang reject
fn expression(): Int {
    var total = 0
    return (total += 1)
}
```

```relang reject
fn returnUpdate() {
    var total = 0
    return total += 1
}
```

```relang reject
fn returnAssignment() {
    var total = 0
    return total = 1
}
```

```relang reject
fn returnDeclaration() {
    return let x = 1
}
```

```relang program
fn separate() {
    var total = 0
    return
    total += 1
}
```

### 10.2 Strings and expressions

- Quoted strings support escaped characters, `$name` and `${expr}` interpolation. Escape a literal dollar as `\$`. Each unescaped dollar introduces an identifier or a braced expression. Balance nested braces and parse the entire contents with the `interpolation` entry. Reject missing delimiters, empty expressions, stray tokens and nested quoted strings. Evaluate interpolations once in source order. The `STRING` token excludes interpolation and is required for string keys and string constants.
- From tight to loose, group access/call/index/safe navigation and postfix unwrap in source order, then unary, casts, multiplication, addition, ranges, comparisons, equality, `is`, `and`, `or`, `??`, prefix `wait` and `await` at the same precedence, then `catch`. Both prefixes nest from the right. Apply successive handlers from the left. `await a or b catch return` means `(await (a or b)) catch return`.
- A leading `catch` can continue an expression on the next line. `catch return` takes no value. A separate statement after it must start on a new line. Use `catch { f -> return default }` to return a different value. A brace with one binding and `->` introduces a handler. Other fallbacks include ordinary object literals.
- `catch` is reserved. `try` is an identifier. Reject `try await task`, `try wait task` and `try load()` instead of splitting them at a same-line statement boundary after `try`. Ordinary calls such as `try(x)` remain valid.
- In types, read prefixes `!` and `*` from the right, then apply optional `?`, product `&` and union `|` in that order. Reject the removed cast token `as!` before interpreting a fallible type.
- Each safe arithmetic operator has the precedence of its strict counterpart. In expressions, only safe arithmetic and `as?` use a trailing `?`. There is no general postfix `?`.
- `?.` and `?[` are each one token. `items[i]?.name` indexes strictly before optional member access. `items?[i]?.name` makes both steps optional. The type `[T]?` still denotes an optional list.
- `wait` and `await` are prefix keywords. Reject both as members after `.` or `?.`. `earliest` uses ordinary member-call syntax. `wait a or b catch return` means `(wait (a or b)) catch return`. In `await tasks.earliest(2) { p(it) } catch return` the predicate belongs to the call.
- `Awaitable` is a built-in type constructor requiring exactly two type arguments. `*T` hides the second argument (§6.1).
- `&` constructs a product inside parentheses. Type syntax is separate from expression precedence. API signatures, runtime pseudocode and negative examples are identified in the [index](README.md).

The next three modules each have one syntax error. The first uses a dynamic key, the second interpolates a constant and the third omits an operand inside an interpolation.

```relang reject
fn invalid(x: String) {
    let m: Map<String, Int> = { "$x": 1, "k": 2 }
}
```

```relang reject
const TOKEN = "${now()}"
```

```relang reject
fn broken(): String = "${1+}"
```

The following fragments use removed or unsupported forms.

```relang reject
fn invalid(x: Int): Point = Point { x: x }
```

```relang reject
fn invalid(data: Json): User = data as! User
```

```relang reject
fn invalid(xs: [Int]): Int? = xs[0]?
```

```relang reject
fn invalid(xs: [Int]): [Int]? = xs[1..]?
```

```relang reject
fn invalid(): Int? = compute()?
```

### 10.3 Compiler and editor diagnostics

Produce one structured diagnostic for CLI and LSP with a stable code, severity, primary source range, explanation, relevant expected and actual types or effects and ordered related locations. Point to the smallest actionable expression. Trace a forbidden effect through helpers. Suppress errors caused solely by an earlier unresolved type. For incomplete matches list the missing variants.

Show inferred result types, possible suspension and purity in hover information, including conditional snapshot reads. Offer configurable hints for implicit waits and collection types. Warn on a `var` that is never reassigned after accounting for assignments in immediate lambdas. Follow the warnings for sequential requests (§5.2), fail-fast corrections (§6.9) and ineffective limits (§6.10). Discard alone stays silent (§5.1).

Warn at an explicit or implicit failure return, including `catch return`, when an uncompensated registered effect can remain on that path. Track aliases and pending siblings. Exclude covered targets and failed primitives. `compensateLosers()` leaves the winner protected. Point to the registration and suggest an explicit call for review. A successful business refusal alone does not trigger this warning.

**Repeated positional types.** After a call resolves and type-checks, group explicitly supplied positional arguments by the normalized declared type of their parameters (§4.4). For each group of two or more, suppress the warning for that group only if every argument consists of a single bare identifier matching its own parameter name exactly, including case. Compare source tokens before removing parentheses. Missing parameter names, literals, member access, parenthesized names and other expressions do not qualify. Issue one warning per call covering all remaining repeated groups. Names never change the positional mapping. Check all positions, including nonadjacent ones, in constructors, inline and spawned function calls, built-ins and actions. Exclude receivers, named arguments and omitted defaults. Compare parameter types after alias expansion and any signature substitution. Distinct nominal types remain distinct. The warning has no effect on resolution or execution.

For `fn line(price: Int, quantity: Int): Int = price * quantity`, `line(price, quantity)` is silent. `line(quantity, price)`, `line(price, q)`, `line((price), quantity)` and `line(1250, 2)` each warn once. With parameters `(x: Int, a: String, y: Int, b: String)`, the arguments `(x, a, y, other)` flag only positions 2 and 4.

Identify the affected arguments, parameter names and shared types. Suggest labels without reordering expressions. Include labels for all positional arguments from the first affected position onward, even those in exempt groups, so the suggested call remains valid. For example, given `Point` in §4.5, `Point(1, 2)` warns, while `Point(1)`, `Point(1, y: 2)` and `Point(y: 2, x: 1)` are silent. Leave the mapping for review ([ADR 12.1](design-decisions.md#adr-121--use-positional-and-named-arguments-for-construction)).

For a numeric mismatch, report both types. Explain possible rounding or failed finiteness or integrality checks where relevant. Leave the choice of conversion to the author ([ADR 10.2](design-decisions.md#adr-102--require-explicit-numeric-conversions)).

Limit automatic edits to proven behavior-preserving changes. Never silently insert a wait, propagation, fallback, forced unwrap, cancellation, compensation or wildcard arm. See the [diagnostic examples](design-decisions.md#adr-152--show-inferred-behavior-and-limit-automatic-edits).

## 11. Short canonical example

This module uses a payment adapter that returns either a receipt or a decline as data. Failure to contact the processor follows the separate failure path.

```relang program
type ChargeResult = Receipt | Declined
type Receipt { id: String }
type Declined { reason: String }
type Order { id: String, total: Int }

fn charge(order: Order): *ChargeResult {
    payments.charge(order)
}

fn process(order: Order): ChargeResult | Failure {
    let payment = await charge(order)
    match payment {
        r: Receipt -> r
        d: Declined -> d
        f: Failure -> f
    }
}
```

The adapter signature here is specific to the example. The following standalone module illustrates a dynamic batch with up to three active requests. It waits for the entire list, preserves one outcome per input position and returns an empty list for empty input.

```relang program
fn fetchBatch(urls: [String]): [HttpResponse | Failure] {
    return await urls.map { http.get(it) }.concurrency(3)
}
```

## 12. Out of scope in v0.1

Record destructuring in `match` patterns is deferred (§4.5). Use the arm body for field access and conditions.

Lazy or bounded creation of mapped handles remains outside v0.1. The dispatch limit (§6.10) applies after list construction. A shared concurrency limit across independent compensation handlers is deferred. A handler can limit the actions it creates (§6.9).

First-class functions, user-defined generics and overloads, general inheritance, streaming HTTP/gRPC, package manifests, source-level retry policies, repair of a panicked execution, explicit panic and assertion primitives, general state migration and multi-runtime consistency protocols are deferred. The delivery rules in §9 apply to every conforming runtime regardless of storage or scheduling strategy.
