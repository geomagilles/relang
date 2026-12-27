# Handle a failed result

A failure can travel through a program as a value. A malformed program fails before
execution. Run each example separately to see the difference.

## Inspect a failed handle

```relang
let outcome = resolved(Failure("out of stock"));
outcome.isFailed()
// Result: true
```

The implementation helper `Failure(message)` creates a simple failure. The durable worker
also creates structured failures with metadata, for example `AndFailed` and `OrFailed`.

## Propagate the failure

```relang
fn reserve() {
    let stock = resolved(Failure("out of stock"));
    (await stock)!;
    return 42;
}
reserve()
// Result: Failure("out of stock")
```

The postfix `!` returns the failure from `reserve` before reaching the final return.
Replace `Failure("out of stock")` with `7` to follow the successful path to 42.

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
