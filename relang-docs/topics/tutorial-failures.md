# Handle a failed result

A failure can travel through a program as a value. A malformed program fails before
execution. The first two examples use a [worker](tutorial-awaitables.md) whose
`stock` provider replies with `Failure("out of stock")`.

## Inspect a failed handle

```relang
let outcome = request("stock", 1, 1, 5s);
await outcome;
outcome.hasFailed()
// After resume: true
```

The implementation helper `Failure(message)` creates a simple failure. The durable worker
also creates structured failures with metadata, for example `AndFailed` and `OrFailed`.

## Propagate the failure

```relang
fn reserve() {
    let stock = request("stock", 1, 1, 5s);
    (await stock)!;
    return 42;
}
reserve()
// After resume: Failure("out of stock")
```

The postfix `!` returns the failure from `reserve` before reaching the final return.
Have the provider return `7` to follow the successful path to 42.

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
