# ReLang v0.1 language design decisions

This record tracks changes since draft `5695d27`. All 74 ADRs are
**User-validated**, including the deferrals in 3c.3 and 11.2. ADR 10.6 revises 3c.2. The
[integration status](#integration-status) maps them to the specification.
The [three remaining questions](#integration-checklist) concern
compensation and the lifecycle of child executions.

The [canonical specification](relang-spec-v0.1-canonique.md), [grammar](ReLangV01.g4)
and [failure model](relang-failures-proposal.md) are authoritative.
The [integration checklist](#integration-checklist) identifies behavior to verify
when applying these decisions.

**Reading the examples.** These illustrate the target design. References to
"the draft" describe the specification before integration. Some use syntax the
interpreter's parser cannot read. Names such as `chargeCustomer` stand for
application functions. Signatures with `T`, `U` and arrows describe built-ins.
Immutable metadata uses fields and status reads use methods (10.4).

## Decisions 1 through 9.3

| Topic | Decision records |
|---|---|
| [1 and 2. Bindings and suspension](#1-and-2-bindings-and-suspension) | [1](#adr-1--make-reassignment-visible) · [2](#adr-2--infer-suspension-across-calls) |
| [3. Failures and panics](#3-failures-and-panics) | [3a](#adr-3a--separate-propagation-from-optional-unwrapping) · [3b](#adr-3b--include-recoverable-failures-in-function-return-types) · [3b.1](#adr-3b1--use-prefix-notation-for-fallible-types) · [3b.2](#adr-3b2--handle-failures-locally-with-catch) · [3b.3](#adr-3b3--propagate-failures-with-catch-return) · [3b.4](#adr-3b4--preserve-early-return-across-wait-and-await) · [3c.1](#adr-3c1--distinguish-an-operation-failure-from-a-local-panic) · [3c.2](#adr-3c2--use-strict-operations-by-default) · [3c.2.1](#adr-3c21--attach-optionality-to-a-specific-operation) · [3c.2.2](#adr-3c22--evaluate-optional-arithmetic-eagerly) · [3c.2.3](#adr-3c23--mark-optional-access-at-the-opening-bracket) · [3c.2.4](#adr-3c24--pair-strict-and-optional-casts) · [3c.2.5](#adr-3c25--keep-panic-implicit-in-v01) · [3c.2.6](#adr-3c26--compose-optional-navigation-steps) · [3c.3](#adr-3c3--defer-repair-after-a-panic) · [3c.4](#adr-3c4--represent-a-child-panic-as-functionpanicked) · [3c.5](#adr-3c5--make-all-four-terminal-states-final-immediately) |
| [4. Coordination](#4-coordination) | [4.1](#adr-41--retain-infix-composition-and-use-ordinary-control-flow-for-selection) · [4.2](#adr-42--select-original-handles-and-compare-logical-identities) · [4.3](#adr-43--guarantee-the-count-or-return-none) · [4.4](#adr-44--separate-selection-from-cancellation) · [4.5](#adr-45--remove-implicit-cancellation-from-compositions) · [4.6](#adr-46--cancel-reachable-primitive-work-through-a-composite) · [4.7](#adr-47--deduplicate-by-logical-identity) · [4.8](#adr-48--preserve-durable-completion-order-and-consistent-prefixes) · [4.9](#adr-49--reevaluate-unaccepted-candidates-on-each-event) · [4.9a](#adr-49a--infer-purity-without-a-function-type-modifier) · [4.10](#adr-410--type-awaitables-by-result-and-source) · [4.11](#adr-411--compose-temporal-selections-with-earliest) · [4.12](#adr-412--select-direct-operands-of-nested-compositions) · [4.13](#adr-413--wait-for-handles-and-await-their-outcomes) |
| [5 and 6. Discarding results and owning work](#5-and-6-discarding-results-and-owning-work) | [5.1](#adr-51--permit-fire-and-forget-calls) · [5.2](#adr-52--permit-silent-discard-of-recoverable-failures) · [6.1](#adr-61--keep-ownership-at-execution-level) · [6.2](#adr-62--let-existing-work-survive-successful-completion) |
| [6. Compensation](#6-compensation) | [6.3](#adr-63--register-compensation-on-the-original-handle) · [6.4](#adr-64--preserve-the-original-failure-when-compensating) · [6.5](#adr-65--compensate-successful-effects-throughout-a-composition) · [6.6](#adr-66--preserve-the-winning-path-when-compensating-losers) · [6.7](#adr-67--compensate-in-parallel-and-sequence-calls-explicitly) · [6.8](#adr-68--resume-compensation-under-its-original-identity) |
| [7. Awaitable metadata and failure causes](#7-awaitable-metadata-and-failure-causes) | [7.1](#adr-71--expose-identity-and-creation-time-on-every-handle) · [7.2](#adr-72--remove-awaitables-from-the-public-interface) · [7.3](#adr-73--preserve-the-causal-structure-of-composite-failures) |
| [8. Collection concurrency](#8-collection-concurrency) | [8.1](#adr-81--preserve-input-positions-for-mapped-requests) · [8.2](#adr-82--limit-dispatch-across-distinct-actions) · [8.3](#adr-83--refill-slots-after-evaluating-the-wait) · [8.4](#adr-84--freeze-dispatch-limits-at-commit) · [8.5](#adr-85--validate-and-combine-dispatch-limits) |
| [9. Sequential collection operations](#9-sequential-collection-operations) | [9.1](#adr-91--allow-ordered-effects-and-suspension-in-map) · [9.1a](#adr-91a--let-return-in-map-exit-the-enclosing-function) · [9.1b](#adr-91b--share-enclosing-bindings-with-inline-map) · [9.2](#adr-92--allow-effects-in-immediate-collection-lambdas) · [9.3](#adr-93--check-effects-through-helpers-and-captured-values) |

**Revisions that affect other records**

- ADR 3b.1 introduces `!T` as shorthand for `T | Failure`. Postfix `!`
  still forces an optional (3a).
- ADR 3b.3 replaces the prefix `try` originally chosen in 3a with
  `catch return`. The two local forms of `catch` in 3b.2 remain available.
- Safe arithmetic and optional casts use a trailing `?`, as in `+?` and `as?`.
  Optional indexing and slicing use `?[`, as in `items?[i]`, `items?[a..b]`
  and `prices?[key]` (3c.2.3, 3c.2.6).
- **R3 closed.** [4.10–4.13](#adr-410--type-awaitables-by-result-and-source)
  let a quorum race a deadline. Prefix `wait` replaces `selected()` and
  returns direct handles. `await` collects outcomes. Both preserve the
  [early return](#adr-3b4--preserve-early-return-across-wait-and-await)
  on a top-level failure. A custom `earliest` predicate can accept
  pending or unsuccessful handles (4.9).
- **R4 closed.** [8.1–8.5](#8-collection-concurrency) separate positional
  results from dispatch. `await customers.map { fetchInvoices(it.id) }.concurrency(3)`
  keeps one outcome per customer while at most three distinct external
  actions are active. Respect every applicable limit. After handling
  the wait and any resumed caller's cancellations, admit the earliest
  created action that fits all its groups.
- [9.1](#adr-91--allow-ordered-effects-and-suspension-in-map) permits
  direct and indirect suspension in `map`. One execution follows one
  control path. External actions created by successive iterations can overlap.
- [9.1a](#adr-91a--let-return-in-map-exit-the-enclosing-function) lets
  `return` and `catch return` exit the nearest enclosing `fn` through
  one or more inline `map` bodies. A named helper has its own return boundary.
- [9.1b](#adr-91b--share-enclosing-bindings-with-inline-map) lets `map`
  reassign enclosing `var` bindings. A `spawn` inside the body queues a
  named call with transferable arguments. The child has its own bindings.
- [9.2](#adr-92--allow-effects-in-immediate-collection-lambdas) extends
  9.1–9.1b to the immediate bodies of `filter`, `find`, `any`, `all`,
  `reduce` and `sortedBy`. Deferred callbacks keep their own restrictions.
- [9.3](#adr-93--check-effects-through-helpers-and-captured-values) keeps
  one resumable continuation per execution. Both deferred callbacks
  must finish without suspending. An `earliest` predicate reads the
  current snapshot. A `compensateWith` handler can queue corrective work
  and returns a handle or a list of handles (6.3–6.4). The compiler
  checks both contracts transitively.
- **R1 closed.** ADRs [2](#adr-2--infer-suspension-across-calls) and
  [4.4](#adr-44--separate-selection-from-cancellation) put event delivery,
  resumption and explicit withdrawal of a pending receive in one transaction
  when the caller cancels before suspending again.
- Decision 6.2 changes the cleanup rule in 3c.5. A successful execution may
  finish while previously created external work continues.
- ADRs [6.3–6.8](#6-compensation) attach compensation to operation
  identities. An explicit call requests cancellation of pending targets
  and compensates successes in parallel. Separate calls express sequence.
  A handler can limit the actions it creates with `concurrency(n)` (6.7,
  8.2–8.5). Limits shared across independent handlers are deferred.
  The handler author chooses which outcomes to report independently.
  A returned `and` keeps its ordinary fail-fast behavior and warrants
  a compiler warning (6.4). Neither `catch return` nor resolution of
  `and` or `or` starts compensation.

## 1 and 2. Bindings and suspension

### ADR 1 — Make reassignment visible

**Status — User-validated.**

**Problem.** In the [draft binding model](relang-variables-proposal.md), a reader
must scan the rest of a function to know whether a `let` binding changes. In a
workflow that suspends, the distinction matters when reconstructing which
operation a name refers to after resume.

**Decision.** Use `let` for an immutable binding and `var` for a reassignable one.
Parameters and loop iteration bindings are immutable. Warn when a `var` is never
reassigned. Keep `const` for compile-time constants.

**Compound assignment.** Allow `+=`, `-=`, `*=`, `/=` and `%=` on the same
mutable identifiers as plain assignment. Keep them statement-only. A read
before the right operand gives the same order as explicit reassignment,
including when a lambda mutates the binding or a call suspends. Preserve
that operand through recovery as specified in [§5.1](relang-spec-v0.1-canonique.md#51-named-functions).

```relang
fn countApproved(reviews: [Review]): Int {
    var count = 0
    for review in reviews {
        if review.approved {
            count += 1
        }
    }
    return count
}
```

**Why.** Keeping mutable `let` would save a keyword but hide the distinction at
the declaration. Requiring `const` for every stable value would conflate a
compile-time constant with a value known only after an action completes.

**Consequence.** In `let payment = chargeCustomer(order)`, the name always
refers to the same operation. The operation can still move from pending to
resolved. Binding immutability alone cannot establish that a predicate is pure
(4.9). A write to an enclosing `var` inside an immediate collection
lambda counts as reassignment of that binding when checking whether
it could be a `let` (9.1b, 9.2).

### ADR 2 — Infer suspension across calls

**Status — User-validated.**

**Problem.** A helper can wait inside another helper. Requiring each caller to
declare `suspend` would make this implementation choice propagate through the
call graph. Requiring `await` on all such calls would also give it two meanings.

**Decision.** Infer the ability to suspend transitively and show it through LSP
hints. An ordinary call can suspend. Infer suspension for both `wait` (handles) and
`await` (outcomes), including through helpers and fallbacks (4.13).
There is no source-level `sync` or `suspend` declaration.

```relang
fn load(url: String): !HttpResponse {
    let request = http.get(url)
    return await request
}

fn status(url: String): !Int {
    let response = load(url) catch return
    return response.status
}
```

**Why.** `http.get` returns a handle. The `!HttpResponse` return type of `load`
describes its possible outcomes (3b.1). The compiler infers separately that
`status` can suspend through `load` even though it has no `await` token.
It also considers a possible wait in a `catch` fallback (3b.2), even though
only a failure takes that path. The early return in 3b.3 adds no wait.
Registering a handler with `compensateWith` leaves the original handle
available immediately. Calls to `compensate` and `compensateLosers` can
suspend and yield their results directly. Consecutive calls therefore
sequence compensation without another `await` (6.7).

**Execution model.** Creating a handle records a command locally. In the example,
`http.get` returns the handle without sending the request. When `await request`
suspends, the runtime commits **all** commands accumulated by the execution
with the continuation of both `load` and `status`. This includes work outside
the awaited expression. Only committed commands can reach a worker, start a
child, arm a timer or register a receive. Successful execution closure also
commits eligible background work (5.1, 6.2).

Each execution follows one sequential control flow and has a single
resumable continuation. A suspension saves all the frames of inline calls
and immediate collection lambdas together (9.1–9.2). No frame can resume
independently. Deferred callbacks run to completion without suspending
(9.3). The runtime can record several pending operations, evaluate open
selections and queue corrections while the caller waits. A spawned child
has its own execution and continuation.

Process one event at a time per execution. Apply its resolutions and, if the
wait is satisfied and the execution can resume, run the continuation until
it suspends again or terminates. Commit consumption, coordination decisions,
new commands, cancellations and the resulting state in one transaction.
Only then can another event be applied, even if both were already queued.
An inline return or an immediately available `wait` or `await` result
lets execution continue in the same transaction. Calling `earliest` or
`concurrency` never suspends. A selection can be decided while collecting
its outcomes still requires a suspension (4.9, 4.13). A dispatch limit
commits with all the commands it covers.
Check the wait and any resumed caller's cancellations before committing
replacement dispatches. A pending wait still permits refill (8.3).
Waiting on a pending selection or suspending inside a helper,
`compensate()` or `compensateLosers()` can end the transaction. The
individual compensation handlers cannot suspend.

**Recovery.** A crash before commit leaves the input event available for
another attempt from the previous checkpoint. After commit, reuse the saved
continuation and operation identities. External delivery follows the
[checkpoint and delivery rules](relang-spec-v0.1-canonique.md#9-checkpoint-and-delivery-rules).

## 3. Failures and panics

### ADR 3a — Separate propagation from optional unwrapping

**Status — User-validated.**

**Problem.** The draft assigns two jobs to `!`. It also gives `await task!` a
special parse so that the operator applies to the awaited result. Reading the
same punctuation requires knowing the operand type and its surrounding syntax.

**Decision.** Use `expr catch return` (3b.3) to return a `Failure` early.
Postfix `!` unwraps an optional and panics on `none`. Remove the special
propagation rule for `await task!`.

```relang
let response = await request catch return
let name = user.name!
```

**Why.** An unavailable service is something a caller can handle. Forcing a
missing name asserts a local invariant. Giving postfix `!` both jobs makes
them easy to confuse. Prefix `!` in a type (3b.1) describes a possible
failure. At the call site, `catch return` passes that failure to the caller
and `catch fallback` (3b.2) supplies a local alternative. Neither operation
retries the request or intercepts a local panic.

**Equivalent control flow.** For a request returning `HttpResponse`, the first
line above behaves like the following expression inside a fallible function.

```relang
let response = match await request {
    f: Failure -> return f
    r: HttpResponse -> r
}
```

### ADR 3b — Include recoverable failures in function return types

**Status — User-validated.**

**Problem.** If the signature promises only `T` while the function can propagate
a failure, callers must discover a second return path outside the type system.

**Decision.** A function that can return a failure has a return type that
admits it, usually `!T` or equivalently `T | Failure` (3b.1). Check or infer
the signature for `catch return` just as for an explicit `return failure`
(3b.3).

```relang
fn loadOrder(url: String): !HttpResponse {
    return await http.get(url)
}

fn wrong(url: String): Int {
    let response = loadOrder(url) catch return  // Rejected. Int excludes Failure.
    return response.status
}

fn loadOrDefault(url: String, default: HttpResponse): HttpResponse {
    return loadOrder(url) catch default
}
```

**Why.** One explicit union supports matching, storing, returning, ignoring
and propagating the same value. An implicit failure channel would make
`loadOrder` appear interchangeable with a helper guaranteed to return a response.

**Boundary.** An inline call passes back the original value. At a root or child
entry point a direct `Failure` commits `Failed`. Returning a record or list
containing a failure as data commits `Completed`. The distinction also determines
what happens to other work under 6.2.

### ADR 3b.1 — Use prefix notation for fallible types

**Status — User-validated.**

**Problem.** Repeating `| Failure` in every fallible signature obscures the
domain type. A shorter spelling must still distinguish a failed lookup from
a successful lookup that found nothing.

**Decision.** In type position, `!T` is syntactic sugar for `T | Failure`.
The explicit union remains valid. Both spellings denote the same type.
Expand the shorthand before applying the usual
[union normalization rules](relang-types-proposal.md#42-union-normalization).
The prefix adds no wrapper, implicit propagation or new runtime state.

```relang
fn displayName(request: *(User?)): !String {
    let result: !User? = await request
    let user: User? = result catch return
    return user?.name ?? "Guest"
}
```

The request can succeed with a user or with `none`. A failure returns early
at `catch return`. A successful absence reaches the fallback. To supply a
local default for failure as well, see 3b.2. If the caller requires a user,
`(await request catch return)!` propagates failure first and panics on `none`.

| Type | Expanded type | Meaning |
|---|---|---|
| `!T?` | `T? \| Failure` | The alternatives are `T`, `None` and `Failure`. |
| `!*T` | `*T \| Failure` | Obtaining the handle can fail. |
| `*!T` | `*(T \| Failure)` | The handle's declared result type includes failure. |
| `[!T]` | `[T \| Failure]` | Each element can be a failure. |
| `![T]` | `[T] \| Failure` | The whole list can be a failure. |
| `!(A & B)` | `(A & B) \| Failure` | The whole product can be a failure. |

An ordinary `*T` already yields `!T` when awaited (4.2). Awaiting `*!T`
also yields `!T` because duplicate alternatives collapse. Given
`start(): !*User`, write `let request = start() catch return` to obtain the
handle, then `let user = await request catch return` to obtain the user.
When the handle itself is unneeded, `await start() catch return` covers
both failure points (4.13).

**Why.** Postfix `T!` would resemble the forced unwrap `value!` and put two
suffixes together in `T?!`. Prefix notation keeps the domain type visible in
`*User` → `!User` → `User` as the caller applies `await` and then `catch return`.
Keeping `T?` for absence preserves its connection to `?.`, `??` and `as?`.

**Consequence.** The same rules for matching, transfer and execution
boundaries apply to both spellings. Returning a failure from an entry point
of type `![T]` commits `Failed`. Returning a list of type `[!T]` commits
`Completed` even when an element is a failure (3b).

### ADR 3b.2 — Handle failures locally with catch

**Status — User-validated.**

**Problem.** A caller wants a guest profile if a lookup fails. A `match`
must also spell out the success arm just to pass the profile through.
`catch return` (3b.3) would exit the function before it could supply a default.

**Decision.** Provide two forms for local recovery. Evaluate the left operand once.
If its value is a top-level `Failure`, evaluate the fallback. Otherwise
yield the value unchanged and skip the fallback entirely. A local panic
bypasses both forms. `catch` binds more loosely than both `wait` and `await` (3b.4).

| Form | On failure |
|---|---|
| `expr catch fallback` | Evaluate the fallback expression. |
| `expr catch { failure -> ... }` | Bind the original failure to the given name and evaluate the handler block. |

```relang
let profile = await fetchProfile(id) catch guestProfile()
```

For `fetchProfile(id): *Profile` and `guestProfile(): Profile`, this has
the same meaning and type as the following `match`.

```relang
let profile = match await fetchProfile(id) {
    p: Profile -> p
    f: Failure -> guestProfile()
}
```

Use the block form to inspect the cause or recover selectively. Here only
a timeout uses the cache. The function returns any other failure unchanged.

```relang
fn loadProfile(id: String): !Profile {
    let profile = await fetchProfile(id) catch { failure ->
        if failure is not ActionTimedOut {
            return failure
        }
        cachedProfile(id)
    }
    return profile
}
```

The handler binds the original `Failure` to an immutable local name,
preserving its identity, metadata and causes. Like a `match` arm, the block
yields its final expression. An explicit `return` exits the enclosing
function, including when the handler runs inside an immediate collection
lambda (9.1a, 9.2). A fallback can supply a value for the current
invocation, such as `false` for a failed eligibility check in `filter`.
For example, `catch { f -> return booking.compensate(f) }` waits for the
requested corrections and returns the resulting failure (6.4). Omitting
`return` here would yield that failure to the surrounding expression.

**Types.** Require the left type to admit a top-level failure. Combine its
success alternatives with the fallback's result using the same rules as
`match`. For `!T`, a fallback of type `T` yields `T`. A fallback of type
`!T` leaves the result fallible. A failure from the fallback passes to
the next `catch` in a chain without re-entering the same handler.

```relang
let profile = await fetchProfile(id)
    catch await fetchBackup(id)
    catch guestProfile()
```

```relang
let name = (findName(id) catch "Unavailable") ?? "Guest"
```

For `findName(id): !String?`, a failure gives `"Unavailable"`. A successful
`none` passes through `catch` and selects `"Guest"` at `??`. A present name
passes through both. A list of type `[!T]` has no top-level failure to handle.

**Why.** `catch` names the branch taken on failure. `else` could also
suggest absence, and another punctuation operator would be easy
to confuse with `??` or postfix `!`. Keep `match` when the success path needs
its own logic or the caller wants exhaustive dispatch.

**Recovery.** Either fallback may suspend where the enclosing code permits
it. Preserve the selected branch, any live failure binding and the partial
evaluation at each checkpoint. Resume a committed fallback request under
its existing identity. A pending operation in `Suspended(OutcomeUnknown)`
has supplied no failure and cannot trigger the fallback.

### ADR 3b.3 — Propagate failures with catch return

**Status — User-validated.**

**Problem.** The prefix `try` originally chosen in 3a left the consequence
of failure unclear. Does the function return, panic or continue? Switching
from propagation to a fallback also required editing both ends of a call.

**Decision.** Replace `try expr` with `expr catch return`. This third form
of `catch` is shorthand for `expr catch { f -> return f }`. Evaluate `expr`
once. A top-level `Failure` returns immediately from the enclosing function
with its identity, metadata and causes intact. Every other value, including
`none`, continues unchanged. A local panic bypasses all three forms.

```relang
fn profileName(id: String): !String {
    let profile: Profile = await fetchProfile(id) catch return
    return profile.name
}
```

**Choosing a form.** Assume `fetchProfile(id): *Profile`, a parameter
`default: Profile` and helpers `guestProfile()` and `recover(f)` returning
`Profile`. Each row is an alternative at the same call site.

| Expression | Type if execution continues | On failure |
|---|---|---|
| `await fetchProfile(id)` | `!Profile` | Keep the failure as a value. |
| `await fetchProfile(id) catch default` | `Profile` | Use the supplied profile. |
| `await fetchProfile(id) catch guestProfile()` | `Profile` | Build a guest profile on demand. |
| `await fetchProfile(id) catch none` | `Profile?` | Continue with absence. |
| `await fetchProfile(id) catch { f -> recover(f) }` | `Profile` | Choose a profile using the failure. |
| `await fetchProfile(id) catch return` | `Profile` | Return the original failure to the caller. |

`default` is an ordinary identifier. Its value was supplied before the
lookup. The fallback expression is lazy, so `catch guestProfile()` can
defer the work of building it. The literal `none` is also an ordinary
fallback. On a `!Profile?` result, `catch none` deliberately makes a
failed lookup indistinguishable from a successful lookup with no profile.

**Types and control flow.** Remove the top-level failure alternatives from
the normalized operand type. The returning branch contributes no value, so
`!Profile` yields `Profile` and `!Profile?` yields `Profile?`. Reject
`catch return` if the operand cannot fail, if the function cannot return
that failure (3b), or if an explicit return is forbidden in that context.
Inside an immediate collection lambda, check the failure against the
enclosing `fn`. Only the continuing branch supplies a value for that
invocation, such as a `Bool` in `find` or the next accumulator in
`reduce` (9.1a, 9.2).
To forward the entire outcome, simply write `return await fetchProfile(id)`.

```relang
let profile = await fetchProfile(id)
    catch await fetchBackup(id)
    catch return
```

A successful primary skips the backup. If both calls fail, the function
returns the backup's failure. As in 3b.2, resume a suspended backup with
its existing identity. The early return follows ordinary ownership and
terminal rules (6.1–6.2). Even with registered handlers, `catch return`
forwards the failure without compensating earlier effects (6.3).

**Why.** The longer spelling puts the response to failure in one place.
Changing `catch return` to `catch default` keeps the operation intact.
Keeping `try` as an alias would give propagation two spellings. A handler
block remains useful when the caller needs to inspect or log the failure
before returning it.

### ADR 3b.4 — Preserve early return across wait and await

**Status — User-validated.**

**Problem.** A caller choosing between providers may need to know which
request won before using its data. Moving the failure check to this earlier
point must still propagate a total failure to the caller.

**Decision.** Apply 3b.3 to the result of either prefix.
In `wait x catch return` the continuing value is the selection.
In `await x catch return` it is the outcome with its top-level failure
alternatives removed. In both cases the handler means exactly `catch { f -> return f }`. It exits the
nearest lexically enclosing `fn`, including through immediate collection
lambdas (9.1a, 9.2). The caller receives the same failure with its identity,
metadata and complete cause tree. There is no implicit outcome extraction,
cancellation, compensation or further suspension in the handler.

```relang program
fn profileName(id: String): !String {
    let primary = fetchPrimary(id)
    let backup = fetchBackup(id)
    let race = primary or backup
    let provider = wait race catch return
    if provider == backup {
        recordFallback(id)
    }
    let profile = await provider catch return
    return profile.name
}
```

If both providers fail, the first `catch return` returns the race's
`OrFailed` immediately. Neither `recordFallback` nor the second observation
runs. With a winner, `provider` is the original handle. The second check
handles the static `!Profile` type of `await provider`. The recorded
success is already available. When only data matters, the two observations
reduce to `let profile = await race catch return`.

**Keeping failure as a value.** The caller can also defer propagation.

```relang statements
let candidate = wait race
let profile = await candidate catch return
return profile.name
```

If `candidate` is a failure, `await` passes it through unchanged (4.13).
Only `catch return` exits the function. A local `catch none` instead
maps that failure to absence. A successful `none` from an impossible
threshold and a list containing a failed item both bypass `catch`.
To propagate an individual failure, apply `catch return` to that item.

```relang statements
let chosen = tasks.earliest(2) { it.isResolved() }
let outcomes = await chosen catch return
if outcomes != none {
    let first = outcomes![0] catch return
    let second = outcomes![1] catch return
    useBoth(first, second)
}
```

If A fails first and B then succeeds, `outcomes` holds `[failureA, valueB]`.
The check at index zero exits the function with A's original failure.
The rules for panics, return types and forbidden returns still apply.

### ADR 3c.1 — Distinguish an operation failure from a local panic

**Status — User-validated.**

**Problem.** A rejected payment, a payment service timeout and division by zero
in the workflow demand different responses. Representing all three as ordinary
`Failure` values would let an unrelated recovery path hide a programming error.

**Decision.** Only the runtime constructs failure variants for unsuccessful
orchestrated operations. Remove `ValueFailed`. A local invariant violation
panics the current execution. A business refusal remains a successful domain
value when the operation fulfilled its contract.

| Event | What the workflow observes |
|---|---|
| A provider returns a valid declined-payment decision | An ordinary domain value |
| The provider cannot complete the operation | A runtime failure such as `ActionTimedOut` |
| A workflow divides an integer by zero | A panic in this execution |
| A child execution panics | A failed child operation at the parent boundary, as in 3c.4 |

**Why.** The execution boundary gives a usable definition of "remote". An
inline helper shares its caller's fate. A spawned child can fail independently,
even on the same machine. Internal delivery uncertainty belongs to the runtime's
[reconciliation protocol](relang-spec-v0.1-canonique.md#92-recovery-by-operation).
An uncertain charge cannot be treated as a definitive refusal or failure.
A valid decline passes through `catch` as domain data. The workflow can
explicitly release earlier reservations with `stock.compensate()` before
returning a decline. Only register a refund for a confirmed charge (6.3).
A local panic terminates the execution even inside a fallback or a
compensation handler.

### ADR 3c.2 — Use strict operations by default

**Status — User-validated.**

**Revision.** The integer, time and JSON rules below incorporate ADR 10.6.

**Problem.** Should every potentially invalid primitive force the programmer
to handle an optional result or declare `Failure`?

**Decision.** Keep ordinary operators strict. Invalid runtime inputs panic.
Provide specific optional forms where absence is useful. Reject statically
invalid programs before execution.

| Case | Strict behavior | Optional example |
|---|---|---|
| Inserting infinity or NaN into `Json` | Panic before dispatch | No optional insertion form |
| Time arithmetic outside the signed millisecond range or duration division by zero | Panic | `t +? d`, `d /? n` |
| Zero integer divisor for division or remainder | Panic | `total /? count`, `total %? count` |
| Invalid list index or slice | Panic | `items?[i]`, `items?[1..10]` |
| Failed supported runtime cast | Panic | `payload as? User` |
| Forced unwrap of `none` | Panic | Keep the optional or use `value ?? fallback` |

**Why.** Returning optionals everywhere would force a proof or unwrap even for
an index guaranteed by the surrounding loop. Turning arithmetic errors into
recoverable operation failures would undo 3c.1. Programmers can choose the
optional form at the point where invalid input is expected.

**Boundaries.** Integer arithmetic is exact across machine boundaries.
[Resource limits](relang-spec-v0.1-canonique.md#integer-resource-limits) belong to the host. Floating-point arithmetic retains IEEE 754 behavior. A missing map key
already yields an optional value. These rules do not turn every lookup into a
strict list index. A dispatch limit also has a strict precondition.
`tasks.concurrency(0)` panics even on an empty list (8.5).
`tasks.earliest(0)` asks for zero successes and resolves with `[]` (4.11).
Duplicate registration (6.3) and calling `compensateLosers()` outside
a decided race (6.6) violate local preconditions. Reject provable
violations statically and panic on violations discovered at runtime.

### ADR 3c.2.1 — Attach optionality to a specific operation

**Status — User-validated.**

**Problem.** In `(a / b)?`, would `?` also turn an arbitrary panic inside `a` or
`b` into `none`? Extending that interpretation to `compute()?` would introduce a
general panic handler.

**Decision.** Mark the primitive operator itself. The final arithmetic spellings
are `+?`, `-?`, `*?`, `/?`, `%?` and unary `-?`.

```relang
let total = price *? quantity
let ratio = amount /? count
let delta = -? balance
```

**Why.** The type suffix `T?` says a result can be absent. An operator marked
with `?` produces precisely that kind of result. The marker has a narrow scope.
In `amount /? computeCount()`, a returned zero yields `none` for integer division.
A panic inside `computeCount()` still terminates the execution.

### ADR 3c.2.2 — Evaluate optional arithmetic eagerly

**Status — User-validated.**

**Problem.** With an absent left operand, skipping the right side can silently
change which operations start or which functions suspend.

**Decision.** Safe arithmetic and casts accept optional
operands. Evaluate operands once from left to right, including after an earlier
operand evaluates to `none`. Absence or an undefined primitive result yields
`none`. Ordinary failure propagation and panic still apply during evaluation.

```relang
let amount: Int? = none
let ratio = amount /? readCount()
```

**Why.** Requiring manual unwrapping defeats the purpose of optional arithmetic.
Short-circuiting on absence would make arithmetic a control-flow construct.
Here `readCount()` runs even when `amount` is absent. If it returns normally,
`ratio` is `none`. If it suspends, the saved evaluation includes the left operand.
The earlier rule also evaluated selectors on absent collections. Navigation
now skips them (3c.2.6). The rules for `??` and `?.` are unchanged.

### ADR 3c.2.3 — Mark optional access at the opening bracket

**Status — User-validated.**

**Problem.** The former suffix in `(items[i]?)?.name` required parentheses
to distinguish optional indexing from optional member access. A marker
inside the brackets, as in `items[i?]`, would appear to modify only the index.

**Decision.** Treat indexing and slicing as navigation. Write `?[` to mark
the access at its start, just as `?.` marks member access. Keep the suffix
on computations such as `*?`, `/?` and `as?`. There is no general postfix `?`.

```relang statements
let items = [10, 20, 30]
let last = items?[-1]       // 30
let missing = items?[3]     // none
let subset = items?[1..10]  // none
```

**Revision.** The first design grouped `items?[i]` with `?+`. A later
revision grouped `items[i]?` with `+?` for uniform suffixes. The current
decision groups access operations by their shared receiver check (3c.2.6).
See 14.1 for migration of effectful selectors.

### ADR 3c.2.4 — Pair strict and optional casts

**Status — User-validated.**

**Problem.** With `as`, `as?` and `as!`, conversion could implicitly turn a
local mismatch into an operation failure.

**Decision.** Use `as` when a supported conversion must succeed and `as?` when
a mismatch should yield `none`. Remove `as!`. Reject a statically impossible
cast even if it uses the optional form.

```relang
let user = data as? User
let required = data as User
```

**Why.** The two spellings state the caller's expectation. The earlier `?as`
became `as?` along with the other optional operators. The type prefix in
`!User` (3b.1) describes a union and cannot turn a mismatch into a failure.
Numeric conversions are always explicit (10.2).
A failed optional conversion loses the reason for rejection. Detailed decoding
diagnostics would need a separate API. ADR 10.5 defines the v0.1 diagnostics.

### ADR 3c.2.5 — Keep panic implicit in v0.1

**Status — User-validated.**

**Problem.** A user-callable `panic()` or assertion primitive would offer a
convenient escape from ordinary business control flow, including inside
functions whose return types promise a domain decision.

**Decision.** Leave explicit panic and assertion primitives out of v0.1.
Strict operators and forced unwraps can already express local preconditions.
The `catch` forms in 3b.2–3b.3 handle failure values only. There is no
special `catch panic` form. Propagating a failure leaves it recoverable
by the caller. An invalid strict operation still panics locally.

**Example.** A review that legitimately lacks enough approvals can return
`none`. A caller with an independent guarantee can use
`(await reviews.earliest(2) { it.value()?.approved ?? false } catch return)!`.
A violation of that guarantee panics in the caller. The selection itself
retains its ordinary contract.

### ADR 3c.2.6 — Compose optional navigation steps

**Status — User-validated.**

**Problem.** An index, key or bound can start external work or suspend.
The caller needs to know whether that work runs when the collection is absent.

**Decision.** Evaluate each receiver once. On `none`, `?.` and `?[` yield
`none` without evaluating that step's arguments or selectors. Type-check
skipped expressions as usual. On a present receiver, evaluate supplied
selectors once from left to right. An absent lower bound still allows the
upper expression to run. A panic or early return stops evaluation as usual.

```relang statements
let name = items[i]?.name       // An invalid index panics
let safe = items?[i]?.name      // An invalid index yields none
let cell = matrix?[row]?[col]   // An absent row skips the column lookup
```

**Consequences.** A list index or slice outside the list yields `none` under
`?[`. For maps, both spellings yield `none` for a missing key. Only `m?[k]`
accepts an absent map or key. Optional navigation never catches a panic in
a selector. A skipped selector issues no command and creates no suspension.
At a suspension preserve the receiver, earlier bounds and the position in
the active selector. Resume there without repeating committed work.

### ADR 3c.3 — Defer repair after a panic

**Status — User-validated deferral.**

A v0.1 panic commits a durable `Panicked` record with
no automatic retry. The deferred question is whether a future version can
repair that execution using changed code.

**Why.** Suppose a workflow charges an account and then panics calculating a
receipt. Repeating the same calculation with the same inputs can reproduce
the panic. Restarting from the beginning with a fix risks charging twice.
Resuming at the calculation with a new binary requires a way to interpret the
old frames and preserve the original operation identities.

**Consequence.** Ordinary `resume` leaves a panicked execution closed.
Retain the current
[version checks](relang-spec-v0.1-canonique.md#34-code-and-snapshot-compatibility)
and keep ordinary resume separate from any future repair protocol.

### ADR 3c.4 — Represent a child panic as FunctionPanicked

**Status — User-validated.**

**Problem.** Why should a panic become a failure at all? It depends on whose
operation failed. The child has violated its own invariant. The parent has
asked a separate execution to perform work and received no successful value.

```relang
let inlineResult = calculate(invoice)       // A panic terminates this execution.
```

```relang
let child = spawn calculate(invoice)
let result = await child                   // Can yield FunctionPanicked.
```

**Decision.** When a child panic resolves a pending spawn handle, give the
parent a runtime-created `FunctionPanicked` failure. The child stays `Panicked`.
The parent can recover with `await child catch fallback` or propagate
`FunctionPanicked` with `await child catch return`. In the latter case a
parent entry point commits `Failed`. The same panic during an inline call
never produces a value for `catch`.

```relang
type FunctionPanicked {
    meta: FailureMeta
    functionName: String
    childExecutionId: String
    panicId: String
}
```

**Why.** Panicking the parent would remove its ability to choose a fallback.
Using `FunctionFailed.cause` would require inventing a child `Failure` for an
execution that panicked. The dedicated variant identifies the panic record
without exposing a locally catchable panic.

**Boundary case.** If the parent handle already timed out, retain the timeout.
The child's later panic remains observable on the child and cannot replace
the committed parent result.

### ADR 3c.5 — Make all four terminal states final immediately

**Status — User-validated.**

**Problem.** A provider may have performed an operation before the runtime
learns the result. Waiting for all external work to settle could keep the
workflow open indefinitely. Declaring a canceled request harmless could allow
the same charge to be issued again.

**Decision.** Serialize competing terminal transitions. Commit one immutable
outcome, `Completed`, `Failed`, `Canceled` or `Panicked`. Record any required
cancellation requests with that transition. Continue reconciling outstanding
evidence without running closed workflow code. Closure never invokes a
registered compensation or dispatches uncommitted intent. An explicit
compensation runs while the execution is live (6.8).

**Example.** A charge has an unknown outcome when the deadline wins. While
the execution is live, persist the timer win and keep workflow code suspended
for reconciliation. The timer proves nothing about the charge. If the host
cancels the execution, commit `Canceled` immediately. A subsequent receipt
can establish that the account was charged without reopening the workflow.
If the timer beat a pending receive while reconciliation blocked the caller,
keep later signals queued until the caller can resume and withdraw the
receive (4.4) or the execution closes.

**Revision.** The original choice also requested cancellation on every terminal
path. ADR 6.2 replaces that part for `Completed`. The terminal result remains
final even when earlier work continues.

## 4. Coordination

### ADR 4.1 — Retain infix composition and use ordinary control flow for selection

**Status — User-validated.**

**Problem.** A workflow may need to construct a graph of operations, wait for
one event, or run a different handler for each event. A single `select` block
would cover branching but would be awkward to use as an operand of a larger
composition.

**Decision.** Keep infix `and` and `or`. Both evaluate their operands and
produce a new handle without waiting for the result. `earliest` also
produces a handle. Branch on the identity returned by `wait` and use
`await` for the data. For primitive operands the types are as follows
(4.10–4.13).

| Expression | Type | Resolution |
|---|---|---|
| `a and b` | `Awaitable<A & B, *A & *B>` | Both successes in source order, or the first failure produces `AndFailed`. |
| `a or b` | `Awaitable<A \| B, *A \| *B>` | First success, or `OrFailed` when every operand fails. |

```relang statements
let user = primaryUser or backupUser
let stock = primaryStock or backupStock
let order = user and stock
let deadline = timer(30s)
let race = order or deadline
let winner = wait race catch return
if winner == deadline {
    return Timeout
}
let (customer & inventory) = await order catch return
return prepare(customer, inventory)
```

The second observation reuses the successful order and its precise type.
A failed order alone leaves the timer in contention. Both `or` and
`earliest(1)` wait for a success while one remains possible (4.2).

**Alternatives.** Handler blocks such as
`or { result = await a -> handleA(result) ... }` and a corresponding `and`
block duplicate branching already available through `if` and `match`.
Infix composition keeps typed heterogeneous products and lets the caller
race a whole subgraph against a timer.

**Sequential fallback.** Compare these two alternatives. The race starts
both operations. The fallback starts the backup only after the primary fails.

```relang
let raced = await (primary(id) or backup(id))
let sequential = await primary(id) catch await backup(id)
```

If both providers fail, the race yields `OrFailed` with both causes (7.3).
The sequential expression yields the backup's failure. If the backup handle
already exists, `catch await backupHandle` delays only its observation.
Keep the composite handle when the caller may need to compensate its
branches. A single winning value cannot identify every effect (6.5–6.6).

### ADR 4.2 — Select original handles and compare logical identities

**Status — User-validated.**

**Problem.** Both `primary` and `backup` can return identical data. Extracting a
value immediately discards which operation supplied it. By the time the
caller inspects the handles, both may have succeeded.

**Decision.** Prefix `await` always yields outcomes. For `task: *T` it
yields `!T` (3b.1). For a list it preserves all input positions (4.11).
Prefix `wait` identifies the original winning operand (4.12–4.13).

```relang statements
let race = primary or backup
let winner = wait race catch return
let value = await winner catch return
if winner == primary {
    return handlePrimary(value)
}
return handleBackup(value)
```

| Event sequence | `await (a or b)` | `await [a, b].earliest(1) catch return` |
|---|---|---|
| A succeeds first | A's value | `[valueA]` |
| A fails, then B succeeds | B's value | `[valueB]` |
| Both fail, A first | `OrFailed` | `none` |

Both operations choose the first success. A race returns its value or
preserves the causes of total failure (7.3). A selection returns a list
or reports that the requested count is unreachable (4.3). The `wait` results
for a B win are `b` and `[b]`, respectively. A failure by A alone decides
neither wait.

**Alternatives.** `xor` suggests exclusivity and `or(true)` hides which
policy the flag selects. `onFirstSuccess` and `onFirstComplete` cover
one result each. A count and predicate also handle two successes out
of four. The caller can inspect the resulting handle directly, without
a separate `QuorumResult` wrapper.

**Identity.** Use `==` and `!=` across aliases, collection extraction and
recovery. Persist the operation identity independently of the object in memory.

```relang
let a = fetchUser(42)
let b = fetchUser(42)
let c = a
a == c    // true, also after recovery
a == b    // false, even if both users compare equal

let x = a or b
let y = a or b
x != y    // true, the compositions were created separately
```

The caller can distinguish the winner without supplying an identifier or
wrapper record. The result of `await (a or b)` alone still cannot
identify a branch when both produce the same value.

### ADR 4.3 — Guarantee the count or return none

**Status — User-validated.**

**Problem.** Five reviews may all complete successfully as operations while
only three approve. A workflow waiting for four approvals needs to distinguish
an impossible business condition from an invalid request.

**Decision.** Require exactly `count` distinct matches in every form
of `earliest`. Omit the count to require all distinct inputs. Without a
predicate, count successes. With a predicate, count the first acceptance
of each handle, regardless of its state (4.9).

```relang statements
let all = tasks.earliest()
let first = tasks.earliest(1)
let successes = tasks.earliest(4)
let unanimous = reviews.earliest { it.value()?.approved ?? false }
```

Resolve as soon as the count is met. Without a predicate, return `none`
as soon as successes plus pending candidates fall below the count.
For `earliest()`, the first failed input makes the target impossible.
With a predicate, a false result is provisional. Return `none` only
after the last pass with all inputs resolved and too few acceptances.
A decline alone cannot end `unanimous` while another review is pending.

**Worked case.** For `successes` above, each pending task can contribute
at most one more success.

| Recorded event | Matches | Pending | Maximum possible matches | Decision |
|---|---:|---:|---:|---|
| Five distinct inputs | 0 | 5 | 5 | Wait |
| A succeeds | 1 | 4 | 5 | Wait |
| B fails | 1 | 3 | 4 | Wait |
| C succeeds | 2 | 2 | 4 | Wait |
| D fails | 2 | 1 | 3 | Resolve successfully with `none` immediately |

E remains pending. Even a later success cannot change the recorded decision.
Both `await successes` and `wait successes` give `none`. The handle
itself succeeded, so `successes.hasSucceeded()` is true. The caller can
inspect the original handles without waiting for E.

```relang statements
let values = await successes catch return
if values == none {
    let failures = tasks.filter { it.hasFailed() }
    let completed = tasks.filter { it.hasSucceeded() }
    reportInsufficientResults(failures, completed)
}
```

**Why no partial list?** Returning the two matches above would require
every caller to check the length before acting. A partial list at the
decision could also omit E forever. Waiting for all possible matches
would delay a known decision, possibly indefinitely. Use the original
handles for a current view or `await tasks` for a complete one. A new
`ThresholdUnreachable` failure or a panic would classify a legitimate
lack of approvals as an execution problem.

**Limits.** A negative count or a count above the distinct input size violates
the call contract and panics. Zero resolves to `[]` even on empty input. A caller
that can prove success independently may force the result with
`(await successes catch return)!`.

### ADR 4.4 — Separate selection from cancellation

**Status — User-validated.**

**Problem.** Automatic cleanup suits a race between redundant requests. It
breaks progressive processing, where the caller still needs the remaining tasks.

```relang statements
let preview = await tasks.earliest(1) catch return
if preview != none {
    let item = preview![0] catch return
    displayPreview(item)
}
let complete = await tasks
displayResults(complete)
```

**Decision.** Selection preserves queued and active work on both success
and impossibility. Use `task.cancel()` or `tasks.cancel()` explicitly. A resolved
primitive keeps its result.

**R1 closed — explicit withdrawal before the next suspension.** A dispatcher
can wait for a driver for each of two orders. The express customer may cancel
while the standard order still needs a driver.

```relang statements
let expressDriver = receive<DriverAvailable>()
let standardDriver = receive<DriverAvailable>()
let cancellation = receive<ExpressCanceled>()
let standard = standardDriver or timer(10m)

let first = await (expressDriver or cancellation) catch return
if first is ExpressCanceled {
    expressDriver.cancel()
} else {
    cancellation.cancel()
}
let second = await standard catch return
```

Suppose the runtime processes `ExpressCanceled` first and Alice's
`DriverAvailable` second. Both events can already be in the inbox.

| Transaction | What commits |
|---|---|
| First `await` | Register all three receives and the timer together. Save the wait for the express race. |
| `ExpressCanceled` | Consume the cancellation, resolve the race, run the branch, withdraw `expressDriver` and save the wait for `standard`. |
| `DriverAvailable` | Deliver Alice to `standardDriver`, the oldest eligible receive on that channel. |

A crash between the race decision and `expressDriver.cancel()` rolls back
the whole second transaction. Recovery processes the cancellation again
before matching Alice. A crash after commit restores the withdrawal. The
same rule applies to `let first = wait waits.earliest(1) catch return`
followed by `waits.cancel()`. Both prefixes use the same transaction rule. No `cancelRemaining` option or new race operator is needed.

The dispatcher can also name the express race and cancel through its
resolved handle (4.6). This is safe here because neither express operand
is shared with the standard order.

```relang statements
let express = expressDriver or cancellation
let first = await express catch return
express.cancel()
let second = await standard catch return
```

This ordering also applies to a free dispatch slot. If a selection wakes
the caller and it immediately calls `tasks.cancel()`, no waiting action
from that list can take the slot first (8.3).

**Limit.** The guarantee applies when the decision wakes the caller. A race
can also resolve while the caller waits for unrelated work. If the caller
is waiting elsewhere or suspends again before canceling, the receive
remains eligible and can consume the next signal. Cancellation
cannot undo a [committed delivery](relang-signals-proposal.md#3-delivery-order-and-recovery).
Keep the original handle when the next step still needs that message.

### ADR 4.5 — Remove implicit cancellation from compositions

**Status — User-validated.**

**Problem.** Automatic cancellation on `or` success or `and` failure can break
another expression sharing an operand.

```relang
let a = fetchPrimaryUser()
let b = fetchBackupUser()
let c = fetchPermissions()
let user = a or b
let context = b and c
```

**Decision.** If `a` succeeds, `user` resolves and `b` may still satisfy
`context`. If `c` fails, `context` resolves to `AndFailed` and `b` can still
win `user`. Likewise, `[a, b].earliest(1)` can resolve while `b` is pending.
None of these decisions requests cancellation or compensation.
An action waiting for a concurrency slot remains eligible even if another
branch has already won (8.2–8.3).
When a decision wakes the caller, it can explicitly withdraw a pending
receive before the next event is processed (4.4).
Once A wins, if `b` has a handler, `user.compensateLosers()` can affect `context`
by requesting cancellation of a pending `b` or reversing a successful one.
It protects only the winning path of `user` (6.6).

**Why.** Composition expresses dependencies. An expression cannot infer
exclusive ownership from a reference. Automatic cancellation could save
resources in a private race, but the same expression would become unsafe when a
handle is reused elsewhere. The cost of this choice is that redundant work may
run to completion unless explicitly canceled. Closure follows 6.2 independently.

### ADR 4.6 — Cancel reachable primitive work through a composite

**Status — User-validated.**

**Problem.** A successful composite can still have pending descendants. A
programmer should be able to stop redundant work without retaining each leaf.

```relang
let user = primaryUser or backupUser
let stock = primaryStock or backupStock
let order = user and stock
let result = await order
order.cancel()
```

**Decision.** Traverse the entire graph, including resolved composites
and every input to `earliest`, even after a threshold becomes impossible.
Record one cancellation request per distinct pending primitive. Commit the
requests together with the continuation (2). A pending local receive is
withdrawn before the next match (4.4). Remove a waiting action from
its dispatch queue before filling any slot (8.3). Cancellation of work
already sent remains best effort. Repetition is idempotent. Shared operands may affect other
consumers, as in 4.5.

**Alternatives.** Canceling only the composite would leave its work running.
Forcing both the composite and its leaves into a canceled state would require
a new terminal failure and could hide a real success. Prohibiting cancellation
on composites would require static knowledge of the origin of every `*T`.
Keeping ordinary resolution rules avoids all three problems.

| After `(a or b).cancel()` | Observable result |
|---|---|
| Both primitive cancellations take effect | `OrFailed` with both cancellation causes |
| A succeeds before cancellation reaches it | A can still win |
| B had already won before the call | B stays the winner. A still receives a request if pending. |

There is no `CompositeCanceled` variant. A durable cancellation request
cannot reverse an external effect. Delivery uncertainty still requires
reconciliation. `group.compensate()` requests cancellation only for pending
targets with handlers and also reverses their confirmed effects, including
successes that raced with cancellation (6.5).

### ADR 4.7 — Deduplicate by logical identity

**Status — User-validated.**

**Problem.** In `[alice, alice, bob]`, two slots refer to the same approval.
Counting occurrences could satisfy a two-person threshold with one response.

**Decision.** For `earliest`, count each logical handle once, retaining its
first position for tie-breaking. Ordinary lists, `map` and positional
`await` preserve repeated positions. A dispatch group counts each distinct
reachable action once, even through different composites (8.2). The
same action can occupy one slot in each of several groups (8.5).
Compensation also uses logical identity, including across overlapping graphs and repeated calls (6.8).

```relang
let reviews = [alice, alice, bob]
let both = reviews.earliest(2) { it.value()?.approved ?? false }
let temporal = await reviews.earliest() catch return  // Two successes or none
let positional = await reviews                       // Three outcomes
reviews.earliest(3)                                  // Panic at construction
```

**Why.** Rejecting duplicates outright would require defensive deduplication
whenever two collections overlap. Logical identity already supplies the key.
Two separate requests with identical arguments still count twice. Likewise
`x = a or b` and `y = a or c` are distinct composites even if `a` resolves
both. Applications requiring distinct reviewers must also enforce distinct
business identities.

### ADR 4.8 — Preserve durable completion order and consistent prefixes

**Status — User-validated.**

**Problem.** With inputs `[a, b, c]` succeeding in order C, A, B, the first two
could be returned as `[a, c]` in input order or `[c, a]` in completion order.

**Decision.** Without a predicate use durable resolution order, including
for handles already resolved at the time of the call. With a predicate use
the first pass on which each candidate qualifies (4.9). For a shared durable transition, break ties
by first input position. Preserve the order across checkpoint and recovery.
An action's creation ordinal determines admission among eligible actions
(8.5). A later admission can still resolve first and win a selection.

```relang statements
let tasks = [a, a, b, c]
let first = tasks.earliest(1)
let two = tasks.earliest(2)
let all = tasks.earliest()
let oneValue = await first catch return    // [valueC]
let twoValues = await two catch return     // [valueC, valueA]
let values = await all catch return        // [valueC, valueA, valueB]
let sources = wait all catch return        // [c, a, b] on success of all three
let byPosition = await tasks               // [valueA, valueA, valueB, valueC]
```

**Why.** For identical inputs and the same history of observations,
if both thresholds are met, the smaller value and source lists are prefixes of the larger
ones. A larger threshold can instead become impossible and yield `none`.
For example, if B fails before C and A succeed, `all` immediately decides
`none` and `two` can still select `[c, a]`. Sorting each subset by
input position could move C behind A as the threshold grows. Returning input
order only for `earliest()` would make it disagree with an explicit full count.

**Recovery.** The [resolution timestamp](relang-lifecycle-proposal.md#2-read-only-inspection)
is useful for diagnostics. Two separate transitions can share the same timestamp.
Sorting by `resolvedAt()` alone cannot recover their order. A checkpoint must
preserve enough information to distinguish them. To process input positions,
use `await tasks`. Waiting this way before calling `tasks.compensate()` delays
compensation until every handle resolves. `tasks.compensate()` can request
cancellation and start correcting successes immediately (6.7).

### ADR 4.9 — Reevaluate unaccepted candidates on each event

**Status — User-validated.**

**Problem.** Alice has approved, but the workflow also needs compliance
clearance. Rejecting Alice permanently on her completion loses a valid
approval when clearance arrives. A predicate can even ask for tasks
that are still pending.

**Decision.** A supplied predicate defines eligibility. Construction
records the selection and its captures without invoking the predicate.
Run the first pass when the runtime evaluates a wait that depends on
the selection, or when another suspension submits the queued work (2).
For example, in 4.11 the deadline already exists when `wait decision`
activates the quorum. An immediately satisfied wait adds no suspension.

While the selection remains open, run another pass after each event
applied to the execution, including events affecting captured handles.
Each pass sees a consistent snapshot after the event's state changes.
Visit each distinct unaccepted candidate in first input order. Pending,
successful, failed and effectively canceled handles are all eligible
for evaluation. A cancellation request alone leaves a handle pending.

```relang statements
let reviews = [alice, bob, carol]
let quorum = reviews.earliest(2) {
    (it.value()?.approved ?? false) and (compliance.value()?.approved ?? false)
}
let approved = wait quorum catch return
```

| Event | Newly accepted | Recorded selection |
|---|---|---|
| Alice approves while clearance is pending | None | Open |
| Compliance approves while Bob and Carol are pending | Alice, on reevaluation | Open with Alice |
| Bob approves | Bob | `[alice, bob]` |

A true result fixes that candidate's place permanently. Never test it
again, even if its status changes. False leaves the candidate in the
next pass. Order by first acceptance, using first input position for ties
within a pass. Take the first `count` matches. Zero skips the predicate.
If too few qualify after the pass in which all candidates are resolved,
decide `none`. A pending captured handle outside the input cannot keep
the selection open past this point. No proof of permanent rejection is
required from the compiler.

**Restrictions.** Save immutable, checkpointable captures when constructing
the selection. Capturing a handle preserves its identity. Each pass reads
its current recorded state. The predicate and its helpers may read any
such handle, including through aliases. Require deterministic, effect-free
evaluation against that snapshot. Forbid `wait`, `await`, nonlocal return,
external writes, logging, new operations, cancellation, compensation
registration, dispatch changes and unrecorded clock or random reads.
An immediate traversal inside a predicate inherits these restrictions
(9.2). Reject violations at compile time, including through helpers (9.3).
A predicate panic terminates the execution.

**Cost.** An event can require one evaluation per unaccepted candidate,
even when the event resolves none of them. A runtime can skip work only
if it preserves the observable acceptance order, final decision and
panic behavior. Default success selection needs no user predicate.

**Recovery.** Persist accepted IDs in order, captures and the decision
with each event. An uncommitted pass can repeat. Never replay a committed
acceptance or run another pass after a decision. A selection remains
active even when its creator has returned or the caller is waiting on
something else. No polling or second active execution point is needed.

### ADR 4.9a — Infer purity without a function type modifier

**Status — User-validated.**

**Problem.** Banning `wait` or `await` in a predicate misses effects
hidden inside named helpers. Even a non-suspending helper can start an operation.

```relang
fn qualifies(review: Review): Bool {
    return review.approved and review.score >= 80
}

let quorum = reviews.earliest(2) {
    it.value() != none and qualifies(it.value()!)
}
```

**Decision.** Infer purity and suspension separately through the call
graph (9.3). A predicate must be pure and non-suspending. A compensation
handler can initiate work but must also be non-suspending. Expose both
properties through LSP indications.

If `qualifies` later calls a helper that starts an audit request, the compiler
must reject its use in the `earliest` predicate, including through an
inner collection traversal. A direct call from an ordinary `filter`
remains valid (9.2). An effect-free `divide(a, b)` can still
panic for integer division by zero. Purity does not prove that a call succeeds.

**Alternatives.** A `pure fn` contract would detect the change at the helper
definition even without a restricted caller. A `pure (Review) -> Bool` type
would help user-defined higher-order functions. Both can wait while v0.1
limits lambdas to [built-in operations](relang-lambdas-proposal.md).
A cost of inference is that changing a helper may surface a diagnostic at
a distant use site. Diagnostics should explain the call path.

### ADR 4.10 — Type awaitables by result and source

**Status — User-validated.**

**Problem.** Two providers return the same `Profile`. One caller only
needs the profile. Another needs the provider that supplied it, even
after passing the race through a helper or extracting it from a list.
The result type alone cannot tell the compiler what to return. A single
worker producing `A & B` has one source, whereas joining two primitive
requests with `a and b` has two.

**Decision.** Give an awaitable two independent static parameters.
`Awaitable<T, S>` describes a successful value of type `T` and the shape
`S` of the direct handles returned by a successful `wait`. These are
independent built-in type parameters. No user-defined generics are needed.

```text
h: Awaitable<T, S>
await h    -> !T
wait h     -> !S
```

`*T` abbreviates a handle whose source contract is hidden. It is
insufficient for `wait` because the same `T` can describe a single
result, a race or a join. It remains sufficient for `await`. The short
form also makes the source of a primitive finite.

| Construction | Inferred type |
|---|---|
| Primitive action, child, timer or receive producing `T` | `Awaitable<T, *T>` |
| `x and y` where `x: *A`, `y: *B` | `Awaitable<A & B, *A & *B>` |
| `x or y` with the same operands | `Awaitable<A \| B, *A \| *B>` |
| `earliest` on `[*T]` | `Awaitable<[!T]?, [*T]?>` |

Normalize unions and products by the usual type rules on each side.
For example `primary or backup` with two primitive profile requests has
type `Awaitable<Profile, *Profile>`. The type can collapse the duplicate
alternatives. The runtime still distinguishes both request IDs.

**What crosses a function boundary.** Inference retains both parameters
through aliases, element access and inferred returns. For a list of
handles, union the visible source types if every element exposes one (10.3).
A function can publish the full contract explicitly. Only ordinary inline
calls can pass these handles within the execution (6.1).

```relang program
fn choose(a: Awaitable<Profile, *Profile>,
          b: Awaitable<Profile, *Profile>): Awaitable<Profile, *Profile> {
    return a or b
}
```

```relang statements
let primary = fetchPrimary(id)
let backup = fetchBackup(id)
let request = choose(primary, backup)
let same = [request][0]
let simple: *Profile = same
let profile = await simple catch return
let provider = wait same catch return    // *Profile
// wait simple                           // Static error, source hidden
```

An explicit `*T` parameter, binding or return, or a merge that loses the
source contract, hides `S` on that path. An expected type or cast cannot
recover it. Identity, metadata, cancellation, compensation and saved state
are unchanged. The precise alias remains usable.

**Composing after hiding.** A new composition needs only its direct
operands. Even for `a: *Profile` and `b: *Profile`, `wait (a or b)`
has type `!*Profile`. The caller can identify or await that handle.
To inspect its own choice, retain a precise alias of the inner race.
Likewise, `[*Review]` suffices to select review handles. This avoids
requiring an entire tree of source contracts in a helper signature.

**Why carry the type here?** A caller-chosen generic source type would
allow asking for a shape the handle cannot deliver. Tracking the syntax
of an initializer would make extraction into a helper change the result.
With `S`, the compiler can infer `let provider = wait race` from `race`
alone, including through a function that publishes the full contract.

### ADR 4.11 — Compose temporal selections with earliest

**Status — User-validated.**

**Problem (R3).** A purchase needs two approvals from three reviewers
before a deadline. Waiting inside a list method would block construction
of the race. A count alone cannot express business approval or identify
pending requests that have missed a deadline.

**Decision.** Construct a first-class selection without suspending.
For `tasks: [*T]`, the count is an `Int` and the predicate receives a
candidate handle. All four forms have the same contract.

```text
tasks.earliest()                  -> Awaitable<[!T]?, [*T]?>
tasks.earliest(k)                 -> Awaitable<[!T]?, [*T]?>
tasks.earliest { predicate }      -> Awaitable<[!T]?, [*T]?>
tasks.earliest(k) { predicate }   -> Awaitable<[!T]?, [*T]?>
```

| Form | What fixes the selection | When it returns `none` |
|---|---|---|
| `earliest()` | All distinct successes in resolution order | First failure |
| `earliest(k)` | First `k` distinct successes | Fewer than `k` successes remain possible |
| `earliest { p(it) }` | All distinct handles in acceptance order | Final pass leaves a candidate unaccepted |
| `earliest(k) { p(it) }` | First `k` distinct acceptances | Final pass leaves fewer than `k` acceptances |

- **Count.** Validate against distinct identities at construction (4.3,
  4.7). One match gives a one-element list. Zero gives `[]` immediately.
  No form returns a partial list.
- **Eligibility.** A custom predicate replaces the success test (4.9).
  `earliest(2) { true }` can accept two pending tasks on its first pass.
  `earliest(2)` requires two successes. Even an explicit success
  predicate uses the general final-pass rule on a shortfall.
- **Observation.** `wait s catch return` yields `[*T]?`.
  `await s catch return` yields `[!T]?`, with one outcome per selected handle in the
  same order. Uniform list typing accommodates failures in predicate
  selections. The default admits only successes. The outer `!` before
  handling follows the ordinary handle contract (4.10). A shortfall is
  a successful `none`, never an aggregate of candidate failures.

**Approval race.** The helper returns immediately. The caller can identify
the branch without collecting the review data.

```relang program
fn approvals(reviews: [*Review]): Awaitable<[!Review]?, [*Review]?> {
    return reviews.earliest(2) { it.value()?.approved ?? false }
}

fn decide(reviews: [*Review]): !String {
    let quorum = approvals(reviews)
    let deadline = timer(24h)
    let decision = quorum or deadline
    let winner = wait decision catch return
    decision.cancel()
    if winner == deadline {
        return "escalate"
    }
    let accepted = wait quorum catch return
    if accepted == none {
        return "impossible"
    }
    return "approved"
}
```

Assume three distinct, privately owned requests. A shared review would
require a narrower cancellation policy (4.4–4.6).

| Events in durable order | `wait decision` | `wait quorum` at that point | Return |
|---|---|---|---|
| C approves, A approves | `quorum` | `[c, a]` | `"approved"` |
| A declines, B fails, C approves | `quorum` | `none` after C | `"impossible"` |
| A declines, B fails, timer fires before C | `deadline` | Still pending, skipped | `"escalate"` |

A successful `none` can win `or`. The winner is still the quorum handle.
In a join, that selection contributes `none` in its position. A failed
timer alone cannot win. For queued events, the first committed decision
wins even if wall-clock timestamps coincide. A caller racing a selection
against a timer bounds the time to **choose**. Collecting pending results
can take longer (4.13).

**Durability and dispatch.** Save the count, inputs, predicate and
captures when the selection is constructed. Defer the first predicate
pass until activation (4.9). Keep evaluating active selections while the
caller waits elsewhere. Resume from committed acceptances and the exact
winning ID. A losing selection stays live. Explicit cancellation targets its
pending inputs, and the selection still follows its ordinary rules (4.6).
`tasks.concurrency(3).earliest(5)` can reach five successes by refilling
three slots. Queued actions remain candidates (8.2–8.3).

**Alternatives.** `first(2)` suggests a list prefix. `earliest(2)` makes
time explicit. `upTo` suggests a partial result and `filter` lacks a
stopping condition. A deadline parameter would solve only one race.

### ADR 4.12 — Select direct operands of nested compositions

**Status — User-validated.**

**Problem.** A workflow can race a booking against an entire fallback
plan. Returning the plan's individual providers loses the identity of
the plan that actually won. Reading their status later cannot reconstruct
which branch won when both have since succeeded.

**Decision.** Select at one level of the graph per `wait`. This replaces
the recursive, non-suspending `selected()` projection. Preserve the
graph boundaries used for failure causes (7.3). A contiguous chain is
one composition. Parentheses and named intermediates preserve nesting.

```relang statements
let inner = c or d
let pair = b and inner
let race = a or pair
let winner = wait race catch return
if winner == pair {
    let (left & right) = wait pair catch return
    let provider = wait inner catch return
    use(left, right, provider)
}
```

| Handle | Successful `wait` | Successful `await` |
|---|---|---|
| `inner` | `c` or `d` | `C` or `D` value |
| `pair` | `(b & inner)` | `B & (C \| D)` value |
| `race` | `a` or `pair` | `A \| (B & (C \| D))` value |

For `a or (b and (c or d))`, `wait` therefore has type
`!(*A | *(B & (C | D)))`. On a win by `pair`, the result compares
equal to `pair` and unequal to `race`. The caller can compare against any
compatible alternative by logical identity. No leaf search or additional
selection is performed. `wait (a and b and c)` gives `(a & b & c)` on
success, while `wait ((a and b) and c)` preserves the left join handle.

**Collections.** If `left = a or b` and `right = c or d`, a successful
`wait [left, right].earliest(2)` can give `[right, left]`. Each entry is
the original race. Inspect the named race to identify its provider.
If C and D both fail, the default threshold becomes impossible. Both
observations of the selection give `none`. `wait right` still gives its
`OrFailed`. A custom predicate can instead accept `right` on failure.

**Why retain the original graph?** `wait` on a successful race exposes
only its winner. Inspecting losers, withdrawing pending work or compensating
the graph still requires the retained handles (4.6, 6.5–6.6, 7.2).
Use non-suspending status and data reads for a current snapshot. A fresh
`wait` on a decided race returns the same winner after later completions
or recovery.

### ADR 4.13 — Wait for handles and await their outcomes

**Status — User-validated.**

**Problem.** Sometimes the next decision needs the identity of the winner.
Sometimes it needs the data. A predicate can even identify unfinished work.
Forcing collection first would delay cancellation or a fallback until the
very requests the caller wants to stop have finished.

**Decision.** Prefix `wait` observes the coordination decision. Prefix
`await` collects the corresponding outcomes. Evaluate the operand once.
Both can suspend, both reuse committed decisions and neither initiates
cancellation or compensation. Handle a top-level failure with ordinary
`catch` (3b.4).

| Expression `x` | `wait x` on success | `await x` on success | Failure of `x` |
|---|---|---|---|
| Primitive `a` | `a` itself, even if its payload is `none` | A's data | A's original failure |
| `a or b` | First successful operand handle | Its data | `OrFailed` with all causes in operand order |
| `a and b` | Product `(a & b)` in operand order | Product of their data | `AndFailed` at the first failure, even with a pending sibling |
| `tasks.earliest(k)` with or without a predicate | Exactly `k` direct handles or `none` | Aligned outcomes or `none` | A member failure never becomes an outer failure |

**Types before handling.** Assume inferred primitive handles `a` and `b`
and a list `tasks: [*T]`. The outer `!` belongs to the observation. An
inner `!` in a list belongs to each item.

| Operand `x` | `wait x` | `await x` |
|---|---|---|
| `a` | `!*A` | `!A` |
| `a or b` | `!(*A \| *B)` | `!(A \| B)` |
| `a and b` | `!(*A & *B)` | `!(A & B)` |
| `tasks.earliest(k)` with or without a predicate | `![*T]?` | `![!T]?` |

**Equivalence.** For these constructions `await x` has the behavior of
`await (wait x)`. This describes collection even when the intermediate
result is stored. The compiler can use the internal decision directly,
so the rule terminates at a recorded payload and `await` still works when
`*T` hides the source contract required for an explicit `wait`.

1. Pass a top-level `Failure` through unchanged. Never reconstruct an
   aggregate or wait for failed join siblings. Pass an absent selection
   through as `none`.
2. Read a selected handle's recorded outcome. For a product of handles,
   collect each position in product order without constructing another
   join. For a selected list, use positional `await`. A failure stays
   in its slot. Only selected members participate in this collection.
3. Stop at the operation's declared payload. A business value that
   happens to contain handles is still data. A bare `await tasks` keeps
   every input position, including aliases. It has no selection step.

**Two stages.** For a primitive or a race between ordinary requests,
reading the success after `wait` requires no further suspension. A
selection can commit before its payload is ready. This also applies
when a selection wins a race or contributes to a join. Status and
resolution order refer to the decision. A nonblocking data read yields
`none` until the payload is available. To distinguish an impossible
threshold from pending collection, inspect `wait` on the decided selection.

```relang statements
let deadline = timer(30s)
let overdue = tasks.earliest(2) {
    deadline.isResolved() and not it.isResolved()
}
let handles = wait overdue catch return
if handles != none {
    handles!.cancel()
}
let outcomes = await overdue catch return
```

If A and B are pending when the timer fires, `wait` can return `[a, b]`
immediately. A cancellation request can still lose to a success. If B
fails first and A then succeeds, `outcomes` is `[valueA, failureB]`.
Neither result reopens selection. Writing just `await overdue` would
collect the same positions without giving the caller a chance to cancel
between stages.

**Transactions and recovery.** An actual suspension of either prefix
commits all queued commands and the continuation (2). An immediately
available result adds no boundary. Preserve the decision, ordered IDs,
current collection stage and already recorded outcomes. A crash between
stages cannot rerun acceptance, change the winner, dispatch duplicate
work or drop a failure. A resumed caller still acts before the next
event and before replacement dispatch (4.4, 8.3).

## 5 and 6. Discarding results and owning work

### ADR 5.1 — Permit fire-and-forget calls

**Status — User-validated.**

**Problem.** A standalone call returning `*T` can be either an omitted wait or
a deliberate request to start work in the background.

```relang
fn notify(user: User): Unit {
    sendEmail(user)
    sendSms(user)
    sendPushNotification(user)
    return unit
}
```

**Decision.** Allow silent discard of the handle. Assuming the three helpers
return handles without suspending, each records a command in the same batch.
An inline `notify` leaves that batch with its caller. If `notify` is the entry
point, successful closure commits all three commands (6.2). No `let _ = ...`
acknowledgment is required.

**Why.** A mandatory discard binding or warning would penalize a deliberate
use of the language. Tracking every handle through aliases, containers and
branches would require substantially more lifecycle analysis. Neither approach
can decide whether a business dependency exists between two operations.

**Counterexample.** If `chargeCustomer` and `sendConfirmation` both return
handles, writing them on consecutive lines permits the message to arrive
before payment succeeds. Use `await chargeCustomer(order) catch return`
first when confirmation depends on payment. If the helper waits internally and
returns `!Payment`, the calls are sequential under ADR 2. Discarding
the payment failure is then a separate choice. If the adapter can return a
business decline, require a receipt before sending confirmation (6.2).

### ADR 5.2 — Permit silent discard of recoverable failures

**Status — User-validated.**

**Problem.** A workflow can require an operation to finish without requiring
success. A mandatory match or propagation rule would turn an intentional
best-effort wait into boilerplate.

**Decision.** A statement may discard a failure silently, including one
returned by an ordinary function with return type `!T`.

| Statement | Intent |
|---|---|
| `sendEmail(user)` | Record the command and discard its handle. |
| `let email = sendEmail(user)` | Retain a handle for later observation. |
| `await sendEmail(user)` | Wait for resolution and discard the outcome. |
| `await sendEmail(user) catch return` | Wait and return early on failure from a fallible function. |
| `await sendEmail(user) catch { f -> log(f.meta.id) }` | For a `*Unit` email request, wait and log any failure before continuing. |

```relang
fn finish(user: User): Unit {
    await sendEmail(user)
    return unit
}
```

**Boundary.** The explicit `return unit` makes the discarded outcome clear.
Returning `await sendEmail(user)` from a fallible entry point, including as
its result expression, can commit `Failed`. Returning a successful fallback
instead commits `Completed`, with the consequences for outstanding work
in 6.2. Neither discard nor `catch` suppresses a local panic.

**Compensation.** Discarding `task.compensate()` can hide a failed
correction. Use `return task.compensate(f)` to preserve both the reason
for failure and any errors during correction (6.4). The warning in 15.2
concerns a failure exit with outstanding effects, a separate decision
from discarding a result.

### ADR 6.1 — Keep ownership at execution level

**Status — User-validated.**

**Problem.** A helper starts an email and returns. If every function implicitly
owned its operations, returning would request cancellation immediately. The
same code moved into a helper could change which notifications are delivered.

**Decision.** Inline calls share the owning execution. A function return or
ordinary block exit preserves queued commands and running work. The
same rule applies when `return` exits a function through a traversal
(9.1a, 9.2) or a short-circuiting search stops observing existing handles.
Only closing the owning execution applies its terminal policy (6.2).
v0.1 introduces no lexical `scope`.
Compensation follows the same handle across inline calls. A helper chooses
its targets explicitly, even when it registered the handlers itself (6.3).

```relang
let request = fetchPrimary(id) or fetchBackup(id)
let result = await request
request.cancel()
return result
```

**Why.** Explicit recursive cancellation already makes a private race easy to
clean up. An optional scope could guarantee cleanup on early returns, but
would require rules for escaping handles, shared operands, nested scopes and
restoring the ownership hierarchy. Explicit cancellation before the next
suspension already protects pending receives (4.4).

**Cost.** Writing `let result = await request catch return` would skip
`request.cancel()` on failure. A long-lived caller must decide whether to
retain or cancel unneeded operations even after a helper exits.

### ADR 6.2 — Let existing work survive successful completion

**Status — User-validated.**

**Problem.** The original terminal rule requested cancellation of everything
on closure. That interpretation makes a final fire-and-forget notification
unreliable even when the entire workflow succeeded.

```relang
fn processOrder(order: Order): !Unit {
    await chargeCustomer(order) catch return
    sendConfirmation(order)
    return unit
}
```

This example assumes every successful charge yields a receipt. With the
[canonical adapter](relang-spec-v0.1-canonique.md#11-short-canonical-example),
a decline is also a successful result. Send confirmation only for a receipt.

**Decision.** Commit the queued confirmation request with the successful
outcome of this entry point. It can then proceed independently, even without
a final `await`. An unsuccessful closure suppresses dispatch of queued work.
Clean up local coordination resources on every terminal path.

| Terminal outcome | Pending external actions and child executions | Local timers and pending receives |
|---|---|---|
| `Completed` | Allow previously created work to continue. | Release |
| `Failed` | Request best-effort cancellation. | Release |
| `Canceled` | Request best-effort cancellation. | Release |
| `Panicked` | Request best-effort cancellation. | Release |

**Why the policy changed.** The initial discussion assumed detachment required
a new operation. The underlying obstacle was the blanket cancellation rule
itself. Changing the owner's terminal policy covers ordinary fire-and-forget
calls without a new kind of handle.

| Alternative | Reason to leave it out |
|---|---|
| Always cancel | A successful parent could suppress an intended notification. |
| Always continue | Failed or panicked workflows could keep starting already scheduled effects against the operator's intent. |
| `detach sendConfirmation(order)` | Every intended background call would require a separate creation mode. |
| `task.detach()` | Aliases and shared composites would need rules for transferring ownership. |
| `start sendConfirmation(order)` | A separate independent workflow primitive would cover child executions but leave ordinary action calls unresolved. |

**Consequences.** A timer or receive used only by the closed execution has no
remaining consumer. Releasing it avoids indefinite retention. A successful
parent does not guarantee delivery of its notification. The notification can
fail later without changing the order's result. The same survival rule applies
to a redundant external branch of a successful `or`. While the execution
is live, `compensateLosers()` requests cancellation of pending registered
losers and reverses redundant successes (6.6).
Registration alone does not schedule corrective work at closure.
Keep any dispatch limits on surviving actions. A successful closure
cannot release all queued work at once (8.3).

**Recovery.** If the runtime commits the confirmation intent with the
parent's success and crashes before sending, resume delivery under the
original identity and policy (13.2). Keep the parent closed. If the
confirmation may already have been sent, reconcile before any unsafe repeat.

**Cancellation before child creation.** Serialize cancellation with
creation under the spawn's stable identity. Suppress further creation
attempts. Once the runtime durably establishes that no child exists and
no earlier attempt can still create one, resolve a pending spawn handle
with `FunctionCanceled`. Commit the exclusion of stale attempts with
the outcome. No child report or synthetic child execution is needed.
If creation won, request cancellation of that child. If uncertain, reconcile
by identity. A prior `FunctionTimedOut` or other terminal result stands.

## 6. Compensation

### ADR 6.3 — Register compensation on the original handle

**Status — User-validated.**

**Problem.** Canceling a request cannot release a seat the airline has
already booked. The corrective operation needs the booking reference,
which may arrive after the code that started the request has returned.

**Decision.** `task.compensateWith { ... }` registers a handler on the
logical operation and returns the same handle. It preserves the receiver's
static type, including `S` when visible (4.10). The handler receives
the successful value as `it` or through an explicit parameter. It runs only
on an explicit compensation request. Capture only immutable,
checkpointable values at registration. The handler must yield one
awaitable or a list of awaitables without suspending, even through
helpers (9.3). It may outlive the registering function, so it cannot
return from that function (9.1a).
It can queue actions and apply `concurrency(n)` to them (6.7), or spawn
a named child for a correction that needs to suspend. The compensation
call waits on the returned handles (6.4).

```text
Awaitable<T, S>.compensateWith(handler: (T) -> *U)   -> Awaitable<T, S>
Awaitable<T, S>.compensateWith(handler: (T) -> [*U]) -> Awaitable<T, S>
*T.compensateWith(handler: (T) -> *U)                -> *T
*T.compensateWith(handler: (T) -> [*U])              -> *T
```

```relang
fn reserve(trip: Trip): *Flight {
    return bookFlight(trip).compensateWith { cancelFlight(it.id) }
}

fn abandon(flight: *Flight): !Unit {
    return flight.compensate()
}
```

Here `cancelFlight` is an airline action that reverses a confirmed booking.
Calling `flight.cancel()` only requests cancellation of pending work (4.6).
Calling `flight.compensate()` requests cancellation if still pending and
invokes `cancelFlight` if the booking succeeds. Registration alone does
neither. A later `await flight` still yields the original outcome.
Choose an action whose success confirms the correction. As with other
actions, a domain refusal returned as data does not become a `Failure`
automatically (3c.1).

**One registration per operation.** A second `compensateWith` on the
same identity is invalid, even through a helper, a widened list or an
alias restored after a crash. Reject a provable duplicate at compile time.
Otherwise panic at registration before changing the association. Never
replace or append a handler implicitly. Repeated `compensate()` calls
reuse the recorded corrections (6.8). A composite and its operands have
different identities. Overlapping registrations across them remain open.

```relang statements
let booking = reserve(trip)  // reserve already registered cancelFlight
let alias = booking
// alias.compensateWith { refund(it.id) }  // Invalid second registration
```

**Several corrections for one effect.** The same registration can
return a dynamically sized list. Here `releaseStock` returns `*Unit`.

```relang statements
let order = createOrder(items).compensateWith { created ->
    created.reservations.map { releaseStock(it.id) }
}
```

The handler runs once for the successful order on explicit compensation.
Each distinct returned handle declares one correction. An empty list requires
no correction. Mixed result types widen under 10.3. Returning a single
handle is equivalent to returning a singleton list for compensation purposes.

**Ownership.** The association survives aliases, list extraction and inline
calls in the same execution. A helper can compensate a handle it receives.
Passing it gives the helper no authority over unrelated registrations.
A live handle cannot cross `spawn`. Passing a booking ID to a child conveys
only the ID. The parent retains its registration.

**Why.** A function-local stack would lose the association when `reserve`
returns. A shared stack would let one helper reverse another helper's work.
Explicit receivers make the target visible without a `Saga` object, a
`commit` statement or automatic compensation on return. Warn on a failure
exit that can leave a registered effect uncompensated (15.2).

### ADR 6.4 — Preserve the original failure when compensating

**Status — User-validated.**

**Problem.** If confirmation fails and the refund also fails, returning
only the refund error loses the reason the workflow stopped. Returning
only the first error hides the outstanding charge.

**Decision.** Compensation calls can suspend (2). Each call waits for all
targeted operations and the correction handles returned by their
handlers to settle, even after one correction fails. Failure or effective
cancellation of a forward operation adds no compensation error. The same
two forms apply to a handle, a composite or a list of handles.

| Call | Result type | All corrections succeed or none apply | One or more corrections fail |
|---|---|---|---|
| `target.compensate()` | `!Unit` | `unit` | `CompensationFailed` with `original = none` |
| `target.compensate(f)` | `Failure` | The exact input failure `f` | `CompensationFailed` with `original = f` |

```relang
let flight = reserve(trip)
let ticket = await flight catch return
let room = await bookHotel(trip) catch { failure ->
    return flight.compensate(failure)
}
```

The second form always yields a `Failure` value. The explicit `return`
exits the function. Use the first form for a business decision such as
abandoning a booking without an infrastructure failure.

```relang
type CompensationFailed {
    meta: FailureMeta
    original: Failure?
    failures: [CompensationError]
}

type CompensationError {
    operationId: String
    cause: Failure
}
```

**Invariants.** For each call with errors, the runtime constructs one
`CompensationFailed` with fresh metadata and a nonempty `failures` list.
Its `meta.sourceId` identifies this call, including on a list (13.3).
Each entry identifies the forward operation by `operationId` and preserves
the corrective operation's failure in `cause`. Preserve each failure's
identity, metadata and complete cause tree (7.3). Order errors first
by forward target in source order and then by the handler's list order,
regardless of dispatch or completion order. Several entries can have the
same `operationId` when several corrections of one effect fail. No live
handles enter the failure value.

**What counts as a correction?** The developer declares which outcomes
matter by returning handles (6.3). Observe the top-level outcome of
each returned handle. Keep a composite's ordinary semantics even when
it appears inside a list. A handler that queues additional work and
omits its handle from the result cannot rely on compensation to wait
for it or report its failure.

```relang statements
let booking = reservePackage(trip).compensateWith {
    let flight = cancelFlight(it.flightId)
    let hotel = cancelHotel(it.hotelId)
    [flight, hotel]
}
```

Assume the package succeeded, confirmation failed with `f` and the
caller uses `booking.compensate(f)`. The hotel cancellation fails first.
The flight cancellation fails later.

| Handler result | When the call can finish | Errors in `CompensationFailed.failures` |
|---|---|---|
| `[flight, hotel]` | After both cancellations settle | Two entries for `booking.id`, flight first and hotel second |
| `flight and hotel` | At the hotel's failure | One `AndFailed` with the hotel failure as its decisive cause |
| `[flight and hotel]` | At the hotel's failure | One `AndFailed` with the same decisive cause |

All three preserve `original = f`. In the last two cases the flight
can still be pending. Its later outcome cannot change the recorded
`AndFailed` or the compensation result. With `[a and b, c]` the call
also waits for C, even if the join has already failed. A returned
`a or b` is a single alternative correction. A successful alternative
satisfies it. Total failure preserves the entire `OrFailed` (7.3).
As with any successful payload, `none` from `earliest` is data.

**Compiler warning.** Warn when a handler returns a known fail-fast
`and`, directly or as a list element. Include aliases and helper results
when the compiler can establish their origin. Point to the join, explain
that later failures may be absent and suggest returning separate handles
if each outcome matters. This is legal code. A product payload type alone
cannot identify a join (4.10). No warning can certify that the handler
exposes every correction. Diagnostic presentation is covered by 15.2.

**Why.** One aggregate shape covers one failed refund and a whole batch.
The caller can match `CompensationFailed` to identify incomplete recovery.
Using `catch return` on the first failed correction would skip other work
and could replace the original failure.

### ADR 6.5 — Compensate successful effects throughout a composition

**Status — User-validated.**

**Problem.** An `and` can fail while an operand is pending. An `or` can
succeed even though two providers eventually confirm the same trip.
The composite result alone cannot identify every effect to reverse.

**Decision.** Each explicit compensation call selects distinct operations
with registered handlers. For `group.compensate()` and `group.compensate(f)`,
traverse every `and`, `or` and `earliest` input, including a race winner and
the descendants of failed composites. Apply the exclusions in 6.6 for
`compensateLosers()`. Composition itself never starts compensation.

This traversal applies to the **forward graph**. For example,
`(a and b).compensate()` reaches registrations on both A and B.
A handler returning `a and b` declares one **corrective handle**.
Observe its own outcome without recursively expanding the join (6.4).

At the start of the call, request best-effort cancellation of all pending
targets in one durable step (6.8). Withdraw any targets still waiting
for a dispatch slot before the next refill (8.3). Their handlers never
run because they produced no effect. Start correcting known successes
immediately. A dispatch limit inside a handler cannot delay cancellation
of other targets (6.7). Observe each remaining target independently.
A late success becomes eligible as soon as it resolves, even while other
cancellation requests are outstanding. Completion of the call requires
each targeted outcome and each declared correction outcome (6.4).

```relang
fn bookTrip(trip: Trip): !Booking {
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

| Forward operation | Effect of a full compensation request |
|---|---|
| Successful with a handler | Supply the recorded success value to the handler. |
| Pending with a handler | Request cancellation immediately. Compensate a late success. |
| Outcome unknown | Reconcile before deciding whether the effect occurred (6.8). |
| Failed or effectively canceled primitive | Skip its handler. |
| Unregistered primitive | Leave it alone, including if still pending. |
| Shared or previously visited operation | Deduplicate cancellation requests and reuse the same logical correction. |

**Example.** All three requests have started. The car fails first.

| Time | Event | Workflow response |
|---|---|---|
| 100 ms | The join resolves to `AndFailed`. | The handler calls `booking.compensate(failure)` and requests cancellation of flight and hotel. |
| 300 ms | The hotel succeeds despite cancellation. | Start `cancelHotel` immediately, while the flight is pending. |
| 400 ms | `cancelHotel` succeeds. | Record the correction and keep observing the flight. |
| 500 ms | The flight fails. | Skip `cancelFlight` and return the original `AndFailed`. |

If flight cancellation takes effect, skip `cancelFlight`. If the flight
succeeds despite cancellation, run `cancelFlight`. If both corrections
fail, report the flight error before the hotel error in source order (6.4).

**Why.** Canceling an unsent booking can avoid a charge and a refund.
A cancellation request can also lose a race with the provider. A second
fail-fast `and` over the corrections could return with a refund outstanding.
An `or` would stop at the first success. The original join decision stays
final throughout recovery.

### ADR 6.6 — Preserve the winning path when compensating losers

**Status — User-validated.**

**Problem.** After a successful race a customer wants to keep one booking.
A full compensation would cancel that booking along with the redundant ones.

**Decision.** `race.compensateLosers()` is an explicit, suspending operation
returning `!Unit`. Its receiver must be an `or` with a committed decision
at entry. Reject a statically provable violation. Otherwise check the
actual operation and its state at entry and panic on violation before
targeting any effect. A handle's result type alone cannot prove its
origin (4.10). The call never waits for the race to decide. Use `wait`
or `await` to establish the decision if needed. Compensation itself can
suspend for cancellation and correction.

For a successful `or`, preserve the effects required by
the recorded winning path. Use committed decisions and identities. The direct
winner returned by `wait` identifies a branch, even for an impossible
quorum. Which inputs a winning `earliest` protects remains open.
Traversing the original graph still requires the recorded paths.
Exclude protected identities from both cancellation and compensation.
Request cancellation of pending registered losers and compensate redundant
successes, including late ones (6.5). On error return
`CompensationFailed` with `original = none` and leave the winner intact.

```relang
let race = (flight and hotelA) or (flight and hotelB)
let booking = await race catch { failure ->
    return race.compensate(failure)
}
race.compensateLosers() catch return
return booking
```

A resolved `or` that failed has no winning path to protect. Apply the
ordinary traversal (6.5) with no exclusions. Two failed primitives need
no correction, but a failed branch may contain a successful booking.
Use `race.compensate(f)` to retain the original failure (6.4).

**Shared work.** Suppose the first branch wins. Both paths use the same
`flight` handle. Protect its identity and `hotelA` before traversing the
other branch. Request cancellation if `hotelB` is pending. Only a
confirmed booking needs `cancelHotel`. If the caller later
compensates the whole race, include the flight and both hotels, reusing
any previous correction of `hotelB`.

| Race | Recorded outcome | Corrections with `compensateLosers()` | Corrections with `compensate()` |
|---|---|---|---|
| `a or b` | A wins, B succeeds late | B | A and B |
| `a or b` | A wins, B fails | No work | A |
| `a or b` | Both primitives fail | No work | No work |
| `(flight and hotel) or package` | Flight succeeds, hotel fails, package wins | Flight | Flight and package |
| `(flight and hotel) or package` | Flight succeeds, hotel and package fail | Flight | Flight |

**Why.** For a winning `and` both operands contribute. For a winning `or`
follow the committed choice recursively. Subtract the protected identities
from the reachable targets before dispatch. A failed branch can contain
real bookings. Equal payloads do not establish sharing. Work shared with
an unrelated graph remains the caller's responsibility (4.5).

### ADR 6.7 — Compensate in parallel and sequence calls explicitly

**Status — User-validated.**

**Problem.** The earlier rule visited a list in reverse order. A pending
shipment could delay an independent refund. List position alone cannot
tell the runtime which effects depend on each other.

**Decision.** Within one call, compensate eligible targets in parallel
by default. Invoke the non-suspending handlers in turn (9.3). Queue
each correction without waiting for earlier ones to settle. This
applies to lists and composites alike. Request all
required cancellations at entry (6.5). If A is pending and B has
succeeded, `[a, b].compensate()` can start B's correction immediately.
If A succeeds later, its correction can overlap B's. Source order
determines how errors are reported (6.4).

| Call | Execution |
|---|---|
| `[stock, payment, shipment].compensate()` | All three corrections can overlap. The mixed list uses the widening in 10.3. |
| `[a, b and c].compensate(f)` | A, B and C can overlap. Preserve `f` under 6.4. |

**Limits inside a handler.** Compensation calls accept no concurrency
argument. When one effect needs several corrective actions, the handler
can group those actions using ordinary `concurrency(n)` (8.2–8.5).

```relang statements
let booking = reservePackage(trip).compensateWith {
    [
        cancelFlight(it.flightId),
        cancelHotel(it.hotelId),
        cancelCar(it.carId)
    ].concurrency(2)
}
```

Each cancellation returns a fresh `*Unit` without suspending.
`concurrency(2)` returns the same list, so the handler declares three
independent corrections. Flight and hotel are admitted first. If hotel
fails, its slot becomes available for the car. The call still waits
for flight and car. If all three fail, the list of errors follows
flight, hotel, car order (6.4).

**Scope.** Each invocation creates its own group. Two bookings using
this handler can have four corrective actions active between them.
A limit on the original bookings covers only those forward actions.
For example, after 1,000 payments complete under a limit of three,
all 1,000 refunds can become eligible together. Provider quotas can
still delay their dispatch (13.1).

**Why limit actions?** One handler can start several actions. Counting handlers
would give callers a misleading bound on provider load. Sharing a
limit implicitly across registrations would also require a rule for
which invocations belong together. A shared limit across independent
handlers is deferred beyond v0.1.

**Sequencing.** Write separate statements when payment must be compensated
before shipment and insurance. Each statement waits for its own call.

```relang
payment.compensate()
(shipment and insurance).compensate()
```

The second call requests cancellation of its pending targets only when
it begins. Shipment and insurance can then be compensated concurrently.
The first statement discards its result (5.2), so even a failed refund
allows the second call to run. Use `catch return` on the first call if a
failed refund must stop the sequence.

To attempt both steps and preserve the original failure, pass the failure
returned by each call to the next.

```relang
let afterPayment = payment.compensate(failure)
return (shipment and insurance).compensate(afterPayment)
```

If both steps fail, the second `CompensationFailed.original` holds the
first aggregate, which retains `failure`. Within each call, independent
errors remain together in its `failures` list.

**Why separate calls?** Ordinary control flow already expresses dependencies. To undo
three operations in strict reverse order, call `shipment.compensate()`,
`payment.compensate()` and `stock.compensate()` in that order. Reversing
a list changes its positions without sequencing the corrections.

### ADR 6.8 — Resume compensation under its original identity

**Status — User-validated.**

**Problem.** A worker can stop after a refund is sent but before its reply
is recorded. Issuing another refund after restart could credit the same
charge twice.

**Decision.** Persist the handler association, its immutable captures
and the forward identity. Distinguish a handler awaiting invocation
from one that returned an empty list. Save the ordered identities of
the returned handles, preserving each composite as one correction.
Only the enclosing compensation call has a resumable continuation (9.3).
For a creation with an attached handler, commit the registration with
the forward intent before dispatch. Registration on an
existing handle cannot retroactively protect an earlier dispatch.

**Starting compensation.** Atomically record the request, the call's
own operation ID (13.3), the distinct targets and all required cancellation requests
before dispatching corrections. Serialize this transition with forward
dispatch and resolution (4.6). A crash cannot leave a recorded compensation
request without its cancellations. Recovery still checks for late successes.

Preserve the following across suspension and recovery.

1. The current call and its continuation, graph edges, selection decisions, protected winners,
   original failure if supplied and source order.
2. Each target's cancellation status, eligibility, handler invocation and
   ordered correction IDs. Commit corrective intents with the
   continuation before sending. Save any dispatch groups created inside
   the handler with the ordinary action reservations (8.3, 8.5).
3. Resolved corrections and accumulated failures. Reuse an existing
   correction across aliases, repeated calls and restarts, including a
   previously recorded failure. Resume unfinished work under the same ID.

**Recovery.** Apply the [delivery rules](relang-spec-v0.1-canonique.md#92-recovery-by-operation)
to the forward action and each correction. A timeout alone cannot
establish that a charge or refund did not happen. While delivery remains
uncertain, `Suspended(OutcomeUnknown)` blocks workflow progress. A new
physical attempt requires the usual evidence or safe repetition guarantee
and must respect the saved policy.

**Boundary.** Registration authorizes no automatic action at closure.
An explicit call can suspend before the function returns. Host
cancellation and a local panic retain their terminal rules (3c.5, 6.2).
Reconcile outstanding evidence without reopening the execution.

**Why.** Repeated visits to the same registration share a logical invocation.
Restore its declared corrections under their own identities. A repeated
reference to one correction in that list uses its first position for
error ordering and contributes at most one error for the target.
Physical delivery still depends on the provider. A resumed worker must
distinguish a saved result from an uncertain send.

## 7. Awaitable metadata and failure causes

### ADR 7.1 — Expose identity and creation time on every handle

**Status — User-validated.**

**Problem.** The draft tracks whether the compiler can prove a handle's origin.
An explicit annotation could remove access to metadata that exists at runtime.

```relang
let request = primary or backup
let typed: *User = request
let alias = [typed][0]
alias.id == request.id                      // true
alias.createdAt == request.createdAt        // true
```

**Decision.** Give every logical operation, including each composite, its own
unique immutable `id` and immutable `createdAt`. Preserve both across checkpoints
and recovery. Parameters, annotations, aliases and collection extraction keep
the same access. `compensateWith` preserves both fields. Each corrective
operation has its own identity so a refund can be traced separately from
the charge (6.4, 6.8).

Preserve the unique creation ordinal within the execution. Dispatch
compares the ordinals of the underlying actions (8.5). Two operations
can share `createdAt`. Adding an alias, a composition or a dispatch group
never changes an action's ordinal.

**Why.** Equality alone suffices for branching but cannot provide a stable log
correlation key. Primitive-only metadata complicates generic observation and
would prevent a composite failure from being correlated through its public
handle. A composite's creation time records when the composition was formed.
The [resolution timestamp](relang-lifecycle-proposal.md#2-read-only-inspection)
answers a different question and is absent while pending.

### ADR 7.2 — Remove awaitables() from the public interface

**Status — User-validated.**

**Problem.** The [typed helper in the draft](https://github.com/geomagilles/relang/blob/5695d27/specs/v0.1/relang-failures-proposal.md#23-coordination-source-and-typed-introspection)
could recover `*A & *B` from a direct `a or b`. The type `*(A | B)` alone cannot
recover operand order or even arity. For example, two alternatives returning
`User` can collapse to the same success type as a single `*User` operation.

**Decision.** Remove `awaitables()`. ADRs 4.10–4.13 expose direct
selections through `wait` when the static type retains `S`. This
operation cannot enumerate the losers or all intermediate nodes. Retain
the original handles when a caller needs to inspect individual branches.

```relang
let primary = fetchPrimary()
let backup = fetchBackup()
let request = primary or backup
let result = await request
if result is OrFailed {
    log(primary.failure())
    log(backup.failure())
}
```

**Why.** Keeping the typed helper would preserve an origin-dependent exception
after ADR 7.1. A universal `children()` method would require a common erased
handle type or a separate inspection interface for heterogeneous operands.
Identity, selection, recursive cancellation and causal failures now cover the
most common uses of the helper.

**Cost.** A caller receiving only a composite from another function cannot
enumerate every live branch. This matters when an `and` fails while
another branch is pending. The runtime must still retain graph edges for coordination,
recovery, recursive cancellation and compensation, including the winning
path through resolved composites (6.5–6.6).

### ADR 7.3 — Preserve the causal structure of composite failures

**Status — User-validated.**

**Problem.** A caller receiving only `OrFailed.meta` cannot discover why each
provider failed. The original handles may belong to a child execution or have
gone out of scope. Transferring live handles would violate execution ownership.

**Decision.** Store the decisive cause on `AndFailed` and all branch causes on
`OrFailed`. This follows the resolution rule of each operator.
A contiguous chain of the same operator forms one composite. For
`a or b or c`, total failure records three direct causes. Parentheses
or a bound intermediate preserve nesting, so `(a or b) or c` has two
direct causes, the first an `OrFailed`. A failed `and` chain always
keeps one decisive cause.

```relang
type AndFailed {
    meta: FailureMeta
    cause: Failure
}

type OrFailed {
    meta: FailureMeta
    causes: [Failure]
}
```

**Example.** In `(primary or backup) and inventory`, backup fails first and
primary times out second. Inventory is still pending. The composite records
the following value, with causes in operand order.

```text
AndFailed
└── cause  OrFailed
    ├── causes[0]  ActionTimedOut  (primary)
    └── causes[1]  ActionFailed    (backup)
```

**Handling.** With either `wait` or `await` on the join, `catch return` propagates the entire
`AndFailed` value. A handler `catch { f -> ... }` can instead narrow `f`
to `AndFailed` and inspect `f.cause` to reach the nested `OrFailed`. Its
causes remain in operand order.

**Why.** Using a list in both variants would allow an empty or multi-cause
`AndFailed` even though exactly one failure decides the join. Propagating
that first failure unchanged would erase the join's identity and metadata.
Keeping only metadata would force callers to retrieve out-of-band diagnostics.

**Four guarantees**

1. Commit immutable causes with the result. A late inventory failure cannot
   change this `AndFailed`.
2. Keep `OrFailed.causes` in source order regardless of resolution order.
3. Preserve nesting. Flattening the leaves would lose which alternatives
   failed together.
4. Preserve the complete value through recovery and across execution boundaries.
   A parent observing the child failure receives a `FunctionFailed` whose
   `cause` is the tree above. No live handles cross that boundary.

**Compensation.** If the caller passes this `AndFailed` to `compensate`,
a successful correction returns the same tree. A failed correction adds
a `CompensationFailed` wrapper (6.4). Its `original` holds the entire
tree. Each failed handle returned by a handler contributes its own
cause tree. A corrective `and` still supplies only its decisive cause.
Appending those failures to `OrFailed.causes` would change the recorded
race outcome.

## 8. Collection concurrency

### ADR 8.1 — Preserve input positions for mapped requests

**Status — User-validated.**

**Problem (R4).** The earlier batch operation waited for all work, then
returned distinct handles in completion order. If a lookup cache gives
`[a, b, a, c]` for four inputs and B finishes first, followed by C and A,
the caller would receive `[b, c, a]`. Pairing those results with the
original inputs by index could assign B's failure to the first customer
and omit the fourth customer entirely.

**Decision.** Keep ordinary `map` and positional `await` (4.11). Remove
the dedicated mapping operation. Add a separate dispatch limit to a list
of handles (8.2). This leaves the choice of which results to observe
with the caller. A completed `map` preserves positions. If an explicit
return exits the function during traversal, no partial list reaches the
caller (9.1a).

```relang statements
let requests = customers.map { fetchInvoices(it.id) }
let outcomes = await requests
for (index & outcome) in outcomes.enumerate() {
    record(customers[index].id, outcome)
}
```

For the handles above, if B fails and A and C succeed, `outcomes` is
`[valueA, failureB, valueA, valueC]`. Positions 0 and 2 refer to one logical
request. The caller can still inspect `requests[1].failure()` or compare
the two aliases by identity. When only the outcomes matter, write
`await customers.map { fetchInvoices(it.id) }`.

**Scope.** If the factory returns a fresh action without suspending,
mapping a million inputs still queues a million intents locally.
`concurrency` bounds active actions. The full list and all outstanding
intents still require storage.
Lazy mapping and a separate mapping API remain outside v0.1.

**History.** The current §8 replaces the earlier mapping design and its
deferral.

### ADR 8.2 — Limit dispatch across distinct actions

**Status — User-validated.**

**Problem.** A positional wait can submit thousands of requests to one
provider. Selecting the first three successes can submit just as many.
Callers need a way to limit load regardless of how they observe results.

```relang statements
let outcomes = await customers.map { fetchInvoices(it.id) }.concurrency(3)
```

**Decision.** Apply `concurrency(n)` to a list of handles before their
commands commit (8.4). The call attaches a shared limit to the underlying
actions and returns the original list. It never suspends, dispatches,
creates a composite or changes any handle or source identity.

```text
[Awaitable<T, S>].concurrency(n: Int) -> [Awaitable<T, S>]
[*T].concurrency(n: Int)              -> [*T]
```

The second line describes the same operation when the source type is
hidden. Aliases refer to the same configured actions, even if the caller
discards the returned list. Require a strictly positive `Int` (8.5).
Each call caps the number of admitted, unresolved actions in its own
group. A larger limit than the number of actions is harmless. Other
groups still apply. Provider quotas can delay physical sends (13.1).
A forward group never extends to the actions a compensation handler
creates later. A handler can create its own dispatch group (6.7).

| Input | What consumes a slot |
|---|---|
| `[a, b, a, c]` | A, B and C each consume one slot when admitted. Awaiting the list still gives four outcomes. |
| `[a or b, a or c]` | A can win both races while consuming just one slot. B and C each need a slot of their own. |
| A nested `earliest`, `and` or `or` | Traverse every input, including pending losers behind resolved nodes. The composite itself is free. |
| `timer`, `receive` or `spawn` | No external action in this execution. Arm the timer, register the receive or create the child under the usual rules. The policy does not cross into a child. |
| An already committed action | Retain its own policy. It occupies no slot in this new group (8.4). |

The examples use fresh external actions A, B and C. Mixed lists use
the common handle type in 10.3. The limit follows the graph
regardless of what the static source type exposes.

**Composition.** Follow the original graph through every level of
composition, even when the source type is hidden. Each group covers
the distinct pending, uncommitted actions reachable through its inputs.
The composite itself needs no slot. See the [overlapping groups example](#adr-85--validate-and-combine-dispatch-limits).

For `[x].concurrency(1)`, let A and B be fresh actions created in that
order. A takes the slot first. Each row is a separate choice of `x`.

| `x` | A succeeds while B is queued | A fails while B is queued |
|---|---|---|
| `a or b` | Resolve with A's value. | Wait for B. |
| `a and b` | Wait for B. | Resolve with `AndFailed`. |
| `[a, b].earliest(1)` | Resolve with `[valueA]`. | Wait for B. |
| `[a, b].earliest(2)` | Wait for B. | Resolve with `none`. |

In every row B can start when A settles. If the decision wakes the
caller, it can explicitly cancel B before refill (8.3). Otherwise the
runtime can admit B even when `x` has already resolved. There is no
guarantee that both branches start together. Allow enough capacity for
actions that depend on each other externally.

**Alternatives.** Counting three races can admit six actions. Reserving
space for a whole race can strand it forever under a smaller limit.
Fixed batches leave idle slots behind a slow action. One shared sliding
window works for all three coordination operators and ordinary lists.

### ADR 8.3 — Refill slots after evaluating the wait

**Status — User-validated.**

**Problem.** A workflow can be waiting for five successes with only
three requests active. Waiting for the caller to resume before sending
more requests would prevent the fifth success. Sending a replacement
before checking the wait can start work the caller is about to cancel.

```relang statements
let requests = customers.map { fetchInvoices(it.id) }.concurrency(3)
let selection = requests.earliest(5)
let invoices = await selection
requests.cancel()
```

Assume at least five distinct requests. `earliest(5)` can still reach
five because queued actions are pending candidates. On success the
caller receives five values and can read the corresponding handles with
`wait selection`. On impossibility both observations give `none`.
The explicit cancellation runs in either case.

**Decision.** At the next suspension commit all intents, their group
memberships and the wait together. Admit actions in creation order
among those that fit every applicable limit (8.5). Here at most three
can be active. Only admitted, committed work may be sent. For each later event, use
the same execution transaction as in ADR 2.

1. Record each new terminal action outcome. Success, failure or effective
   cancellation releases all the action's slots together, exactly once.
   A duplicate delivery, interim attempt failure, cancellation request or
   uncertain outcome releases nothing. Composite decisions free no slots.
2. Propagate resolutions through the graph. Reevaluate open predicate
   selections even on an event from another branch. Check the current
   observation. A decision can release `wait` while `await` still needs
   accepted members to finish. Refill during that collection too.
3. If the wait permits resumption, run the caller until it suspends again
   or terminates. If `OutcomeUnknown` blocks an otherwise ready caller,
   defer refill until the caller can run or the execution closes (§9.2).
   Apply withdrawals, compensation requests and the owner's
   closure rules before admitting replacements (4.4, 6.2, 6.5).
4. Reapply the admission rule in 8.5 until no action fits. A still-pending
   wait keeps its continuation without executing workflow code. Commit
   the event, decisions, queue, reservations and execution state together.
   Only then may workers send the newly admitted requests.

For example, consider three races and six distinct actions.

```relang statements
let results = await [a or b, c or d, e or f].concurrency(3)
```

Assume A through F were created in that order, with no provider delays.

| Event | Decision | Active after commit | Waiting for a slot |
|---|---|---|---|
| Initial suspension | Wait for three races | A, B, C | D, E, F |
| A succeeds | First race selects A | B, C, D | E, F |
| C fails | Second race still needs D | B, D, E | F |
| D succeeds | Second race selects D | B, E, F | Empty |
| F succeeds | Resume with `[valueA, valueD, valueF]` | B, E | Empty |

The last row assumes the caller leaves the losers alone. They consume
slots until they settle. Likewise, a queued loser remains eligible after
its race resolves. Cancellation through a resolved composite reaches
both kinds of loser (4.6). With `requests.cancel()` above, any requests
still waiting for a slot are withdrawn before another send. Already
dispatched work can succeed despite cancellation.

For eight requests and five consecutive successes, the runtime admits
three initially and one after each of the first four successes. The
fifth wakes the caller. Canceling now withdraws the eighth request and
requests cancellation of the two remaining active actions. Without
`requests.cancel()`, the eighth could still start.

**Recovery.** Persist each group's limit and members, action IDs and
creation ordinals, occupied slots and withdrawals with the operation
table. Restore admitted
but unsent actions under the same reservations. Reconcile uncertain sends
under their original IDs. An authorized retry keeps all its slots. A crash
before the refill commits leaves the event pending. A crash after commit
cannot allocate another replacement for that event. A successful owner
may leave a limited group running under the same cap (6.2). Unsuccessful
closure suppresses new sends.

### ADR 8.4 — Freeze dispatch limits at commit

**Status — User-validated.**

**Problem.** A handle may have crossed a suspension before the caller
configures the list. Whether a worker has physically sent it can depend
on a provider quota or a restart. Branching on that fact would make the
same workflow observe different limits under different schedules.

```relang statements
let tasks = customers.map { fetchInvoices(it.id) }
await timer(1s)
let results = await tasks.concurrency(3)
```

**Decision.** The timer wait commits the queued commands, even though
it observes an unrelated handle (2). The later call leaves those actions
unchanged. This includes committed actions still waiting for a slot.
Warn when the compiler can prove the call is too late. Keep the program
valid and preserve the ordinary positional result.

```text
Warning  This concurrency limit has no effect. All requests already committed.
Here     tasks.concurrency(3)
Earlier  await timer(1s) committed the pending requests.
Help     Apply .concurrency(3) when constructing tasks.
```

For a mixed list, include only pending, uncommitted actions. If A and B
have committed and C and D are new, `[a, b, c, d].concurrency(1)` lets
one of C and D run at a time. A and B keep their original policies.
An already resolved action contributes no work. Before commit each
valid call adds a constraint (8.5). After commit a new call cannot
change any frozen membership. The positive limit check always applies.

**Why.** A helper can suspend conditionally. Even an explicit `await`
can complete synchronously, leaving the commands local. Check actual
commitment dynamically in all cases. A possible suspension alone cannot
justify saying the limit has no effect. If a `map` body can commit its
requests before configuration, explain that risk separately (9.1).
A compiler must never silently
move a limit across a call or change the user's scheduling policy.

### ADR 8.5 — Validate and combine dispatch limits

**Status — User-validated.**

**Problem.** A payment can count toward both a customer's limit and
a provider's limit. Choosing either limit alone could overload the
other. Merging both groups under one limit would serialize unrelated
payments.

```relang statements
let a = charge(alice, stripe)
let b = charge(alice, paypal)
let c = charge(bob, paypal)

[a, b].concurrency(1)    // One payment at a time for Alice
[b, c].concurrency(1)    // One payment at a time through PayPal

let results = await [a, b, c]
```

Assume each call returns a fresh action without suspending. B belongs
to both groups. A and C share neither customer nor provider.

**Decision.** Each `concurrency(n)` call adds an independent constraint
to the distinct, pending, uncommitted actions reachable from its list
(8.2, 8.4). Respect **all** applicable limits. Aliases within a group
count once. An action in two groups uses one slot in each for the same
logical operation. Reversing the two configuration calls preserves both
constraints.

**Validation.** Require a strictly positive `Int`. Check it at the call
before attaching any policy. Zero or a negative value panics locally
(3c.2), even for an empty list or a list of committed actions. A limit
above the number of actions is valid. Omit the call to add no constraint.
For identical members configured before commit,
`tasks.concurrency(10).concurrency(3)` and the reverse order both impose
an effective limit of three. A later call cannot relax an earlier limit.

**Admission.** Use the same rule for initial admission and every refill
after the wait and cancellation checks in 8.3.

1. Among otherwise dispatchable actions with room in **every** applicable
   group, choose the one with the smallest persistent creation ordinal
   in this execution (7.1). Skip blocked actions without reserving any
   capacity for them.
2. Atomically reserve one slot in every applicable group and admit the
   action once. Recheck capacity after each admission. Continue until
   no eligible action remains.
3. On the first terminal outcome, release all the action's reservations
   together, exactly once. A retry or reconciliation retains them.
   A queued action withdrawn before admission held no slots.

| Transition | Alice slot | PayPal slot | Queued |
|---|---|---|---|
| Initial suspension | A | C | B |
| A settles first | Free | C | B |
| C settles | B | B | Empty |
| B settles | Free | Free | Empty |

B is older than C but cannot take the PayPal slot while A occupies the
Alice slot. C can use the PayPal slot immediately. Once B is admitted, the two entries
for B describe one action. If B had been created first, it would have
run alone initially. Creation order gives a predictable choice even when
another choice could fill more slots.

**Ordering.** List order determines positional outcomes (8.1). Durable
resolution order determines default `earliest`. Predicates use acceptance
order (4.8–4.9). Creation order determines
admission among eligible actions. A provider can still delay or reorder
physical sends (13.1). Neither the order of the lists nor the order of
their operands establishes a separate queue for each limit.

**Overlapping composites.** Apply the limits to all the actions reachable
through `and`, `or` and `earliest`, including branches outside the eventual
selection. Keep the composite graph intact for resolution and cancellation.
Assume three fresh actions of the same type created in order A1, A2, A3.

```relang statements
let race = a1 or a2
let pair = a2 and a3
let first = [a3, a1].earliest(1)

[race].concurrency(1)
[pair].concurrency(1)
[first].concurrency(1)

let outcome = await (race and pair and first)
```

Each singleton list configures the actions of one composite. The resulting
groups are {A1, A2}, {A2, A3} and {A3, A1}. Only the actions use slots.
Assume all three succeed and the caller requests no cancellation.

| Event | Composite decisions | Next admission and occupied groups |
|---|---|---|
| Initial suspension | All pending | A1 takes a slot in each of the `race` and `first` groups, despite appearing last in `first`. |
| A1 succeeds | `race` selects `a1` and `first` selects `[a1]`. The outer wait still needs `pair`. | A2 occupies `race` and `pair`. |
| A2 succeeds | `pair` still needs A3. | A3 occupies `pair` and `first`. |
| A3 succeeds | `pair` and the outer join succeed. | None. All slots are free. |

A1's success releases both of its slots. The two composite decisions
neither release extra capacity nor remove their groups. A2 and A3
remain subject to all their limits. Withdrawing them through a resolved
composite can break `pair` (4.6). For example, a caller awaiting only
`race` could call `race.cancel()` immediately after A1 wins and prevent
A2 from starting. Without that explicit call the loser remains eligible.

**Progress.** With `[a, b].concurrency(1)` and `[b, a].concurrency(1)`,
requiring an action to head both lists would block both actions. Here
the older action can start. The same reasoning covers cycles of any
size. Queued actions hold no slots. If no action is admitted, every
group has positive capacity, so the oldest otherwise dispatchable
action must be admitted if one exists. No action can hold one
reservation while waiting to acquire another. A pending composition
holds no slot while it waits for its operands.

This guarantee concerns admission. An admitted external action can
still wait indefinitely for an effect of a queued action. For example,
a long poll for confirmation could occupy the only slot needed to send
the confirmation link. A local `receive<Confirmed>()` consumes no slot
when the application can deliver confirmation as a signal (8.2).

**Recovery.** Persist creation ordinals, all group memberships and slot
owners with the admission decision (8.3). After a crash while B is active,
restore B in both groups under its original ID. No restart can expose a
partial reservation or admit B a second time.

## 9. Sequential collection operations

### ADR 9.1 — Allow ordered effects and suspension in map

**Status — User-validated.**

**Problem.** `urls.map { http.get(it) }` intentionally creates external
work. Requiring a pure transformation would rule it out. Banning only
a direct `await` would still allow the same suspension inside a named
helper. Developers need to predict when the next input can start.

**Decision.** One workflow execution has **one sequential control flow
and one resumable continuation** (2). `map` visits input positions
sequentially in list order.
Each normal invocation contributes exactly one result. It can queue
actions, call helpers, use `wait` or `await` directly and recover locally with
`catch`. If the body suspends, the entire traversal pauses at that
expression. The next position of that traversal waits for this invocation
to finish normally. An explicit return from the enclosing function ends
the traversal instead (9.1a). The same rules hold at every level of a
nested `map`. An empty input produces an empty list without invoking the
body.

**Where the wait happens.** The following functions have the same
return type. Each `http.get` returns a fresh handle without suspending.

```relang program
fn fetchTogether(urls: [String]): [!HttpResponse] {
    return await urls.map { http.get(it) }
}

fn fetchInOrder(urls: [String]): [!HttpResponse] {
    return urls.map { await http.get(it) }
}
```

The first traversal creates every handle before the wait. The requests
can overlap. The second creates one request, waits for its outcome and
only then creates the next. Extracting the second body into a named
helper preserves that order. Both lists keep failures in their original
positions. Neither expression creates parallel lambda invocations.

**Concurrent requests with per-item recovery.** Separate creation from
observation when requests can overlap and each failure needs a fallback.

```relang program
fn fetchPages(urls: [String], fallback: HttpResponse): [HttpResponse] {
    return urls
        .map { http.get(it) }
        .concurrency(3)
        .map { await it catch fallback }
}
```

Assume four requests A through D. The first traversal finishes before
the limit is applied. The second traversal reaches A and suspends.
While the traversal waits, the runtime continues recording outcomes.

| Event | Dispatch and outcomes | Workflow position |
|---|---|---|
| First wait commits | Admit A, B and C. Queue D. | Waiting on A at index 0. |
| B fails first | Save B's failure and admit D (8.3). | The second `map` is still at A. B's fallback has not run. |
| A succeeds while C is pending | Reuse B's recorded failure when its turn arrives. | Append A's value, then the fallback for B. Wait on C at index 2. |

Reading B’s recorded failure adds no suspension. The fallback runs
when the traversal reaches B. The arrival of B's result cannot run the
second invocation ahead of A. A spawned child has its own execution
and can progress concurrently with its parent.

**Diagnostics.** Allow both forms and explain the consequences at the
call site. Trace suspending helpers as well as direct waits (2, 15.2).

- Warn when the body creates fresh work and waits for it before the
  next input. Explain the sequential requests and show how to create
  handles first if overlap is intended. Never reorder effects automatically.
- If a body can commit requests before a following `concurrency(n)` call,
  point to the suspension and explain which requests may escape the
  limit. Reserve the definite no-effect warning for a proven prior
  commit (8.4). Avoid duplicate warnings for the same cause.
- An `await` on an existing input handle alone gives no reason to warn
  about serialized dispatch. The second `map` in `fetchPages` is intentional.

**Recovery.** Save the current index, completed prefix, body locals,
partial expressions and inline call frames with the wait. Resume the
same invocation after a crash. Reuse committed actions and outcomes,
including later inputs that settled early. Repeating uncommitted local
computation follows the ordinary transaction rules (2).

**Scope.** ADR 9.2 extends these rules to the other immediate collection
operations, including short-circuiting searches. Iterations share the
enclosing bindings (9.1b). A `map` inside `earliest` or `compensateWith`
inherits the deferred callback's restrictions (9.3).

### ADR 9.1a — Let return in map exit the enclosing function

**Status — User-validated.**

**Problem.** A warehouse reserves items in order. If the third reservation
fails, the caller wants the original failure immediately. Continuing to
the fourth item would create another external effect. Requiring a loop
would force the caller to maintain a list just to propagate a failure.

```relang program
fn processOrder(items: [Item]): !Order {
    let reservations = items.map {
        await reserve(it) catch return
    }
    return confirmOrder(reservations)
}
```

**Decision.** An inline `map` shares the return boundary of the nearest
lexically enclosing `fn`. Its final expression supplies one element.
An explicit `return value` exits that function, ending every intervening
immediate traversal, including a `map` nested inside a `reduce` (9.2).
Evaluate the return operand before exiting, even if it suspends.
Skip the remaining iterations and the rest of the function. No partial
list is produced.

`catch return` has exactly the meaning of `catch { f -> return f }` (3b.3).
Check the returned value against the function's result type. Reject
propagation if that type excludes `Failure`. In the example, `reserve`
returns `*Reservation` and the inputs are A, B, C and D. On success,
`reservations` has type `[Reservation]`. On failure at C, `processOrder`
returns that same failure. A and B have already succeeded. The workflow
never creates a request for D or calls `confirmOrder`.

**Choosing a return boundary.** A named helper establishes its own `fn`
boundary even when it runs inline and shares the same execution (2).
Assume `reserveOne(item): !Reservation` uses `catch return` internally.

| Expression | Type on normal completion | When C fails |
|---|---|---|
| `items.map { reserveOne(it) }` | `[!Reservation]` | Keep C's failure and visit D. |
| `items.map { reserveOne(it) catch none }` | `[Reservation?]` | Store `none` and visit D. |
| `items.map { reserveOne(it) catch return }` | `[Reservation]` | Return C's failure from the calling function. |

With nested mappings, one `catch return` at the helper call site exits
both traversals. A failure in the first batch skips the rest of that
batch and every later batch.

```relang program
fn reserveBatches(batches: [[Item]]): ![[Reservation]] {
    return batches.map { batch ->
        batch.map { item -> reserveOne(item) catch return }
    }
}
```

**Overlapping requests.** When handles already exist, propagation follows
input order. Given the same four inputs, if B fails while the traversal
waits on A, B can free a slot for D (8.3). If A then fails, the handler sees
A's failure first. If A succeeds, the handler sees B's recorded failure.

```relang program
fn reserveBatch(items: [Item]): ![Reservation] {
    let tasks = items.map { item ->
        reserve(item).compensateWith { release(it.id) }
    }.concurrency(3)

    return tasks.map { task ->
        await task catch { f -> return tasks.compensate(f) }
    }
}
```

The explicit `tasks.compensate(f)` requests cancellation of pending
registered targets and attempts to reverse successful reservations,
including late successes (6.4–6.5). If the call suspends, restore the
active handler, original failure and correction progress. Return `f` if
all corrections succeed or `CompensationFailed` with `original = f` if
any fail (6.4). Finish the return once, without resuming the traversal
(6.8). A plain `catch return` adds no cancellation or compensation.
The owner's terminal policy still applies if the return closes the
execution (6.1–6.2).

**Other transfers.** A `break` or `continue` can target a loop inside the
body. Neither can target a collection operation itself or cross its
lambda boundary to reach an outer loop (9.2). Use an explicit loop for
skipping inputs or stopping traversal while remaining in the function.
There are no labeled returns in v0.1.
An `earliest` predicate or `compensateWith` handler can outlive its defining
function. Reject any return across either deferred boundary, including
through a nested `map` or `catch` handler. A named helper called there
can still return to its own caller subject to the usual effect rules.

**Why.** Sequential execution keeps the enclosing function active across
suspension (9.1). The ordinary rules for `return` and `catch` therefore
express early exit without a dedicated fallible mapping operation.
Treating `return` as local to an iteration could silently start more work
after a failure. The final expression already covers per-item outcomes.

### ADR 9.1b — Share enclosing bindings with inline map

**Status — User-validated.**

**Problem.** A workflow wants running totals for invoices whose amounts
can arrive in any order. Each iteration needs the total from the preceding
input. Can it update the same local variable across waits? Can a child
execution update that variable too?

```relang program
fn runningTotals(amounts: [*Int]): ![Int] {
    var total = 0
    return amounts.map {
        let amount = await it catch return
        total = total + amount
        total
    }
}
```

**Decision.** An inline `map` reads the same lexical bindings as its
enclosing block. It may read `let` and `var` and reassign a visible `var`
under the usual type rules (1). Writes are visible immediately to the
rest of the body, later iterations and the enclosing code. A variable
declared inside the body is fresh per invocation. Nested mappings use
the nearest visible binding. Shadowing creates a separate binding.
These rules also apply inside an immediate `catch` handler in the body.

**Suspension and recovery.** For amounts 60, 30 and 50, successful
completion yields `[60, 90, 140]` even if the third handle settles first.
If the second wait suspends, save `total = 60`, the completed prefix
`[60]` and the current position together (2, 9.1). On resume the body
continues with the same enclosing binding. A crash cannot count the
first amount twice. If the second wait fails, `catch return` exits the
function before adding the second amount or visiting the third (9.1a).

**Spawning from the body.** `spawn` targets a named `fn`. The body can
queue a child call and pass the current value of a variable as an
argument. Evaluate arguments when recording the command. Only
transferable values can cross into the child's separate execution.

```relang program
fn formatRow(row: String, position: Int): String = "${position}. ${row}"

fn numberRows(rows: [String]): [!String] {
    var position = 0
    let tasks = rows.map { row ->
        position = position + 1
        spawn formatRow(row, position)
    }
    return await tasks
}
```

For three rows the parent records positions 1, 2 and 3. By the time the
wait commits the commands, `position` is 3. Each child receives its own
recorded integer. Children can overlap after commit. None can access
the parent's variable, return from the parent or receive its handles.

The lambda itself cannot be spawned in v0.1, even if it reads no locals.
The grammar requires a function path and an argument list.

```relang reject
spawn { "ready" }
```

**Scope.** The same binding rules apply to the other immediate collection
operations in 9.2. A named helper receives explicit arguments. Both deferred
callbacks retain immutable values (9.3). They cannot read or write an
enclosing `var`. Copy the value to a `let` before registration if the
handler needs the current iteration's value.

**Why.** Sequential execution gives every read and write a defined order,
including across suspension. Requiring a separate loop for a counter or
running total would add bookkeeping without protecting against concurrent
writes. Sharing a live binding with a child would allow two executions
to change it independently and would couple their recovery.

### ADR 9.2 — Allow effects in immediate collection lambdas

**Status — User-validated.**

**Problem.** A workflow tries warehouses in priority order until one
reserves the order. The next request depends on the preceding answer.
The earlier draft allowed a suspending helper in `find` but rejected the
same wait written directly. Requiring a pure predicate would force this search
into a loop.

```relang program
fn reserveOrder(warehouses: [Warehouse], order: Order): !Warehouse? {
    return warehouses.find { warehouse ->
        await reserveIfAvailable(warehouse.id, order) catch return
    }
}
```

Assume `reserveIfAvailable` returns `*Bool`. A decline yields `false`.
If A declines and B reserves the order, `find` returns B and never
creates a request for C. If all decline, the result is `none`. A failure
at B exits `reserveOrder` with that failure. Replacing `find` with `filter`
would keep visiting warehouses after B and could make more reservations.

**Decision.** Apply the immediate `map` rules (9.1–9.1b) to `filter`,
`find`, `any`, `all`, `reduce` and `sortedBy`. Each body runs on the
caller's single control path. It can suspend at `wait` or `await` or through a helper,
queue actions, spawn named calls, cancel work and register or perform
compensation. It may read and reassign visible `var` bindings. Each
invocation has fresh locals. The same rules apply at every nesting level.

The final expression supplies the value required by the operation.
`return` and `catch return` exit the nearest enclosing `fn` through any
intervening immediate traversals. A named helper keeps its own return
boundary. A `break` or `continue` must target a loop inside the same
body. A return or panic stops traversal with no partial result.

**Order and stopping.** Invoke the body once per visited input position
in list order, including repeated positions. Finish the current invocation
before starting another. An empty input never invokes the body.

| Call | Normal traversal and result | Empty input |
|---|---|---|
| `map` | Visit every input and collect the body results in order. | `[]` |
| `filter` | Visit every input and keep the original elements whose predicate returns `true`. | `[]` |
| `find` | Return the first matching element, or `none` if no element matches. | `none` |
| `any` | Stop at the first `true`, otherwise return `false`. | `false` |
| `all` | Stop at the first `false`, otherwise return `true`. | `true` |
| `reduce(initial)` | Pass the accumulator and each element to the body. Return the final accumulator. | `initial` |
| `sortedBy` | Compute every key in input order. Sort on cached keys, preserving input order for ties. | `[]` |

Even for an already ordered list, `sortedBy` must preserve observable
key evaluations. Comparisons never invoke the selector. A read such as
`tasks.filter { it.hasSucceeded() }` observes each handle when visited.
It adds no wait and offers no simultaneous snapshot or completion order
guarantee.

**Creating work and observing it.** Compare two ways to ask reviewers
for approval. Here a failed request counts as a negative answer.

```relang statements
let approved = reviewers.any {
    await requestApproval(it.id) catch false
}
```

```relang statements
let requests = reviewers.map { requestApproval(it.id) }
let approved = requests.any { await it catch false }
```

In the first form, a positive answer prevents the remaining requests
from being created. In the second, the first pending wait commits all
queued requests together (2). The observations still follow input order.
Stopping a traversal neither cancels nor compensates existing work
(6.1–6.5). The owner's terminal policy still applies. Use `earliest`
for selection in resolution or predicate acceptance order (4.11).

**Suspension and recovery.** An input can settle before it is visited.
Preserve the current position, active expression, call frames, locals,
enclosing bindings and any partial result. This includes accepted
elements, the current accumulator or keys already computed. Resume the
same invocation. Reuse committed outcomes and effects. Local computation
since the last commit may repeat (2).

```relang program
fn totalAmount(invoices: [Invoice]): !Int {
    return invoices
        .map { fetchAmount(it.id) }
        .concurrency(3)
        .reduce(0) { sum, task ->
            sum + (await task catch return)
        }
}
```

If the first amount is 60 and the second wait suspends, restore the
accumulator at 60 even if the third amount has arrived. A failure at
the second position exits `totalAmount` before the third addition.
Dispatch can continue under the existing limit while the reducer waits
(8.3).

**Diagnostics.** Apply the serialization warning in 9.1 to each immediate
operation. For `customers.sortedBy { await fetchScore(it.id) catch 0 }`,
explain that each new request finishes before the next starts. Trace
equivalent waits inside helpers. Waiting on an existing handle alone,
as in `totalAmount`, warrants no serialization warning.

Short-circuiting and effects alone warrant no warning. Tooling may show
an informational hint about the stopping condition and which later
calls may be skipped. Never automatically move requests ahead of a
traversal or introduce concurrency. Such a rewrite could contact C
even when B alone would have sufficed (15.2).

**Deferred callbacks.** Both `earliest` and `compensateWith` can run
callbacks after the defining function returns. Neither callback may
suspend or return from its defining function (9.1a, 9.3). An immediate
traversal nested inside either callback inherits that callback's effect
restrictions. An ordinary `find` can await a request. A `find` inside a
compensation handler or selection predicate cannot.

**Why.** The operation determines which elements are visited. The same
rules for effects, bindings and returns then apply at each visit. This
lets a developer move a wait into a predicate or reducer without creating
another execution path or losing the ability to stop early.

### ADR 9.3 — Check effects through helpers and captured values

**Status — User-validated.**

**Problem.** A workflow can wait for two approvals or a deadline.
Suspending on Alice inside the selection predicate could delay inspection
of Bob and Carol and prevent the caller from reacting to the timer.
Likewise, a compensation handler waiting for a refund could delay the
start of an independent cancellation. Running each callback as a separate
continuation would require scheduling and restoring several independently
resumable computations inside one execution.

**Decision.** Keep one sequential control flow and one resumable
continuation per execution (2). Both deferred callbacks must finish
without suspending. Their permissions differ because a predicate can run
again on every event, while a handler is responsible for queuing
corrective work. Report violations as compile-time errors.

| Capability | Immediate collection body | `earliest` predicate | `compensateWith` handler |
|---|---|---|---|
| Read immutable bindings and inspect recorded handle state | Yes | Yes | Yes |
| Declare and update invocation-local variables | Yes | Yes | Yes |
| Read or reassign an enclosing `var` | Yes | No | No |
| Create actions, configure dispatch or spawn a named child | Yes | No | Yes |
| Suspend directly or through an inline helper | Yes | No | No |
| `return` or `catch return` targeting the defining `fn` | Yes | No | No |
| Normal result | Determined by the collection operation | `Bool` | One corrective handle `*U` or a list `[*U]` |

The immediate column describes an ordinary call site. A nested traversal
inherits all restrictions of its enclosing callback (9.2). For example,
a `map` inside an `earliest` predicate can increment a counter local to
that predicate invocation. It cannot change a counter declared outside
the predicate.

**Selection.** Require a pure, deterministic predicate evaluated against
the current snapshot (4.9). A status or data read can observe a different
value on the next pass. It never waits for a new event. For example, with
`reviews: [*Bool]`, the caller can wait for two positive answers.

```relang statements
let quorum = reviews.earliest(2) { it.value() ?? false }
let deadline = timer(30s)
let winner = wait (quorum or deadline) catch return
```

Both handles exist before the first predicate pass. If Alice is pending
and Bob and Carol approve, the quorum can win without Alice. The
alternative `reviews.earliest(2) { await it catch false }` is a static
error. Spawning an audit request would also be an error, even if the
predicate discarded its handle and never suspended.

**Compensation.** Check the handler against the successful payload type
at registration (6.3). It may inspect state, queue corrective actions
and configure their dispatch. It must yield a handle or a list of
handles. A `map` returning corrective handles is valid. An `await`
inside that `map` is a compile-time error. For a correction that needs
to wait between steps, return a named child's handle.

```relang program
fn cancelBooking(id: String): !Unit {
    let policy = await fetchCancellationPolicy(id) catch return
    return await cancelFlight(id, policy)
}

fn reserve(trip: Trip): *Flight {
    return bookFlight(trip).compensateWith {
        spawn cancelBooking(it.id)
    }
}
```

The handler queues the child only when compensation is requested.
The child's `await` and `catch return` belong to its own execution.
The usual transfer rules apply to its arguments and result (9.1b).
Calling a suspending helper inline in the handler is an error, even
when that helper eventually returns an awaitable.

**Captures and control flow.** Save immutable, checkpointable captures
by value at registration. An immutable handle binding preserves the
logical identity for subsequent snapshot reads. Reject even read-only
access to an enclosing `var`. To retain its current value, copy it
explicitly before constructing the callback.

```relang statements
var reason = "Customer request"
let savedReason = reason
let booking = reserveRoom(trip).compensateWith {
    cancelRoom(it.id, savedReason)
}
reason = "Schedule change"
```

The handler retains `"Customer request"` across a return or restart.
Using `reason` directly would be a static error. Resolve each write to
its actual binding. A helper's private accumulator remains local. A
named helper can return from its own body, including with `catch return`.
Reject either form of return across a deferred boundary (9.1a).

**Transitive checks.** Check every potentially executed path, including
fallbacks, `catch` handlers, nested traversals and recursive helpers.
Propagate effects through recursive calls until the inferred sets
stabilize. Reject a call at a restricted site if its effects cannot be
shown to satisfy the contract. Treat `wait`, `await`, `compensate` and
`compensateLosers` as potentially suspending even for already settled
inputs. Creating work, registering compensation and changing dispatch
limits are effects even when their results are discarded. Distinguish
queuing a child from executing its body. Check a deferred body under its
own contract separately from the effects of registration.

**Why errors?** A warning would admit a callback that could block the
only continuation. Independent suspended callbacks would need rules for
resumption order, overlapping predicate passes and unfinished invocations
when a selection closes. Defer those semantics beyond v0.1. Recovery
restores the caller's continuation, accepted candidates and corrective
operation identities (4.9, 6.8).

## Decisions 10 through 15

All 18 records in this section are user-validated.

| Topic | ADRs |
|---|---|
| [10. Domain types, equality and handle inspection](#10-domain-types-equality-and-handle-inspection) | [10.1](#adr-101--use-nominal-records-for-distinct-domain-values) · [10.2](#adr-102--require-explicit-numeric-conversions) · [10.3](#adr-103--widen-the-result-type-of-a-handle-without-changing-identity) · [10.4](#adr-104--keep-immutable-metadata-fields-and-snapshot-methods) · [10.5](#adr-105--keep-conversion-diagnostics-separate-from-ordinary-absence) · [10.6](#adr-106--separate-integer-precision-from-time-bounds) |
| [11. Closed types and pattern matching](#11-closed-types-and-pattern-matching) | [11.1](#adr-111--use-union-aliases-and-check-coverage-by-variant) · [11.2](#adr-112--defer-record-destructuring-in-match-patterns) |
| [12. Source syntax and parsing](#12-source-syntax-and-parsing) | [12.1](#adr-121--use-positional-and-named-arguments-for-construction) · [12.2](#adr-122--parse-the-new-operators-without-type-directed-regrouping) |
| [13. Language semantics and runtime policy](#13-language-semantics-and-runtime-policy) | [13.1](#adr-131--separate-observable-guarantees-from-deployment-choices) · [13.2](#adr-132--carry-committed-work-across-successful-parent-closure) · [13.3](#adr-133--correlate-failures-with-the-operation-that-produced-them) |
| [14. Evolution and compatibility](#14-evolution-and-compatibility) | [14.1](#adr-141--classify-source-changes-independently-of-resume-compatibility) · [14.2](#adr-142--pin-portable-recovery-to-compatible-code-and-state) |
| [15. Diagnostics and developer tooling](#15-diagnostics-and-developer-tooling) | [15.1](#adr-151--share-one-diagnostic-across-cli-and-editor) · [15.2](#adr-152--show-inferred-behavior-and-limit-automatic-edits) · [15.3](#adr-153--explain-the-outcome-of-a-durable-workflow-across-restarts) |

## 10. Domain types, equality and handle inspection

### ADR 10.1 — Use nominal records for distinct domain values

**Status — User-validated.**

**Problem.** A payment ID and an order ID can both arrive as strings. A
transparent alias improves documentation but cannot prevent swapping them.

**Decision.** Preserve the distinction between transparent aliases and nominal
records. Use a single-field immutable record for a domain value with its own
identity. Require explicit construction and projection across the boundary.
The ordinary call rules (12.1) allow `OrderId(raw)` or `OrderId(value: raw)`.

```relang program
type OrderId { value: String }
type PaymentId { value: String }
type Label = String

fn orderKey(id: OrderId): String = id.value

fn example(): String {
    let order = OrderId("42")
    let payment = PaymentId("42")
    // orderKey(payment)  // Rejected despite the same field shape
    return orderKey(order)
}
```

**Why.** Making aliases nominal would break existing abbreviations. A new
`distinct` declaration, implicit conversions or a special scalar wrapper
would add rules for equality, decoding and transfer. Records already have
these rules. The extra `.value` makes extraction visible.

**Limit.** A nominal record prevents mixing domains. It cannot prove the
string is well formed. Use an ordinary validation function returning an
optional or a domain result. The ordinary record wire shape includes the
`value` field. Explicitly extract the scalar when an adapter requires it.

### ADR 10.2 — Require explicit numeric conversions

**Status — User-validated.**

**Problem.** A stream offset can exceed the range where binary64 represents
every integer. Under the draft promotion rule, comparing the next offset
with a floating-point cursor can silently skip a record. Passing the offset
to a helper with a `Float` parameter can lose the same bit before the
comparison even runs.

```relang statements
let next: Int = 9007199254740993
let cursor: Float = 9007199254740992.0
// next > cursor                        // Compile error
let rounded = (next as Float) > cursor  // false
let exact = next > (cursor as Int)      // true
```

**Decision.** Follow Rust's requirement for explicit numeric conversions.
An integer literal such as `42` has type `Int`. A literal with a decimal
point or exponent, such as `42.0` or `42e0`, has type `Float`. Expected
types and constant folding never convert one to the other, even for an
exactly representable value.

| Context | Compile error | Explicit choice |
|---|---|---|
| Equality and ordering | `42 == 42.0`, `next > cursor` | `42.0 == 42.0`, `next > (cursor as Int)` |
| Arithmetic | `7 / 2.0`, `next +? 1.0` | `7.0 / 2.0`, `next +? 1` |
| Initialization and reassignment | `let y: Float = 0`, `x = 1` for a mutable `Float` | `var x = 0.0`, then `x = 1.0` |
| Arguments to `scale(value: Float)` | `scale(42)`, `scale(value: next)` | `scale(42.0)`, `scale(value: next as Float)` |

Check both directions at compile time. Apply the same rule to typed
returns, fields, collection elements, defaults and calls to built-ins,
actions and spawned functions. Discard overloads that need a numeric
conversion. A diagnostic identifies both types and leaves the conversion
choice to the author.

**Operators and casts.** All six numeric comparisons and binary numeric
operations require the same numeric type. Safe arithmetic permits optional operands
with the same underlying type (3c.2.2). A type error cannot yield `none`.
Remainder stays integer-only. Keep ReLang's [conversion rules](relang-operators-proposal.md#81-type-conversion-as)
(3c.2.4). `as Float` can round. `as Int` requires a finite, integral value
and panics on mismatch. Use `as? Int` for an untrusted cursor
and handle `none`. The cast can only recover the value the cursor holds.

**Why.** Exact mixed comparisons would solve the offset comparison alone.
A single rule also shows where arithmetic, assignment or a call might
round. It keeps `7 / 2` equal to `3` in every context. To obtain `3.5`,
choose floating-point operands before dividing.

**Types and recovery.** An `Int` still fits `Int | Float` as the integer
alternative. Two values of this union holding `42` and `42.0` compare
unequal by variant. No implicit element conversion occurs in collections.
Explicit conversions alone required no wire change for the former
`int64` and `double` alternatives. Restore the saved type and value, including
rounding performed before suspension. Larger integers require [versioned
snapshot support](relang-spec-v0.1-canonique.md#integer-snapshot-compatibility) under 10.6.

### ADR 10.3 — Widen the result type of a handle without changing identity

**Status — User-validated.**

**Problem.** A deadline and a request have different outcome types. The
selection needs a common element type, while each branch still needs its
original precise result.

```relang statements
let request = fetchUser(id)
let deadline = timer(30s)
let inputs = [request, deadline]             // One common handle type
let first = inputs.earliest(1)
let handles = wait first catch return       // [*(User | Timestamp)]?
if handles != none {
    if handles[0] == deadline {
        return Timeout
    }
    return await request                    // !User
}
return Unavailable                          // Both failed
```

**Decision.** For a nonempty list literal of handles, infer a common
element type whose result is the normalized union of success types. When all source types are known, also
form their normalized union. Here the element type is
`Awaitable<User | Timestamp, *User | *Timestamp>`. If any element
hides its source, keep only the common `*(User | Timestamp)` on that
path. Annotations cannot recover a hidden source (4.10).
Permit widening `*A` to `*(A | B)` because clients can read a result but
cannot write one. Preserve the underlying identities and all metadata.
Apply the same rule to the inferred handle type produced by the arms of a
transformation. An empty list needs an expected type.

**Equality.** Compare any two handles by logical identity, even with
different result types or hidden sources. The comparison yields `Bool`
without narrowing either operand. Await the original `request` for `!User`.
Structural equality of products, records and collections containing
handles stays deferred. A handle anywhere in a type still prevents
transfer across an execution boundary.

**Compensation.** Widening `[stock, payment, shipment]` in 6.7 preserves
each registration. A handler attached before widening still receives its
original success type. The list stores handles and can reverse their
effects without extracting a common payload. The same widening
allows a handler to return `[a and b, c]` when the join and C have
different result types. Each remains one correction (6.4).

**Why.** Wrapping each branch in a distinct record would add work just to
identify a winner. Erasing to `Any` would lose exhaustiveness. Widening keeps
`*(T?)` distinct from `*T?`. An optional handle needs explicit handling before
it can participate in selection.

### ADR 10.4 — Keep immutable metadata fields and snapshot methods

**Status — User-validated.**

**Problem.** A handle's identity stays fixed. An observation such as
the availability of its result can change after suspension. Readers
need to know which information a saved value represents.

**Decision.** Keep immutable metadata as fields. Use read-only methods
for observations of the current transaction's state on every `*T`.
None of these reads submits work, processes another event or suspends.

| Member | Type | Meaning |
|---|---|---|
| `id`, `createdAt` | `String`, `Timestamp` | Stable logical identity and creation time |
| `isResolved()` | `Bool` | A terminal decision exists |
| `hasSucceeded()`, `hasFailed()` | `Bool` | Which decision was recorded, both false while pending |
| `resolvedAt()` | `Timestamp?` | Committed decision time, absent while pending |
| `value()` | `T?` | Available success value, `none` during collection or on absence |
| `failure()` | `Failure?` | Recorded failure, absent otherwise |

```relang statements
let ready = task.isResolved()
let outcome = await task
record(task.id, ready, task.isResolved())
```

**Why.** The field spelling distinguishes stable metadata from a fresh
observation. A successful selection can still be collecting its payload
(4.13). Use `wait` to identify selected handles and `await` for outcomes.
`value() == none` alone cannot distinguish pending work from successful
absence. Coordination operations such as `cancel()` keep their call syntax.

**Durability.** If `ready` was false at suspension, recovery preserves
that value. A fresh call after resumption can return true. Snapshot
reads in a deferred predicate follow the capture rules in 9.3.

### ADR 10.5 — Keep conversion diagnostics separate from ordinary absence

**Status — User-validated.**

**Problem.** `data as? User` loses the reason for a mismatch. Returning a
runtime failure for malformed input would reintroduce a local failure category
removed by 3c.1.

**Decision.** Keep exactly the two cast forms in 3c.2.4. For v0.1, report
a failing field path, expected type and observed kind in a strict cast's panic
diagnostic when known. Omit raw payloads. An optional cast returns only
absence on mismatch. Use a typed application decoder when callers must handle
detailed validation issues as data. Defer a general-purpose decoder API.

```relang program
type InvalidProfile { field: String, reason: String }
fn readProfile(input: Json): User | InvalidProfile {
    return match input as? User {
        user: User -> user
        none -> InvalidProfile(field: "profile", reason: "Unexpected shape")
    }
}
```

**Why.** A third cast operator would blur the distinction between absence,
invalid domain input and remote failure. The example can report a coarse
issue. A decoder needing individual field errors must validate those fields
explicitly. An optional cast cannot reconstruct details it discarded.

### ADR 10.6 — Separate integer precision from time bounds

**Status — User-validated.** Revises 3c.2 and the representation assumptions of 10.2.

**Decision.** Exact integers preserve every Protobuf `uint64` identifier without a second unsigned type, signed reinterpretation or rounding through binary64. Keep time values in signed milliseconds so scheduling and persisted instants have fixed bounds. Strict time overflow panics and safe operations yield absence. Resource quotas and deployment errors instead suspend the execution with host diagnostics. Treating either as a panic would make a deployment constraint permanently terminate valid code. Returning absence would let a quota change program control flow.

**JSON construction.** Insert a finite nonzero `Float` as its shortest round-tripping decimal so a computed `0.1` compares equal to a provider decimal 0.1. Both zeros become JSON zero. JSON cannot represent infinity or NaN. Inserting either violates the construction invariant and panics before dispatch, including when a provider number such as `1e400` first decoded to an infinite `Float`. Silently substituting null or a string would change the payload. Existing JSON numbers retain their exact value.

**Recovery.** Pin the profile across child creation and resume. Preserve JSON numbers exactly and version the integer format independently of code identity. See canonical §§3.4–3.6, 4.1, 4.3, 4.7, 6.5 and 9.3.

## 11. Closed types and pattern matching

### ADR 11.1 — Use union aliases and check coverage by variant

**Status — User-validated.**

**Problem.** A new business outcome can invalidate an otherwise reasonable
two-way decision. A catch-all makes that change invisible. A runtime type
test alone discovers the omission only when the new case occurs.

**Decision.** Use transparent union aliases over independent nominal records.
Use normal imports and visibility. Only the runtime can construct failures.

```relang program
type Decision = Approved | Declined
type Approved { reviewer: String }
type Declined { reason: String }

fn summary(value: Decision): String {
    return match value {
        a: Approved -> a.reviewer
        d: Declined -> d.reason
    }
}
```

**Why.** The union already lists all alternatives. Adding `Deferred` to
`Decision` makes an incomplete match fail at compile time. Defining another
union that includes `Deferred` leaves existing matches on `Decision` intact.

**Coverage.** Check normalized alternatives after expanding aliases, optionals
and `!T` (3b.1). Matching `!Decision` requires covering `Failure` as well as
the decision variants. A union arm covers its remaining variants.
Count each variant once even if the alias and the alternative both appear in
the union. A final `_` deliberately accepts future variants. Do not silently
add it as a fix. Subjectless matches still need their final fallback.
Include `CompensationFailed` (6.4) in the runtime-owned `Failure` membership
list. `CompensationError` is a detail record. Adding it as another
failure variant would require an extra, unreachable match arm.

### ADR 11.2 — Defer record destructuring in match patterns

**Status — User-validated deferral.**

**Problem.** When handling a decision, the caller often needs only the
reviewer or the reason. Should `Declined { reason } -> explain(reason)`
bind the field directly in the pattern?

**Decision.** Defer record patterns beyond v0.1. Use `is Type` to narrow
a named subject in the arm. For the `Decision` variants in 11.1, this
requires no intermediate binding.

```relang statements
match decision {
    is Approved -> notify(decision.reviewer)
    is Declined -> explain(decision.reason)
}
```

When the subject is an expression, `name: Type` binds the whole value in
the selected arm. Here `requestDecision()` returns `*Decision`. A local
`let` gives a frequently used field a name.

```relang statements
match await requestDecision() {
    a: Approved -> notify(a.reviewer)
    d: Declined -> {
        let reason = d.reason
        audit(reason)
        explain(reason)
    }
    f: Failure -> report(f)
}
```

**Why.** Both forms keep the whole record available. For a single read,
a field pattern would repeat the field name and introduce a local that
could shadow another binding. A separate `let` makes that choice explicit.
Revisit the trade-off if a future version needs to select an arm by a
field's value or a nested pattern. No future spelling is reserved.

**Scope.** Keep product patterns, record bindings inferred from the source type such as
`let { reason } = d` and the coverage rules in 11.1. An arm may
test a field with an ordinary `if` or `match` in its body. The decision
about record construction (12.1) is independent. As for any `match`,
evaluate the subject once and preserve the selected arm and its live
bindings across suspension.

## 12. Source syntax and parsing

### ADR 12.1 — Use positional and named arguments for construction

**Status — User-validated.**

**Problem.** The draft parsed `Point { x }` and `xs.map { it }` alike.
Recognizing a field shorthand or a trailing lambda required name lookup.
Mandatory labels would resolve this ambiguity but make a simple domain
wrapper verbose. Positional arguments have their own risk. Swapping the
sender and recipient of a transfer can still type-check.

**Decision.** Use the same parenthesized argument list for functions,
record constructors and signal payloads.
Allow positional, named and mixed calls regardless of the number of fields.
Resolve a qualified or unqualified name in the ordinary namespace. Reject
conflicting declarations. Only functions can be `spawn` targets. Only
the runtime can construct failure variants.

```relang program
type AccountId { value: String }
type Transfer {
    sender: AccountId
    recipient: AccountId
    amount: Int
    memo: String?
}

fn transfer(sender: AccountId, recipient: AccountId, amount: Int): Transfer {
    Transfer(sender: sender, recipient: recipient, amount: amount)
}
```

```relang statements
let alice = AccountId("alice")
let bob = AccountId(value: "bob")

let a = Transfer(alice, bob, 100)                     // Warning
let b = transfer(alice, bob, amount: 100)             // Same warning
let c = Transfer(alice, recipient: bob, amount: 100)  // OK
let d = transfer(sender: alice, recipient: bob, amount: 100)
```

**Binding.** Bind the positional prefix in declaration order. Bind the
remaining arguments by name in any order. Reject a positional argument
after a named one, unknown names, duplicate bindings and missing required
arguments. Apply ordinary type checks (10.2). Use `Marker()` for a
fieldless record. An omitted field takes its declared default, or `none`
if optional without a default. A function parameter still needs an
explicit default to be omitted.

**Compiler warning.** After resolving a valid call, group the parameters
supplied positionally by their normalized declared type, even across intervening
types. Ignore a repeated group when every argument is a bare identifier
spelled exactly like its corresponding parameter. These names already show
the mapping. Warn once per call for the remaining repeated groups and
include their affected names, argument locations and types (§10.3).
Apply the rule to constructors and function calls, including `spawn`,
built-ins and action bindings. Exclude the receiver, named arguments and
omitted defaults. Transparent aliases count as their underlying type.
Distinct nominal types such as `OrderId` and `PaymentId` stay distinct.

A warning leaves the call valid. Suggest naming the affected arguments
and any following positional arguments, preserving evaluation order.
The author must check the intended mapping. Labels derived from a changed
declaration can perpetuate a swap (15.2).

**Why.** A single rule keeps `OrderId(raw)` concise without making
construction depend on record size. Adding a trailing defaulted field
preserves the call. Reordering two fields of the same type can silently
change positional meaning. Explicit labels protect that mapping.
The same risk occurs in functions, so the warning follows the call.

**Evaluation and migration.** Evaluate supplied expressions once in
source order, then missing defaults in declaration order. Preserve
partial values and the next step across suspension. Keep record field
names and serialized values unchanged. Apply the usual version checks
(14.2). Migrate old initializers by name, including shorthand (14.1).
Keep braces for declarations, bindings such as `let { x } = p`,
blocks, object literals and lambdas. In expression position `Point { x }`
now parses as a trailing lambda and is invalid for a record (12.2).

### ADR 12.2 — Parse the new operators without type-directed regrouping

**Status — User-validated.**

**Problem.** A wait can cover a selection, a trailing predicate and a race
before reaching a failure handler. Chained navigation must identify
which accesses are optional before type checking.

**Decision.** Keep `wait` and `await` exclusively in prefix position.
Reject both after `.` or `?.`. Parse `earliest` as an ordinary member call.
Parse constructors as calls (12.1). The parser recognizes a trailing
lambda in `xs.map { it }` without consulting a symbol table.
Both prefixes have the same precedence and group from the right. Keep each safe operator
at the precedence of its strict counterpart. Lex `?.` and `?[` as separate single tokens.
Both `[` and `?[` must start on the same line as the preceding token.
Reject a bare `?` after an index or slice. Keep `[T]?` in type syntax.
In expressions, postfix `!` binds to its immediate operand before prefix
operators.

**Failure handling.** Parse `catch` as the loosest operator, below `wait`,
`await` and `??`. Group successive handlers from the left. A leading `catch` can
continue the preceding expression on the next line. After `catch`, consume
the single token `return` for propagation (3b.3). It takes no argument.
Require a new line before a separate statement immediately following
`catch return`. Otherwise `catch return default` could silently start a
second statement with `default`. A separate statement after an ordinary bare
`return` must also start on a new line (§10.1). A return value must start
on the same line as `return`. There is no prefix `try` operator.

In the local forms (3b.2), `{ name -> ... }` introduces a handler with one
binding. Other fallbacks are ordinary expressions, including identifiers
such as `default`, literals such as `none` and object literals.

**Type syntax.** Parse the `!` from 3b.1 and the handle prefix `*` from
right to left, before the optional suffix `?`, product `&` and union `|`.
Use parentheses to apply a prefix to a whole product or union. Keep the
removed cast spelling `as!` reserved for a migration diagnostic (3c.2.4).
Otherwise an old `payload as! User` could parse as `payload as !User`.

| Source | Reading |
|---|---|
| `!User?` | `(!User)?`, equivalent to `!(User?)` after union normalization |
| `!*User` | `!(*User)` |
| `*!User` | `*(!User)` |
| `!A & B` | `(!A) & B`. Write `!(A & B)` for a fallible product. |
| `(payload as? User)!` | Force the optional result of the cast |
| `wait a or b catch return` | `(wait (a or b)) catch return` |
| `await wait selection catch return` | `(await (wait selection)) catch return` |
| `(wait race catch return) == deadline` | Compare the winning handle after propagation. Parentheses keep equality outside `wait`. |
| `await a or b catch return` | `(await (a or b)) catch return` |
| `await a catch await b catch c` | `((await a) catch (await b)) catch c` |
| `await a catch await b catch return` | `((await a) catch (await b)) catch return` |
| `await a catch return catch b` | Reject the second `catch`. The first leaves no failure to handle. |
| `await (start() catch return)` | Return early if startup fails. Otherwise await the handle. |
| `(findName(id) catch "Offline") ?? "Guest"` | Handle failure first, then absence. |
| `await a catch { f -> report(f) }` | Bind `f` only in the failure branch of `(await a)`. |
| `await book().compensateWith { undo(it.id) } catch return` | Attach the handler to the handle before awaiting. The trailing lambda binds `it`. |
| `await group catch { f -> return group.compensate(f) }` | The handler binds `f`. The correction finishes before the return. |
| `await urls.map { fetch(it) }.concurrency(3).earliest(2) catch return` | The full method chain is the operand of `await`. Apply `catch return` to the resulting outcome. |
| `[a, b and c].compensate(f)` | One call on two list entries. Traverse A, B and C and preserve `f` (6.4–6.5). |
| `await task!` | `await (task!)` for an optional handle |
| `(await task catch return)!` | Propagate failure, then force an optional success |
| `await reviews.earliest(2) { approved(it) } catch return` | The predicate belongs to `earliest`. Await its handle before applying `catch`. |
| `items[i]?.name` | Strict index followed by optional navigation |
| `items?[i]?.name` | Optional index followed by optional member access |
| `a +? b *? c` | `a +? (b *? c)` |

**Why.** Moving `!` to the result only when the operand happens to be a handle
would bring back the exception removed in 3a. If `task` is a plain handle,
reject `await task!` and explain both possible intentions. Parentheses are
the explicit way to change the grouping. Keep the draft's same-line rule for
an index or call suffix and apply the existing binary minus line rule to `-?`.
In 6.7, the opening parenthesis on the line after `payment.compensate()`
starts a new statement.


## 13. Language semantics and runtime policy

### ADR 13.1 — Separate observable guarantees from deployment choices

**Status — User-validated.**

**Problem.** The same workflow may run against a test adapter and a production
provider with different quotas, delivery guarantees and timeouts. Source-level
retry loops can accidentally turn one logical operation into several charges.

**Decision.** Specify the behavior a workflow can observe. Keep provider policy values
and physical scheduling in the runtime, subject to the caller's dispatch
limits (8.2–8.5). Capture the effective policy, binding
version, deadline and attempt budget with the operation intent before dispatch.
Apply an action override before its family default. With no retry configuration,
allow one attempt. A later policy change applies to new operations.

| Language or portable runtime contract | Deployment choice |
|---|---|
| One logical identity and at most one observed terminal outcome | Provider, transport and worker placement |
| One event per execution transaction, including any resumption and cancellation before the next suspension (2, 4.4) | Storage engine and scheduling across executions |
| Input positions for list waits and durable order for selection (4.7–4.8, 4.11) | Provider capacity and physical delivery order |
| Creation order among eligible actions, atomic reservations across all groups and cancellation before refill (8.2–8.5) | Additional provider quotas and worker scheduling |
| Immediate cancellation requests, parallel compensation, explicit sequencing and error order (6.4–6.8) | Provider capacity and physical overlap within those constraints |
| No unsafe repeat of an uncertain effect | Permitted retries, attempt limit and backoff within that constraint |
| Observable timeout, cancellation and parent closure semantics | Configured deadline and provider cancellation mechanism |

**Example.** With `await urls.map { fetch(it) }`, a provider quota of two
can delay dispatch even when the execution has committed ten requests.
Adding `.concurrency(3)` admits at most three of those ten. The provider
may still run only two. A configured retry can issue another physical
attempt under the same ID and reservations. Calling `fetch(it)` again creates a
new logical operation, including when that call is a `catch` fallback. A workflow timer
winning selection never grants retry permission.

**Why.** Embedding provider policy into each workflow would couple source to
deployment. Leaving all behavior to the host would make portable recovery
impossible. Expose the effective policy and attempt history in diagnostics.
Do not add retry syntax in v0.1.

### ADR 13.2 — Carry committed work across successful parent closure

**Status — User-validated.**

**Problem.** ADR 6.2 permits pending external work to continue. The draft's
live-owner dispatch rule would strand committed work if the parent completed
before a worker sent it. Simply removing the check could also restart canceled
work or replay a closed parent.

**Decision.** Serialize closure with dispatch, cancellation and resolution.
In the same durable transition as `Completed`, preserve eligibility for the
parent's eligible external action and spawn intents, including those first
committed at successful closure (6.2).
Retain their original identity, versioned binding, arguments, progress, policy,
deadline, ordinal, group memberships, reservations and cancellation state. The runtime can
deliver and reconcile these intents without evaluating another parent
instruction. No new parent intent can be created after closure.

| State at closure or restart | Required behavior |
|---|---|
| Waiting for a concurrency slot | Preserve every limit. Admit the earliest eligible action with room in all its groups without reopening the owner. |
| Admitted or unlimited, provably unsent action | Exclude stale senders, then dispatch under the saved identity and all existing reservations if still eligible. |
| Eligible committed spawn, child creation uncertain | Find or create the same child using parent identity and creation ordinal. |
| Cancellation precedes child creation | Block fresh creation. Resolve the pending spawn as `FunctionCanceled` once absence and exclusion of stale attempts are durable (6.2). |
| Child already running | Preserve its lifecycle, any effective deadline and any cancellation already requested. |
| Already canceled, expired or resolved | Preserve that state. Successful closure never revokes a cancellation or renews a budget. |
| Possibly sent, outcome unknown | Retain evidence and reconcile. Apply the same safe-repeat test as for a live owner. |
| Local timer or receive | Withdraw the local wait. Retain committed signal deliveries and deduplication evidence. |

**Crash example.** The order workflow commits notification N, completes, then
the worker dies before sending. A replacement can deliver N with the original
intent. If the worker instead died after sending but before recording a reply,
a missing provider record alone is insufficient to resend. Require provider
deduplication with the same key, explicit repeatability or durable proof that
all earlier attempts had no effect and can no longer take effect. Apply the
saved budget and deadline in every case.

**Boundary.** A live workflow blocked on `OutcomeUnknown` still cannot execute
a return. Uncertainty discovered after successful closure belongs to the
remaining work. Registering a handler leaves the corrective request
unissued. A late success after closure never starts a correction.
`Failed`, `Canceled` and `Panicked` request cancellation
atomically, suppress new dispatch and retain evidence of earlier sends.
An earlier cancellation request, including one issued by compensation,
also blocks fresh attempts of the targeted forward operation. Continue
tracking outstanding work independently of the closed parent result and
expose its status by operation identity. Retain essential evidence while
delivery is unresolved, even if ordinary logs expire.

**Why.** Waiting for every acknowledgment would defeat fire-and-forget.
Replaying the parent could repeat unrelated effects. Durable responsibility
for a finite set of existing intents preserves both finality and useful
background work without promising exactly-once external delivery.

### ADR 13.3 — Correlate failures with the operation that produced them

**Status — User-validated.**

**Problem.** Removing `ValueFailed` leaves no local failure variant that
needs an absent source. Removing `awaitables()` makes stable correlation even
more valuable when a failure travels between executions.

**Decision.** Require `FailureMeta.sourceId: String` for each new runtime
failure. It identifies the originating operation at that boundary. Keep
`meta.id` as the distinct failure identity and preserve `meta.execution` and
`failedAt`. Propagating inline preserves all four. An aggregate or child
wrapper gets its own metadata and preserves the nested causes from 7.3.

```text
FunctionFailed    sourceId = parent spawn S
  AndFailed       sourceId = child join J
    ActionFailed  sourceId = child action A
```

**Compensation.** Give the suspending compensation call an internal
operation ID, even when its receiver is a list. Keep the failed
confirmation, the original charge and the refund distinguishable (6.4).

```text
CompensationFailed                 sourceId = compensation K
  original: ActionTimedOut         sourceId = confirmation F
  failures[0]                   operationId = charge C
    cause: ActionFailed            sourceId = refund R
```

**Why.** Replacing every source with S would lose the failing operation.
Embedding a live handle would violate transfer rules. An ID is transferable
even when the original runtime no longer retains the operation. For
`FunctionPanicked`, the parent source is S and `panicId` identifies the
child's panic record. Older records with absent sources require explicit
compatibility handling under 14.2. Never fabricate a source ID.

## 14. Evolution and compatibility

### ADR 14.1 — Classify source changes independently of resume compatibility

**Status — User-validated.**

**Problem.** A program can still parse after an upgrade yet behave differently.
In particular, changing cancellation on success can cause an existing workflow
to send a notification it previously suppressed.

**Decision.** Keep one source dialect for v0.1. Record each incompatible
change with old behavior, new behavior, affected examples and tests, and a
migration instruction. Classify syntax, typing, observable execution and
persisted-state changes separately. Do not select semantics from the presence
of a particular keyword or from the worker currently running the code.

| Change | Migration check |
|---|---|
| The formerly available type name `None` now denotes built-in absence (§4.2) | Rename conflicting types, aliases, variants, signal payload types, imports and their references. For example, change `type None { reason: String }` and `x: None` to `type Missing { reason: String }` and `x: Missing`. Test rejection of the old declaration and of `import Missing as None from records`, and acceptance of the renamed type and `ShellOutputMode.None`. This typing change leaves the snapshot format unchanged. |
| The previous draft allowed `none!` and specified a panic. Unwrapping a value of type `None` alone now fails at compile time (§6.2) | Check that the compiler rejects `none!` and `missing!` for `let missing: None = none`. Remove invalid unwraps or supply a fallback. For the increment 029 panic regression, declare `let absent: String? = none` and verify that `absent!` panics. For the legacy `StepProgramTest` fixture that used `none!` to generate failure values, use two failed actions with distinct origins (increment 026). Verify that replay preserves each failure’s identity and the two identities differ. No snapshot format change. |
| A reassigned `let` becomes immutable | Find writes and change only bindings that require `var`. |
| Brace construction and field shorthand become calls (12.1) | Convert `Point { y, x: n }` to `Point(y: y, x: n)` in source order. Use `Marker()` for `Marker {}`. Migrate signal payloads too. Keep declarations, object literals and lambdas unchanged. |
| `sealed type` and record parents become union aliases (§4.5) | Use `type S = A \| B` and independent `type A {}` and `type B {}`. Check exhaustive matches and concrete record tags after restart. Snapshot layout is unchanged. |
| Record bindings infer their type (§4.5) | Replace `let Point { x } = p` with `let { x } = p`. Check `var`, loops and nested products for removed prefixes. Snapshot layout is unchanged. |
| Awaitable inspection names change (§6.7) | Replace `data()`, `isSucceeded()` and `isFailed()` with `value()`, `hasSucceeded()` and `hasFailed()`. Check pending, success and failure before and after resumption. Snapshot layout is unchanged. |
| The old collection method suspended and returned handles | Use `wait tasks.earliest(n)` for a success threshold. Handle `none` on impossibility. Use `await tasks` for positional outcomes including failures. |
| The earlier source projection was nonblocking and recursive | Use `wait` for direct handles. Review suspension, failure and nesting before migrating. Use status reads for a nonblocking snapshot. Rename identifiers named `wait`. |
| A predicate previously filtered successes once | Guard data reads on pending and unsuccessful handles. Test acceptance order and the final pass. Use the default form for an early impossibility decision. |
| Eager `xs[i]?` and `xs[a..b]?` (3c.2.3) | Use `xs?[i]` and `xs?[a..b]`. Leave `xs[i]?.name` and type `[T]?` unchanged. To preserve eager effects, bind the receiver first, then each selector in order before access. Review skipped commands and suspension sites. No snapshot format change. Exact-build resume still applies. |
| Old `await t!` propagated failure | Inspect the old parse and operand type. Use `await t catch return` for propagation and ensure the enclosing return type admits `Failure`. |
| Earlier ADR examples used prefix `try` | Replace `try e` with `e catch return`, preserving the operand and grouping. For example, `(try await t)!` becomes `(await t catch return)!`. Leave identifiers named `try` alone. |
| Checked 64-bit integers become arbitrary precision (10.6) | Syntax and static types stay unchanged. Replace reliance on literal rejection, parse failure, cast failure, panic or optional absence at 64 bits with explicit domain checks. Test both sides of ±2⁶³. Recompile for new executions and follow [integer snapshot compatibility](relang-spec-v0.1-canonique.md#integer-snapshot-compatibility) for live ones. |
| Mixed numeric expressions and calls relied on implicit conversion | Choose the numeric type before the operation. Use `7.0 / 2.0` for fractional division. Review precision near 2⁵³ and any checked conversion to `Int`. No snapshot format change (10.2). |
| Old `as!` propagated conversion failure | Review the mismatch path. Use `as?` for absence or `as` for an invariant. Never reinterpret the old suffix as a type prefix. |
| `catch` becomes a keyword | Rename existing identifiers called `catch` and their references. Existing `match` handlers remain valid. |
| `CompensationFailed` joins `Failure` | Recheck exhaustive matches and failure decoders. Preserve the optional original and every correction error. |
| An older batch operation returned distinct handles in completion order | Use `await inputs.map { fetch(it) }.concurrency(n)` for positional outcomes under a dispatch limit. Review indexing and alias assumptions. Use `earliest` for a temporal selection. |
| A workflow adds `compensateWith` | Keep the handle and register before dispatch. Review which failure exits should invoke compensation. Never insert an external correction automatically. |
| Failure sources become mandatory | Check persisted failures for an authentic source identity. Refuse incompatible records before resuming or dispatching work (13.3, 14.2). |
| `and` and `or` lose automatic cancellation on resolution | Identify private races needing cleanup. Cancel pending receives before the next suspension to withdraw them atomically with resumption. Check shared operands first. |
| Earlier examples compensated lists in reverse order | Split dependent corrections into separate calls in the required order. Check when each call requests cancellation. A limit of one cannot enforce that order. |
| Terminal policy changes | Inspect abandoned effects on success and decide which require explicit cancellation before returning. |

Existing `T | Failure` annotations remain valid. Adopting `!T` alone requires
no state conversion. The version checks in 14.2 still apply.

**Why.** A permanent compatibility mode would double the cases for every
subsequent change. A blind rewrite can silently alter business behavior.
Offer mechanical edits only where the compiler can prove the intent. Check a
representative workflow before and after each semantic migration.

### ADR 14.2 — Pin portable recovery to compatible code and state

**Status — User-validated.**

**Problem.** Adding a new union alternative, moving a suspension point or
changing the shape of an aggregate failure can invalidate a saved continuation
even when the entry function keeps the same name and signature.

**Decision.** Retain exact `codeVersion` matching for portable v0.1 resume.
Include linked action signatures and the language semantics used to compile
the program in that version. Check snapshot format support separately before
executing code or dispatching work. Preserve the original state on refusal.
Retain the matching build and bindings while live executions or surviving
intents depend on them.

```text
Saved workflow A, worker B, same function signature
→ IncompatibleCode. Nothing dispatched. Route to A.

Saved workflow A, worker A, unsupported snapshot format
→ Refuse restore. Preserve the original snapshot.
```

**Why.** Checking signatures alone cannot recover a program counter or
a partially evaluated traversal (9.1, 9.2). Automatic replay risks
repeating effects.
An explicitly supported schema reader may restore a compatible encoding of
the same semantics. A missing build calls for restoring the original artifact.
Keep this operational issue outside the workflow failure model.
Restoring a compatible worker leaves terminal executions closed.

**Verification.** Follow the [snapshot change policy](contracts/05-snapshot-rfc-policy.md)
for changes to persisted fields and invariants. Test older and newer readers,
crashes at the transition and safe refusal. In particular, account for changed
failure variants, resolution order, predicate captures, ordered acceptances, direct winner
identities, collection progress, successful absence and surviving intents.
Include saved handlers and captures, protected winning paths, cancellation
requests, active correction IDs and progress between calls (6.8) in
compatibility checks.
General migration and repair of a panicked execution remain deferred under 3c.3.

## 15. Diagnostics and developer tooling

### ADR 15.1 — Share one diagnostic across CLI and editor

**Status — User-validated.**

**Problem.** A type error at a selection call can originate several helpers
away. A parser message or an isolated “invalid predicate” cannot tell a
developer which rule the change violated.

**Decision.** Build a structured diagnostic once, with a stable code, severity,
primary range, plain-language explanation, relevant expected and actual types
or effects, and ordered related locations. CLI and LSP render the same
information. Follow the [diagnostics plan](conformance/S11-diagnostics-devexp.md)
and existing code families. Point at the smallest expression the author can
act on. Suppress follow-on errors caused solely by the first unresolved type.

```relang
let chosen = reviews.earliest(2) { eligible(it) }
```

```text
Error   Selection predicates cannot start external work.
Here    eligible(it)
Path    eligible → checkReviewer → http.get
Help    Fetch reviewer data before selection and test the recorded result.
```

**Why.** A generic type mismatch hides the real problem when `eligible`
already returns `Bool`. A full compiler trace obscures the useful path.
One short causal path lets the maintainer see what changed after refactoring.
Use the same code and source ranges in CLI snapshots and LSP tests. The
example illustrates message content and does not allocate a new code.

### ADR 15.2 — Show inferred behavior and limit automatic edits

**Status — User-validated.**

**Problem.** A developer reading `load(url)` cannot tell from its spelling
whether it suspends. A quick fix that inserts `catch return`, a fallback
or postfix `!` can change a workflow's terminal outcome.

**Decision.** Expose inferred return type, possible suspension and purity in
hover information. Explain conditional reads such as a helper observing its
argument. Offer configurable call-site hints for otherwise invisible waits
and inferred collection types. Preserve readable source without an editor.

| Situation | Suggested feedback |
|---|---|
| `var` never reassigned | Count writes from immediate collection lambdas to this binding (9.1b, 9.2). Warn and offer a proven-safe change to `let` only if no writes exist. |
| Second `compensateWith` on the same operation | Reject a known duplicate and point to the first registration. Suggest one handler returning a list. |
| `compensateLosers()` on a known non-race or undecided race | Explain the resolved `or` requirement. Suggest observing the race first where applicable. Never introduce a wait automatically. |
| `spawn { ... }` | Explain that `spawn` requires a named function call. Suggest passing transferable values as explicit arguments (9.1b). |
| `a ?? b and c` | Show `a ?? (b and c)` and the alternative `(a ?? b) and c`. Ask the developer to choose before regrouping. |
| `Transfer(alice, bob, 100)` or `transfer(alice, bob, 100)` | Warn that `sender` and `recipient` both take `AccountId`. Show `sender: alice, recipient: bob, amount: 100` for review. Never swap expressions or silently insert labels (12.1). |
| `next > cursor` with `Int` and `Float` | Report both operand types. Explain potential rounding to `Float` and the checks for `Int`. Never insert a cast automatically (10.2). |
| `x /? y` with two nonoptional floats | Explain that zero produces an IEEE result and that only absence could yield `none`. |
| `tasks.concurrency(0)` | Explain the positive `Int` requirement and the panic (8.5). Omit the call to add no limit. |
| `tasks.concurrency(n)` after all actions have provably committed | Warn that the limit has no effect (8.4). Point to the earlier commit and suggest configuring the list before suspension. Avoid an automatic edit. |
| `tasks.earliest(k)` above the distinct count | Show the requested count and distinct handle count. A predicate cannot repair an invalid count. |
| `wait h` after widening `h` to `*T` | Point to the annotation that hid `S`. Suggest `await h` if only the outcome is needed. Show the precise inferred type or a compatible `Awaitable<T, S>` signature. |
| Either deferred callback captures a `var` | Identify the binding and suggest copying its value into a `let` before registration (9.3). |
| `reviews.earliest(2) { await it catch false }` | Identify the forbidden wait. For `[*Bool]`, suggest `it.value() ?? false` to test the current snapshot (4.9, 9.3). |
| `await task!` with `task: *User` | Identify the invalid unwrap. Show where the `!` binds and explain failure propagation separately. |
| `catch return` inside a function returning only `User` | Point to `return`. Explain that the function would return a failure. Suggest a local fallback or changing the signature to `!User`. |
| `result catch return default` | Point to `default`. Use `catch default` to continue with that value or `catch { f -> return default }` to exit with it. |
| `await group catch return` with a compensable sibling | Warn at the return and point to the registration. Show `catch { f -> return group.compensate(f) }` for review. |
| `task.compensateWith { await undo(it.id) }` | Reject suspension. Show `{ undo(it.id) }` for an action, a list of handles for independent corrections, or a named child for a multi-step correction (9.3). |
| `compensateWith { a and b }` or `compensateWith { [a and b] }` | Warn that the join can finish at the first failure. Suggest `{ [a, b] }` to wait for both outcomes. Keep the join legal and avoid automatic rewrites (6.4). |
| `result!` with `result: !User` | Point to the postfix `!`. It requires an optional. Suggest `result catch return` to propagate failure or `result catch fallback` to recover locally. |
| `task catch fallback` with `task: *User` | Explain that the handle has no failure alternative. Show `await task catch fallback` to handle its outcome. |
| `await a catch return catch await b` | Point to the second `catch`. Show `await a catch await b catch return` to propagate only after both operations fail. |
| `tasks.map { await it catch return }` | Show the enclosing `fn` and the list of success values. If the function cannot return `Failure`, point to its signature and offer local recovery (9.1a). |
| A return crosses a deferred predicate or compensation handler | Identify the deferred boundary. Explain that its defining function may already have returned (9.1a). |
| `break` or `continue` targets a loop outside an immediate collection lambda | Identify the crossed lambda and suggest an explicit loop for traversal control (9.1a, 9.2). |
| `name catch "Guest"` with `name: String?` | Explain that `none` is absence. Suggest `name ?? "Guest"`. |
| `urls.map { await http.get(it) }` | Explain that each request settles before the next starts (9.1). Suggest creating handles first if overlap is wanted. |
| A helper in `map` may commit a request before returning its handle | Show the path to the wait. If a dispatch limit follows, explain which requests may already be committed (8.4, 9.1). |
| `requests.map { await it catch fallback }` or `requests.any { await it catch false }` | No serialization warning for observing previously created handles. For `any`, optionally show that a `true` result skips later observations (9.2). |
| `customers.sortedBy { await fetchScore(it.id) catch 0 }` | Warn that new requests run sequentially, including through helpers. Explain that keys are computed once in input order (9.2). |
| `warehouses.find { await reserveIfAvailable(it.id, order) catch return }` | Explain the sequential requests. A hint can describe the first-match stop. Never automatically prefetch the remaining reservations (9.2). |
| Incomplete union match | List uncovered variants and offer explicit arm stubs for review. |
| Standalone handle or failure discarded | Remain silent under 5.1 and 5.2. |

**Outstanding compensation.** Warn on an explicit or implicit failure
return, including `catch return`, when a registered effect could remain
uncompensated on that path. Track aliases and pending siblings. Failure of
the first registered primitive alone leaves nothing to reverse. A later
failure after that primitive succeeds can warrant a warning. Exclude targets
already covered by a compensation call. `compensateLosers()` leaves the
winner protected. A successful business return such as `Declined` needs
application judgment. Never add a compensation call as an automatic edit.

**Why.** Inference keeps common code short but moves some explanations out of
source. A type hint is cheap. Introducing propagation, panic, cancellation,
new external calls or broader return types changes behavior and requires a
developer decision. Only offer an automatic edit when its semantics are clear.

### ADR 15.3 — Explain the outcome of a durable workflow across restarts

**Status — User-validated.**

**Problem.** A parent reports success while an email remains pending, or a
timer has won while the workflow appears stuck. A single terminal label does
not explain either case.

**Decision.** In runtime diagnostics, separate execution outcome, committed
coordination decision and outstanding work. Identify the execution and code
version, relevant operation IDs, current reason for suspension, pending
cancellation requests and available cause or panic references. Distinguish a
requested cancellation from an effective one. Keep raw payloads out of default
diagnostics.

For a dispatch group, show its limit, occupied slots and waiting action
IDs. For a blocked action, show its creation ordinal and which groups
are full (8.5). Distinguish an action waiting for a slot from an admitted action
waiting for a worker or a provider quota (8.3).

For compensation, distinguish pending cancellation, effective cancellation
and a late success requiring correction. Show protected identities, active
corrections and outcomes awaiting reconciliation. Link each failed
correction to the original failure using the distinct IDs in 13.3.

```text
Execution E     Suspended(OutcomeUnknown)
Selection       Timer T won
Action A        Delivery uncertain, reconciliation pending
Next step       Check provider evidence for A before considering another send
```

**Why.** Calling this a timeout would encourage unsafe retries. For a closed
execution, display `Completed` and any unresolved background operation on
separate lines. Tooling may follow causal metadata across retained records
but must tolerate missing historical details. Loss of optional telemetry
cannot change the workflow result or erase evidence required for safe recovery.

## Integration status

This table maps all 74 validated records, including the deferrals in
3c.3 and 11.2, to the [canonical specification](relang-spec-v0.1-canonique.md)
and related contracts. The last column identifies unresolved interactions
or intentional deferrals. Runtime support requires separate implementation
and conformance testing.

| ADR | Integrated in | Open dependencies |
|---|---|---|
| 1 | §2, §5.1, grammar | None |
| 2 | §3.1–3.3, §5.1–5.2, §6.1–6.2, §6.10, §9.1 | None |
| 3a | §6.2, §10.2, grammar | None |
| 3b | §5.1, §6.2 | None |
| 3b.1 | §4.4, §10.2, grammar | None |
| 3b.2 | §5.2, §6.2, §9.1, §10.2, [failures §4.2](relang-failures-proposal.md#42-handling-failures), grammar | None |
| 3b.3 | §3.5, §5.1–5.2, §6.2, §10.2, grammar | None |
| 3b.4 | §5.2, §6.2, §7.1, grammar | None |
| 3c.1 | §3.6, §7.1 | None |
| 3c.2 | §3.6, §4.1, §4.3, §4.7 | None |
| 3c.2.1 | §4.1, §10.1–10.2, grammar | None |
| 3c.2.2 | §4.1, §4.7, §5.1 | None |
| 3c.2.3 | §4.3, §10.2, grammar | None |
| 3c.2.4 | §4.7, §10.1–10.2, grammar | None |
| 3c.2.5 | §3.6, §12 | None |
| 3c.2.6 | §4.3, §5.1, §9, §10.2, grammar | None |
| 3c.3 | §3.5, §3.6, §12 | None. Repair stays deferred. |
| 3c.4 | §6.7, §7.1 | None |
| 3c.5 | §3.5, §9.2 | None |
| 4.1 | §6.1, §6.4, §6.8 | None |
| 4.2 | §4.7, §6.2–6.4, §6.8 | None |
| 4.3 | §6.8 | None |
| 4.4 | §6.6–6.8, §6.10, §9.1–9.2 | None. R1 closed. |
| 4.5 | §6.4, §6.7, §6.10 | None |
| 4.6 | §6.7, §6.10, §9.1 | None |
| 4.7 | §6.8, §6.10 | None |
| 4.8 | §3.2, §6.8 | None |
| 4.9 | §5.2, §6.8, §9.1 | None |
| 4.9a | §5.1–5.2, §6.8 | None |
| 4.10 | §4.4, §6.1, §6.3–6.4, §10.2, grammar | None |
| 4.11 | §6.2, §6.7–6.8, §6.10, §9.1–9.2, grammar | None. R3 closed. |
| 4.12 | §4.7, §6.3–6.4, §6.8, §9.2 | None. R3 closed. |
| 4.13 | §6.1–6.4, §6.8, §9.1, §10.2, grammar | None |
| 5.1 | §5.1, §6.1, §9.1 | None |
| 5.2 | §5.1 | None |
| 6.1 | §6.7 | None |
| 6.2 | §3.4, §6.7, §6.10, §9.1–9.2 | None |
| 6.3 | §3.6, §5.2, §6.9–6.10, §9.1, §10.3 | Registration on both a composite and a member |
| 6.4 | §6.9, §7.1, [failures §4.9](relang-failures-proposal.md#49-compensation-failures), §10.3 | None |
| 6.5 | §6.9, §6.10, §9.1 | Late child effects after a spawn timeout |
| 6.6 | §3.6, §6.4, §6.9, §9.1 | Protection inside a winning `earliest` selection |
| 6.7 | §6.9–6.10, §10.1, §12 | Shared limits across handlers are deferred. |
| 6.8 | §3.2, §6.10, §9.1, §9.2 | None |
| 7.1 | §6.3 | None |
| 7.2 | §6.3 | None |
| 7.3 | §7.1, [failures §2.3](relang-failures-proposal.md#23-composite-causes) | None |
| 8.1 | §5.2, §6.2, §6.10, §11–12 | None. R4 closed with 8.2–8.5. |
| 8.2 | §6.1, §6.8–6.10 | None |
| 8.3 | §3.2, §6.7, §6.10, §9.1–9.2 | None |
| 8.4 | §5.2, §6.10, §9.1, §10.3 | None |
| 8.5 | §3.2, §3.6, §6.3, §6.10, §9.1–9.2 | None |
| 9.1 | §3.1–3.3, §5.2, §6.2, §6.10, §9.1, §10.3 | None |
| 9.1a | §5.1–5.2, §6.2, §6.7–6.9, §9.1, §10.2 | None |
| 9.1b | §3.2, §4.6, §5.1–5.2, §6.1, §9.1, grammar | None |
| 9.2 | §3.1–3.3, §5.1–5.2, §6.2, §6.7–6.10, §9.1–9.2, §10.2, §10.3 | None |
| 9.3 | §3.1–3.2, §5.1–5.2, §6.8–6.9, §9.1–9.2, §10.3 | Independently suspending callbacks are deferred. |
| 10.1 | §4.5, §4.7 | None |
| 10.2 | §3.2, §4.1, §4.7, §5.1, §10.3, [numeric comparisons](relang-equality-proposal.md#32-cross-type-comparison) | None |
| 10.3 | §4.3, §4.7, §6.1–6.2, §6.8–6.10 | Structural equality with embedded handles is deferred. |
| 10.4 | §6.3, §6.7 | None |
| 10.5 | §3.6, §4.7 | General decoder API is deferred. |
| 10.6 | §§3.4–3.6, 4.1, 4.3, 4.7, 6.5, 9.3 | Snapshot RFC required before implementation. |
| 11.1 | §4.4–4.5, §7.1, §10.3 | None |
| 11.2 | §4.5, §12, [matching types](relang-conditionals-proposal.md#34-matching-types), grammar | Record patterns are deferred. |
| 12.1 | §4.5, §5.1, §10.1, §10.3, [call resolution](relang-functions.md#resolving-calls), grammar | None |
| 12.2 | §10.1–10.2, grammar | None |
| 13.1 | §6.10, §9.1–9.4 | None |
| 13.2 | §3.4–3.5, §6.7, §9.2 | Late child effects after a spawn timeout |
| 13.3 | §7.1, §9.1, [failure invariants](relang-failures-proposal.md#24-invariants-normative) | None |
| 14.1 | §3.4, migration table in 14.1 | None |
| 14.2 | §3.2–3.4, §9.1–9.2 | General state migration is deferred. |
| 15.1 | §10.3, [diagnostics plan](conformance/S11-diagnostics-devexp.md) | None |
| 15.2 | §5.2, §6.9–6.10, §10.3 | None |
| 15.3 | §3.5, §9.3–9.4 | None |

## Integration checklist

**Three remaining questions.** These interactions remain open across
validated decisions.

| Topic | Question left open |
|---|---|
| 6.3, 6.5 | How should a registration on a composite interact with registrations on its members? These are distinct operations. |
| 6.6 | Which inputs does a winning `earliest` protect during `compensateLosers()`, including pending acceptances and impossible quorums? |
| 6.5, 13.2 | Who reconciles child effects after `FunctionTimedOut`? The parent's recorded outcome stays final. |

**Verification scenarios.** Use these checks for the validated contracts.

| Exercise | Expected observation | ADRs |
|---|---|---|
| Queue cancellation then driver availability. Crash on either side of the cancellation commit. | The standard order receives Alice once. Repeat with an intervening suspension before cancellation and verify the express receive remains eligible. | 2, 4.4–4.6 |
| Race two approvals against a deadline | After two negative answers and one pending review the predicate stays open. A timer win returns the deadline. A final shortfall wins with the quorum handle and `none` as its payload. | 4.3–4.4, 4.9, 4.11 |
| Fail both providers and compare `wait race catch return` with `await (wait race) catch return` | Both exit the enclosing function with the same `OrFailed`, causes and metadata. No statements after the failure or implicit compensation. | 3b.3–3b.4, 4.13, 7.3 |
| Crash after a predicate accepts two pending requests | Restore IDs in acceptance order. Complete B with failure before A succeeds. Collect `[valueA, failureB]` with no outer failure. | 4.9, 4.13 |
| Await `[a, a, b]` and its `earliest()` with B failing first | The selection resolves to `none` immediately. If A succeeds later, the positional wait yields `[valueA, valueA, failureB]`. A separate `earliest(1)` selects A. | 4.7–4.8, 4.11–4.12 |
| Approve Alice before compliance | Recheck Alice at the compliance event. Accept her exactly once, including across restart. | 4.9, 9.3 |
| Recover `[left, right].earliest(2)` for `left = a or b` and `right = c or d` after A succeeds | A subsequent C win selects `[left, right]`. Total failure on the right makes the default selection impossible. Keep its failure on `right`. | 4.10–4.13 |
| Compare zero, pending and impossible thresholds | Zero gives two empty lists. `wait` suspends while undecided. An impossible selection resolves successfully with `none`. | 4.3, 4.13 |
| Pass `a or (b and (c or d))` through a helper and then hide the source type | On the precise alias return `a` or the join handle. Reject `wait` on the shortened type. Keep identity and `await` on both. | 4.10, 4.12–4.13, 7.1–7.2 |
| Wait for five successes with three slots and at least eight requests | Refill on each terminal outcome while the wait is pending. On the fifth success, immediate `tasks.cancel()` prevents another admission. Test impossibility and a timer win too. | 2, 4.4, 4.11, 8.2–8.3 |
| Race two pairs sharing A under a single slot | A consumes a single slot across both races. A win leaves queued losers eligible unless explicitly canceled. | 4.5–4.7, 8.2 |
| Crash across a refill with B still active | Restore the queued and admitted identities. Duplicate results, retry attempts and a cancellation request cannot free B's slot. | 8.3, 13.1–13.2 |
| Configure overlapping unit limits on `[a,b]` and `[b,c]` | With A, B, C created in order, admit A and C. B waits without holding a slot. Restore both reservations together when B starts. Reverse the lists and configuration calls with the same result. | 7.1, 8.3–8.5 |
| Repeat the cycle of `race`, `pair` and `first` from 8.5 | Admit A1, A2, A3 in order. Preserve both early decisions, all memberships and the remaining join through recovery. | 4.5, 4.12, 8.2–8.5 |
| Pass zero or a negative dispatch limit on an empty or committed list | Panic before changing policy. A positive limit above the distinct count is valid. | 3c.2, 8.4–8.5 |
| Configure a list after an unrelated wait | Warn on a proven prior commit. Compare a synchronous wait and a mixed list. Newly configured actions alone consume the new slots. | 2, 8.4, 15.2 |
| Map four inputs to `[a, b, a, c]` and await the list. B fails first, then C and A succeed. | Keep four outcomes in input order. B's failure belongs to position 1. Positions 0 and 2 reuse A's result after recovery. | 4.7, 4.11, 8.1–8.2 |
| Compare `await urls.map { http.get(it) }` with `urls.map { await http.get(it) }` | Preserve positional outcomes in both cases. Only the first queues all requests up front. Warn on the second and trace equivalent waits in helpers. | 2, 9.1, 15.2 |
| Observe four existing handles with `map` and three dispatch slots | When B fails before A, admit D. Run B's fallback only after A returns. Restore the same index and outcomes after a crash. Avoid a serialization warning. | 8.3, 9.1 |
| Crash while a helper in the fourth `map` invocation is suspended on a request | Restore the completed prefix, partial invocation and existing request ID. Reconcile any uncertain send before retrying under the saved policy. | 9.1, 13.1 |
| Compare `find` and `filter` in the warehouse example | After a decline and a reservation, only `filter` attempts the third warehouse. A propagated failure stops either traversal. Verify empty inputs and exits from nested traversals. | 3b.3, 9.1a, 9.2 |
| Compare both approval examples in 9.2 and repeat with `all` stopping on a decline | Skip later calls or later observations as appropriate. Never cancel existing work on short-circuit. Warn only about serialized fresh requests. | 2, 6.1, 9.2, 15.2 |
| Crash during a reducer and during key computation for an already ordered list with ties | Restore the saved accumulator or cached keys and resume the current invocation. Preserve key effects once per position and stable tie order. | 2, 9.1b, 9.2 |
| Construct a quorum, then a deadline, then wait on their race | Run the first predicate pass at the wait. Pending Alice cannot delay approvals from Bob and Carol or the deadline. Reject `await it` even behind a status guard. | 2, 4.9, 9.3 |
| Register a correction with a captured reason, then change the original variable | Reject direct capture of the `var`. Preserve an explicit `let` copy across recovery. Permit a local accumulator in either callback. | 6.3, 6.8, 9.3 |
| Hide a wait inside a helper that returns a corrective handle | Reject the inline call, including through a fallback or nested `map`. Accept a named child with transferable arguments. Only the child can suspend inside the correction. | 2, 6.3, 9.3 |
| Move a status test into a helper and read a captured pending handle | Allow snapshot reads even through an immediate traversal. Then add an external call to the helper and report its path from `earliest`. | 4.9, 9.2–9.3, 15.1 |
| Mix `Int` and `Float` in comparisons, strict and safe arithmetic, assignments and calls | Reject both directions, including constants, named arguments and defaults. Accept same-type operands and explicit conversions. | 3c.2.2, 3c.2.4, 10.2 |
| Save `next`, `cursor` and `next as Float` from the offset example, then resume | Preserve the integer and both floats. The two comparisons still yield `false` and `true`, respectively. | 10.2, 14.2 |
| Race two different result types and recover before extracting the result | The winning handle retains its identity and the precise original remains usable. | 4.2, 10.3–10.4 |
| Add a union alternative and recompile a `match` without a wildcard | Report the missing variant. Verify that a union arm still covers every alternative of the alias. | 11.1, 15.1–15.2 |
| Match a named decision and the outcome of `await requestDecision()` | Accept `is Declined` and `d: Declined`. Allow `let { reason } = d` in the arm body. Reject `Declined { reason } ->` as an arm pattern. | 11.1–11.2 |
| Start `total` at 10. In the right operand of `total += …`, set `total` to 40 and suspend awaiting a single reply. | Restart in a fresh process. Deliver the same success event carrying 3 twice. The saved left operand gives 13, never 43. Observe one logical request and one final store. In a separate run return `total` early from the operand after the inner write. The function returns 40 without the outer store. | 1, 2, 14.2 |
| Repeat the `Transfer` examples with a constructor, an inline call and a spawned function | Warn on two positional `AccountId` parameters supplied as `alice, bob`. Check that `sender, recipient` is silent for matching names and that reversing them warns. Repeat with an alias and a signature that separates the two parameters. A named recipient or distinct nominal types remove the warning. | 10.1, 12.1, 15.2 |
| Supply fields out of order and suspend during the second argument and again during a default | Resume each expression once. Bind by name, evaluate supplied arguments in source order, then defaults in declaration order. Restore the same field values. | 2, 12.1, 14.2 |
| Decode a record with an invalid nested field | A strict cast reports the field path and kinds without the payload. The optional cast yields only `none`. | 3c.2.4, 10.5 |
| Widen a list of request and timer handles, then hide one source | Keep the union of success types in both cases. Only the fully visible list retains the source union. Both preserve identity and methods. | 4.10, 10.3–10.4 |
| Use `!User?` and `User? \| Failure` interchangeably | Both require the same match coverage. `catch return` preserves `none` and propagates the original failure. | 3a, 3b, 3b.1, 3b.3, 11.1 |
| Compare `catch default`, `catch guestProfile()` and `catch none` | Resolve `default` as a binding. Only failure calls the helper in the second form. The last expression yields an optional. | 3b.2–3b.3, 12.2 |
| Resume `await a catch await b catch return` during the fallback | Reuse the backup handle. If it fails, return its failure exactly as `catch { f -> return f }` would. | 3b.2–3b.3, 6.1–6.2, 12.2 |
| Crash while `runningTotals` waits on the second amount | Restore the shared total and completed prefix together. Check nested writes, shadowing, an empty list and a write inside a local fallback. | 1, 2, 9.1, 9.1b |
| Queue three children in `numberRows`, then commit | Each child receives its own recorded position. Reject a lambda as a spawn target even with no captures. | 2, 9.1b, 15.2 |
| Compare `catch return` in a named helper and in nested `map` bodies | The helper returns one outcome. Propagation at the call site exits the enclosing function through both traversals. Test the expanded handler and a function that excludes `Failure`. | 3b.3, 9.1a, 15.2 |
| Let B fail before A in `reserveBatch`. Crash during compensation. | Observe A's failure first if both fail. Resume the same corrections and return their result once. Never visit a later position. | 6.4, 6.8, 8.3, 9.1a |
| Cross a deferred handler with `return` or a `map` with a loop jump | Reject those transfers. Allow a helper to return from its own body and a loop inside `map` to handle its own jumps. | 4.9, 6.3, 9.1a |
| Evaluate `(findName(id) catch offline()) ?? guest()` | A present name skips both calls. Only failure calls `offline()`. A successful `none` calls only `guest()`. | 3b.1, 3b.2, 12.2 |
| Crash during a request started by `catch { f -> ... }` | Resume the selected handler with the original failure and committed request IDs. An uncertain primary cannot start the fallback. | 3b.2, 3c.1, 13.1, 13.3 |
| Move a panicking inline helper into a child | Local panic bypasses `catch`. A parent can recover from `FunctionPanicked` or propagate it and finish as `Failed`. | 3b.2–3b.3, 3c.2.5, 3c.4 |
| Compare `!*User` and `*!User` and parse a former `as!` cast | Preserve the order of the prefixes. Reject the old cast without regrouping it. | 3b.1, 3c.2.4, 12.2, 14.1 |
| Compare `xs?[readIndex()]` on absent and empty lists | Absence skips the call. An empty list still evaluates the index and yields `none` for an integer. | 3c.2.6 |
| Suspend in `xs?[lo()..hi()]` with a present list and `lo()` returning `none` | Commit one request from `hi()`, restart, deliver its reply and observe `none` without repeating either bound. | 3c.2.6 |
| Parse strict and optional navigation chains and the former `await t!` | Confirm grouping by syntax before checking types. | 3a, 3c.2.6, 12.2 |
| Register a correction, alias its handle and pass it to an inline helper | Registration keeps the ID. Either alias can request the same correction. Passing the handle to a child fails type checking. | 6.1, 6.3, 6.8, 7.1 |
| Compare `catch return` with `catch { f -> return group.compensate(f) }` after an `and` failure in an inline helper | Only the explicit call requests cancellation of pending registered targets. Correct a late success immediately while another target is pending. Return the original `AndFailed` if corrections succeed. | 3b.3, 4.5, 6.4–6.5, 15.2 |
| Return `[flight, hotel]` from one handler and fail hotel first | Wait for flight. If it fails, report both failures with the same forward ID in list order. Restore the outstanding handle and the earlier error across a crash. | 6.3–6.4, 6.8 |
| Return `flight and hotel` or `[flight and hotel]` | Warn for either spelling. Preserve the single `AndFailed` and its decisive cause. A late sibling failure leaves the aggregate unchanged. | 6.4, 7.3, 15.2 |
| Return an empty mapped list, a repeated handle or a race from a handler | An empty list is complete. A repeated handle causes one logical correction. One successful alternative satisfies the race. | 6.3–6.4, 6.8 |
| Fail two independent corrections in reverse order while a third succeeds late | Wait for all three. Keep the original failure, both forward IDs and both causes in source order. Also test the overload without an original. | 6.4–6.5, 7.3, 11.1, 13.3 |
| Compensate losers of `(flight and hotelA) or (flight and hotelB)`, then the whole race | Exclude the shared flight and winning hotel from cancellation and correction on the first call. Reverse each successful booking once across both calls. | 4.7, 6.5–6.6 |
| Let `package` win after only the flight succeeds in `(flight and hotel) or package` | Reach the successful flight inside the failed join. Preserve the package during loser compensation. | 6.5–6.6, 7.2 |
| Compensate `[a, b and c]` with A pending and B and C successful | Request cancellation of A immediately. B and C can overlap while A is pending. Correct A if it succeeds late. | 6.4–6.7, 10.3 |
| Compensate two bookings using the handler in 6.7 | Each handler limits its three actions to two at a time. Restore both groups independently after a crash. A forward limit of one never serializes the corrections. | 6.7–6.8, 8.2–8.5 |
| Call `payment.compensate()` then `(shipment and insurance).compensate()` | The second call requests cancellation only after the first settles. Pass failures between calls to retain both aggregates. | 2, 5.2, 6.4, 6.7, 12.2 |
| Register twice through aliases and repeat after recovery | Reject a known duplicate or panic before replacing a stored handler. A repeat compensation call still reuses its corrections. | 6.3, 6.8, 15.2 |
| Call `compensateLosers()` on a primitive, a pending race and a settled race | Diagnose the first two statically when provable, otherwise panic before targeting work. Only the third can enter compensation. | 6.6, 15.2 |
| Cancel a spawn before child creation and crash at commit | Exclude stale creators, preserve one `FunctionCanceled` with the spawn ID, and never create a child. Also test creation winning and a prior timeout. | 6.2, 13.2–13.3 |
| Crash at the start of compensation with a pending alias and an unregistered sibling | Restore the call and its cancellation requests atomically. Target the alias once and leave the unregistered sibling alone. | 4.6–4.7, 6.5, 6.8 |
| Crash after sending a refund, then retry through an alias | Reconcile the original corrective ID. Never issue a fresh refund because a reply is missing. Closure cannot start an unused handler. | 3c.5, 6.8, 13.1–13.3, 14.2 |
| Crash before or after a notification send at successful closure | Preserve the parent's result. Distinguish safe dispatch from uncertain delivery. | 6.2, 13.1–13.2, 15.3 |
| Restore a nested child failure from an incompatible snapshot | Refuse before dispatch and preserve the original evidence. | 7.3, 13.3, 14.2 |
