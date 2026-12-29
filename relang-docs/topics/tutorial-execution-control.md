# Control execution across a restart

Use a one-second timer to see how a worker saves an unfinished calculation.
The wait suspends inside a function while its caller holds a subtotal.

## Pause inside a call

Save this program as `order.re`.

```relang
fn shipping(): Int {
    await timer(1s);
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

Once the timer is due, the second process delivers its firing and `shipping` returns 5. The caller adds it to 37
and the launcher prints `Result: 42`. Launching the same completed state again
returns its recorded result.

To see the compatibility check, change the source after saving a checkpoint.
Resume fails. Restore the exact original program and use the same build to continue.

Read [how resumability works](explanation-resumability.md) for the details.
