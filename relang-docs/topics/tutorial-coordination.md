# Combine two handles

Use a [worker](tutorial-awaitables.md) that sends each `echo` request in creation
order and returns its argument. Both waits begin with two requests.

## Wait for both results

<code-block lang="text" src="../examples/tutorial-coordination/join.re"/>

On success, `and` returns a product in operand order. If a child fails, the join
can fail immediately with `AndFailed`. Other children stay eligible.
[Cancel](reference-cancellation.md) any work you no longer need. To keep the
original handles on success, try [`wait` on a join](reference-coordination.md#selecting-the-original-handles).

With three handles that return 1, 2 and 3, compare these successful results.

| Expression | Result |
| --- | --- |
| `await (a and b and c)` | `((1 & 2) & 3)` |
| `await (a and (b and c))` | `(1 & (2 & 3))` |

You can also write `let bc = b and c` and then `await (a and bc)`.
The second component is still the pair `(2 & 3)`.

## Take the first success

<code-block lang="text" src="../examples/tutorial-coordination/race.re"/>

Here `await` applies to the whole race, just as in `await (primary or backup)`.
The primary reply arrives first. A failure in one arm
leaves the others eligible. If all children fail, the race produces `OrFailed`.
In the durable worker, the winning outcome follows the recorded resolution order.
The backup stays eligible until the program calls `race.cancel()`.
This requests cancellation of pending work without changing the winner.
It cannot undo an effect. Use [`wait race`](reference-coordination.md#racing-for-the-first-success)
to identify the winning handle.

In these examples both operands are handles. With Boolean operands, `and` and `or`
instead short-circuit. Try running this program.

<code-block lang="text" src="../examples/tutorial-coordination/short-circuit.re"/>

The division never runs. Next, [handle a failure](tutorial-failures.md).
