# ReLang v0.1 canonical specification

**Normative draft.** Read this document together with the [failure model](relang-failures-proposal.md) and the [source grammar](ReLangV01.g4). See the [index](README.md) for informative guides. The [decision record](design-decisions.md) gives the rationale for validated choices. Notes marked **Open** name a proposed decision that this draft leaves unsettled.

## 1. Objective

A durable orchestration creates explicit external effects, saves progress at defined boundaries and resumes from the latest committed state. Code since that boundary can run again. A restored result is reused. An external request with an uncertain outcome requires the recovery policy in §9.

## 2. Core choices

- `await` observes a handle and `try` propagates a failure. No surface `checkpoint` or `retry` construct exists.
- The compiler infers which calls can suspend and which are pure. No source modifier declares either property.
- Records and collections are immutable. `let` bindings are fixed. `var` bindings may be reassigned with values of their static type.
- Modules contain declarations. The runtime starts a named function.
- `Failure` is the common type for unsuccessful orchestrated operations. A violated local invariant panics the execution. Expected business outcomes are ordinary domain values.
- The parser groups `and` and `or` independently of operand types. The type checker selects Boolean logic or coordination.
- `now()` reads the executing machine's UTC clock.

## 3. Execution model

### 3.1 Principles

An execution advances one workflow continuation at a time. External work and child executions may run concurrently. A checkpoint records a consistent continuation and its effect state. A runtime may use incremental storage if recovery is observationally equivalent to restoring that state.

### 3.2 Execution state

Each execution owns the following durable state.

- `self.id`, `self.parentId` (absent at the root) and `self.createdAt` (UTC creation time).
- Stack, typed locals, partial expression values, loop and collection traversal positions, cached keys, accumulators and program counter. A partial safe operation includes its evaluated operands, even absent ones.
- The next creation ordinal, awaitable table with composite graph edges, pending dispatches, unresolved outcome IDs, resolutions and coordination decisions.
- The durable resolution order of handles, distinct from their timestamps, and the progress of each active selection (§6.8).
- Absolute deadlines, signal queues, accepted signal IDs and pending receives.
- Random counter, execution status, terminal outcome or panic record, `codeVersion` and snapshot format version.

A handle refers to a table entry in its originating execution. Aliases restore the same entry. A result shared by two references is consumed without repeating the work.

### 3.3 Resume

Check compatibility before executing any workflow code or dispatching outstanding work. Restore the last committed state, including recorded responses, then reconcile outstanding requests under §9. Resume at the saved continuation when its wait condition is met. A stale worker must be unable to commit a conflicting continuation.

### 3.4 Code and snapshot compatibility

`codeVersion` is an immutable runtime identifier for the exact compiled module set, including linked action signatures. Changing any compiled module requires a different identifier. Retain the matching build for live executions. Unchanged source elsewhere offers no compatibility exemption.

| Requested restore | Required behavior |
|---|---|
| Same code version and supported snapshot format | Restore the saved continuation. |
| Different code version without an explicit migration | Refuse with `IncompatibleCode` and leave the original state intact. |
| Missing original build or unavailable migrator | Keep the snapshot and report the missing prerequisite. Redeploy the original build to resume. |
| Unsupported snapshot format | Refuse before executing code. Preserve the snapshot for a compatible runtime. |

The portable v0.1 profile requires exact-match recovery. Cross-version migration is an explicit runtime extension. A migration must produce a separately validated compatible state before switching versions. Source annotations alone grant no permission to resume under new code.

### 3.5 Execution lifecycle and host operations

The host addresses executions by ID. The following operations describe behavior independently of transport.

| Operation | Contract |
|---|---|
| `start(module, function, args)` | Validate transferable arguments, create a durable root in `Running` and return its ID. |
| `describe(executionId)` | Return identity, version, current state and, when suspended, the reason and outstanding wait IDs. |
| `signal(executionId, signalId, payload)` | Accept a declared signal under §6.6 or reject with a reason. |
| `cancel(executionId)` | Request best-effort cancellation. Repetition has no additional effect. |
| `resume(executionId)` | Apply §§3.3–3.4. A pending wait remains pending. A terminal execution stays closed, including after a panic. |

`Running` can become `Suspended(reason)` on a wait or uncertain outcome. Resume workflow code only when its wait condition is met and no `OutcomeUnknown` remains (§9.2). Accepted execution cancellation commits `Canceled`, even while suspended.

The terminal states are `Completed(value)`, `Failed(failure)`, `Canceled` and `Panicked(panicId)`. Serialize competing terminal transitions and commit exactly one immutable outcome together with any cancellation requests it requires (§6.7). Do not wait for outstanding external work to settle. Continue reconciling its evidence without running closed workflow code. No workflow code creates new work after closure.

At a root or child boundary, a failure returned early by `try` **or a returned value whose active top-level variant is a Failure** commits `Failed(failure)`. This includes explicit and implicit returns from a function declared to return `T | Failure`. Any other return commits `Completed(value)`. A list, record or product containing failures is ordinary successful data. An inline return crosses no execution boundary, so its caller can inspect a returned failure as data.

Hosts reject unknown targets. Query handlers, debugger access to locals, transport protocols and retention periods remain runtime-specific.

### 3.6 Panic

A panic reports a violated local invariant. It terminates the current execution, including every inline caller, and commits `Panicked` with a durable panic record identified by `panicId`. It is not a `Failure`. `try`, `match` and safe operators cannot intercept it. The runtime never retries a panicked execution automatically. Repair of a panicked execution is deferred beyond v0.1.

The following strict operations panic on invalid runtime input.

| Operation | Panics on |
|---|---|
| Signed integer arithmetic | Overflow (§4.1) |
| Integer `/` and `%` | A zero divisor |
| List index or slice | A position or slice outside the list |
| A partial `as` cast | A value the supported conversion rejects (§4.7) |
| Postfix `!` | `none` |
| Collection `await(count)` | A negative count, or one above the number of distinct handles (§6.8) |

Reject statically invalid programs before execution. v0.1 provides no `panic()`, assertion or catch construct. A panic in a spawned child leaves the child `Panicked` and reaches the parent as `FunctionPanicked` (§7.1).

## 4. Types

### 4.1 Values and literals

Core data types are `Int` (signed 64-bit), `Float` (binary64), `Bool`, `String`, `Bytes`, `Duration`, `Timestamp`, `Json`, `Unit` and `Failure`. The lone `Unit` value is `unit`. Duration suffixes `ms`, `s`, `m` (also `min`) and `h` denote milliseconds, seconds, minutes and hours. `Int.parse(s)` returns `Int?`, with `none` for invalid or out-of-range input.

Check `Int` addition, subtraction, multiplication, unary negation and division for overflow. Integer division truncates toward zero. A nonzero remainder has the dividend's sign. Overflow or a zero divisor for integer `/` or `%` panics (§3.6). In particular, −2⁶³ divided by −1 overflows, while its remainder is zero. Accept the literal spelling `-9223372036854775808` as the minimum signed integer. Reject out-of-range literals at compile time. Mixed numeric arithmetic promotes to `Float` before evaluation. Floating-point operations follow IEEE 754 binary64, including infinities and NaN. Remainder requires two integers.

The safe forms `+?`, `-?`, `*?`, `/?`, `%?` and unary `-?` accept numeric operands of type `T` or `T?` and return an optional. They yield `none` if an operand is absent or the strict operator would panic on the evaluated operands. Evaluate every operand once from left to right, even after an absent one. The marker covers that single operator. A panic or a `try` inside an operand keeps its ordinary effect. On floats the result follows IEEE 754, so only an absent operand yields `none`.

### 4.2 Optionals

`T?` expands to `T | none`. Absence is written `none`. Parenthesize repeated optionals as `(T?)?` because `??` is the default-value operator. The handle prefix binds more tightly than `?`. Use `*(T?)` for a handle returning an optional and `*T?` for an optional handle.

### 4.3 Collections

Lists `[T]` are homogeneous and ordered. `sorted()` and `sortedBy` return new lists. Empty literals need a known element type. Indexing starts at zero and negative indices count from the end. `xs[i]` and `xs[a..b]` panic when the index or slice falls outside the list. `xs[i]?` and `xs[a..b]?` return `none` instead. They also accept an optional receiver, index or bound and evaluate all operands eagerly as in §4.1.

`Map<K, V>` uses `String` or `Int` keys. A map context, including an optional map field, selects a map literal. Keys must be literals of the declared key type and unique by decoded value. Reject duplicate map keys at compile time, including different spellings of the same integer. Without a map context an object literal with string keys denotes `Json`. Integer keys require a map context. Use an annotation for ambiguous contexts.

Object literal keys, including JSON keys, cannot contain interpolation. `"\$x"` denotes the literal key `$x`. Use `m.put(x, v)` for a computed key. Values may still use ordinary interpolated strings.

`m[k]` returns `V?`. Both a missing key and a stored `none` yield `none`. `m.put(k, v)` returns a new map with the key inserted or replaced. Key order has no effect on equality. See [collection examples](relang-collections-proposal.md).

### 4.4 Products and unions

A product `A & B` preserves order and multiplicity. Construct and destructure it with `(a & b)`. A longer product associates left. The comma separates arguments or fields. Type `&` binds tighter than `|`.

A union carries one alternative. Expand optionals and aliases, flatten nested unions, remove duplicate alternatives and compare the resulting sets without regard to order. A singleton reduces to its only type. Thus `A | A` becomes `A`, `(T?)?` becomes `T?` and `T? | Failure` means `T | none | Failure`. Keep different numeric alternatives distinct. A `match` checks arms in source order and must cover every possible alternative or end in a wildcard. A subjectless `match` tests Boolean conditions and needs a final wildcard.

### 4.5 Named data

`type` declares an immutable nominal record or a transparent nonrecursive alias. Literals bind fields by name. A shorthand field uses the same-named local. Evaluate supplied fields once in source order. Omitted fields use declared defaults, then `none` for optional fields. Reject unknown, duplicate or missing required fields.

`sealed type S = A | B` enumerates the complete variant set. Each member is a record declared once with the same visibility in the same module using `type A : S { ... }`. Reject unlisted variants, duplicate names and external extensions. There is no general inheritance or user-defined record method syntax.

### 4.6 Durability and transfer

Apply these checks recursively to every declared field, alternative, item type, key, value and tuple component, including inactive variants and empty collections.

| Value | Local checkpoint | External payload or child argument/result |
|---|---|---|
| Core data, records, signals and collections of transferable data | Save by value | Allowed when the signature matches |
| A handle or data containing a handle | Save references to the owning table | Compile error |
| A closure, function value or live host object | Compile error | Compile error |

Inline functions may accept and return handles. A child cannot receive a parent's `[*T]` or return a live `*T` to it. Validate host-provided inputs against the same constraints at the boundary.

### 4.7 Equality and conversions

Structural equality requires comparable values of the same normalized static type, except for an optional compared with `none` and direct numeric comparisons. Widen a mixed `Int`/`Float` pair to `Float` for comparison, including `==`. Thus `42 == 42.0` is true. Reject `42 == "42"` and unrelated nominal types. Within a union compare the active alternatives first. Different variants are unequal. Compare all record fields, including failure metadata and causes, and corresponding collection elements or entries.

For handles, `==` and `!=` compare logical identity. Aliases, collection extraction, selection and recovery preserve it. Separately created operations differ even when their inputs and results match, and so do separately created composites over the same operands. Reject equality on a record, product or collection type containing handles.

> **Open.** ADR 10.2 proposes exact mixed numeric comparison. ADR 10.3 proposes comparing handles with different success types and using identity at handle positions inside data.

| Operation | Result |
|---|---|
| Identity or `Int as Float` | Target type. Widening can round. |
| `Float as Int` | `Int`. Require a finite integral value in the signed 64-bit range. |
| `Json as R` for a decodable record | `R`. Decode by field name into strings, Booleans, numbers, Json, lists, optional fields and nested decodable records. Apply the integral and range checks to integer fields. Ignore extra fields. Missing or null optional fields become `none`. Reject missing required fields and incompatible values. |
| Unsupported pair | Compile error for both cast spellings. |

Reject unsupported conversion targets such as records containing handles at compile time. For a supported pair, `as` panics when the value cannot be converted. `as?` returns an optional with `none` on a mismatch and also accepts an optional operand. There is no other cast form. See [operators](relang-operators-proposal.md) for examples.

## 5. Functions and modules

### 5.1 Named functions

A top-level `fn` uses parameters and local variables. It may refer to declared functions, types, constants and built-ins. It cannot capture another call's locals. Closed functions may perform actions.

`let` introduces an immutable binding and `var` a reassignable one. Parameters and loop iteration bindings are immutable. Warn when a `var` is never reassigned. `const` remains a module-level compile-time constant (§5.3). An immutable handle binding always names the same operation, whose state can still change.

A function that can return a `Failure` has a return type that admits it, usually `T | Failure`. Reject an annotation that excludes a failure the body can return. Without an annotation, infer the alternative from the body.

An ordinary call can suspend. Infer this property transitively through the call graph and expose it through tooling. There is no `suspend` or `sync` declaration, and a suspending call needs no `await`. If a callee suspends, preserve the continuation of every inline caller. Infer purity transitively in the same way (§6.8). There is no `pure` modifier.

A statement may discard any value, including a handle or a `Failure`, without a diagnostic. Discarding a handle leaves its operation running. Discarding a value never suppresses a panic.

An inline call `f(...)` runs in the caller's execution. `spawn f(...)` starts a distinct child and returns a handle. Bind positional arguments before named arguments. Fill omitted parameters with their declared defaults. Reject missing required parameters, unknown names and duplicate bindings. Functions in a module have unique names. User generics and user overloading are outside v0.1.

Only the runtime library can supply multiple call signatures. Filter by argument names and arity, then require a unique match by static type. Prefer an exact match to one requiring numeric widening. Reject ambiguity. An interface signature is descriptive notation, separate from a source declaration.

Evaluate the receiver and supplied arguments once in textual order, including named arguments. Then evaluate omitted defaults in declaration order. Apply this same order to record fields and defaults. Evaluate list items, object entries, product elements and binary operands left to right. Evaluate both handles before coordinating them, even if the first is already resolved. Boolean `and` and `or` short-circuit. Evaluate the right side of `??` only for absence. Safe arithmetic, indexing, slicing and casts never short-circuit on absence. An early return through `try` or a panic prevents evaluation of later operands. Checkpoint the next position and all earlier values at every durable boundary (§9.1).

### 5.2 Inline lambdas

Only built-in collection operations accept inline lambdas. Except for selection predicates (§6.8), the body can read enclosing locals, create handles and start children. It cannot contain `await` directly. A named function called from a lambda may suspend. Save its continuation along with the traversal state. Lambdas cannot be stored, returned or passed to user functions. `it` names the single implicit parameter.

Visit elements in input order. Invoke the lambda exactly once per visited position in the logical execution. Each invocation returns before the next begins. Work started by an invocation may still be pending. Stop `find` and `any` at the first true predicate and `all` at the first false predicate. On empty input they return `none`, `false` and `true`, respectively. For `sortedBy`, compute and cache all keys in input order before sorting. Compare cached keys only and preserve input order for equal keys. A panic stops traversal and terminates the execution. A checkpoint inside an invocation preserves its partial evaluation, position, earlier keys and results. Recovery may repeat uncommitted local computation under §9, but must reuse committed effects.

> **Open.** ADRs 9.1 to 9.3 propose the effects, captures and control transfers allowed in each kind of lambda. Until then, this draft does not define `try` directly inside a lambda body. Call a named function, or use a loop to stop on the first failure.

### 5.3 Modules

One `.relang` file equals one module. A runtime supplies a source root. The path relative to it, stripped of the extension with path separators replaced by dots, is the module name. Each segment must be an identifier. Reject duplicate names, ambiguous bindings and cyclic imports. `import` and `export` require an explicit `from` path. Re-exporting does not grant access to private names. Declarations are public by default. `private` restricts them to the defining file. A `const` initializer is a scalar literal without interpolation. Package manifests, dependency resolution and top-level executable statements are outside the core.

## 6. Effects, awaitables and coordination

### 6.1 Effect boundary

Creating an action, timer, receive or spawned call returns a first-class handle `*T`. The type prefix `*` marks a handle. Creation starts work logically. Physical dispatch may be delayed by scheduling or quotas after the durable commit in §9. A handle represents one operation. It is distinct from its eventual result.

### 6.2 Await and propagation

Prefix `await` consumes `*T` and yields `T | Failure`. Awaiting a pending handle suspends. Awaiting a resolved handle reuses its result. Reserve prefix `await` for handles. Collection `await` is a separate operation (§6.8).

`try e` evaluates `e` once. If the value is a `Failure`, return it unchanged from the current function. Otherwise yield the value without the `Failure` alternative. Therefore `try` on `T? | Failure` preserves `none` as a successful optional result. Reject `try` if its operand cannot be a `Failure` or if the function's return type excludes the propagated failure. `try` neither retries an operation nor catches a panic.

Postfix `!` unwraps an optional and panics on `none`. It never propagates a failure and always applies to its immediate operand. `await task!` therefore unwraps an optional handle before waiting. Reject `!` on a type that cannot be `none`, including a plain handle.

```relang statements
let response = try await request
let name = user.name!
```

### 6.3 Startup and identity

Every handle, primitive or composite, exposes an immutable `id: String` and `createdAt: Timestamp`. Assign a unique creation ordinal within the execution and persist it with the handle. An execution ID and ordinal together identify a logical operation across attempts. A composite has its own identity and records when the composition was formed.

Parameters, annotations, aliases, reassignment, control-flow merges and collection extraction preserve identity and metadata access. No operation recovers the operands of a composite from its handle. Keep the original handles when individual branches matter. The runtime retains the graph edges for coordination, recovery and cancellation.

### 6.4 Composition

| Expression | Handle type | Resolution |
|---|---|---|
| `a and b` | `*(A & B)` | Both succeed in either order and yield a product in source order, or the first recorded failure produces `AndFailed`. |
| `a or b` | `*(A \| B)` | First recorded success wins. Only failure of every branch produces `OrFailed`. |

For a chain of the same operator, retain the original branch handles in source order. Parentheses form a nested composite with its own identity. Resolve ties by durable resolution order, then by source position for a shared transition. Preserve the committed winner on resume. A winner's value alone conveys no branch index. When origin matters, select the original handles with §6.8 and compare them with `==`.

Neither decision requests cancellation. The remaining operands stay pending and may still satisfy another expression that shares them. Preserve their terminal outcomes as they arrive. The first recorded failure resolves a join immediately. Workflow observation remains subject to §9.2. Commit the causes of an aggregate failure with its resolution (§7.1).

The operators accept handles only. For dynamic batches, create a list of handles and use collection `await` (§6.8), or await each handle inside a loop. Choose between retaining failures and propagating them.

### 6.5 Timers and deadlines

`timer(Duration)` and `timer(Timestamp)` return `*Timestamp`. Determine `fireAt` once at creation and persist that absolute UTC deadline. Resolve at or after the deadline with the firing timestamp. An overdue pending timer is eligible immediately on recovery. A resolved timer keeps its result.

Use `task or timer(d)` for a deadline. Match success, `Timestamp` and `Failure` separately. A failed task cannot win. A later timer success can still win, and a failure of both branches yields `OrFailed`. See [timer examples](relang-timers-proposal.md). There is no `timeout` primitive.

### 6.6 Signals

`signal Name { ... }` declares a nominal transferable payload. `receive<Name>()` creates a durable handle for that channel. An external sender supplies the execution ID, a stable signal ID and the typed payload.

1. Validate the target, qualified signal type and payload against the target's version. Reject unknown targets and invalid payloads.
2. Deduplicate by execution ID and signal ID while the execution record is retained. The same type and payload return the original acknowledgement even after termination. Reject conflicting reuse and new messages to terminal executions.
3. Commit acceptance and either enqueue the message or deliver it before acknowledging. Buffer early messages durably. Match the oldest accepted message to the oldest pending receive for this execution and qualified type. Channels are independent.
4. Commit consumption and handle resolution atomically. Cancellation before the match leaves the message available. Later cancellation cannot undo committed delivery. Closing an execution ends delivery of remaining messages.

See the [early approval example](relang-signals-proposal.md).

### 6.7 Ownership, cancellation and observation

An execution owns its handles until it closes. Inline calls share the owning execution. Returning from a function or leaving a block does not cancel work. v0.1 provides no lexical scope construct, detached spawn or shield.

`task.cancel()` requests best-effort cancellation of a handle and `tasks.cancel()` of every handle in a list. On a composite, traverse the entire graph, including resolved composites, and request cancellation of each distinct pending primitive once. Commit all requests together before the workflow advances. Repetition has no additional effect. Canceling a resolved primitive keeps its result. A request leaves the handle pending until an outcome is recorded, and composites resolve by their ordinary rules. There is no composite cancellation variant. A shared operand may affect its other consumers. Cancellation never rolls back an external operation.

The terminal outcome of the owner determines what happens to its remaining work.

| Terminal outcome | Pending external actions and child executions | Local timers and pending receives |
|---|---|---|
| `Completed` | Previously created work may continue | Release |
| `Failed`, `Canceled` or `Panicked` | Request best-effort cancellation | Release |

Work that survives a successful owner can fail later without changing the owner's result. Successful completion does not guarantee its delivery. The losing external branch of an `or` also survives. Cancel it before returning if that matters.

An effective runtime cancellation of an action, timer or receive produces `ActionCanceled`. A deadline or cancellation request alone cannot resolve an uncertain action (§9.2). A provider-reported error uses the family error contract. A child cancellation report that resolves a pending spawn handle yields `FunctionCanceled` to its parent. See [cancellation reasons](relang-failures-proposal.md#41-leaf-failure-creation).

A runtime deadline on a spawned call competes with child termination to resolve the parent's handle. The first durable handle resolution wins. A child that commits `Panicked` resolves a pending spawn handle with `FunctionPanicked`. If the deadline wins, commit `FunctionTimedOut` on that handle and a request to cancel the child together. The child remains independently observable through `describe` and may still complete, fail, panic or be canceled. Preserve its own terminal state. A late outcome cannot replace the parent's result. If child termination wins, ignore the deadline. A timer used in an `or` race follows §6.5 instead.

Reading a pending handle's status is time-sensitive. Serialize the read with completion and checkpoint the value and continuation before the next instruction. Recovery after that read takes the recorded branch even if the handle has since resolved. A fresh read can see a later state. Reading immutable identity or a terminal result requires no additional checkpoint.

### 6.8 Selection and bounded batches

The following built-ins operate on lists. The `count` and `concurrency` arguments may be omitted.

```text
[*T].await(count: Int)                                -> [*T]
[*T].await(count: Int, predicate: (*T) -> Bool)       -> [*T]?
[T].mapAwait(concurrency: Int, transform: (T) -> *U)  -> [*U]
```

Collection `await` suspends until it can decide, then returns original resolved handles. It includes failed and canceled handles unless a predicate rejects them. It is itself the wait, so it takes no prefix `await`. Awaiting a returned handle reuses its outcome without suspending.

```relang statements
let winner = [primary, backup].await(1)[0]
if winner == primary {
    return handlePrimary(await primary)
}
return handleBackup(await backup)
```

- **Count.** Count each logical handle once, at its first position. An omitted `count` means every distinct handle. Zero returns an empty list. A negative count or one above the number of distinct handles panics.
- **Order.** Return handles in durable resolution order, including those already resolved at the call. Break ties within a shared durable transition by first input position. A smaller successful selection is a prefix of a larger one over the same inputs and predicate. Do not derive the order from resolution timestamps.
- **Threshold.** With a predicate, return exactly `count` matching handles, or `none` as soon as the matches plus the pending handles cannot reach `count`. Record either decision permanently.
- **Cancellation.** Selection leaves every other handle running. A later `tasks.cancel()` is a separate step. A receive may consume a signal between the two, including across a crash.

A predicate must be pure, deterministic and non-suspending. It may read the candidate's committed outcome, immutable captured data and pure named functions. Reject mutation of outer state, creation or cancellation of operations and reads of changing state, including the status of another handle. Infer this through the call graph and report the call path that violates it. A pure predicate can still panic, which terminates the execution. Evaluate it only on resolved handles, in durable resolution order, at most once per logical handle in each selection. Stop at the decision and preserve progress across recovery.

```relang statements
let minimum = 80
let approved = reviews.await(2) {
    it.isSucceeded() and it.data()!.score >= minimum
}
```

`mapAwait` applies `transform` to every input and waits for the returned handles. `concurrency` limits concurrent work while it processes the input. Omission adds no limit. The result contains each distinct returned handle once, in durable resolution order, and every handle in it is resolved. Without a limit, `xs.mapAwait { f(it) }` is equivalent to `xs.map { f(it) }.await()`. Result positions therefore do not correspond to input positions. A limit can change the order by changing when work starts.

```relang statements
let requests = urls.mapAwait(concurrency: 10) { http.get(it) }
for request in requests {
    record(request.id, await request)
}
```

> **Open.** Several proposals affect this section. ADRs 8.4 to 8.7 cover how a limit admits inputs, what occupies a slot, invalid limits and failures during a batch. ADR 9.3 covers predicates that pass the candidate handle to a helper. ADR 10.3 covers lists that mix handles of different success types, such as a request and a timer. ADR 10.4 covers property spelling for handle inspection. Until ADR 10.3 is settled, race such operations with `or`.

## 7. Canonical failure

### 7.1 Unique type

The [sealed declarations and invariants](relang-failures-proposal.md#2-core-types) define the complete, runtime-owned `Failure` type. It covers unsuccessful orchestrated operations. Only the runtime constructs failures. User code may return, match, discard or propagate existing failures. There is no `raise` statement. A local invariant violation panics instead (§3.6).

| Variant | Meaning |
|---|---|
| `ActionFailed` | Request-level failure with a validated `actionType` and family `actionError` |
| `ActionTimedOut`, `ActionCanceled` | Runtime deadline or effective cancellation |
| `FunctionFailed` | Spawned child failed. Its failure is the required `cause`. |
| `FunctionPanicked` | Spawned child panicked. It carries `functionName`, `childExecutionId` and `panicId`. |
| `FunctionTimedOut`, `FunctionCanceled` | Child boundary timeout or cancellation |
| `OrFailed` | Every branch failed. `causes` holds one failure per operand in source order. |
| `AndFailed` | A branch failed. `cause` holds the decisive failure. |

Match the variant directly. Inline propagation preserves the entire value. A child failure that resolves a pending spawn handle gets a fresh parent-side wrapper. An aggregate failure commits immutable causes with its resolution, preserves nested composites and crosses execution boundaries without live handles. Later branch outcomes cannot change it. A failure returned at the root, directly or through `try`, terminates as `Failed(failure)`. Reports may use `failure.meta.id` to associate attempts, hosts, raw exceptions and traces. Language behavior is independent of report retention.

### 7.2 Business and infrastructure outcomes

Expected business decisions belong to successful domain values, including declines and insufficient funds. Infrastructure and execution errors use `Failure`. An adapter maps documented provider responses to domain values before exposing the action result. See the [payment example](relang-actions-proposal.md).

## 8. Time and determinism

### 8.1 Natural clock

`now()` reads the executing machine's UTC clock. Restore captured values verbatim. A new read after resume can differ. The timer contract in §6.5 prevents an elapsed relative deadline from being restarted.

### 8.2 Randomness

`random*` uses the execution ID and a logical counter. Persist the counter with the continuation so that a restored call sequence uses the same seed positions.

## 9. Checkpoint and delivery rules

### 9.1 Atomic boundaries

Before physical dispatch, durably commit the operation identity, evaluated arguments, effective retry policy, deadline if any, pending table entry and continuation after creation **together**. An interrupted commit exposes either the complete record or none of it. Dispatch only a committed intent. A crash before this commit can repeat local computation but cannot have dispatched that operation.

Also checkpoint unresolved awaits, observed status changes, time-sensitive reads (§6.7), entry to long suspension, and terminal transitions. Commit a resolution with its continuation and any winner or selection decision before exposing it to workflow code. Commit a program's cancellation requests with its continuation (§6.7). Each checkpoint preserves §3.2, including intermediate expression values. Log and print output may repeat after recovery.

### 9.2 Recovery by operation

Dispatch and retry are permitted for pending operations owned by a live execution. Serialize the dispatch decision with cancellation and owner closure. Closure as `Failed`, `Canceled` or `Panicked` suppresses any later dispatch. If dispatch won, preserve evidence of uncertain delivery even after the execution closes. Reconciliation cannot reopen a closed execution.

Closure as `Completed` leaves previously committed external actions and spawns eligible to proceed (§6.7).

> **Open.** ADR 13.2 proposes the protocol for this last case. It covers which intents may still be dispatched after a restart, how retries are authorized and who tracks the outcome. This draft states the policy and leaves the recovery protocol undefined.

| Operation or state | Required behavior after recovery |
|---|---|
| Committed action known to be unsent | Ensure no earlier worker can still send. Dispatch under the saved identity. Record the attempt before sending. |
| Sent or possibly sent, outcome unknown | Reconcile with the provider. Retry only with guaranteed deduplication under the same key or explicit permission to repeat the operation. Otherwise suspend as `Suspended(OutcomeUnknown)`. |
| Durable success or failure | Reuse that resolution. Ignore duplicate acknowledgements. |
| `spawn` | Use the parent ID and creation ordinal as a stable child identity. Atomically create or find that child. |
| Timer | Restore its recorded deadline and at most one terminal result. |
| Signal receive | Restore the queued message or recorded consumption under §6.6. |
| `and` or `or` | Restore the original branches and any committed aggregate decision and causes. |
| Collection `await` or `mapAwait` | Restore the input handles, resolution order, predicate progress and any committed selection. |

Treat any attempt whose delivery cannot be established as possibly sent. Reconciliation can supply a verified result under the original operation ID. Before redispatch without guaranteed deduplication or explicit repeatability, durably establish **both** that no earlier attempt took effect and that none can still take effect. Cover delayed requests and workers that may still send. For example, a provider can atomically invalidate all prior attempts and attest that none applied. A negative lookup, a worker lease expiry or a manual resume alone is insufficient. Every new attempt must respect the saved policy and remaining budget. If no safe attempt remains and the outcome is unknown, suspend for reconciliation.

Once an operation requires reconciliation, persist its ID in the owner's set of unresolved outcomes. While this set is nonempty, `Suspended(OutcomeUnknown)` takes precedence over ordinary waits. Continue recording external resolutions, race winners and cancellation requests. Do not advance workflow code. For example, if a timer wins while a charge is uncertain, persist the timer win. Neither the win nor a cancellation request clears the uncertainty.

Remove each ID only after recording the verified result or a safe transition back to dispatch under the preceding rules. If all prior attempts provably had no effect and cannot still apply, but cancellation, deadline or exhausted policy prevents another attempt, commit the corresponding cancellation, timeout or terminal family failure. When the last uncertainty clears, recheck the saved wait and use any committed winner. A host may still cancel the execution. Preserve outstanding evidence after closure without resuming code. After an unsuccessful closure, send no new attempts either.

### 9.3 Policy visibility

The runtime resolves a per-action override before a family default and stores the effective policy at creation. Expose the family, operation, total attempt limit, delays, deadline and conditions permitting repetition through runtime diagnostics. Without explicit configuration use one attempt and no automatic repetition. A caller-supplied key alone does not establish provider deduplication. Require the guarantee to cover the same operation, key, payload and scope throughout the full delivery window, including delayed arrivals. No retry syntax is part of the language.

## 10. Source grammar

[ReLangV01.g4](ReLangV01.g4) is the normative ANTLR 4 grammar in extended BNF. `program` is the file entry. `statements` accepts fragments inside a function. The interpreter has a separate implementation grammar.

### 10.1 Statement and brace boundaries

- Parse the longest expression allowed by the grammar. Call and index suffixes must begin on the same line as the preceding token. A leading `-` on a new line begins a unary expression. The same line rule applies to `-?`. A return value must start on the `return` line. A leading `.` or `?.` can continue a chain across lines. Put a binary minus at the end of the previous line when continuing a subtraction.
- Identifiers are case-sensitive. A control statement's body belongs to that statement. A trailing lambda is permitted only at a built-in lambda parameter. Resolve the shared `namedBraces` form after name lookup. If the path denotes a record type, `Point { x }` initializes the field from the same-named local. If it denotes a built-in collection operation expecting a lambda, `xs.map { it }` means `(xs).map { it }`. Reject an unresolved or ambiguous path. An explicit field initializer or an explicit lambda parameter removes the ambiguity.
- In a `match` arm an opening brace directly after `->` takes the block interpretation whenever both parses are possible. Thus `_ -> {}` yields `unit` regardless of expected type. Use `_ -> ({})` for the empty object expression and supply a map context for an empty map. A type mismatch never changes the parse.
- A block ending in an expression yields that value. Other blocks yield `unit`. An `if` without an `else` is a statement. A `return`, `break` or `continue` must have an appropriate enclosing context. Bindings in a `for` iteration are fresh.

```relang statements
let t = http.get(url)
[1, 2].map { it + 1 }             // second statement
let copy = xs.map { it }
let counts: Map<String, Int> = match flag {
    true -> ({ "ready": 1 })
    _ -> ({})
}
```

### 10.2 Strings and expressions

- Quoted strings support escaped characters, `$name` and `${expr}` interpolation. Escape a literal dollar as `\$`. Each unescaped dollar introduces an identifier or a braced expression. Balance nested braces and parse the entire contents with the `interpolation` entry. Reject missing delimiters, empty expressions, stray tokens and nested quoted strings. Evaluate interpolations once in source order. The `STRING` token excludes interpolation and is required for string keys and string constants.
- From tight to loose, group access/call/index/safe navigation, postfix unwrap, unary, casts, multiplication, addition, ranges, comparisons, equality, `is`, `and`, `or`, `??`, then prefix `await` and `try`. Postfix steps chain left to right. Prefix `await` and `try` nest from the right, so `try await a or b` means `try (await (a or b))`. A postfix `!` binds to its immediate operand. Write `(try await task)!` to propagate a failure and then force an optional success.
- Each safe arithmetic operator has the precedence of its strict counterpart. The suffix `?` belongs only to the listed operators, `as?` and a closing index or slice bracket. There is no general postfix `?`.
- `?.` is one token. `items[i]?.name` is a strict index followed by optional navigation. Write `(items[i]?)?.name` for a safe index.
- `await` is a keyword that may also follow `.` as a member name.
- **Open.** ADR 12.2 proposes the final precedence of the new prefix and safe operators. The grammar provisionally extends the existing rules for `await` and strict arithmetic.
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
fn invalid(data: Json): User = data as! User
```

```relang reject
fn invalid(): Int? = compute()?
```

## 11. Short canonical example

This module uses a payment adapter that returns either a receipt or a decline as data. Failure to contact the processor follows the separate failure path.

```relang program
sealed type ChargeResult = Receipt | Declined
type Receipt : ChargeResult { id: String }
type Declined : ChargeResult { reason: String }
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

The adapter signature here is specific to the example. The following standalone module illustrates a dynamic batch. It waits in input order, preserves one outcome for each input and returns an empty list for empty input.

```relang program
fn fetchBatch(urls: [String]): [HttpResponse | Failure] {
    let tasks = urls.map { url -> http.get(url) }
    var results: [HttpResponse | Failure] = []
    for task in tasks {
        let result = await task
        results = results.append(result)
    }
    results
}
```

## 12. Out of scope in v0.1

First-class functions, user-defined generics and overloads, general inheritance, streaming HTTP/gRPC, package manifests, source-level retry policies, repair of a panicked execution, explicit panic and assertion primitives, general state migration and multi-runtime consistency protocols are deferred. The delivery rules in §9 apply to every conforming runtime regardless of storage or scheduling strategy.
