# Handle a failed result

A failure can travel through a program as a value. A malformed program fails before
execution. The worker examples use a [worker](tutorial-awaitables.md) whose
`stock` provider reports an unavailable inventory service and whose
`echo` provider returns its argument.

## Inspect a failed handle

<code-block lang="text" src="../examples/tutorial-failures/inspect.re"/>

The runtime creates an `ActionFailed` value. Its `meta.sourceId` identifies the
request and `meta.id` identifies the failure. A business result such as an
out-of-stock item belongs in a successful reply.

## Try a backup only on failure

Declare the result of `quantity` as `!Int` to allow either an integer or a
failure. When the stock request fails, `catch` starts the backup request.

<code-block lang="text" src="../examples/tutorial-failures/backup.re"/>

The first reply selects the backup. The worker saves that choice while
waiting for the second reply. Resuming the backup never repeats the stock
request.

Change the first provider to `echo`. This time the worker receives the
quantity in one reply and skips the backup.

<code-block lang="text" src="../examples/tutorial-failures/skip-backup.re"/>

## Propagate the failure

<code-block lang="text" src="../examples/tutorial-failures/propagate.re"/>

The postfix `!` returns the failure from `reserve` before reaching the final return.
Returning the failure itself closes the execution as Failed. Here the last expression
reads its variant name, so the execution completes with a string.

## Recognize a diagnostic

<code-block lang="text" src="../examples/tutorial-failures/wrong-type.re"/>

The [file launcher](reference-cli.md#reading-a-diagnostic) exits with status 1.
Follow the carets to `"two"` and the note to `Int`. Change `"two"` to `2`,
then read the value to confirm the correction.

<code-block lang="text" src="../examples/tutorial-failures/corrected.re"/>

Next, [save and restore a calculation](tutorial-execution-control.md).
