# ReLang v0.1 language design decisions

**Status** — Accepted design through 8.3. Scheduling in 8.4 is the next open decision.

This record consolidates the latest decisions against draft `5695d27`. The
[canonical specification](relang-spec-v0.1-canonique.md), [grammar](ReLangV01.g4)
and [failure model](relang-failures-proposal.md) remain authoritative until revised.
Examples illustrate the target design. The current parser may reject them.

| Decisions | Main consequence |
|---|---|
| [1–2. Bindings and suspension](#1-and-2-bindings-and-suspension) | Mutation is explicit. Suspension is inferred. |
| [3. Failures and panics](#3-failures-and-panics) | Return types expose recoverable failures. Local invariant violations terminate the execution. |
| [4. Coordination](#4-coordination) | Composition, selection, outcome extraction and cancellation are separate operations. |
| [5–6. Ownership](#5-and-6-discarding-results-and-owning-work) | Pending external work survives successful completion. |
| [7. Introspection](#7-awaitable-metadata-and-failure-causes) | Every handle exposes the same metadata. Composite failures carry their causes. |
| [8. Bounded concurrency](#8-bounded-concurrency) | `mapAwait` returns distinct completed handles in resolution order. |
| [Open questions](#open-questions) | Scheduling, counting concurrent work and integrating the decisions into the draft. |

## 1 and 2. Bindings and suspension

**1. Bindings.** Use `let` for immutable bindings and `var` for reassignable ones.
Parameters and loop iteration bindings are immutable. Warn when a `var` is never
reassigned. Retain `const` for compile-time constants.

**2. Suspension.** Infer suspension transitively through calls and expose it through
LSP hints. Ordinary calls may suspend without a `suspend` or `sync` modifier.
Prefix `await` observes a handle. Starting an operation can require a durable
checkpoint without waiting for its outcome.

## 3. Failures and panics

### 3a and 3b. Propagation and return types

`await task` yields `T | Failure` for a handle of type `*T`. A recoverable failure
is a value. `try expr` evaluates its operand once and returns the same failure
early from the enclosing function if one occurs. Otherwise it yields the success
value. Reject `try` when the operand cannot fail or the enclosing return type
cannot accept the propagated failure.

```relang
fn loadOrder(url: String): HttpResponse | Failure {
    let response = try await http.get(url)
    return response
}
```

Postfix `!` only unwraps an optional. Unwrapping `none` panics. Remove the special
failure-propagation interpretation of `await task!`. At the execution boundary,
returning a failure directly commits `Failed`. A successful record containing
a failure remains a successful value.

### 3c.1. Execution boundaries

Only the runtime constructs `Failure` values for unsuccessful orchestrated
operations. Business decisions remain ordinary values. Remove `ValueFailed`.

| Event | Observable outcome |
|---|---|
| Inline call returns a failure | The caller receives the original value. |
| Inline code panics | The current execution becomes `Panicked`. No local recovery handler runs. |
| A child failure resolves a pending spawn handle | The parent receives `FunctionFailed` with the original `cause`. |
| A child panic resolves a pending spawn handle | The parent receives `FunctionPanicked` with `meta`, `functionName`, `childExecutionId` and `panicId`. |

The child retains its own terminal state. Its parent can handle the failed
operation without inheriting the child's panic.

### 3c.2. Strict and optional operations

Strict operations panic on invalid runtime inputs such as integer overflow,
integer division or remainder by zero, an out-of-range list access, an invalid
slice or a failed checked cast. Floating-point arithmetic retains IEEE 754
semantics. Reject statically impossible casts at compile time.

| Operation | Strict form | Optional form |
|---|---|---|
| Arithmetic | `+`, `-`, `*`, `/`, `%`, unary `-` | `+?`, `-?`, `*?`, `/?`, `%?`, unary `-?` |
| Index or slice | `items[i]`, `items[1..10]` | `items[i]?`, `items[1..10]?` |
| Cast | `data as User` | `data as? User` |
| Member access | `user.name` | `user?.name` |

The suffix spelling supersedes the earlier prefix proposal. Remove `as!`.
Safe arithmetic, indexing, slicing and casts accept optional operands. Evaluate
operands eagerly from left to right, even when an earlier operand is absent.
Return `none` for absence or an undefined primitive operation. A panic or failure
raised while evaluating an operand keeps its ordinary semantics.

Keep optional navigation `?.` distinct. In `items[i]?.name` the index is strict.
Use `(items[i]?)?.name` to make both operations safe. There is no general
postfix panic catcher, explicit `panic()` or assertion primitive in v0.1.

### 3c.3–3c.5. Finality and recovery

`Completed`, `Failed`, `Canceled` and `Panicked` are durable terminal states.
Commit one terminal outcome. Later evidence cannot reopen the execution or
replace its result. Preserve evidence and reconcile uncertain external effects.
A live execution suspended for `OutcomeUnknown` cannot advance workflow code
merely because a timer or another handle resolved.

Record a panic durably without automatic retry. Repair with changed code is
deferred to the cross-version recovery discussion. **Decision 6.2 supersedes
the earlier blanket cancellation rule** for successful completion.

## 4. Coordination

### 4.1 and 4.2. Composition, selection and identity

Keep infix `and` and `or`. Use collection `.await()` with ordinary control flow
for selection. This replaces the earlier proposal for dedicated blocks.

| Expression | Result | Meaning |
|---|---|---|
| `a and b` | `*(A & B)` | Both successes in source order, or the first failure produces `AndFailed`. |
| `a or b` | `*(A \| B)` | First success, or `OrFailed` once all branches fail. |
| `tasks.await(1)` | `[*T]` | First completion, including failure. |
| `tasks.await(1) { it.isSucceeded }` | `[*T]?` | First success, or `none` if impossible. |
| `await task` | `T \| Failure` | Extract the individual outcome. |

Composition creates a handle without waiting for it. Collection selection can
suspend and returns the original resolved handles. Awaiting one of those
handles reuses its outcome immediately.

Use `==` and `!=` for logical identity across aliases, collection extraction and
recovery. Repeating an operation with the same arguments creates a different
identity. Two separately constructed composites also have distinct identities,
even when they share every operand.

```relang
let deadline = timer(30s)
let winner = [task, deadline].await(1)[0]
if winner == deadline {
    return Timeout
}
return try await task
```

Selecting a winner leaves any pending alternative running.
In particular, a failed task can win a first-completion selection before a
timer fires. Only successful outcomes can win an infix `or`.

### 4.3, 4.7 and 4.8. Thresholds, duplicates and ordering

Count distinct logical handles. The default count is the number of distinct
inputs. A negative count or one above that number panics. Zero returns `[]`,
including for an empty collection. Shared descendants do not merge distinct
composites.

Without a predicate, return exactly the requested number of handles. With a
predicate, return an optional list of exactly that size. Omitting the count in
`tasks.await { it.isSucceeded }` requires every distinct task to succeed.
Return `none` as soon
as matches plus pending candidates fall below the threshold. For example, two
failures among five tasks make four successes impossible, even if three tasks
are still pending. A caller can explicitly assert success with `!`.

Order by durable resolution, including resolutions recorded before selection
begins. Break ties in one durable transition by first input position. Preserve
this order across recovery. For the same inputs and predicate with unchanged
captures, each successful smaller selection is a prefix of each larger one.

```relang
// Durable resolution order is c, a, b.
let tasks = [a, a, b, c]
let first = tasks.await(1)    // [c]
let two = tasks.await(2)      // [c, a]
let all = tasks.await()       // [c, a, b]
```

### 4.4–4.6. Explicit cancellation

Neither selection nor composition cancels pending operations automatically.
Use `task.cancel()` or `tasks.cancel()`. Traverse composites recursively,
including resolved composites, and request cancellation of each distinct
pending primitive once. Commit the requests together before advancing.

```relang
let request = primary or backup
let result = await request
request.cancel()    // Can still reach the pending branch.
```

Requests are idempotent and best effort. A shared operand can affect other
compositions when canceled. Composites resolve by their ordinary rules. There
is no `CompositeCanceled` variant. Cancellation cannot reverse an external effect.

Selection and a subsequent `cancel()` are separate durable operations. If a
timer wins, a pending `receive` can still consume a signal before cancellation
takes effect. A committed delivery cannot be undone.

### 4.9. Predicates and purity

Selection predicates are deterministic, pure and non-suspending. They may use
immutable captured data and pure helpers. Exclude mutation of external state,
operation creation, suspension and reads of changing external state. Infer
purity transitively and expose LSP hints. No purity keyword or first-class
function type is required. Purity does not guarantee freedom from panic.

1. Evaluate only resolved handles.
2. Evaluate at most once per logical handle per selection and preserve progress across recovery.
3. Visit in durable resolution order until success or impossibility.
4. Propagate a predicate panic to the execution.

## 5 and 6. Discarding results and owning work

**5.1–5.2.** Allow silent discard of both handles and outcomes, including a
failure returned by an ordinary function. No explicit discard binding is required.

| Statement | Intent |
|---|---|
| `sendEmail(user)` | Start work and discard its handle. |
| `await sendEmail(user)` | Wait and discard the outcome. |
| `try await sendEmail(user)` | Wait and propagate failure. |

**6.1.** Ownership belongs to the execution. Returning from an inline function
does not end its operations. Defer lexical ownership scopes.

**6.2.** The terminal state determines what happens to pending work. No explicit
`detach` modifier, ownership transfer method or new `start` keyword is needed.

| Terminal state | Pending external actions and child executions |
|---|---|
| `Completed` | Allow already created work to continue independently. |
| `Failed`, `Canceled`, `Panicked` | Commit best-effort cancellation requests with the terminal transition. |

Clean up local coordination resources such as timers and pending receives on
closure. Successful completion permits background work to finish without
guaranteeing its success. Late outcomes cannot change the parent's terminal state.

## 7. Awaitable metadata and failure causes

**7.1–7.2.** Every `*T` exposes a unique logical `id` and a creation timestamp
`createdAt`. Both are immutable and survive recovery. The existing
[`resolvedAt()` timestamp](relang-lifecycle-proposal.md#2-read-only-inspection)
can coincide for separate resolutions, so timestamps alone cannot reconstruct
the order in 4.8. An annotation, parameter or extraction from a collection preserves
access. Remove `awaitables()` and its dependence on statically known operand
types. Retain original handles explicitly when individual outcomes matter.
The runtime still tracks composition edges for resolution and cancellation.

**7.3.** A failure carries the evidence available when the composite resolves.

```relang
type AndFailed : Failure {
    meta: FailureMeta
    cause: Failure
}

type OrFailed : Failure {
    meta: FailureMeta
    causes: [Failure]
}
```

`AndFailed` records the first decisive failure. Later sibling failures cannot
change it. `OrFailed` records every branch failure in operand order. Preserve
nesting, including through checkpoints and execution boundaries, without
transferring live handles. For example, if both alternatives of `(a or b) and c`
fail while `c` is pending, the outer `AndFailed.cause` is an `OrFailed` containing
the failures of `a` and `b` in that order.

## 8. Bounded concurrency

**8.1–8.3.** Add a dedicated collection operation `mapAwait`. Its optional
`concurrency` parameter defaults to unbounded. The inline transformation takes
one input of type `T` and produces a handle of type `*U`. The call returns
`[*U]` containing the distinct completed handles in durable resolution order.

```relang
urls.mapAwait { fetch(it) }       // Equivalent to urls.map { fetch(it) }.await()
urls.mapAwait(10) { fetch(it) }   // Limit concurrency and wait for completion.
urls.map { fetch(it) }.await(10)  // Create all handles, then select ten completions.
```

Input positions need not correspond to output positions. Repeated handles
appear only once, so the result may be shorter than the input.

## Open questions

**8.4 — Scheduling.** Should `mapAwait` refill a slot as soon as a handle
resolves or wait for a whole batch? The proposed sliding window would invoke
the transformation in input order, count distinct pending handles, release
capacity on any resolution, avoid speculative invocation and persist scheduling
progress. This proposal awaits a decision.

**8.5 — Unit of concurrency.** Does a pending `primary or backup` count as
one returned handle or up to two pending primitive operations? How should work
created inside a transformation and omitted from its return value count?

**Integration questions.** Resolve these before declaring the revised draft complete.

- Align the existing live-owner dispatch and retry rules in §9 of the canonical
  specification with 6.2. In particular, cover an action committed before
  `Completed` whose first dispatch is still pending when the owner closes.
- Specify the inferred element type for heterogeneous selections such as
  `[task, deadline]` and the spelling of status reads. Predicate examples use
  property syntax while the lifecycle guide currently uses methods.
- Specify how invalid concurrency limits are handled and which effects a
  `mapAwait` transformation may perform. The purity rule in 4.9 applies to
  selection predicates.
