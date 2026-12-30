# Combine two handles

Use a [worker](tutorial-awaitables.md) that sends each `echo` request in creation
order and returns its argument. Both waits begin with two requests.

## Wait for both results

```relang
let price = request("echo", 21, 1, 5s);
let count = request("echo", 2, 1, 5s);
await (price and count)
// After 2 resumes: (21 & 2)
```

On success, `and` returns a product in operand order. If a child fails, the join
can fail immediately with `AndFailed`. The host may still need to reconcile work
already dispatched for other children.

With three handles that return 1, 2 and 3, compare these successful results.

| Expression | Result |
| --- | --- |
| `await (a and b and c)` | `((1 & 2) & 3)` |
| `await (a and (b and c))` | `(1 & (2 & 3))` |

You can also write `let bc = b and c` and then `await (a and bc)`.
The second component is still the pair `(2 & 3)`.

## Take the first success

```relang
let primary = request("echo", 21, 1, 5s);
let backup = request("echo", 22, 1, 5s);
await primary or backup
// After resume: 21
```

Here `await` applies to the whole race, just as in `await (primary or backup)`.
The primary reply arrives first. A failure in one arm
leaves the others eligible. If all children fail, the race produces `OrFailed`.
In the durable worker, the winning outcome follows the recorded resolution order.
A cancellation request cannot undo an effect.

In these examples both operands are handles. With Boolean operands, `and` and `or`
instead short-circuit. Try running this program.

```relang
false and (1 / 0 == 0)
// Result: false
```

The division never runs. Next, [handle a failure](tutorial-failures.md).
