# Control execution across a restart

Use a one-second timer to see how a worker saves an unfinished calculation.
The wait suspends inside a function while its caller holds a subtotal.

## Pause inside a call

Save this program as `order.re`.

<code-block lang="text" src="../examples/tutorial-execution-control/order.re"/>

Run the [checkpoint commands](howto-suspend-resume.md) for `order.re`. The first
process stops inside `shipping`. It must remember both the caller's subtotal
and which operation will consume the return value.

## Resume in a fresh process

Supply a `TimerFired` event for the registered operation. The second
process delivers the firing and `shipping` returns 5. The caller adds it to 37
and the launcher prints `Result: 42`. Read the saved state with
`--inspect-state` to see the timer in its history.

To see the compatibility check, change the source after saving a checkpoint.
Resume fails. Restore the exact original program and use the same build to continue.

Read [how resumability works](explanation-resumability.md) for the details.
