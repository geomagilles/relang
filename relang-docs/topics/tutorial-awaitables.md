# Work with an awaitable

An awaitable is a handle to an outcome. You can create a handle now and read the outcome
later. In this example the outcome is already available, so you need no external service.

## Read the result

Run this as a [source file](howto-run-programs.md).

```relang
let price = resolved(21);
let quantity = 2;
let amount = await price;
amount * quantity
// Result: 42
```

`price` is the handle. `amount` holds the value obtained by `await`. Waiting on the
same resolved handle a second time returns its saved outcome.

## Inspect a handle

```relang
let price = resolved(21);
price.isResolved() and price.isSucceeded()
// Result: true
```

Status methods let you inspect a handle without waiting for it to change. In a durable
worker, observations can cause the runtime to persist information before continuing.

## When the result comes later

The implementation also provides `pending()` for an unresolved handle. The expression
`await pending()` suspends. Reloading the snapshot alone cannot deliver a reply.

A host using `DurableWorker` can resolve a pending handle or dispatch a request. For example,
`request("quote", 21, 1, 5s)` describes a provider request with argument 21, a single
attempt and a five-second timeout. The host supplies the provider. The launcher does not
contact a service named `quote`.

A worker can also fire due timers. For a one-minute wait, pass `1m` or `1min`
to `timer`. Both [duration literals](reference-language-syntax.md#duration-literals)
set the deadline 60,000 milliseconds after timer creation.

A worker can deliver records to `receive<Approval>()` after
a corresponding `signal Approval` declaration. See the
[worker integration example](https://github.com/geomagilles/relang/blob/specs/relang-core/README.md#durable-execution).

Next, [combine two handles](tutorial-coordination.md).
