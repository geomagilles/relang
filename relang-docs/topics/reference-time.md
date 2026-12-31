# Durations and timestamps

A `Duration` measures an interval. A `Timestamp` identifies an instant.
Pass a duration to [a timer](reference-operations.md) for a relative delay
or a timestamp for an absolute deadline. The host supplies the clock.
All reads of `now()` within one transition observe the same event time.

<code-block lang="text" src="../examples/time/event-clock.re"/>

The reply starts a new transition at 250 milliseconds. The saved value of
`started` still represents the first event at 100 milliseconds.

## Reading the clock after a restart

A timer involves three UTC readings. The **deadline** is the earliest
eligible instant. The **firing time** is the scheduler's observation.
The **event time** is the clock supplied to the resumed code. All three
use signed milliseconds from the Unix epoch.

<code-block lang="text" src="../examples/time/step-clock.re"/>

The [step host](reference-step.md#delivering-a-timer) runs these events.

| Event time | What changes |
| --- | --- |
| 1000 | `saved` captures 1000. A one-minute timer registers a deadline of 61000. |
| 63000 | The scheduler reports a firing at 62000. The first wait returns that timestamp and `resumed` captures 63000. The new timer uses the saved instant of 1000, already in the past. |
| 64000 | The scheduler fires the second timer at 64000. The final comparison returns `true`. |

Reading `first` again returns its original firing time without another
registration. The second timer stays pending until the host commits its
registration and supplies a separate event. Restoring the program between
events preserves the earlier values of `saved` and `resumed`.

## Computing a deadline

`now(): Timestamp` reads the transition clock. Adding a duration to a
timestamp gives a timestamp. Subtracting two timestamps gives the
elapsed duration. Schedule several operations against the same deadline
by computing it once.

<code-block lang="text" src="../examples/time/deadline.re"/>

Here the example worker advances exactly to the deadline. A real host
can deliver the firing later. The passage of time alone does not resume
the program.

| Expression | Result type |
| --- | --- |
| `delay + interval`, `delay - interval`, `-delay` | `Duration` |
| `delay * 3`, `delay / 3` | `Duration` |
| `instant + delay`, `instant - delay` | `Timestamp` |
| `end - start` for two timestamps | `Duration` |

Time arithmetic uses whole milliseconds. An overflow or a zero integer
divisor in `delay / 0` causes a panic. Use [safe arithmetic](reference-numbers.md#optional-arithmetic)
to obtain `none` instead.

<code-block lang="text" src="../examples/time/division.re"/>

## Duration literals

Write a whole number followed immediately by `ms` (milliseconds), `s` (seconds),
`m` or `min` (minutes), or `h` (hours). You can put a single underscore between
digits for any unit. The launcher prints the largest whole unit that fits exactly.
For example, `1m` displays as `1min` and represents 60,000 milliseconds.

<code-block lang="text" src="../examples/time/minutes.re"/>

The largest whole-minute literal is `153722867280912m`. Adding one minute exceeds
the signed 64-bit millisecond range.

<code-block lang="text" src="../examples/time/overflow.re"/>

Watch for numbers immediately followed by identifiers.
For example, `let m = 7; 1m` returns a duration instead of reading `m`.
Even `1more` starts with the duration `1m` and leaves the identifier `ore`.
Use a newline or semicolon to keep two statements separate.

<code-block lang="text" src="../examples/time/suffix.re"/>
