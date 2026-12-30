# Handle a failed result

A failure can travel through a program as a value. A malformed program fails before
execution. The worker examples use a [worker](tutorial-awaitables.md) whose
`stock` provider reports an unavailable inventory service and whose
`echo` provider returns its argument.

## Inspect a failed handle

```relang
let outcome = request("stock", 1, 1, 5s);
await outcome;
outcome.hasFailed()
// After resume: true
```

The runtime creates an `ActionFailed` value. Its `meta.sourceId` identifies the
request and `meta.id` identifies the failure. A business result such as an
out-of-stock item belongs in a successful reply.

## Try a backup only on failure

Declare the result of `quantity` as `!Int` to allow either an integer or a
failure. When the stock request fails, `catch` starts the backup request.

```relang
fn quantity(): !Int = await request("stock", 1, 1, 5s);
quantity() catch await request("echo", 42, 1, 5s)
// After 2 resumes: 42
```

The first reply selects the backup. The worker saves that choice while
waiting for the second reply. Resuming the backup never repeats the stock
request.

Change the first provider to `echo`. This time the worker receives the
quantity in one reply and skips the backup.

```relang
fn quantity(): !Int = await request("echo", 1, 1, 5s);
quantity() catch await request("echo", 42, 1, 5s)
// After resume: 1
```

## Propagate the failure

```relang
fn reserve() {
    let stock = request("stock", 1, 1, 5s);
    (await stock)!;
    return 42;
}
match reserve() {
    is ActionFailed -> "ActionFailed",
    is Failure -> "unavailable",
    _ -> "available"
}
// After resume: ActionFailed
```

The postfix `!` returns the failure from `reserve` before reaching the final return.
Returning the failure itself closes the execution as Failed. Here the last expression
reads its variant name, so the execution completes with a string.

## Recognize a diagnostic

```relang
let quantity: Int = "two";
// Error: RL2001
```

The [file launcher](reference-cli.md#reading-a-diagnostic) exits with status 1.
Follow the carets to `"two"` and the note to `Int`. Change `"two"` to `2`,
then read the value to confirm the correction.

```relang
let quantity: Int = 2;
quantity
// Result: 2
```

Next, [save and restore a calculation](tutorial-execution-control.md).
