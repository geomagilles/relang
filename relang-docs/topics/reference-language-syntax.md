# Language Guide

Start with a short script. The record describes one purchase, the function
computes its price, and the final expression supplies the script result.

<code-block lang="text" src="../examples/language-syntax/purchase.re"/>

To run it locally, follow [Run your first program](tutorial-getting-started.md).
This guide describes the current implementation. Read the chapters in order
or start with the concept you need.

## Choosing an execution mode

Most examples run as scripts. The comments tell you how to read the result.

| Marker | Meaning |
| --- | --- |
| `Result` | The final value of a successful run |
| `Error` | The diagnostic the example deliberately triggers |
| `Module` and `File` | The entry function, its arguments and the source files |
| `After resume` | The result after the worker delivers the indicated number of events |
| `Root` after a resume | Saved lifecycle and result summary after reopening the worker. Failure values appear by variant name. |
| `Step script` or `Step module` | A host supplies one input per `Event` line, with a UTC time in milliseconds and the expected response |

The example worker echoes inputs for `echo`, reports `ActionFailed` for `stock`,
fires timers and delivers `Approval(42)`. Choose a host that can supply
the events your own program needs.

| If your program needs… | Start with… |
| --- | --- |
| Local expressions and functions | [A script](reference-source.md) |
| Code shared across files | [A module](reference-modules.md) |
| A delay, a provider request such as [HTTP GET](reference-operations.md#http-get) or an incoming signal | [Worker operations](reference-operations.md) |
| An external host that supplies individual replies | [Step commands](reference-step.md) |
| Recovery after a process stops | [Suspension and recovery](reference-suspension.md) |

## Getting started with the language

- [Scripts and blocks](reference-source.md) — Separate statements and determine the result of a block.
- [Modules and imports](reference-modules.md) — Expose declarations and call a module entry point.
- [Variables and scope](reference-bindings.md) — Choose between `let` and `var`, use compound assignment and follow names through nested blocks.
- [Functions and arguments](reference-functions.md) — Pass arguments, supply defaults and identify which calls can suspend or create work.

## Types and values

- [Types and values](reference-types.md) — Read type annotations and choose a representation.
- [Numbers and arithmetic](reference-numbers.md) — Write literals, parse integers and handle arithmetic errors.
- [Random numbers](reference-random.md) — Draw a fraction and reuse it across a restart.
- [Numeric casts](reference-casts.md) — Convert numbers and choose how to handle precision loss.
- [Strings and bytes](reference-strings.md) — Interpolate expressions and encode byte literals.
- [Durations and timestamps](reference-time.md) — Express a delay or a point in time.
- [Optional values](reference-optionals.md) — Navigate safely, choose a lazy fallback or unwrap a present value.
- [Products and unions](reference-products.md) — Combine values or accept alternatives with a type alias.
- [Records and constructors](reference-records.md) — Define fields, initialize variants and extract values by name.

## Collections and JSON

- [Lists](reference-lists.md) — Read positions and slices, append items, map, filter, search, reduce and sort.
- [Maps and JSON objects](reference-maps.md) — Select a key type and distinguish a map from a JSON object.
- [Decoding JSON records](reference-decoding.md) — Validate nested data and locate a mismatched field.

## Expressions and control flow

- [Operators and comparisons](reference-operators.md) — Read expressions in precedence order and compare values.
- [Branches and loops](reference-loops.md) — Select a result, repeat work and leave a loop.
- [Pattern matching](reference-match.md) — Select the first matching arm and check exhaustiveness.

## Awaitables and failures

- [Batch limits](reference-operations.md#limiting-a-batch-of-actions) — Bound external actions while keeping list positions.
- [Awaitables](reference-awaitables.md) — Select a handle with `wait`, read its result with `await` and compare identity.
- [Timers, requests and signals](reference-operations.md) — Call a typed provider or [wait for approval](reference-operations.md#waiting-up-to-a-day-for-approval).
- [Child executions](reference-spawn.md) — Run a function in a separate execution and read its outcome.
- [Collecting a list of handles](reference-list-await.md) — Read every outcome in input order, including failures.
- [Joining and racing operations](reference-coordination.md) — Select both handles or the first winner and read their results.
- [Canceling work](reference-cancellation.md) — Stop pending operations and check whether cancellation took effect.
- [Failures and propagation](reference-failures.md) — Choose a lazy fallback, inspect a failure or propagate it to the caller.
- [Suspension and recovery](reference-suspension.md) — Follow an unfinished expression across processes.
- [Step commands and execution identity](reference-step.md) — Dispatch work from compiled code and correlate a reply.
