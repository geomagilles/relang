# Control execution across a restart

A manual checkpoint lets you observe recovery locally. This statement belongs to
the current implementation. The target v0.1 language describes suspension at
effect boundaries instead.

## Pause inside a call

Save this program as `order.re`.

```relang
fn shipping(): Int {
    checkpoint;
    return 5;
}
let subtotal = 37;
subtotal + shipping()
// After resume: 42
```

Run the [checkpoint commands](howto-suspend-resume.md) for `order.re`. The first
process stops inside `shipping`. It must remember both the caller's subtotal
and which operation will consume the return value.

## Resume in a fresh process

The second process restores the function and returns 5. The caller adds it to 37
and the launcher prints `Result: 42`. Launching the same completed state again
returns its recorded result.

To see the compatibility check, change the source after saving a checkpoint.
Resume fails. Restore the exact original program and use the same build to continue.

Read [how resumability works](explanation-resumability.md) for the details.
