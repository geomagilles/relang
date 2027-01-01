# Run the examples

From the repository root, [build the launcher](../README.md#quick-start) and set
`bin=./relang-runner/build/install/relang-core/bin/relang-core` in your shell.

| File | What to look for | Result |
| --- | --- | --- |
| [hello.re](hello.re) | A typed function inserts its argument into a string. | `Hello, ReLang!` |
| [receipt.re](receipt.re) | A cart uses a default count and reads each field by name. | `22` |
| [cart.re](cart.re) | A loop adds three prices to a mutable subtotal. | `37` |
| [counts.re](counts.re) | A cast accepts whole counts and returns `none` for fractional or absent readings. | `((42 & none) & none)` |
| [line-items.re](line-items.re) | A loop splits each price and quantity pair declared with a type alias. | `22` |
| [orders.relang](orders.relang) | A module exposes a function you can call by name. | `12` |
| [order.re](order.re) | A timer suspends a function halfway through an addition. | `42` |
| [reminder.re](reminder.re) | Two names refer to one timer. The second wait reads its saved outcome. | `true` |

```sh
"$bin" examples/hello.re
"$bin" examples/cart.re
"$bin" examples/receipt.re
"$bin" examples/counts.re
"$bin" examples/line-items.re
"$bin" --entry orders.total --args '[4]' examples/orders.relang
```

For a typed provider example, keep [checkout.relang](bindings/checkout.relang)
and [payments.relang](bindings/payments.relang) together. The
[checkout walkthrough](../relang-docs/topics/reference-operations.md#typed-payment-actions)
uses a step host. Start `checkout.process` with the order in its header,
then supply the decline shown in its event trace. No live processor is required.

For a [local HTTP GET](../relang-docs/topics/reference-operations.md#http-get),
compile [fetch.relang](bindings/fetch.relang) with [http.relang](bindings/http.relang).
Pass the URL from the header to `fetch.load`. Complete command 0 with the
tagged response in the trace. The body contains the bytes of `hello`.

For [approval.relang](signals/approval.relang), start `approval.decide`
with no arguments. [Accept the approval](../relang-docs/topics/reference-runner.md#sending-an-approval)
and match it to the waiting receive in separate events. The trace ends
with `approved`. A timer firing delivered first gives `escalated`.

For either timer example, use the [Start and TimerFired commands](../README.md#checkpoint-and-resume)
with the same script both times. Choose a fresh state directory and a
unique execution ID for each run. Keep that ID in both events.
Try changing the subtotal in `order.re` **before** starting a new run.
A checkpoint belongs to the source that created it.
