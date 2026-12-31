# Awaitables

An awaitable represents one operation or a group of operations.
`*Int` describes a handle to an integer result. Creating a handle lets
the program continue with other work. Use `await` where the result becomes
necessary. Use [`wait`](#selecting-a-handle-or-reading-its-result) to
keep the handle that supplied the result. If the operation is still
pending, either prefix can suspend there.

## Reading an awaitable type

If `h` has type `*T`, `await h` can produce a `T` or a `Failure`.
Write `!T` for that result type. A function can return a handle to let
its caller decide when to wait, or wait inside its body and return the
outcome. Here the caller keeps the timer and passes it to a second function.

<code-block lang="text" src="../examples/awaitables/wait-for-timer.re"/>

Here `start` creates work immediately. The ordinary call `finish(alarm)`
can suspend because it waits inside its body. See [which calls can suspend](reference-functions.md#which-calls-can-suspend).

If a branch produces one of several handle types, awaiting the result
admits the successful alternatives and failure. For operations with
dynamic replies, check the reply at a [typed binding](reference-types.md#checking-values-from-a-host).

A duration alone is not a handle. To wait for a duration, first turn
it into a timer with `await timer(1s)`.

<code-block lang="text" src="../examples/awaitables/invalid-await.re"/>

## Keeping the source type

A handle can expose two types. In `Awaitable<T, S>`, `T` describes the
successful result. The direct source `S` describes which handle or group
of handles supplies it. A primitive operation is its own source. A timer
therefore has type `Awaitable<Timestamp, *Timestamp>`. Reading the result
with `await` still gives a timestamp or a failure.

<code-block lang="text" src="../examples/awaitables/source.re"/>

Here `start` infers the full timer type. Extracting a handle from the
list preserves that type. The alias `Alarm` names it for both the
parameter and result of `keep`. The identity cast `copy as Alarm` keeps
the same handle. The annotation `*Timestamp` on `hidden` hides the source
type while preserving the operation. When the example worker fires the
timer, the resumed program sees the same ID and creation time.

### Choosing an annotation

Write `*T` when you only need the result contract. Use both arguments
of `Awaitable<T, S>` when a caller needs the source type as well. A
single argument produces `RL2020`.

<code-block lang="text" src="../examples/awaitables/arity.re"/>

An explicit `*T` parameter, result or binding hides the source even
if the actual handle came from a primitive. A cast cannot recover that
information. The checker rejects the attempt with `RL2022`.

<code-block lang="text" src="../examples/awaitables/hidden-source.re"/>

Reassigning a `var` declared with `*T` changes the operation it refers
to, but the declared type still hides the source. The same rule applies
when an expression can return a handle with a hidden source. The checker considers both branches. A destination that
requires the full timer type then produces `RL2001`. Keep the source
visible on both branches or accept `*Timestamp` at the destination.

<code-block lang="text" src="../examples/awaitables/merged-source.re"/>

## Selecting a handle or reading its result

Use `wait` to keep the handle that supplied a successful result.
Use `await` to get the result itself. Here the example worker fires a
timer once. The program checks that the selected handle is the original
timer and that both reads give the same timestamp.

<code-block lang="text" src="../examples/awaitables/selection.re"/>

For `h: Awaitable<T, S>`, `wait h` has type `!S` and `await h` has type
`!T`. Both evaluate the operand once and suspend only if the observation
is unavailable. Neither cancels work. A timer selects itself, so after
`catch return`, `selected` has type `*Timestamp` and `fired` has type
`Timestamp`. Omitting `catch return` keeps a possible failure in the result.

[Timers, requests and signals](reference-operations.md) and
[step commands](reference-step.md) expose their own handles as sources.
For a [join](reference-coordination.md#selecting-the-original-handles),
`wait` selects a product of the original handles and `await` collects
their values. For a [race](reference-coordination.md#racing-for-the-first-success),
`wait` selects the original winner and `await` collects its value.
An explicitly annotated `*T` has no visible
source for `wait`. The checker reports `RL2008` here. Remove the annotation to keep
the full timer type, or read the timestamp with `await alarm`.

<code-block lang="text" src="../examples/awaitables/hidden-wait.re"/>

### Saving a selection

The two prefixes nest from the right. For a primitive, `await wait alarm`
means `await (wait alarm)` and has the same outcome as `await alarm`.
You can also save the selection and collect it later. The first event
below fires the original timer. The second fires a different timer.
After the second restart, reading the saved selection and reading the
original alarm both use the first event. Neither needs a third firing.

<code-block lang="text" src="../examples/awaitables/saved-selection.re"/>

Collection stops at the declared result of the operation. If that
result contains another handle, `await` leaves it in the returned data.
When the operand itself is a [list of handles](reference-list-await.md),
`await` returns one outcome for each input position.

### Missing handles and absent replies

For a single operation, the operand type must include a handle. A bare `none` or a failure
alone gives `RL2008`. To select an operation with an unknown reply type,
apply `wait` to the original handle before collecting its reply.

An optional handle may be missing altogether. In that case `await` returns
`none` immediately. An operation that succeeds with `none` still has a
handle. Here the example worker echoes `none` in one reply. The program
can compare the selected request with the original even though the
reply itself is absent.

<code-block lang="text" src="../examples/awaitables/absent-selection.re"/>

| Type | What can go wrong or be absent? |
| --- | --- |
| `!*T` | Obtaining the handle can fail before the operation starts. |
| `*!T` | The handle exists. Its result type includes failure. |
| `*T?` | The handle itself can be absent. |
| `*(T?)` | The handle exists. Its successful result can be absent. |

These four annotations hide the direct source. You can still use
`await`. With a visible source, `wait` also passes through a missing
handle or a failure obtaining one.

### Keeping the original failure

When an operation fails, both prefixes produce the recorded failure.
Collecting a failed selection leaves the failure unchanged. Here the
worker reports that the stock service is unavailable. The IDs match
across the direct read and the saved selection.

<code-block lang="text" src="../examples/awaitables/failed-selection.re"/>

A failure can also prevent the program from obtaining a handle. Below,
`acquire` returns the failure from the stock request. The expression
`wait acquire(reason)` passes it through. The
[`catch return` handler](reference-failures.md#propagating-a-failed-wait)
then exits `run` before the next line. No timer starts.

<code-block lang="text" src="../examples/awaitables/failed-acquisition.re"/>

### Writing the prefixes

Write `wait alarm` or `await alarm`. Both member calls below produce
`RL1001` because the operator belongs before the operand.

<code-block lang="text" src="../examples/awaitables/wait-member.re"/>

<code-block lang="text" src="../examples/awaitables/await-member.re"/>

`try` is an identifier. Writing `try wait alarm` or `try await alarm`
on one line produces `RL1002` because `try` cannot be a prefix. To return a failure
early, use `wait alarm catch return` or `await alarm catch return`.
An ordinary function named `try` still takes its arguments in parentheses.

<code-block lang="text" src="../examples/awaitables/try-wait.re"/>

<code-block lang="text" src="../examples/awaitables/try-call.re"/>

## Grouping a wait

Each prefix takes the expression through `??`, including field access, indexing,
arithmetic and coordination, and stops before `catch`. For example,
`await first or second catch started` means `(await (first or second)) catch started`.
The worker advances its clock to the first deadline. The race succeeds,
so the result is the firing time. A failed race would return the start time.

<code-block lang="text" src="../examples/awaitables/fallback.re"/>

Postfix `!` binds before `await`. In `await alarm!` the runtime
[unwraps](reference-optionals.md#unwrapping-an-optional) the optional
handle first. A missing handle panics before the wait. Here the handle
is present, so the example worker advances the clock and resumes the wait.

<code-block lang="text" src="../examples/awaitables/optional-handle.re"/>

A plain handle has no `None` alternative, so the checker reports `RL2006`.
Use `await alarm` to keep the result or `await alarm catch return` to
[propagate a failed wait](reference-failures.md#propagating-a-failed-wait).

<code-block lang="text" src="../examples/awaitables/plain-handle.re"/>

For a handle of type `*(Int?)`, write `(await task catch return)!`.
The function returns early on failure. On success it requires a present
integer. For a dynamic request, give the reply a type before applying
the same check. If the worker restarts during the wait, it resumes with
the same request. Here the example worker echoes 42 and the unwrap succeeds.

<code-block lang="text" src="../examples/awaitables/optional-reply.re"/>

To add a price after handling failure, write
`3 + (await price catch 0)`. For Boolean replies, `(await a catch false) or
(await b catch false)` skips the second wait if the first result is true.
A handle created before that expression already exists even if the wait is skipped.

## Waiting twice

Assigning a handle to another name keeps the same operation. Both names
observe the same result after a restart. In this example the worker needs
only one reply from the echo provider.

<code-block lang="text" src="../examples/awaitables/shared-handle.re"/>

## Comparing handle identity

Use `==` to ask whether two names refer to the same operation. Use
`!=` to test for different operations. You can compare any two handles,
including ones with different result types. Comparison does not wait,
submit work or change either type.

<code-block lang="text" src="../examples/awaitables/identity.re"/>

The example worker fires both timers. Even with equal delays they are
distinct operations. Both joins use those same timers, but each join
has its own identity. The alias still identifies the first timer after
both restarts. See [joining operations](reference-coordination.md#waiting-for-both).

### Comparing a choice with a handle

A [union](reference-products.md) can contain a handle, a pair of handles
or a list of handles. When comparing the choice with a compatible handle,
only the active handle can match. A pair or list compares unequal even
if every member is the same handle. An optional handle follows the same
rule. Absence compares unequal. The success types must be compatible.
You can compare the same handle through a wider success type or a hidden
source. A request handle can also match when its reply type is unknown.
In this example the worker fires just one timer.

<code-block lang="text" src="../examples/awaitables/alternatives.re"/>

Equality never narrows the choice. Use a [match](reference-match.md)
to work with a particular alternative. Comparing two lists, products
or records containing handles would require [structural equality](reference-operators.md#structural-equality).
The checker reports `RL2006`. Compare individual handles instead.

<code-block lang="text" src="../examples/awaitables/structural.re"/>

## Inspecting a handle without waiting

Every handle exposes two immutable fields. `h.id` identifies the operation
as a `String`. `h.createdAt` gives its creation time as a `Timestamp`.
A composite records the instant the program formed the group. These
fields stay available after an assignment or a restart, even through
a `*T` binding.

The following methods read the current state without submitting work.

| Expression | Pending | Succeeded | Failed |
| --- | --- | --- | --- |
| `h.isResolved()` | false | true | true |
| `h.hasSucceeded()` | false | true | false |
| `h.hasFailed()` | false | false | true |
| `h.resolvedAt()` | `none` | Resolution time | Resolution time |
| `h.value()` | `none` | Returned value | `none` |
| `h.failure()` | `none` | `none` | Failure value |

A successful operation can return `none`. Test `hasSucceeded()` when
that distinction matters. An earlier observation stays fixed even if the
handle changes state later. A [snapshot read](reference-functions.md#purity-and-snapshot-reads)
can therefore return a different answer after an event. Here `earlier`
stays false while a new call to `isResolved()` returns true after the
worker delivers the timer event.

<code-block lang="text" src="../examples/awaitables/resolution-time.re"/>

Use [coordination](reference-coordination.md) to inspect a group or
[handle a failure](reference-failures.md) to choose an early return.
To stop pending work, [call `cancel()`](reference-cancellation.md) on the handle.

## Inspecting a failed operation

For `h: *T`, `value()` returns `T?`, `failure()` returns `Failure?`
and `resolvedAt()` returns `Timestamp?`. The three status tests return
`Bool`. The example worker reports an unavailable inventory service.
The program matches `ActionFailed`, then narrows `actionError` to
`HostError` before reading `reason`. Other families can have different
fields. Inspecting the handle issues no second request. A successful business decline would leave
`failure()` empty. See [root outcomes](reference-failures.md#root-outcomes).

<code-block lang="text" src="../examples/awaitables/failed-request.re"/>

`*Timestamp` tells you about a result. It does not establish whether the
handle came from one timer or a race. Keep the inferred binding to
[select the winner](reference-coordination.md#racing-for-the-first-success).
Keep the operands themselves to inspect the other branches.
Handles stay local to the execution. Send their results
across a [host boundary](reference-operations.md#sending-data-across-a-boundary).
