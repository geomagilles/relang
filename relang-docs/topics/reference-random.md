# Random numbers

To sample a fraction of incoming orders, draw a number with `random()`
and compare it with a threshold. Every draw falls in this range.

<code-block lang="text" src="../examples/random/range.re"/>

The built-in `random(): Float` takes no arguments. The compiler infers
`Float` for `sample`. A draw can equal zero and is always less than one.
Use `sample < 0.25` for a one-in-four chance. A group of four orders
can still contain any number of selected orders, from zero to four.

## Reusing a decision

Calling `random()` twice consumes two positions in the sequence. Even
the same expression can give a different answer the second time.
To apply the same selection rule again, keep the original draw.

<code-block lang="text" src="../examples/random/reuse.re"/>

Here the worker saves both the draw and the decision while it waits
for the timer. The scheduler supplies the firing. Both calls to
`choose(sample)` use the saved value, so the comparison returns `true`.
Calling `choose()` instead would evaluate the [default argument](reference-functions.md)
and consume a new draw. A helper that draws a number has a side effect
even though it runs locally and never waits for a provider.

## Following the sequence across a restart

The runtime uses the [execution ID](reference-step.md#identifying-the-execution)
and a counter starting at zero. Each evaluated draw advances the counter
once. A skipped branch consumes nothing. A [child](reference-spawn.md)
starts its own sequence under its own ID.

The following step trace uses execution ID `job-1`. The two expected
values depend on that ID. A new execution with a different ID can
produce different values.

<code-block lang="text" src="../examples/random/positions.re"/>

1. The left operand draws at position zero. The right operand calls
   `later` and waits. The checkpoint holds the first value and position one.
2. The host [delivers the timer firing](reference-step.md#delivering-a-timer).
   The runtime restores the left operand and evaluates the draw in
   `later` at position one. The next position is two.
3. If the process stops before committing that second step, the host
   can replay the firing from the saved checkpoint. The second draw
   uses position one again and the result stays the same.

Keep the [counter and continuation](reference-state-format.md#worker-snapshot-version-8)
together. Adding a draw earlier in the program changes which positions
later calls use. Anyone who knows the ID and position can reproduce a
draw. Never use these values for passwords or access tokens.
