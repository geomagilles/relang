# Collecting a list of handles

Use `await tasks` when you need an outcome for every item in a
[list](reference-lists.md). Here a worker starts two requests.
The price appears twice in the list, so its reply fills two positions.
The example provider returns each input unchanged.

<code-block lang="text" src="../examples/list-await/prices.re"/>

The runtime evaluates the list expression once. It preserves the
order and length of the list, even when replies arrive in another
order. Reusing the price handle sends no extra request. Calling
`request` twice would create two operations.

## Handling failures by position

For `tasks: [*Int]`, the compiler infers `[!Int]` for `await tasks`.
That means `[Failure | Int]`. Each position can hold either a
successful integer or a failure. The list itself has no outer failure,
so applying `catch` to the whole collection produces `RL2006`.

<code-block lang="text" src="../examples/list-await/outer-catch.re"/>

Apply [a fallback](reference-failures.md#choosing-a-fallback) to an
individual result instead. This worker answers requests in creation
order. It reports the stock failure first and returns 7 for the price
after the next restart. The failure occupies the last position because
`b` comes last in the list.

<code-block lang="text" src="../examples/list-await/failure.re"/>

The annotation checks the expected provider results. Only the stock
lookup uses its fallback. Choose a [join](reference-coordination.md#waiting-for-both)
if you want one product that can fail as soon as any operand fails.

### Collecting a cancellation

When cancellation takes effect, the affected positions contain the
original [failure](reference-failures.md#failure-variants). Here the
worker withdraws the first request before dispatch. The first two
positions hold the same `ActionCanceled` and the last receives 3.

<code-block lang="text" src="../examples/list-await/canceled.re"/>

A [cancellation request](reference-cancellation.md#checking-an-external-action)
can leave an operation pending. Collection still waits for its outcome.

## Choosing the input type

A typed empty list yields an empty result without suspension. Give an
empty literal an element type so the compiler knows what to collect.

<code-block lang="text" src="../examples/list-await/empty.re"/>

A list has no single source to select. Applying `wait` to it produces
`RL2008`, even when every element has a visible source.

<code-block lang="text" src="../examples/list-await/wait.re"/>

Use `await tasks` to collect the list, or `wait tasks[0]` to select
the first handle's source when the list is nonempty and the element
type exposes it.

### Optional handles

Every position needs a handle. A list of optional handles leaves
the runtime without an operation to observe at an absent position.
The checker reports `RL2008` on the collection expression.

<code-block lang="text" src="../examples/list-await/optional.re"/>

Check for absence before building the list. This helper returns an
empty list when no alarm was supplied. On the other path the compiler
knows the alarm is present.

<code-block lang="text" src="../examples/list-await/present.re"/>

A handle with an optional result is different. For `[*(Int?)]`,
a successful `none` keeps its position.

### Mixing handle types

The compiler combines the success types of the handles in a list
literal or returned by branches of a [map body](reference-lists.md#mapping-each-item). If every [source type](reference-awaitables.md#keeping-the-source-type)
is visible, it combines the sources separately. Hiding even one
source hides the common source. The original handles keep their
types and identities.

<code-block lang="text" src="../examples/list-await/mixed.re"/>

The JVM worker delivers `Approval(42)` and then fires the timer.
The compiler infers these types.

| Binding | Type |
| --- | --- |
| `visible` | `[Awaitable<Approval \| Timestamp, *Approval \| *Timestamp>]` |
| `merged` | `[*(Approval \| Timestamp)]` |
| `outcomes` | `[Approval \| Failure \| Timestamp]` |

Selecting from `visible` returns the original alarm. Collecting
`merged` needs only the result types. Collection stops at the declared
payload of each handle. If that payload contains another handle, it
stays in the data.

## Resuming a partial list

Earlier outcomes survive a restart along with the remaining handles.
The host can record a later position's reply while the program is
waiting on an earlier one. Once every position has an outcome, execution
continues with the complete list. See [step replies in reverse order](reference-step.md#collecting-command-results)
and [saved positions](reference-state-format.md#list-collection).
