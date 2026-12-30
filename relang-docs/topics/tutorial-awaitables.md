# Work with an awaitable

An awaitable is a handle to an outcome. You can create a handle now and read the outcome
later. The first example uses a worker with an `echo` provider that returns its argument.

## Read the result

The worker saves the wait before sending the request. When the reply arrives,
the program multiplies the returned price by the quantity.

```relang
let price = request("echo", 21, 1, 5s);
let quantity = 2;
let amount: Int = await price;
amount * quantity
// After resume: 42
```

`price` is the handle. `amount` holds the value obtained by `await`. Waiting on the
same resolved handle a second time returns its saved outcome.

## Inspect a handle

`value()` reads the current success value without waiting. It returns `none`
while the operation is pending, on failure or when the success value is
itself `none`. Check `hasSucceeded()` or `failure()` to distinguish these cases.

```relang
let alarm = timer(5s);
let alias = alarm;
let waiting = not (alarm.isResolved()) and alarm.value() == none;
await alarm;
await alias;
waiting and alias.isResolved() and alias.hasSucceeded() and alias.value() != none
// After resume: true
```

Run this example with the [checkpoint commands](howto-suspend-resume.md), waiting
five seconds before resuming. The two names refer to the same timer. The worker
delivers one firing and the second `await` uses the recorded result.

## When the result comes later

A host using `DurableWorker` can dispatch a request. For example,
`request("quote", 21, 1, 5s)` describes a provider request with argument 21, a single
attempt and a five-second timeout. The host supplies the provider. The launcher does not
contact a service named `quote`.

A worker can also fire due timers. For a one-minute wait, pass `1m` or `1min`
to `timer`. Both [duration literals](reference-language-syntax.md#duration-literals)
set the deadline 60,000 milliseconds after timer creation.

A worker can deliver records to `receive<Approval>()` after
a corresponding `signal Approval` declaration. See the
[worker integration example](https://github.com/geomagilles/relang/blob/specs/relang-runner/README.md).

Next, [combine two handles](tutorial-coordination.md).
