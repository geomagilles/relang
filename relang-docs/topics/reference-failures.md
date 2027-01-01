# Failures and propagation

An inventory service can report that no items are left, or it can fail
to answer. Model the first case as a successful business reply. In the
second case, the runtime supplies a `Failure`. Here the example worker
reports an unavailable service. The caller handles it locally.

<code-block lang="text" src="../examples/failures/match.re"/>

The result is the string `inventory offline`. The failed request keeps
its failure even though the program recovered and returned a string.

## Returning a failure

Use `!Int` as shorthand for `Int | Failure`. A function can return either
alternative directly. A caller can [match the result](reference-match.md)
with a dedicated arm for each case, choose a fallback with `catch` or
propagate the failure with `catch return`. Only the runtime creates failures.
This deliberate attempt to create one produces `RL2004`.

<code-block lang="text" src="../examples/failures/message.re"/>

For a business decision, return an ordinary value such as a
[record variant](reference-records.md#variants-and-aliases). To report
a provider failure, use the [host interface](reference-step.md#reporting-a-provider-error).
Failure types and their metadata are reserved. Redeclaring one as a type,
alias, signal or function produces `RL2020`.

## Choosing a fallback

Use `value catch backup` when you can supply a replacement. Here the
worker reports that the stock service is unavailable. The caller treats
that failure as zero available items.

<code-block lang="text" src="../examples/failures/default-count.re"/>

The program evaluates the left side once. Only a failure at the top level
runs the right side. A list containing a failure still counts as a success.
After [collecting a list](reference-list-await.md#handling-failures-by-position),
apply `catch` to an individual item such as `results[0]`.
The result type includes the successful alternatives on the left and all
alternatives on the right. For `!Int` and an integer backup, the result is
`Int`. If the backup can fail too, the result remains fallible.

A lost provider reply leaves the operation pending. Even a fallback
that starts another provider request must wait for a verified failure.
A confirmed success skips the fallback. See
[reconciling lost replies](reference-step.md#reconciling-lost-replies).

When the left side is a name such as the parameter `reply` below, the
backup can use that name as a failure. The worker supplies the failed
request's ID through its metadata. After the expression, the name keeps
its original type if both branches can continue. If the backup always
returns from the function, only the successful type reaches the next line.

<code-block lang="text" src="../examples/failures/source.re"/>

Fallbacks group from the left. In `a catch b catch c`, the last expression
runs only if both earlier ones fail. A backup can [suspend and resume](reference-suspension.md#waiting-for-a-backup).
If the left side cannot fail, the checker reports `RL2006` at `catch`.
Remove the redundant fallback in this example. For a missing optional
value, use `??` instead.

<code-block lang="text" src="../examples/failures/no-failure.re"/>

## Naming a failure

Use `catch { problem -> … }` when the replacement depends on the failure.
The name is immutable and visible only inside the braces. Its type contains
just the failure alternatives of the operand. For a reply of type `!String`,
the name has type `Failure`. For `String | ActionFailed`, it has type
`ActionFailed`, so you can read `actionError` directly.

<code-block lang="text" src="../examples/failures/bound-handler.re"/>

The worker reports a stock failure and then answers the echo request.
The handler [resumes](reference-suspension.md#waiting-for-a-backup) with
the original failure. Its last expression supplies the replacement string,
so the comparison returns `true`. A successful stock reply would skip the
echo request. A panic or an operation still awaiting a definitive outcome
cannot select this handler.

## Propagating a failed wait

Both `wait` and `await` preserve the [original failure](reference-awaitables.md#keeping-the-original-failure).
`await` obtains the outcome. On a fallible operand, `catch return` returns
the failure from the enclosing function immediately. A success continues
with its value. Below, the failed request skips the addition. The script
returns the function result directly.

<code-block lang="text" src="../examples/failures/propagate.re"/>

The shorthand means `catch { f -> return f }`. Both forms preserve the
failure ID and skip later operands in the enclosing function. Its caller
can still recover. In a script, an early return at the top level ends
the script. To recover with zero, write `catch 0`. Writing
`catch return 0` produces `RL1002`, even inside parentheses or a list.
Start a separate statement such as `let` on a new line or insert a
semicolon before it. To exit with a replacement instead,
write `catch { f -> return 0 }`. A second `catch` after `catch return`
has no failure left to handle. If the backup can fail, write
`a() catch b() catch return`. Otherwise, use just `a() catch b()`.

<code-block lang="text" src="../examples/failures/return-operand.re"/>

Without a result annotation, the compiler includes the propagated failures
in the inferred result. The prefix in `!Int` describes the possible results. A narrower signature can name specific
alternatives, such as `Int | ActionTimedOut`. Each propagated alternative
must fit the function result, even if a particular call supplies an integer.

<code-block lang="text" src="../examples/failures/result-contract.re"/>

This declaration produces `RL2001`. Include `ActionTimedOut` in the result
or handle it inside the function. For an opaque provider reply, leave room
for all failures unless you have checked the variant.

## Root outcomes

A nonfinal expression can produce a failure that the program silently
discards. Execution continues with the next statement. For example,
[inspecting a failed operation](reference-awaitables.md#inspecting-a-failed-operation)
discards the result of `await stock` and then reads the failure from the handle.

The outermost value determines how an execution closes. The `Root` comments
show the worker lifecycle and a summary of the saved result after reopening.
Generated IDs and timestamps vary by execution.
Use [checkpoint inspection](reference-cli.md#inspecting-a-checkpoint) to
check the root state and failure identity without displaying the result.

| Final value | Lifecycle | What the caller receives |
| --- | --- | --- |
| A failure returned directly | `FAILED` | The same failure with its identity intact |
| A list containing that failure | `COMPLETED` | The list, including its failed item |
| A business decline returned successfully | `COMPLETED` | The business value |

Wrapping the result changes the root outcome. It leaves the request
itself failed. This worker returns a list with one `ActionFailed`.

<code-block lang="text" src="../examples/failures/nested.re"/>

Here the provider successfully echoes a business decision. The runtime
does not interpret the word `declined` as a failure.

<code-block lang="text" src="../examples/failures/decline.re"/>

## Absence in a fallible result

Both `!Int?` and `!(Int?)` admit an integer, `none` or a failure.
A successful `none` skips the backup in `catch`. The following program
therefore uses the replacement for absence, 42, instead of 5.

<code-block lang="text" src="../examples/failures/catch-absence.re"/>

`catch return` propagates the failure and leaves a successful optional intact.
The fallback below runs only for `none`. Zero stays zero, and the last
call returns the provider failure before reaching the fallback.

<code-block lang="text" src="../examples/failures/fallible-optional.re"/>

For a reply of type `!Int?`, `reply catch return` leaves an `Int?`.
In contrast, `reply!` [unwraps the optional](reference-optionals.md#unwrapping-an-optional)
and leaves an `!Int`. Here the example worker fails the stock request.
The failure passes through `!` unchanged, so `catch` selects zero.
A successful `none` would panic at the bang.

<code-block lang="text" src="../examples/failures/unwrap-result.re"/>

## Inspecting a failure

Use `failure()` to inspect a [handle](reference-awaitables.md#inspecting-a-failed-operation)
without waiting. Match a variant before reading its specific fields.
Every failure exposes `meta`, even when its precise variant is unknown.

<code-block lang="text" src="../examples/failures/metadata.re"/>

The inline function forwards the original failure. The first comparison
checks its identity, the second identifies the request, and the last
identifies the execution.

If you know the operation failed, `failure()!` unwraps a `Failure?`
to a `Failure` and lets you read its metadata directly. Here the example
worker rejects the request. A pending or successful operation would
yield `none` and the unwrap would panic. Use a match when either is possible.

<code-block lang="text" src="../examples/failures/handle-bang.re"/>

| Field | Meaning |
| --- | --- |
| `meta.id` | Unique failure ID |
| `meta.sourceId` | Required ID of the operation or group that failed |
| `meta.failedAt` | Timestamp of the failure |
| `meta.execution.executionId` | Execution that recorded the failure |
| `meta.execution.parentExecutionId` | Optional parent execution ID |
| `meta.execution.functionName` | Optional function name |

Two identical requests can fail with the same reason at the same time.
Their failures still differ. The worker below resumes twice, retaining
the first failure while waiting for the second.

<code-block lang="text" src="../examples/failures/identity.re"/>

[Equality](reference-operators.md#structural-equality) includes metadata,
variant fields and nested causes. To classify an error, test its variant
or compare the specific field you care about.

## Failure variants

The type checker recognizes ten alternatives. A field such as `cause` is
unavailable on an arbitrary `Failure`. A direct read produces `RL2010`.
Use a typed match arm to bind the variant.

| Variant | Details in addition to `meta` |
| --- | --- |
| `ActionFailed` | `actionType`, optional `actionName` and a family-specific `actionError` |
| `ActionTimedOut` | `actionType`, optional `actionName` and positive `timeout` |
| `ActionCanceled` | `actionType`, optional `actionName`, `canceledAt` and cancellation `reason` |
| `AndFailed` | The decisive `cause` of a failed join |
| `OrFailed` | `causes` in operand order for a failed race |
| `FunctionFailed` | `functionName`, `childExecutionId` and the child failure in `cause` |
| `FunctionPanicked` | `functionName`, `childExecutionId` and `panicId` |
| `FunctionTimedOut` | `functionName` and positive `timeout` |
| `FunctionCanceled` | `functionName` and `canceledAt` |
| `CompensationFailed` | Optional `original` and nonempty `failures` containing `operationId` and `cause` for each failed correction |

A generic worker request uses `HostError` for the `host` family. Generic
step dispatch uses `DispatchError` for `dispatch`. For
[typed payments](reference-operations.md#typed-payment-actions), both
hosts use the `payments` family. An `InvalidRequest` describes an invalid
caller deadline. A `ProviderUnavailable` describes a provider failure.
A `Declined` record is a successful value and bypasses `catch`.

Match `actionError` before reading a field such as `reason`. For
[HTTP GET](reference-operations.md#http-get), `actionType` is `"http"`
and `actionName` is `"http.get"`. The error determines which fields exist.

| Error | Fields | Example |
| --- | --- | --- |
| `InvalidRequest` | `reason: String` | A relative URL |
| `HttpStatus` | `status: Int`, `statusText: String`, `headers: Json`, `body: Bytes?` | A final 404 with or without a body |
| `InvalidResponse` | `message: String`, `partialData: Bytes?` | The provider could not decode a reply |

See [failed groups](reference-coordination.md#inspecting-a-failed-group)
for cause order. A [child execution](reference-spawn.md#reading-failures-and-canceling-work)
can produce `FunctionFailed`, `FunctionPanicked` or `FunctionCanceled`.
A [host deadline](reference-spawn.md#when-a-child-has-a-deadline)
can also produce `FunctionTimedOut`. The language has no operation to
register a correction.
Returning a failure through a normal function preserves the original variant.

An [explicit cancellation](reference-cancellation.md) of an action that takes effect
produces `ActionCanceled` with `reason.code` equal to `"requested"`.
The worker records `"owner"` for owner closure. Winning a race leaves
other branches running without a cancellation request.
A request alone leaves room for a successful reply.

## Diagnostics and panics

A compiler diagnostic such as [RL2001](reference-cli.md#reading-a-diagnostic)
can prevent execution. A strict out-of-bounds index can panic during execution.
A panic stops the execution and records its code and source span. Neither `catch`
nor a `match` on `Failure` can recover from it. Use [optional indexing](reference-lists.md#optional-access)
when a missing position is expected. See [saved failures](reference-state-format.md#failure-identity-and-causes)
for the checks performed on restart.
