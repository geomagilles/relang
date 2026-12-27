# Combine two handles

Use the [file launcher](howto-run-programs.md) to compare a join with a race.

## Wait for both results

```relang
let price = resolved(21);
let count = resolved(2);
await (price and count)
// Result: (21 & 2)
```

On success, `and` returns a product in operand order. If a child fails, the join
can fail immediately with `AndFailed`. The host may still need to reconcile work
already dispatched for other children.

## Take the first success

```relang
let primary = resolved(21);
let backup = resolved(22);
await (primary or backup)
// Result: 21
```

The primary result was already available before the backup. A failure in one arm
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
