# ReLang v0.1 language design decisions

This record distinguishes two sources of decisions against draft `5695d27`.
The [integration status](#integration-status) maps each validated decision to
the v0.1 specification and identifies remaining questions.

- **User-validated** — ADRs 1 through 8.3 record the choices confirmed in
  discussion. For 3c.3, the confirmed choice was to defer repair after panic.
- **Proposed by Codex** — [ADRs 8.4 through 15.3](#proposed-decisions) give
  concrete recommendations for the remaining topics. These proposals have
  not received user approval. Each ADR carries its own status.

The [canonical specification](relang-spec-v0.1-canonique.md), [grammar](ReLangV01.g4)
and [failure model](relang-failures-proposal.md) are authoritative.
The [integration checklist](#integration-checklist) identifies behavior to verify
when applying these decisions.

**Reading the examples.** These illustrate the target design. References to
"the draft" describe the specification before integration. Some use syntax the
interpreter's parser cannot read. Names such as `chargeCustomer` stand for
application functions. Signatures with `T`, `U` and arrows describe built-ins.
Earlier records retain the mix of status methods and properties used in the
discussion. ADR 10.4 proposes a single spelling. Identifiers follow the
discussion, with suffixes to distinguish related choices.

## User-validated decisions

| Topic | Decision records |
|---|---|
| [1 and 2. Bindings and suspension](#1-and-2-bindings-and-suspension) | [1](#adr-1--make-reassignment-visible) · [2](#adr-2--infer-suspension-across-calls) |
| [3. Failures and panics](#3-failures-and-panics) | [3a](#adr-3a--separate-propagation-from-optional-unwrapping) · [3b](#adr-3b--include-recoverable-failures-in-function-return-types) · [3b.1](#adr-3b1--use-prefix-notation-for-fallible-types) · [3b.2](#adr-3b2--handle-failures-locally-with-catch) · [3b.3](#adr-3b3--propagate-failures-with-catch-return) · [3c.1](#adr-3c1--distinguish-an-operation-failure-from-a-local-panic) · [3c.2](#adr-3c2--use-strict-operations-by-default) · [3c.2.1](#adr-3c21--attach-optionality-to-a-specific-operation) · [3c.2.2](#adr-3c22--accept-optional-operands-and-evaluate-eagerly) · [3c.2.3](#adr-3c23--use-suffixes-on-operators-and-closing-brackets) · [3c.2.4](#adr-3c24--pair-strict-and-optional-casts) · [3c.2.5](#adr-3c25--keep-panic-implicit-in-v01) · [3c.2.6](#adr-3c26--preserve-optional-member-navigation) · [3c.3](#adr-3c3--defer-repair-after-a-panic) · [3c.4](#adr-3c4--represent-a-child-panic-as-functionpanicked) · [3c.5](#adr-3c5--make-all-four-terminal-states-final-immediately) |
| [4. Coordination](#4-coordination) | [4.1](#adr-41--retain-infix-composition-and-use-ordinary-control-flow-for-selection) · [4.2](#adr-42--select-original-handles-and-compare-logical-identities) · [4.3](#adr-43--guarantee-the-count-or-return-none) · [4.4](#adr-44--separate-selection-from-cancellation) · [4.5](#adr-45--remove-implicit-cancellation-from-compositions) · [4.6](#adr-46--cancel-reachable-primitive-work-through-a-composite) · [4.7](#adr-47--deduplicate-by-logical-identity) · [4.8](#adr-48--preserve-durable-completion-order-and-consistent-prefixes) · [4.9](#adr-49--restrict-selection-predicates-to-stable-observations) · [4.9a](#adr-49a--infer-purity-without-a-function-type-modifier) |
| [5 and 6. Discarding results and owning work](#5-and-6-discarding-results-and-owning-work) | [5.1](#adr-51--permit-fire-and-forget-calls) · [5.2](#adr-52--permit-silent-discard-of-recoverable-failures) · [6.1](#adr-61--keep-ownership-at-execution-level) · [6.2](#adr-62--let-existing-work-survive-successful-completion) |
| [6. Compensation](#6-compensation) | [6.3](#adr-63--register-compensation-on-the-original-handle) · [6.4](#adr-64--preserve-the-original-failure-when-compensating) · [6.5](#adr-65--compensate-successful-effects-throughout-a-composition) · [6.6](#adr-66--preserve-the-winning-path-when-compensating-losers) · [6.7](#adr-67--compensate-in-parallel-and-sequence-calls-explicitly) · [6.8](#adr-68--resume-compensation-under-its-original-identity) |
| [7. Awaitable metadata and failure causes](#7-awaitable-metadata-and-failure-causes) | [7.1](#adr-71--expose-identity-and-creation-time-on-every-handle) · [7.2](#adr-72--remove-awaitables-from-the-public-interface) · [7.3](#adr-73--preserve-the-causal-structure-of-composite-failures) |
| [8. Bounded concurrency](#8-bounded-concurrency) | [8.1](#adr-81--add-a-dedicated-bounded-collection-operation) · [8.2a](#adr-82a--name-the-operation-mapawait-and-make-concurrency-optional) · [8.2b](#adr-82b--return-completed-handles) · [8.3](#adr-83--order-by-completion-and-deduplicate-by-identity) |

**Revisions that affect other records**

- ADR 3b.1 introduces `!T` as shorthand for `T | Failure`. Postfix `!`
  still forces an optional (3a).
- ADR 3b.3 replaces the prefix `try` originally chosen in 3a with
  `catch return`. The two local forms of `catch` in 3b.2 remain available.
- The final operator spelling puts `?` after the operator, including the closing
  bracket of a list access. The earlier prefix convention was withdrawn.
- A collection can select the original handles and compare them by identity.
  This removed the need for the proposed `and { ... }` and `or { ... }` blocks.
- **R1 closed.** ADRs [2](#adr-2--infer-suspension-across-calls) and
  [4.4](#adr-44--separate-selection-from-cancellation) put event delivery,
  resumption and explicit withdrawal of a pending receive in one transaction
  when the caller cancels before suspending again.
- Decision 6.2 changes the cleanup rule in 3c.5. A successful execution may
  finish while previously created external work continues.
- ADRs [6.3–6.8](#6-compensation) attach compensation to operation
  identities. An explicit call requests cancellation of pending targets
  and compensates successes in parallel. Separate calls express sequence.
  Neither `catch return` nor resolution of `and` or `or` starts compensation.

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

```relang
fn countApproved(reviews: [Review]): Int {
    var count = 0
    for review in reviews {
        if review.approved {
            count = count + 1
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
(4.9).

### ADR 2 — Infer suspension across calls

**Status — User-validated.**

**Problem.** A helper can wait inside another helper. Requiring each caller to
declare `suspend` would make this implementation choice propagate through the
call graph. Requiring `await` on all such calls would also give it two meanings.

**Decision.** Infer the ability to suspend transitively and show it through LSP
hints. An ordinary call can suspend. Reserve prefix `await` for observing an
awaitable. There is no source-level `sync` or `suspend` declaration.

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

Process one event at a time per execution. Apply its resolutions and, if the
wait is satisfied and the execution can resume, run the continuation until
it suspends again or terminates. Commit consumption, coordination decisions,
new commands, cancellations and the resulting state in one transaction.
Only then can another event be applied, even if both were already queued.
An inline return or an `await` of a resolved handle lets execution continue
in the same transaction. A wait inside a helper, selection, `mapAwait` or
compensation can end it.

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
| `!T?` | `T? \| Failure` | The alternatives are `T`, `none` and `Failure`. |
| `!*T` | `*T \| Failure` | Obtaining the handle can fail. |
| `*!T` | `*(T \| Failure)` | The handle's declared result type includes failure. |
| `[!T]` | `[T \| Failure]` | Each element can be a failure. |
| `![T]` | `[T] \| Failure` | The whole list can be a failure. |
| `!(A & B)` | `(A & B) \| Failure` | The whole product can be a failure. |

An ordinary `*T` already yields `!T` when awaited (4.2). Awaiting `*!T`
also yields `!T` because duplicate alternatives collapse. Given
`start(): !*User`, write `let request = start() catch return` to obtain the
handle, then `let user = await request catch return` to obtain the user.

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
bypasses both forms. `catch` binds more loosely than `await`.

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
yields its final expression. An explicit `return` exits the enclosing function.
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

**Problem.** Should every potentially invalid primitive force the programmer
to handle an optional result or declare `Failure`?

**Decision.** Keep ordinary operators strict. Invalid runtime inputs panic.
Provide specific optional forms where absence is useful. Reject statically
invalid programs before execution.

| Case | Strict behavior | Optional example |
|---|---|---|
| Overflow of signed integer arithmetic | Panic | `price *? quantity` |
| Zero integer divisor for division or remainder | Panic | `total /? count`, `total %? count` |
| Invalid list index or slice | Panic | `items[i]?`, `items[1..10]?` |
| Failed supported runtime cast | Panic | `payload as? User` |
| Forced unwrap of `none` | Panic | Keep the optional or use `value ?? fallback` |

**Why.** Returning optionals everywhere would force a proof or unwrap even for
an index guaranteed by the surrounding loop. Turning arithmetic errors into
recoverable operation failures would undo 3c.1. Programmers can choose the
optional form at the point where invalid input is expected.

**Boundaries.** Signed minimum divided by −1 overflows. Its remainder by −1 is
zero. Floating-point arithmetic retains IEEE 754 behavior. A missing map key
already yields an optional value. These rules do not turn every lookup into a
strict list index.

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

### ADR 3c.2.2 — Accept optional operands and evaluate eagerly

**Status — User-validated.**

**Problem.** With an absent left operand, skipping the right side can silently
change which operations start or which functions suspend.

**Decision.** Safe arithmetic, indexing, slicing and casts accept optional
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
This choice leaves the existing short-circuit rules of `??` and `?.` intact.

### ADR 3c.2.3 — Use suffixes on operators and closing brackets

**Status — User-validated.**

**Problem.** `items[i?]` places the question mark on the index expression,
even though an entirely valid integer can fall outside this particular list.

**Decision.** Write `items[i]?` and `items[1..10]?`. The closing bracket
completes the operation being modified. Use the same suffix convention for
symbolic arithmetic.

```relang
let items = [10, 20, 30]
let last = items[-1]?       // 30
let missing = items[3]?     // none
let subset = items[1..10]?  // none
```

**Revision.** The discussion first adopted prefix forms such as `?+` and
`items?[i]`. Reviewing multiplication, division, indexing and casts together
led to the final family `*?`, `/?`, `[i]?`, `as?`. The grammar should recognize
these specific forms without accepting a general postfix `?`.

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
A failed optional conversion loses the reason for rejection. Detailed decoding
diagnostics would need a separate API. ADR 10.5 proposes a boundary for v0.1.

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
`(reviews.await(2) { it.isSucceeded })!`. A violation of that guarantee panics
in the caller. The selection itself retains its ordinary contract.

### ADR 3c.2.6 — Preserve optional member navigation

**Status — User-validated.**

**Problem.** Reading `items[i]?.name` as a safe index followed by strict member
access would silently change existing navigation through an optional element.

**Decision.** Keep `?.` as one navigation operator. Use parentheses to mark a
safe index before optional navigation.

```relang
let name = items[i]?.name       // Strict index, optional element
let safe = (items[i]?)?.name    // Safe index, optional navigation
```

**Consequence.** With an out-of-range index the first line panics and the
second yields `none` when evaluated independently. This preserves a visible
distinction between an absent element and an invalid position.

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
type FunctionPanicked : Failure {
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
produce a new handle without waiting for the result. For selection, use
collection `.await()` and ordinary control flow.

| Expression | Type | Resolution |
|---|---|---|
| `a and b` | `*(A & B)` | Both successes in source order, or the first failure produces `AndFailed`. |
| `a or b` | `*(A \| B)` | First success, or `OrFailed` when every operand fails. |

```relang
let user = primaryUser or backupUser
let stock = primaryStock or backupStock
let order = user and stock
let deadline = timer(30s)
let first = [order, deadline].await(1)[0]
if first == order {
    let (customer & inventory) = await order catch return
    return prepare(customer, inventory)
}
await deadline catch return  // A canceled timer also counts as resolved.
return Timeout
```

**Alternatives.** The discussion first accepted handler blocks such as
`or { result = await a -> handleA(result) ... }` and a corresponding `and`
block. Once selection returned original handles and `==` identified them, the
blocks repeated control flow already available through `if` and `match`.
Removing infix composition as well would lose typed heterogeneous products and
the ability to race a whole subgraph against a timer.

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
value immediately discards which operation supplied it. The difference between
first success and first completion also matters for timeouts.

**Decision.** For `task: *T`, prefix `await task` yields `!T` (3b.1). Collection
`tasks.await(k)` is itself suspending and returns resolved handles. Awaiting a
selected handle reuses its outcome immediately. Apply `catch` to that outcome.
Neither the handle nor the list of selected handles is itself fallible.

```relang
let winner = [primary, backup].await(1)[0]
if winner == primary {
    return handlePrimary(await primary)
}
return handleBackup(await backup)
```

| Event sequence | `task or deadline` | `[task, deadline].await(1)` |
|---|---|---|
| Task succeeds first | Task value | Original task handle in a list |
| Task fails, then timer succeeds | Timer value | Failed task handle as soon as it resolves |
| Both fail | `OrFailed` | First failed handle |

**Why this API.** `xor` suggests exclusivity. `or(true)` hides the policy.
Separate names such as `onFirstSuccess` and `onFirstComplete` leave the next
question of two successes out of four. A count and predicate cover all three.
A `QuorumResult` wrapper was unnecessary because the caller already has the
input handles. Putting prefix `await` before `tasks.until(...)` suggested that
it would extract outcomes. A suspending method fits ADR 2.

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

**Decision.** The built-in has two forms. In both, omitting `count` means all
distinct inputs. An explicit predicate makes the return type optional.

```text
[*T].await(count: Int)                            -> [*T]
[*T].await(count: Int, predicate: (*T) -> Bool)   -> [*T]?
```

```relang
let all = tasks.await()
let first = tasks.await(1)
let successes = tasks.await(4) { it.isSucceeded }
let unanimous = reviews.await { it.data?.approved ?? false }
```

**Worked case.** For `tasks.await(4) { it.isSucceeded }`, each pending task
can contribute at most one more success.

| Recorded event | Matches | Pending | Maximum possible matches | Decision |
|---|---:|---:|---:|---|
| Five distinct inputs | 0 | 5 | 5 | Wait |
| A succeeds | 1 | 4 | 5 | Wait |
| B fails | 1 | 3 | 4 | Wait |
| C succeeds | 2 | 2 | 4 | Wait |
| D fails | 2 | 1 | 3 | Return `none` immediately |

E remains pending. Even a later success cannot change the recorded decision.
For a matching selection, commit exactly `count` original handles. A short
list could be mistaken for success. Waiting for E could block indefinitely.
A new `ThresholdUnreachable` failure or an automatic panic would classify a
legitimate lack of approvals as an execution problem.

**Limits.** A negative count or a count above the distinct input size violates
the call contract and panics. Zero returns `[]` even on empty input. A caller
that can prove success independently may force the result with
`(tasks.await(4) { it.isSucceeded })!`. For exhaustive partial results, wait for
all tasks and filter the completed list.

### ADR 4.4 — Separate selection from cancellation

**Status — User-validated.**

**Problem.** Automatic cleanup suits a race between redundant requests. It
breaks progressive processing, where the caller still needs the remaining tasks.

```relang
let preview = tasks.await(1)
displayPreview(preview)
let complete = tasks.await()
displayResults(complete)
```

**Decision.** Selection leaves pending work running on both success and
impossibility. Use `task.cancel()` or `tasks.cancel()` explicitly. A resolved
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
same rule applies to `let winner = waits.await(1)[0]` followed by
`waits.cancel()`. No `cancelRemaining` option or new race operator is needed.

The dispatcher can also name the express race and cancel through its
resolved handle (4.6). This is safe here because neither express operand
is shared with the standard order.

```relang statements
let express = expressDriver or cancellation
let first = await express catch return
express.cancel()
let second = await standard catch return
```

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
win `user`. Neither decision requests cancellation or compensation.
When a decision wakes the caller, it can explicitly withdraw a pending
receive before the next event is processed (4.4).
If `b` has a handler, `user.compensateLosers()` can then affect `context`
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

**Decision.** Traverse the entire graph, including resolved composites.
Record one cancellation request per distinct pending primitive. Commit the
requests together with the continuation (2). A pending local receive is
withdrawn before the next match (4.4). Cancellation of external work remains
best effort. Repetition is idempotent. Shared operands may affect other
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

**Decision.** Count each logical handle once, retaining its first position for
tie-breaking. Apply this to selection and to the final result of `mapAwait`.
Ordinary lists retain duplicates. Compensation also uses logical identity,
including across overlapping graphs and repeated calls (6.8).

```relang
let reviews = [alice, alice, bob]
let both = reviews.await(2) { it.data?.approved ?? false }
let all = reviews.await()   // Two distinct handles
reviews.await(3)            // Panic. Only two identities exist.
```

**Why.** Rejecting duplicates outright would require defensive deduplication
whenever two collections overlap. Logical identity already supplies the key.
Two separate requests with identical arguments still count twice. Likewise
`x = a or b` and `y = a or c` are distinct composites even if `a` resolves
both. Applications requiring distinct reviewers must also enforce distinct
business identities.

### ADR 4.8 — Preserve durable completion order and consistent prefixes

**Status — User-validated.**

**Problem.** With inputs `[a, b, c]` resolving in order C, A, B, the first two
could be returned as `[a, c]` in input order or `[c, a]` in completion order.

**Decision.** Use durable resolution order, including for handles already
resolved at the time of the call. For a shared durable transition, break ties
by first input position. Preserve the order across checkpoint and recovery.

```relang
let tasks = [a, a, b, c]
let one = tasks.await(1)       // [c]
let two = tasks.await(2)       // [c, a]
let three = tasks.await(3)     // [c, a, b]
let all = tasks.await()        // [c, a, b]
```

**Why.** With identical inputs, predicates and captures, every successful
smaller selection is a prefix of each larger one. Sorting each subset by
input position could move C behind A as the threshold grows. Returning input
order only for `await()` would make it disagree with an explicit full count.

**Recovery.** The [resolution timestamp](relang-lifecycle-proposal.md#2-read-only-inspection)
is useful for diagnostics. Two separate transitions can share the same timestamp.
Sorting by `resolvedAt()` alone cannot recover their order. A checkpoint must
preserve enough information to distinguish them. For input order, iterate the
original collection after waiting. `tasks.await().compensate()` delays
compensation until every handle resolves. `tasks.compensate()` can request
cancellation and start correcting successes immediately (6.7).

### ADR 4.9 — Restrict selection predicates to stable observations

**Status — User-validated.**

**Problem.** A predicate might increment a counter, initiate validation over
the network, suspend, or inspect a second pending handle. The answer could
then depend on timing or on how far the runtime got before a crash.

```relang
let minimum = 80
let approved = reviews.await(2) {
    it.isSucceeded and it.data!.approved and it.data!.score >= minimum
}
```

**Decision.** Require a pure, deterministic, non-suspending predicate. Permit
immutable captured data and pure named helpers. Reject mutation of external
state, creation of operations and reads of changing state. Registering a
compensation changes the operation even if the handler never runs (6.3).
It is therefore forbidden in a predicate. Reading the resolved candidate's
outcome is safe, including when it resolves in the current transaction.
An immutable binding to another pending handle does not
make its changing status safe to read.

**Execution contract**

1. Evaluate only resolved handles.
2. Commit at most one vote per logical handle per selection. Restore committed
   votes on recovery. Uncommitted pure computation may repeat.
3. Visit in durable resolution order and stop on success or impossibility.
4. A predicate panic terminates the execution. Treating it as a negative vote
   would turn a bug into a business decision.

**Why.** A fixed vocabulary of `succeeded` and `failed` would exclude the score
test. Unrestricted callbacks could start durable work inside selection and
invalidate prefix consistency. The predicate above can inspect an approval
without depending on other reviews' current state.

### ADR 4.9a — Infer purity without a function type modifier

**Status — User-validated.**

**Problem.** A syntactic ban on `await` inside a lambda misses effects hidden
inside named helpers. Even a non-suspending helper can start an operation.

```relang
fn qualifies(review: Review): Bool {
    return review.approved and review.score >= 80
}

let winners = reviews.await(2) {
    it.isSucceeded and qualifies(it.data!)
}
```

**Decision.** Infer purity transitively and expose LSP indications. If
`qualifies` later calls a helper that starts an audit request, the compiler
must reject its use in the predicate. An effect-free `divide(a, b)` can still
panic for integer division by zero. Purity does not prove that a call succeeds.

**Alternatives.** A `pure fn` contract would detect the change at the helper
definition even without a restricted caller. A `pure (Review) -> Bool` type
would help user-defined higher-order functions. Both can wait while v0.1
limits lambdas to [built-in operations](relang-lambdas-proposal.md).
A cost of inference is that changing a helper may surface a diagnostic at
a distant use site. Diagnostics should explain the call path.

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
ordinary block exit preserves queued commands and running work. v0.1
introduces no lexical `scope`.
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

**Recovery gap.** Suppose the runtime commits the confirmation intent and the
parent's success, then crashes before the first send. The draft's live-owner
check would block dispatch after restart. The revised runtime contract must
identify which work can still run, how retries are authorized, and who tracks
its outcome. ADR 13.2 proposes a protocol that preserves the closed parent
and the safeguards on uncertain external effects.

## 6. Compensation

### ADR 6.3 — Register compensation on the original handle

**Status — User-validated.**

**Problem.** Canceling a request cannot release a seat the airline has
already booked. The corrective operation needs the booking reference,
which may arrive after the code that started the request has returned.

**Decision.** `task.compensateWith { ... }` registers a handler on the
logical operation and returns the same `*T` handle. The handler receives
the successful value as `it` or through an explicit parameter. It runs only
on an explicit compensation request. The handler yields an awaitable
so the runtime can queue several corrections and submit them together.

```text
*T.compensateWith(handler: (T) -> *U) -> *T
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

**Ownership.** The association survives aliases, list extraction and inline
calls in the same execution. A helper can compensate a handle it receives.
Passing it gives the helper no authority over unrelated registrations.
A live handle cannot cross `spawn`. Passing a booking ID to a child conveys
only the ID. The parent retains its registration.

**Why.** A function-local stack would lose the association when `reserve`
returns. A shared stack would let one helper reverse another helper's work.
Explicit receivers make the target visible without a `Saga` object, a
`commit` statement or automatic compensation on return. A warning about
an overlooked registration is a separate tooling proposal (15.2).

### ADR 6.4 — Preserve the original failure when compensating

**Status — User-validated.**

**Problem.** If confirmation fails and the refund also fails, returning
only the refund error loses the reason the workflow stopped. Returning
only the first error hides the outstanding charge.

**Decision.** Compensation calls can suspend (2). Each call waits for all
targeted operations and their required corrections to settle, even after
one correction fails. Failure or effective cancellation of a forward
operation adds no compensation error. The same two forms apply to a
handle, a composite or a list of handles.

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
type CompensationFailed : Failure {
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
Each entry identifies the forward operation by `operationId` and preserves
the corrective operation's failure in `cause`. Preserve each failure's
identity, metadata and complete cause tree (7.3). Report errors
in source order, independent of dispatch or completion order. No live
handles enter the failure value.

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
traverse the entire `and` or `or` graph, including the winner of a race and
the descendants of failed composites. Apply the exclusions in 6.6 for
`compensateLosers()`. Composition itself never starts compensation.

At the start of the call, request best-effort cancellation of all pending
targets in one durable step (6.8). Start correcting known successes
immediately, subject to the concurrency limit in 6.7.
Observe each remaining target independently. A late success becomes
eligible as soon as it resolves, even while other cancellation requests
are outstanding. Only completion of the call requires every outcome (6.4).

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
returning `!Unit`. For a successful `or`, preserve the effects required by
the recorded winning path. Exclude those identities from both cancellation
and compensation. Request cancellation of pending registered losers and
compensate redundant successes, including late ones (6.5). On error return
`CompensationFailed` with `original = none` and leave the winner intact.

```relang
let race = (flight and hotelA) or (flight and hotelB)
let booking = await race catch { failure ->
    return race.compensate(failure)
}
race.compensateLosers() catch return
return booking
```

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

**Decision.** Within one call, compensate eligible targets in parallel by
default. This applies to lists and composites alike. Start each correction
as soon as its forward success is known, subject to the supplied limit and
runtime capacity. Source order determines how errors are reported (6.4).

| Call | Execution |
|---|---|
| `[stock, payment, shipment].compensate()` | All three corrections can overlap. The mixed list uses the widening proposed in 10.3. |
| `[a, b and c].compensate(f)` | A, B and C can overlap. Preserve `f` under 6.4. |
| `reservations.compensate(concurrency: 3)` | Run up to three corrections at a time. |
| `reservations.compensate(f, concurrency: 1)` | Run one ready correction at a time, preserving `f`. |

**Bounded work.** A list's `concurrency` limits active corrections.
Pending forward operations and cancellation requests consume no slots.
Even at one slot, request cancellation of all pending targets at entry.
If A is pending and B has succeeded, `[a, b].compensate(concurrency: 1)`
can correct B immediately. The limit alone gives no ordering guarantee.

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

**Why.** Ordinary control flow already expresses dependencies. To undo
three operations in strict reverse order, call `shipment.compensate()`,
`payment.compensate()` and `stock.compensate()` in that order. Reversing
a list changes its positions without sequencing the corrections.

### ADR 6.8 — Resume compensation under its original identity

**Status — User-validated.**

**Problem.** A worker can stop after a refund is sent but before its reply
is recorded. Issuing another refund after restart could credit the same
charge twice.

**Decision.** Persist the handler association, the values it needs and
the forward identity. For a creation with an attached handler, commit the
registration with the forward intent before dispatch. Registration on an
existing handle cannot retroactively protect an earlier dispatch.

**Starting compensation.** Atomically record the compensation request,
the distinct target identities and all required cancellation requests
before dispatching corrections. Serialize this transition with forward
dispatch and resolution (4.6). A crash cannot leave a recorded compensation
request without its cancellations. Recovery still checks for late successes.

Preserve the following across suspension and recovery.

1. The current call and its continuation, graph edges, protected winners,
   original failure if supplied, source order and any concurrency limit.
2. Each target's cancellation status, eligibility, handler progress,
   occupied slot and corrective operation identity. Commit corrective
   intent and the continuation together before sending.
3. Resolved corrections and accumulated failures. Reuse an existing
   correction across aliases, repeated calls and restarts, including a
   previously recorded failure. Resume unfinished work under the same ID.

**Recovery.** Apply the [delivery rules](relang-spec-v0.1-canonique.md#92-recovery-by-operation)
to both the forward action and its correction. A timeout alone cannot
establish that a charge or refund did not happen. While delivery remains
uncertain, `Suspended(OutcomeUnknown)` blocks workflow progress. A new
physical attempt requires the usual evidence or safe repetition guarantee
and must respect the saved policy.

**Boundary.** Registration authorizes no automatic action at closure.
An explicit call can suspend before the function returns. Host
cancellation and a local panic retain their terminal rules (3c.5, 6.2).
Reconcile outstanding evidence without reopening the execution.

**Why.** Identity deduplication gives one logical correction per target.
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
let selected = [typed].await(1)[0]
selected.id == request.id                   // true
selected.createdAt == request.createdAt     // true
```

**Decision.** Give every logical operation, including each composite, its own
unique immutable `id` and immutable `createdAt`. Preserve both across checkpoints
and recovery. Parameters, annotations, aliases and collection extraction keep
the same access. `compensateWith` preserves both fields. The corrective
operation has its own identity so a refund can be traced separately from
the charge (6.4, 6.8).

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

**Decision.** Remove `awaitables()`. Retain the original handles when a caller
needs to inspect individual branches.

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
recover its live branches. This matters when an `and` fails while another
branch is pending. The runtime must still retain graph edges for coordination,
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
type AndFailed : Failure {
    meta: FailureMeta
    cause: Failure
}

type OrFailed : Failure {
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

**Handling.** On the awaited join, `catch return` propagates the entire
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
tree. Each corrective failure has its own cause tree. Appending those
failures to `OrFailed.causes` would change the recorded race outcome.

## 8. Bounded concurrency

### ADR 8.1 — Add a dedicated bounded collection operation

**Status — User-validated.**

**Problem.** The count in `.await(10)` controls how many completions to select.
If a million URLs have already been mapped to requests, waiting for ten cannot
undo the cost of creating a million logical operations.

```relang
let firstTen = urls.map { fetch(it) }.await(10)
let complete = urls.mapAwait(10) { fetch(it) }
```

**Decision.** Introduce a dedicated operation that can limit concurrent work
while transforming the input. The first example queues all the requests,
submits them together at the wait and selects ten completions. The second
processes the entire collection with a concurrency limit and waits for completion.

**Why.** Runtime quotas protect infrastructure but do not express a limit for
one workflow or prevent large batches of committed intents. Adding a parameter
to ordinary `map` would change its waiting behavior. A semaphore would require
acquisition, release, fairness and recovery rules for a general synchronization
primitive. A dedicated operation keeps the common case small. Deployment
quotas still apply.

### ADR 8.2a — Name the operation mapAwait and make concurrency optional

**Status — User-validated.**

**Problem.** The name needs to convey that the call transforms input and waits.
A caller should also be able to use the same operation for a single slot or an
unbounded batch.

**Decision.** Use `mapAwait` with an optional `concurrency` argument. Omission
means no limit introduced by this operation. The inline transformation takes
one input of type `T` and returns a handle of type `*U`.

```relang
urls.mapAwait { fetch(it) }
urls.mapAwait(1) { fetch(it) }
urls.mapAwait(concurrency: 10) { fetch(it) }
```

**Why.** `mapConcurrent` emphasizes scheduling but leaves completion ambiguous.
`parallelMap` suggests simultaneous execution. `mapAsync` adds little in a
language where ordinary calls may suspend. A mandatory limit would force an
arbitrary number even when the caller wants all inputs started.

### ADR 8.2b — Return completed handles

**Status — User-validated.**

**Problem.** A list of extracted outcomes is convenient for processing response
bodies, but it loses the identity and timestamps of the operations just awaited.

**Decision.** Return `[*U]`. Every returned handle is resolved. The built-in
signature can be described as follows, with the first argument optional.

```text
[T].mapAwait(concurrency: Int, transform: (T) -> *U) -> [*U]
```

```relang
let requests = urls.mapAwait(10) { fetch(it) }
for request in requests {
    log(request.id)
    log(request.resolvedAt())
    let outcome = await request
    process(outcome)
}
```

**Why.** Returning `[!U]` would make this operation an exception to
the selection model in 4.2. The extra `await` in the loop makes outcome
extraction explicit and does not suspend again. Failed operations remain
available for inspection alongside successful ones.

### ADR 8.3 — Order by completion and deduplicate by identity

**Status — User-validated.**

**Problem.** Ordinary `map` preserves positions, while `.await()` preserves
durable completion order. These properties conflict when the second request
finishes first or two input positions yield the same handle.

**Decision.** Apply 4.7 and 4.8 to the result. Without an explicit limit the
following expressions are equivalent for the same transformation and inputs.

```relang
urls.mapAwait { fetch(it) }
urls.map { fetch(it) }.await()
```

**Example.** Suppose four invocations return `[a, b, a, c]` and B resolves
before C, then A. The result is `[b, c, a]`. Two requests that happen to yield
equal response bodies remain distinct.

**Why the choice changed.** Input order originally looked attractive because
`tasks[i]` could be paired with `urls[i]`. It would also require changing the
meaning of `await` inside the method name and breaking the equivalence above.
Keep one rule for completion order. A concurrency limit can change the observed
order by changing when work starts. A caller needing positional correspondence
must preserve that association separately. If the returned handles have
registered handlers, their corrections can overlap. Use separate calls
for dependencies (6.7).

## Proposed decisions

The following ADRs give one recommended design for each remaining choice.
They preserve the user-validated outcomes above. Where a proposal changes
the existing draft, its rationale and examples describe the intended migration.

**Highest-impact choices to review first**

| ADR | Recommendation | Main trade-off |
|---|---|---|
| [13.2](#adr-132--carry-committed-work-across-successful-parent-closure) | Continue only previously authorized work after success. | The runtime must track delivery even after the parent closes. |
| [8.5](#adr-85--count-distinct-pending-handles-returned-by-the-transformation) | Count distinct pending results of the transformation. | A limit of three can still produce more than three external requests. |
| [9.1](#adr-91--give-map-and-mapawait-the-same-transformation-rules) | Permit suspension inside the transformation. | A wait in the body can serialize requests that look concurrent. |
| [10.2](#adr-102--compare-mixed-numeric-values-without-rounding-the-integer) | Compare direct numeric operands exactly. | Code relying on implicit rounding can take a different branch. |
| [12.1](#adr-121--construct-records-with-named-arguments) | Use named arguments to construct records. | The grammar becomes simpler, but existing brace constructors need migration. |

| Topic | Proposed ADRs |
|---|---|
| [8. Bounded concurrency continued](#8-bounded-concurrency-continued) | [8.4](#adr-84--refill-a-sliding-window-in-input-order) · [8.5](#adr-85--count-distinct-pending-handles-returned-by-the-transformation) · [8.6](#adr-86--validate-concurrency-separately-from-a-selection-count) · [8.7](#adr-87--finish-the-batch-on-ordinary-operation-failures) |
| [9. Effects in collection operations](#9-effects-in-collection-operations) | [9.1](#adr-91--give-map-and-mapawait-the-same-transformation-rules) · [9.2](#adr-92--keep-predicates-reducers-and-ordering-keys-free-of-writes) · [9.3](#adr-93--check-effects-through-helpers-and-captured-values) |
| [10. Domain types, equality and handle inspection](#10-domain-types-equality-and-handle-inspection) | [10.1](#adr-101--use-nominal-records-for-distinct-domain-values) · [10.2](#adr-102--compare-mixed-numeric-values-without-rounding-the-integer) · [10.3](#adr-103--widen-the-result-type-of-a-handle-without-changing-identity) · [10.4](#adr-104--use-properties-for-observation-and-calls-for-coordination) · [10.5](#adr-105--keep-conversion-diagnostics-separate-from-ordinary-absence) |
| [11. Closed types and pattern matching](#11-closed-types-and-pattern-matching) | [11.1](#adr-111--keep-sealed-groups-closed-and-check-coverage-by-variant) · [11.2](#adr-112--destructure-records-by-field-name-in-match-arms) |
| [12. Source syntax and parsing](#12-source-syntax-and-parsing) | [12.1](#adr-121--construct-records-with-named-arguments) · [12.2](#adr-122--parse-the-new-operators-without-type-directed-regrouping) |
| [13. Language semantics and runtime policy](#13-language-semantics-and-runtime-policy) | [13.1](#adr-131--separate-observable-guarantees-from-deployment-choices) · [13.2](#adr-132--carry-committed-work-across-successful-parent-closure) · [13.3](#adr-133--correlate-failures-with-the-operation-that-produced-them) |
| [14. Evolution and compatibility](#14-evolution-and-compatibility) | [14.1](#adr-141--classify-source-changes-independently-of-resume-compatibility) · [14.2](#adr-142--pin-portable-recovery-to-compatible-code-and-state) |
| [15. Diagnostics and developer tooling](#15-diagnostics-and-developer-tooling) | [15.1](#adr-151--share-one-diagnostic-across-cli-and-editor) · [15.2](#adr-152--show-inferred-behavior-and-limit-automatic-edits) · [15.3](#adr-153--explain-the-outcome-of-a-durable-workflow-across-restarts) |

## 8. Bounded concurrency continued

### ADR 8.4 — Refill a sliding window in input order

**Status — Proposed by Codex.**

**Problem.** A slow response can hold up the next batch even when most of the
capacity is idle. Assume a limit of three, independent requests, immediate
dispatch and no scheduling overhead.

| Request | Duration | Fixed batch start–finish | Sliding window start–finish |
|---|---:|---:|---:|
| A | 500 ms | 0–500 ms | 0–500 ms |
| B | 100 ms | 0–100 ms | 0–100 ms |
| C | 200 ms | 0–200 ms | 0–200 ms |
| D | 300 ms | 500–800 ms | 100–400 ms |
| E | 100 ms | 500–600 ms | 200–300 ms |
| F | 100 ms | 500–600 ms | 300–400 ms |

**Decision.** Invoke the transformation in input order, one invocation at a
time. As soon as capacity is available, admit the next input. Each invocation
returns a handle before another invocation begins. The operations those handles
represent can overlap. Do not speculatively evaluate an input while full, even
if it might return a duplicate. Evaluating it could start an operation.

**Why.** Fixed batches simplify tracking but take 800 ms in this example.
Refilling the two free slots while A is pending finishes in 500 ms. A limit is
a ceiling. An exhausted runtime quota or a suspension inside the transformation
can delay admission, so the example makes no latency guarantee.

**Recovery.** Save the input cursor, partial invocation, previously returned
handles, occupancy and durable resolution order. If a helper suspended
after queuing D, restore its committed handle even if the lambda had yet
to return. Reconstruct available capacity from committed resolutions before
admitting E. A crash must never duplicate D or silently skip E.

### ADR 8.5 — Count distinct pending handles returned by the transformation

**Status — Proposed by Codex.**

**Problem.** A single input can involve several independent requests. The
runtime cannot know the full set of operations before invoking arbitrary code.

```relang
let results = urls.mapAwait(3) { fetchPrimary(it) or fetchBackup(it) }
```

**Decision.** Charge one slot for each distinct unresolved handle returned
to this invocation of `mapAwait`. A duplicate or previously resolved handle
adds no occupancy. Release the slot on success, failure or effective cancellation.
A cancellation request alone releases nothing. Work started but omitted from
the return value is outside the bound.

**Example.** Three composites can submit six requests at the first wait. If a primary
wins, its composite releases a slot. The backup can remain pending while the
next pair starts. More than six requests may therefore be outstanding. In a
different batch, returned handles `[a, a, b]` occupy two slots while both
identities are pending. With a limit of one, the second invocation still has
to wait for the first slot to become available under 8.4.

**Why.** Counting underlying primitives would need admission during arbitrary
helper calls. A single `a and b` under a limit of one could then block while
waiting to create its own second operand. A provider-wide bound belongs in
the dispatch policy (13.1). To bound individual requests in source, return
one freshly created primitive per input and start no other work in the helper.

**Compensation.** Apply `tasks.compensate(concurrency: k)` to distinct
active corrections across the whole target graph (6.7). Reserve a slot
when starting a handler and release it when its returned handle settles.
For `[a, b and c]` with a limit of two, at most two of the three corrections
can be active. A pending forward handle consumes no slot. The runtime
can still request every required cancellation immediately.

### ADR 8.6 — Validate concurrency separately from a selection count

**Status — Proposed by Codex.**

**Problem.** A request for ten completions cannot succeed on three handles.
A capacity of ten can process three inputs perfectly well.

**Decision.** Evaluate the receiver and supplied arguments once using normal
call order. Require an `Int` limit when supplied. A nonpositive value panics
before the first transformation, even on empty input. Omission means unbounded
admission by this operation. Accept a limit larger than the input size.
For valid limits an empty input produces an empty list without invoking the
transformation.

```relang
let urls: [String] = []
urls.mapAwait(10) { fetch(it) }  // []
urls.mapAwait(0) { fetch(it) }   // Panic, no invocation
```

**Compensation.** Validate a supplied positive `Int` before requesting
cancellation or starting any correction. Omitting `concurrency` places
no per-call limit on parallel compensation (6.7). An empty list follows
the no-work case in 6.4.

**Why.** Zero as a sentinel for unbounded work turns a configuration mistake
into maximum load. Zero as a valid slot count cannot make progress on nonempty
input. Rejecting invalid configuration uniformly also keeps a production bug
from disappearing in tests that happen to use an empty collection.

### ADR 8.7 — Finish the batch on ordinary operation failures

**Status — Proposed by Codex.**

**Problem.** An unsuccessful request can mean either that a returned handle
resolved unsuccessfully or that the transformation itself did not produce a
handle. Only the first case supplies an item for the result list.

**Decision.** Wait for every distinct returned handle. Include unsuccessful
and canceled handles in the ordinary chronological result. Continue admitting
inputs after a failed resolution. Require the transformation to yield `*U`.
A body yielding `!*U` can fail before producing a handle. If `start(it)`
has that type, `start(it) catch backup(it)` supplies the required `*U` when
`backup` returns a handle. A later failure of that handle remains a batch
outcome. Use `start(item) catch return` in an explicit loop to propagate
a startup failure out of the function (9.1).
A panic terminates the execution. Host cancellation stops new admissions.
Neither case returns a partial list.

```relang
let tasks = urls.mapAwait(2) { fetch(it) }
for task in tasks {
    match await task {
        f: Failure -> recordFailure(task.id, f)
        response: HttpResponse -> save(response)
    }
}
```

**Why.** Failing the whole batch on the first unsuccessful handle would break
the unbounded equivalence with `map { ... }.await()`. A failed handle releases
capacity even if its sibling is slow. An unresolved provider outcome continues
to obey the execution's reconciliation barrier. A caller needing an early
threshold can use explicit handles and `.await(k)`. v0.1 adds no second
threshold argument to `mapAwait`.

## 9. Effects in collection operations

### ADR 9.1 — Give map and mapAwait the same transformation rules

**Status — Proposed by Codex.**

**Problem.** Requiring every lambda to be pure would reject the useful idiom
`urls.map { fetch(it) }`. Banning only the token `await` would permit the
same suspension when hidden inside a named helper.

**Decision.** Allow ordered effects and suspension in `map` and `mapAwait`
transformations, including direct `await`. Require exactly one result of the
expected type for each normal invocation. Allow body-local variables and
capture only immutable bindings. Reject writes to enclosing bindings and nonlocal
`return`, `break` or `continue` in an inline transformation. This rules
out both `catch return` and `catch { f -> return f }` (3b.3). Local recovery
with a fallback value or a handler that yields a value is allowed. Use a
loop for early exit from the enclosing function. A named helper retains
its own function boundary and can use `catch return` there.

```relang
let handles = urls.map { fetch(it) }             // Queues each request in turn
let outcomes = urls.map { await fetch(it) }      // Waits inside each invocation
let pages = urls.map { await fetch(it) catch cachedPage(it) }
let done = urls.mapAwait(3) { fetch(it) }        // Up to three pending handles
```

**Why.** This revises the [draft lambda restriction](relang-lambdas-proposal.md#85-no-await-inside-lambdas).
Direct and wrapped waits now have the same sequencing. The second example
does not overlap requests. A `mapAwait` body that waits for a lookup before
returning a request can likewise leave slots idle. Show suspension at the call
site through the LSP. Reject `urls.mapAwait { await fetch(it) }` because the
extracted outcome has type `!HttpResponse` and the call requires a handle.

**Recovery.** Preserve the index, completed prefix, body locals and pending
call frames. Restarting an interrupted traversal at index zero could recreate
every request in that prefix.

### ADR 9.2 — Keep predicates, reducers and ordering keys free of writes

**Status — Proposed by Codex.**

**Problem.** In the [collection draft](relang-collections-proposal.md#6-ordering),
a sort key can send an audit event. Removing a redundant sort would also
remove those events. A short-circuiting search has a similar hazard when
an earlier match skips later calls.

**Decision.** For `filter`, `find`, `any`, `all`, `reduce` and `sortedBy`, allow
pure calculations and read-only inspection of the current handle element.
Apply the capture and control-flow restrictions from 9.1.
Reject starting or canceling work, registering or executing compensations,
logging, external mutation, clock or random reads and suspension, including
through helpers. Pass accumulation explicitly through the reducer result.
Evaluate in input order once per visited position,
short-circuit `find`, `any` and `all` as before, and cache each sort key once.
Preserve input order for equal keys.

```relang
let finished = tasks.await()
let successful = finished.filter { it.isSucceeded }
let total = invoices.reduce(0) { sum, invoice -> sum + invoice.amount }
let ordered = invoices.sortedBy { it.amount }
```

**Why.** Allowing arbitrary effects couples external delivery to the traversal
strategy. Requiring a proof that every list element had already resolved
would make the filter above difficult to use after passing through a helper.
For an ordinary traversal over pending handles, each permitted inspection
observes state at that position, with the durable read rules in 10.4. There
is no simultaneous snapshot or prefix guarantee for `filter`. A selection
predicate under 4.9 has the stricter contract of a stable resolved candidate.
Use `for` to make an audit operation explicit.

### ADR 9.3 — Check effects through helpers and captured values

**Status — Proposed by Codex.**

**Problem.** A helper reading a handle's status is stable for the resolved
selection candidate and potentially time-dependent for a captured request.
Looking only at whether a binding uses `let` misses that difference.

**Decision.** Track which parameters a helper observes and whether it can
suspend, start work, mutate external state or consult changing data. Propagate
the information through calls, including recursive groups until the summaries
stabilize. Include the effects of every fallback or handler even when it
rarely runs. Check `catch return` as an early return in its own function.
Permit observation in a selection predicate only when the observed handle
is provably the current resolved candidate, including a direct alias.
Immutable metadata such as `id` is stable for any handle.
Treat unknown effects conservatively at a restricted call site.

**Deferred handlers.** `compensateWith` changes the registration at the
call site. Its handler starts work later, unlike the immediate lambdas in
the [draft](relang-lambdas-proposal.md). Require immutable, checkpointable
captures and retain them by value. Check the handler against the successful
payload type at registration. Require it to yield an awaitable without
suspending or returning from the enclosing function. This lets the runtime
invoke handlers in turn and overlap the returned work (6.3, 6.5). A named
child can perform a longer corrective workflow under the usual transfer
rules.

```relang
fn succeeded(t: *Review): Bool = t.isSucceeded
let accepted = reviews.await(2) { succeeded(it) }
let invalid = reviews.await(2) { succeeded(unrelated) }  // Rejected
```

**Why.** Marking all status helpers impure would penalize extraction. Marking
all reads safe would let the same predicate change its vote between calls.
With this rule, a helper may inspect the argument passed to it without
acquiring permission to inspect arbitrary changing state. Keep the summaries
internal and explain a rejected call with its effect path (15.1).

## 10. Domain types, equality and handle inspection

### ADR 10.1 — Use nominal records for distinct domain values

**Status — Proposed by Codex.**

**Problem.** A payment ID and an order ID can both arrive as strings. A
transparent alias improves documentation but cannot prevent swapping them.

**Decision.** Preserve the distinction between transparent aliases and nominal
records. Use a single-field immutable record for a domain value with its own
identity. Require explicit construction and projection across the boundary.
The examples use the proposed constructor spelling in 12.1.

```relang
type OrderId { value: String }
type PaymentId { value: String }
type Label = String

fn orderKey(id: OrderId): String = id.value
let order = OrderId(value: "42")
let payment = PaymentId(value: "42")
orderKey(order)
orderKey(payment)  // Rejected despite the same field shape
```

**Why.** Making aliases nominal would break existing abbreviations. A new
`distinct` declaration, implicit conversions or a special scalar wrapper
would add rules for equality, decoding and transfer. Records already have
these rules. The extra `.value` makes extraction visible.

**Limit.** A nominal record prevents mixing domains. It cannot prove the
string is well formed. Use an ordinary validation function returning an
optional or a domain result. The ordinary record wire shape includes the
`value` field. Explicitly extract the scalar when an adapter requires it.

### ADR 10.2 — Compare mixed numeric values without rounding the integer

**Status — Proposed by Codex.**

**Problem.** The [draft promotion rule](relang-equality-proposal.md#32-cross-type-comparison)
can make two different integers both equal to the same floating-point value.
The first example exposes the issue immediately above the range where binary64
can represent every integer.

```relang
9007199254740993 == 9007199254740992.0  // false
9007199254740993 > 9007199254740992.0   // true
42 == 42.0                              // true
0 == -0.0                               // true
```

**Decision.** For direct comparisons between `Int` and `Float`, compare the
integer and the value actually represented by the float exactly. Equality
requires a finite integral float in the signed 64-bit range with the same
integer value. Use the same ordering for `<`, `<=`, `>` and `>=`. NaN is
unordered and unequal even to itself. Infinities lie beyond all integers.
An explicit `as Float` still allows rounding. Mixed arithmetic is unchanged.

**Why.** Banning mixed comparisons would force conversions even for `42`.
Promoting both operands before comparison loses information. An implementation
can handle exceptional values and range boundaries before comparing the
integral and fractional parts. Never round a large integer merely to compare it.

**Structural boundary.** Preserve the draft's union tags. When comparing two
values of type `Int | Float`, different active variants remain unequal even
for `42` and `42.0`. Matching a variant observes its type. Direct numeric
comparison after narrowing observes its magnitude. Keep homogeneous collection
equality type-checked without implicit elementwise conversion.

### ADR 10.3 — Widen the result type of a handle without changing identity

**Status — Proposed by Codex.**

**Problem.** A deadline and a request have different outcome types. The
selection needs a common element type, while each branch still needs its
original precise result.

```relang
let request = fetchUser(id)                  // *User
let deadline = timer(30s)                    // *Timestamp
let inputs = [request, deadline]             // [*(User | Timestamp)]
let first = inputs.await(1)[0]               // *(User | Timestamp)
if first == deadline {
    await deadline catch return              // Check that it fired.
    return Timeout
}
return await request                         // !User
```

**Decision.** For a nonempty list literal of handles, infer a handle to the
normalized union of success types. Permit widening `*A` to `*(A | B)` because
clients can read a result but cannot write one. Preserve the underlying
identities and all metadata. Apply the same rule to the inferred handle type
produced by the arms of a transformation. An empty list needs an expected type.

**Consequences.** Two handles can be compared by identity regardless of their
success types. Equality supplies a Boolean, without narrowing the result type
of `first`. Here `await first` yields `!(User | Timestamp)`. Await the original
`request` for the precise type `!User`. Structural equality of otherwise
comparable products, records and collections uses identity at handle positions.
A handle anywhere in the type still prevents transfer across an execution
boundary.

**Compensation.** Widening `[stock, payment, shipment]` in 6.7 preserves
each registration. A handler attached before widening still receives its
original success type. The list stores handles and can reverse their
effects without extracting a common payload.

**Why.** Wrapping each branch in a distinct record would add work just to
identify a winner. Erasing to `Any` would lose exhaustiveness. Widening keeps
`*(T?)` distinct from `*T?`. An optional handle needs explicit handling before
it can participate in selection.

### ADR 10.4 — Use properties for observation and calls for coordination

**Status — Proposed by Codex.**

**Problem.** The draft mixes immutable metadata fields with methods such as
`isSucceeded()` and `resolvedAt()`. The agreed predicate examples use property
notation. Supporting both indefinitely would create two spellings for every
diagnostic example.

**Decision.** Use the following read-only properties on any `*T`. Retain
`cancel()`, collection `await(...)`, `compensateWith`, `compensate` and
`compensateLosers` as calls. Use `isResolved` for a terminal handle.
`Completed` already names successful execution closure.

| Property | Type | Meaning |
|---|---|---|
| `id`, `createdAt` | `String`, `Timestamp` | Stable logical identity and creation time |
| `isResolved` | `Bool` | A terminal outcome exists |
| `isSucceeded`, `isFailed` | `Bool` | Which kind of outcome exists, both false while pending |
| `resolvedAt` | `Timestamp?` | Committed resolution time, absent while pending |
| `data` | `T?` | Successful data when present |
| `failure` | `Failure?` | Failure when resolved unsuccessfully |

```relang
let ready = task.isResolved
if ready and task.isSucceeded {
    use(task.data)
}
```

**Why.** Property access reads local state and never starts work. A successful
optional result and a pending operation can both have `data == none`. Read
`isSucceeded` to distinguish them. Switching to properties costs a mechanical
migration from the [draft methods](relang-lifecycle-proposal.md#2-read-only-inspection).

**Durability.** A property read observes the current transaction's state (2).
If `ready` was false at suspension, recovery preserves that value even if
the operation has since completed. A fresh read after resumption may differ.
The read-only spelling by itself never proves purity.

### ADR 10.5 — Keep conversion diagnostics separate from ordinary absence

**Status — Proposed by Codex.**

**Problem.** `data as? User` loses the reason for a mismatch. Returning a
runtime failure for malformed input would reintroduce a local failure category
removed by 3c.1.

**Decision.** Keep exactly the two cast forms in 3c.2.4. For v0.1, report
a failing field path, expected type and observed kind in a strict cast's panic
diagnostic when known. Omit raw payloads. An optional cast returns only
absence on mismatch. Use a typed application decoder when callers must handle
detailed validation issues as data. Defer a general-purpose decoder API.

```relang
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

## 11. Closed types and pattern matching

### ADR 11.1 — Keep sealed groups closed and check coverage by variant

**Status — Proposed by Codex.**

**Problem.** A new business outcome can invalidate an otherwise reasonable
two-way decision. A catch-all makes that change invisible. A runtime type
test alone discovers the omission only when the new case occurs.

**Decision.** Retain an explicit membership list and same-module nominal
variants. Validate the list against the parent named by each record. Require
the same visibility, exactly one definition per variant and no external
extensions. Reserve construction of runtime failures to the runtime.

```relang
sealed type Decision = Approved | Declined
type Approved : Decision { reviewer: String }
type Declined : Decision { reason: String }

fn summary(value: Decision): String {
    return match value {
        a: Approved -> a.reviewer
        d: Declined -> d.reason
    }
}
```

**Why.** An open hierarchy would require a default arm even for a fully known
set. Inferring the group by scanning records would remove repeated names but
hide the complete public contract. Here adding `Deferred` to the domain makes
the incomplete `match` a compile error. The cross-check catches a stale header
before any workflow runs.

**Coverage.** Check normalized alternatives after expanding aliases, optionals
and `!T` (3b.1). Matching `!Decision` requires covering `Failure` as well as
the decision variants. A whole-group arm covers its remaining variants.
Count each variant once even if the group and the variant both appear in
the union. A final `_` deliberately accepts future variants. Do not silently
add it as a fix. Subjectless matches still need their final fallback.
Include `CompensationFailed` (6.4) in the sealed `Failure` membership
list. `CompensationError` is a detail record. Adding it as another
failure variant would require an extra, unreachable match arm.

### ADR 11.2 — Destructure records by field name in match arms

**Status — Proposed by Codex.**

**Problem.** Extracting a failure reason commonly requires binding an entire
variant just to select one or two fields. Positional extraction would couple
callers to the order in which the record declares its fields.

**Decision.** Reuse named record binding syntax in subject patterns. A pattern
like `Declined { reason }` tests the nominal variant and binds the named field
immutably in that arm. Omitted fields are ignored. Reject unknown or duplicate
fields and repeated bindings. Keep the existing type-binding and product
patterns. Leave guards, field-value tests and nested record patterns out of v0.1.

```relang
match decision {
    Approved { reviewer } -> notify(reviewer)
    Declined { reason } -> explain(reason)
}
```

**Why.** Selecting fields by name survives reordering and adding unrelated
fields. A field-binding pattern covers the whole variant because it cannot
reject any value of that variant. A second arm for the same variant would
therefore be unreachable. Reject a fully shadowed arm and point to the earlier
one. To match a particular reason, inspect it inside the arm.

**Evaluation.** Evaluate the subject once, select the first matching arm and
preserve its bindings if the arm suspends. A restart cannot select a different
arm because a later observation changed.

## 12. Source syntax and parsing

### ADR 12.1 — Construct records with named arguments

**Status — Proposed by Codex.**

**Problem.** In the [draft grammar](ReLangV01.g4), `Point { x }` and
`xs.map { it }` share a parse that needs name lookup. A formatter cannot
always classify the braces from syntax alone.

**Decision.** Use parentheses and named arguments for record and signal payload
construction. Keep braces for declarations, record bindings, blocks, object
literals and trailing lambdas. Parse construction as a call and resolve its
target in the ordinary namespace. Reject a conflicting callable and type name
in the same scope. Do not keep a second brace constructor.

```relang
type Point { x: Int, y: Int = 0 }
let origin = Point(x: 0)
let shifted = points.map { p -> Point(x: p.x + 1, y: p.y) }
let Point { x } = origin
```

**Why.** Positional constructors are short but easy to transpose for two
integers. Named arguments reuse call syntax, remove the ambiguous one-name
constructor and preserve correctness under field reordering. The cost is losing
the shorthand `Point { x }`. Its mechanical replacement is `Point(x: x)`.
A fieldless record uses `Marker()`. This choice needs migration of draft examples.

**Evaluation.** Require each supplied field once. Evaluate supplied expressions
in textual order, then missing defaults in declaration order. An omitted
optional without a default receives `none`. Reject missing required fields.
Preserve partial arguments across suspension. An object literal such as
`{ "x": 1 }` still uses its JSON or map context.

### ADR 12.2 — Parse the new operators without type-directed regrouping

**Status — Proposed by Codex.**

**Problem.** `await` is both a prefix token and a collection member name.
Optional indexing and navigation also overlap at the closing bracket.

**Decision.** Permit `await` specifically as a member after a dot. Nested
prefix `await` operators group from the right. Keep each safe operator
at the precedence of its strict counterpart. Lex `?.` as
a unit. Attach a bare index or slice suffix `?` only to its closing bracket.
In expressions, postfix `!` binds to its immediate operand before prefix
operators.

**Failure handling.** Parse `catch` as the loosest operator, below `await`
and `??`. Group successive handlers from the left. A leading `catch` can
continue the preceding expression on the next line. After `catch`, consume
the single token `return` for propagation (3b.3). It takes no argument.
Require a new line before a separate statement immediately following
`catch return`. Otherwise `catch return default` could silently start a
second statement with `default`. Ordinary `return` statements keep their
existing syntax. There is no prefix `try` operator.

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
| `await a or b catch return` | `(await (a or b)) catch return` |
| `await a catch await b catch c` | `((await a) catch (await b)) catch c` |
| `await a catch await b catch return` | `((await a) catch (await b)) catch return` |
| `await a catch return catch b` | Reject the second `catch`. The first leaves no failure to handle. |
| `await (start() catch return)` | Return early if startup fails. Otherwise await the handle. |
| `(findName(id) catch "Offline") ?? "Guest"` | Handle failure first, then absence. |
| `await a catch { f -> report(f) }` | Bind `f` only in the failure branch of `(await a)`. |
| `await book().compensateWith { undo(it.id) } catch return` | Attach the handler to the handle before awaiting. The trailing lambda binds `it`. |
| `await group catch { f -> return group.compensate(f) }` | The handler binds `f`. The correction finishes before the return. |
| `[a, b and c].compensate(f, concurrency: 2)` | One call on two list entries with up to two active corrections across A, B and C. |
| `await task!` | `await (task!)` for an optional handle |
| `(await task catch return)!` | Propagate failure, then force an optional success |
| `tasks.await(2) { it.isSucceeded }` | One collection call with a trailing predicate |
| `items[i]?.name` | Strict index followed by optional navigation |
| `(items[i]?)?.name` | Safe index followed by optional navigation |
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

**Status — Proposed by Codex.**

**Problem.** The same workflow may run against a test adapter and a production
provider with different quotas, delivery guarantees and timeouts. Source-level
retry loops can accidentally turn one logical operation into several charges.

**Decision.** Specify the behavior a workflow can observe. Keep policy values
and physical scheduling in the runtime. Capture the effective policy, binding
version, deadline and attempt budget with the operation intent before dispatch.
Apply an action override before its family default. With no retry configuration,
allow one attempt. A later policy change applies to new operations.

| Language or portable runtime contract | Deployment choice |
|---|---|
| One logical identity and at most one observed terminal outcome | Provider, transport and worker placement |
| One event per execution transaction, including any resumption and cancellation before the next suspension (2, 4.4) | Storage engine and scheduling across executions |
| Input admission and completion order under 8.4 and 4.8 | Dispatch quotas and queue scheduling |
| Immediate cancellation requests, parallel compensation, explicit sequencing and error order (6.4–6.8) | Provider capacity and physical overlap within those constraints |
| No unsafe repeat of an uncertain effect | Permitted retries, attempt limit and backoff within that constraint |
| Observable timeout, cancellation and parent closure semantics | Configured deadline and provider cancellation mechanism |

**Example.** A provider quota of two can delay dispatch even for
`urls.mapAwait(10) { fetch(it) }`. A configured retry can issue another physical
attempt under the same ID. Calling `fetch(it)` again creates a new logical
operation, including when that call is a `catch` fallback. A workflow timer
winning selection never grants retry permission.

**Why.** Embedding provider policy into each workflow would couple source to
deployment. Leaving all behavior to the host would make portable recovery
impossible. Expose the effective policy and attempt history in diagnostics.
Do not add retry syntax in v0.1.

### ADR 13.2 — Carry committed work across successful parent closure

**Status — Proposed by Codex.**

**Problem.** ADR 6.2 permits pending external work to continue. The draft's
live-owner dispatch rule would strand committed work if the parent completed
before a worker sent it. Simply removing the check could also restart canceled
work or replay a closed parent.

**Decision.** Serialize closure with dispatch, cancellation and resolution.
In the same durable transition as `Completed`, preserve eligibility for the
parent's eligible external action and spawn intents, including those first
committed at successful closure (6.2).
Retain their original identity, versioned binding, arguments, progress, policy,
deadline and cancellation state. The runtime can deliver and reconcile these
intents without evaluating another parent instruction. No new parent intent
can be created after closure.

| State at closure or restart | Required behavior |
|---|---|
| Committed, provably unsent action | Exclude stale senders, then dispatch under the saved identity if still eligible. |
| Eligible committed spawn, child creation uncertain | Find or create the same child using parent identity and creation ordinal. |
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

**Status — Proposed by Codex.**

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

**Status — Proposed by Codex.**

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
| A reassigned `let` becomes immutable | Find writes and change only bindings that require `var`. |
| Old `await t!` propagated failure | Inspect the old parse and operand type. Use `await t catch return` for propagation and ensure the enclosing return type admits `Failure`. |
| Earlier ADR examples used prefix `try` | Replace `try e` with `e catch return`, preserving the operand and grouping. For example, `(try await t)!` becomes `(await t catch return)!`. Leave identifiers named `try` alone. |
| Old `as!` propagated conversion failure | Review the mismatch path. Use `as?` for absence or `as` for an invariant. Never reinterpret the old suffix as a type prefix. |
| `catch` becomes a keyword | Rename existing identifiers called `catch` and their references. Existing `match` handlers remain valid. |
| `CompensationFailed` joins `Failure` | Recheck exhaustive matches and failure decoders. Preserve the optional original and every correction error. |
| A workflow adds `compensateWith` | Keep the handle and register before dispatch. Review which failure exits should invoke compensation. Never insert an external correction automatically. |
| Brace construction becomes a named call | Convert only resolved constructors. Leave trailing lambdas, declarations and binding patterns intact. |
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

**Status — Proposed by Codex.**

**Problem.** Adding a new sealed alternative, moving a suspension point or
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

**Why.** Checking signatures alone cannot recover a program counter or the
partially admitted batch in 8.4. Automatic replay risks repeating effects.
An explicitly supported schema reader may restore a compatible encoding of
the same semantics. A missing build calls for restoring the original artifact.
Keep this operational issue outside the workflow failure model. Restoring a compatible worker does not revive a terminal
execution.

**Verification.** Follow the [snapshot change policy](Plan/Governance/05-snapshot-rfc-policy.md)
for changes to persisted fields and invariants. Test older and newer readers,
crashes at the transition and safe refusal. In particular, account for changed
failure variants, resolution order, predicate progress and surviving intents.
Include saved handlers and captures, protected winning paths, cancellation
requests, active correction IDs and progress between calls (6.8) in
compatibility checks.
General migration and repair of a panicked execution remain deferred under 3c.3.

## 15. Diagnostics and developer tooling

### ADR 15.1 — Share one diagnostic across CLI and editor

**Status — Proposed by Codex.**

**Problem.** A type error at a selection call can originate several helpers
away. A parser message or an isolated “invalid predicate” cannot tell a
developer which rule the change violated.

**Decision.** Build a structured diagnostic once, with a stable code, severity,
primary range, plain-language explanation, relevant expected and actual types
or effects, and ordered related locations. CLI and LSP render the same
information. Follow the [diagnostics plan](Plan/S11-diagnostics-devexp.md)
and existing code families. Point at the smallest expression the author can
act on. Suppress follow-on errors caused solely by the first unresolved type.

```relang
let chosen = reviews.await(2) { eligible(it) }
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

**Status — Proposed by Codex.**

**Problem.** A developer reading `load(url)` cannot tell from its spelling
whether it suspends. A quick fix that inserts `catch return`, a fallback
or postfix `!` can change a workflow's terminal outcome.

**Decision.** Expose inferred return type, possible suspension and purity in
hover information. Explain conditional reads such as a helper observing its
argument. Offer configurable call-site hints for otherwise invisible waits
and inferred collection types. Preserve readable source without an editor.

| Situation | Suggested feedback |
|---|---|
| `var` never reassigned | Warn and offer a proven-safe change to `let`. |
| `a ?? b and c` | Show `a ?? (b and c)` and the alternative `(a ?? b) and c`. Ask the developer to choose before regrouping. |
| `x /? y` with two nonoptional floats | Explain that zero produces an IEEE result and that only absence could yield `none`. |
| `tasks.await(k)` above the distinct count | Show the requested count and distinct handle count. A predicate cannot repair an invalid count. |
| `urls.mapAwait(10)` | Hint `concurrency:` to distinguish a limit from a selection count. |
| Selection reads a mutable threshold | Suggest a local immutable snapshot before selection. |
| `await task!` with `task: *User` | Identify the invalid unwrap. Show where the `!` binds and explain failure propagation separately. |
| `catch return` inside a function returning only `User` | Point to `return`. Explain that the function would return a failure. Suggest a local fallback or changing the signature to `!User`. |
| `result catch return default` | Point to `default`. Use `catch default` to continue with that value or `catch { f -> return default }` to exit with it. |
| `await group catch return` with a compensable sibling | Warn at the return and point to the registration. Show `catch { f -> return group.compensate(f) }` for review. |
| `task.compensateWith { await undo(it.id) }` | Explain that the handler must return a handle. Show `{ undo(it.id) }`. |
| `result!` with `result: !User` | Point to the postfix `!`. It requires an optional. Suggest `result catch return` to propagate failure or `result catch fallback` to recover locally. |
| `task catch fallback` with `task: *User` | Explain that the handle has no failure alternative. Show `await task catch fallback` to handle its outcome. |
| `await a catch return catch await b` | Point to the second `catch`. Show `await a catch await b catch return` to propagate only after both operations fail. |
| `urls.map { await fetch(it) catch return }` | Explain the nonlocal return. Suggest a loop for early exit or a local fallback for each element. |
| `name catch "Guest"` with `name: String?` | Explain that `none` is absence. Suggest `name ?? "Guest"`. |
| `mapAwait` transform returns an extracted response | Show the expected handle type and the inferred outcome type at the body. |
| Incomplete sealed match | List uncovered variants and offer explicit arm stubs for review. |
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

**Status — Proposed by Codex.**

**Problem.** A parent reports success while an email remains pending, or a
timer has won while the workflow appears stuck. A single terminal label does
not explain either case.

**Decision.** In runtime diagnostics, separate execution outcome, committed
coordination decision and outstanding work. Identify the execution and code
version, relevant operation IDs, current reason for suspension, pending
cancellation requests and available cause or panic references. Distinguish a
requested cancellation from an effective one. Keep raw payloads out of default
diagnostics.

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

This table covers all 45 user-validated records, including the deferral in
3c.3. Section numbers refer to the [canonical specification](relang-spec-v0.1-canonique.md).
The final column tracks dependencies on the 24 proposals and unresolved
boundaries. These entries describe the draft language. Runtime support
requires separate implementation and conformance testing.

| ADR | Integrated in | Open dependencies |
|---|---|---|
| 1 | §2, §5.1, grammar | None |
| 2 | §3.1–3.3, §5.1, §6.1–6.2, §9.1 | None |
| 3a | §6.2, §10.2, grammar | Final precedence (12.2) |
| 3b | §5.1, §6.2 | None |
| 3b.1 | §4.4, §10.2, grammar | Final type precedence (12.2) |
| 3b.2 | §6.2, §9.1, [failures §4.2](relang-failures-proposal.md#42-handling-failures), grammar | Lambda effects (9.1–9.3), final grouping (12.2) |
| 3b.3 | §3.5, §5.1, §6.2, §10.2, grammar | Nonlocal returns in lambdas (9.1), line rules (12.2) |
| 3c.1 | §3.6, §7.1 | None |
| 3c.2 | §3.6, §4.1, §4.3, §4.7 | None |
| 3c.2.1 | §4.1, grammar | Final precedence and line rule of `-?` (12.2) |
| 3c.2.2 | §4.1, §4.3, §4.7, §5.1 | None |
| 3c.2.3 | §4.3, §10.2, grammar | None |
| 3c.2.4 | §4.7, grammar | None |
| 3c.2.5 | §3.6, §12 | None |
| 3c.2.6 | §10.2, grammar | None |
| 3c.3 | §3.5, §3.6, §12 | None. Repair stays deferred. |
| 3c.4 | §6.7, §7.1 | None |
| 3c.5 | §3.5, §9.2 | None |
| 4.1 | §6.4, §6.8 | Selection between a task and a timer (10.3) |
| 4.2 | §4.7, §6.8, grammar | Lists and comparisons that mix success types (10.3) |
| 4.3 | §6.8 | None |
| 4.4 | §6.6–6.8, §9.1–9.2 | None. R1 closed. |
| 4.5 | §6.4, §6.7 | None |
| 4.6 | §6.7, §9.1 | None |
| 4.7 | §6.8 | None |
| 4.8 | §3.2, §6.8 | None |
| 4.9 | §6.8 | Predicates that pass the candidate to a helper (9.3) |
| 4.9a | §5.1, §6.8 | Same as 4.9 |
| 5.1 | §5.1, §6.1, §9.1 | None |
| 5.2 | §5.1 | None |
| 6.1 | §6.7 | None |
| 6.2 | §6.7, §9.1–9.2 | Dispatch, recovery and build retention after successful closure (13.2, 14.2) |
| 6.3 | §5.2, §6.9, §9.1 | Handler captures and effects (9.3), overlapping registrations |
| 6.4 | §6.9, §7.1, [failures §4.9](relang-failures-proposal.md#49-compensation-failures) | None |
| 6.5 | §6.9, §9.1 | Late child effects after a spawn timeout |
| 6.6 | §6.4, §6.9 | Calls before resolution or on a non-race handle |
| 6.7 | §6.9, §10.1 | Heterogeneous handle lists (10.3) |
| 6.8 | §3.2, §9.1, §9.2 | Compatibility of saved handler state (14.2) |
| 7.1 | §6.3 | None |
| 7.2 | §6.3 | None |
| 7.3 | §7.1, [failures §2.3](relang-failures-proposal.md#23-composite-causes) | None |
| 8.1 | §6.8 | Admission of inputs and meaning of a slot (8.4, 8.5) |
| 8.2a | §6.8 | Invalid limits (8.6) |
| 8.2b | §6.8 | Batch behavior on failures (8.7) |
| 8.3 | §6.8 | None |

The specification keeps the draft's rule where a proposal would change it without
blocking a validated decision. This applies to mixed numeric comparison (10.2),
status methods such as `isSucceeded()` (10.4), brace constructors (12.1) and the
optional `FailureMeta.sourceId` (13.3).

## Integration checklist

The following checks connect the proposed ADRs to the user-validated behavior.
They describe future specification and implementation work.

**Open integration questions.** Define how to handle a second registration
through an alias and a handler on a composite whose members already have
handlers. Specify how `compensateLosers()` behaves on a non-race handle
or before a race resolves. These cases are outside the decisions in 6.3–6.8.
Define the resolution of a spawn canceled before child creation. If a
child succeeds after the parent has recorded `FunctionTimedOut`, identify
who reconciles its effects without changing the parent handle's outcome.

| Exercise | Expected observation | ADRs |
|---|---|---|
| Queue cancellation then driver availability. Crash on either side of the cancellation commit. | The standard order receives Alice once. Repeat with an intervening suspension before cancellation and verify the express receive remains eligible. | 2, 4.4–4.6 |
| Crash while a helper inside the fourth transformation is suspended on a request | Restore the partial invocation, existing request ID and slot. Reconcile any uncertain send before retrying under the saved policy. | 8.4–8.7, 9.1 |
| Move a status test into a helper and then make it read an unrelated pending handle | The first edit preserves selection behavior. The second reports the dependency. | 4.9, 9.2–9.3, 15.1 |
| Race two different result types and recover before extracting the result | The winning handle retains its identity and the precise original remains usable. | 4.2, 10.3–10.4 |
| Add a sealed variant and reorder fields | Report missing variants. Named construction and field patterns preserve unaffected meanings. | 11.1–12.1 |
| Use `!User?` and `User? \| Failure` interchangeably | Both require the same match coverage. `catch return` preserves `none` and propagates the original failure. | 3a, 3b, 3b.1, 3b.3, 11.1 |
| Compare `catch default`, `catch guestProfile()` and `catch none` | Resolve `default` as a binding. Only failure calls the helper in the second form. The last expression yields an optional. | 3b.2–3b.3, 12.2 |
| Resume `await a catch await b catch return` during the fallback | Reuse the backup handle. If it fails, return its failure exactly as `catch { f -> return f }` would. | 3b.2–3b.3, 6.1–6.2, 12.2 |
| Move `catch return` from a fallible helper into an inline `map` body | Reject the nonlocal return just as for the expanded handler. | 3b.3, 9.1, 15.2 |
| Evaluate `(findName(id) catch offline()) ?? guest()` | A present name skips both calls. Only failure calls `offline()`. A successful `none` calls only `guest()`. | 3b.1, 3b.2, 12.2 |
| Crash during a request started by `catch { f -> ... }` | Resume the selected handler with the original failure and committed request IDs. An uncertain primary cannot start the fallback. | 3b.2, 3c.1, 13.1, 13.3 |
| Move a panicking inline helper into a child | Local panic bypasses `catch`. A parent can recover from `FunctionPanicked` or propagate it and finish as `Failed`. | 3b.2–3b.3, 3c.2.5, 3c.4 |
| Compare `!*User` and `*!User` and parse a former `as!` cast | Preserve the order of the prefixes. Reject the old cast without regrouping it. | 3b.1, 3c.2.4, 12.2, 14.1 |
| Parse both optional navigation spellings and the former `await t!` | Confirm grouping by syntax before checking types. | 3a, 3c.2.6, 12.2 |
| Register a correction, alias its handle and pass it to an inline helper | Registration keeps the ID. Either alias can request the same correction. Passing the handle to a child fails type checking. | 6.1, 6.3, 6.8, 7.1 |
| Compare `catch return` with `catch { f -> return group.compensate(f) }` after an `and` failure in an inline helper | Only the explicit call requests cancellation of pending registered targets. Correct a late success immediately while another target is pending. Return the original `AndFailed` if corrections succeed. | 3b.3, 4.5, 6.4–6.5, 15.2 |
| Fail two independent corrections in reverse order while a third succeeds late | Wait for all three. Keep the original failure, both forward IDs and both causes in source order. Also test the overload without an original. | 6.4–6.5, 7.3, 11.1, 13.3 |
| Compensate losers of `(flight and hotelA) or (flight and hotelB)`, then the whole race | Exclude the shared flight and winning hotel from cancellation and correction on the first call. Reverse each successful booking once across both calls. | 4.7, 6.5–6.6 |
| Let `package` win after only the flight succeeds in `(flight and hotel) or package` | Reach the successful flight inside the failed join. Preserve the package during loser compensation. | 6.5–6.6, 7.2 |
| Compensate `[a, b and c]` with A pending and B and C successful | Request cancellation of A immediately. B and C can overlap by default. With one slot either can start while A is pending. | 4.8, 6.7, 8.5–8.6, 10.3 |
| Call `payment.compensate()` then `(shipment and insurance).compensate()` | The second call requests cancellation only after the first settles. Pass failures between calls to retain both aggregates. | 2, 5.2, 6.4, 6.7, 12.2 |
| Crash at the start of compensation with a pending alias and an unregistered sibling | Restore the call and its cancellation requests atomically. Target the alias once and leave the unregistered sibling alone. | 4.6–4.7, 6.5, 6.8 |
| Crash after sending a refund, then retry through an alias | Reconcile the original corrective ID. Never issue a fresh refund because a reply is missing. Closure cannot start an unused handler. | 3c.5, 6.8, 13.1–13.3, 14.2 |
| Crash before or after a notification send at successful closure | Preserve the parent's result. Distinguish safe dispatch from uncertain delivery. | 6.2, 13.1–13.2, 15.3 |
| Restore a nested child failure from an incompatible snapshot | Refuse before dispatch and preserve the original evidence. | 7.3, 13.3, 14.2 |
