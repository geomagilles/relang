# Lists

A list holds values in order. Write the element type in square brackets.
Use an index to read one item or a slice to read a range.

<code-block lang="text" src="../examples/lists/index.re"/>

## Inferring the element type

Give an empty list an element type, as in `let scores: [Int] = []`.
The other branch of a conditional or the left side of `??` can provide the
element type. For example, when `scores` has type `[Int]?`, `scores ?? []`
produces a list of integers. An empty list by itself has no element type.

<code-block lang="text" src="../examples/lists/fallback.re"/>

To mix unrelated types, give the literal a known union element type.
A declaration can supply it, as can an existing parameter type. For example,
when `rows` already has type `[[Int | String]]`, `rows.append([1, "one"])`
checks its argument against `[Int | String]`. A function result inferred
from the mixed literal itself supplies no such context.

<code-block lang="text" src="../examples/lists/union.re"/>

<code-block lang="text" src="../examples/lists/missing-context.re"/>

A list of timers retains the [source type](reference-awaitables.md#keeping-the-source-type)
of its elements. Reading an element by index gives you another reference
to the same operation. For [mixed handle lists](reference-list-await.md#mixing-handle-types),
the compiler infers a common handle type even without an annotation.
Use `await tasks` to collect the outcomes in list order.

### When inference has to wait

The checker can learn an element type from the corresponding position
of another branch. This works inside a product too. Here the empty list
and `[7]` occupy the same position, so both branches supply a list of
integers.

<code-block lang="text" src="../examples/lists/nested-inference.re"/>

You can replace the whole value of a variable initialized with `[]`.
A later typed destination checks the elements of the assigned list.

<code-block lang="text" src="../examples/lists/reassign.re"/>

A loop can reset a list to `[]` in both branches of an `if`, even inside
a pair. If you carry the list into the next iteration through an alias,
the checker cannot prove it stays empty. Give the variable a type such
as `[Int] & Int` before the loop so the function can infer its return type.

Calling `append` requires a known element type at the call site. A later
annotation cannot supply it retroactively, so this call produces `RL2001`.

<code-block lang="text" src="../examples/lists/unknown-append.re"/>

Declare the element type on the variable before appending.

<code-block lang="text" src="../examples/lists/typed-append.re"/>

## Positions and slices

Write `[7]` for one element. A trailing comma is invalid.
`append` returns a new list. Positions start at zero and negative positions
count from the end.

<code-block lang="text" src="../examples/lists/append.re"/>

Use `..` to exclude the upper bound or `..=` to include it. Omit the lower
bound to start at zero or the upper bound to take the rest. An exclusive
slice may start and end at the list length, giving an empty list. A supplied
inclusive end must name an element. Reversed bounds after normalization
and out-of-range positions cause a `LIST_BOUNDS` panic on strict access.

<code-block lang="text" src="../examples/lists/slice.re"/>

For `let xs = [10, 20, 30]`, negative bounds are relative to the end.

| Expression | Result | Reason |
| --- | --- | --- |
| `xs[-1]` | `30` | The final position |
| `xs[0..2]` | `[10, 20]` | Stop before index 2 |
| `xs[1..=2]` | `[20, 30]` | Include index 2 |
| `xs[-2..]` | `[20, 30]` | Start two positions from the end |
| `xs[3..3]` | `[]` | An empty slice at the end |
| `xs?[3]` | `none` | No item at index 3 |

### Expressions in slice bounds

As in a [range loop](reference-loops.md), put parentheses around each
bound that uses `wait`, `await`, `catch` or `??`. A slice with an ungrouped
fallback produces `RL1001`.

<code-block lang="text" src="../examples/lists/ungrouped-bound.re"/>

Group the [fallback](reference-operators.md) with its operand. Here
`start` is absent, so the slice starts at zero. The upper bound succeeds
with 2, so the slice stops just before the third element.

<code-block lang="text" src="../examples/lists/fallback-bound.re"/>

## Optional access

Write `?[` together on the same line as the receiver to get `none` for an
invalid position or an absent operand. Each step is independent. In
`people[i]?.name` the index is still strict. Use `people?[i]?.name` to make
both steps optional. The checker verifies even a skipped selector.

<code-block lang="text" src="../examples/lists/invalid-selector.re"/>

An absent receiver skips the selectors. A present list evaluates them once
in source order, even when the lower bound is `none`. A panic in a selector
still ends execution. To force eager evaluation, bind the list first, then
the bounds, before using `?[`.

<code-block lang="text" src="../examples/lists/saved-selector.re"/>

## Mapping each item

Use `map` to produce one result for each position. The following example
doubles three prices and turns the results into labels. Both occurrences
of 3 produce the same label, so the second label is also `Cost 6`.

<code-block lang="text" src="../examples/lists/map.re"/>

The signature is `[T].map { T -> U } -> [U]`. Write the body after the
method name, outside parentheses. In nested calls, `it` refers to the
innermost item. Name the outer item to keep it visible. An annotation
such as `price: Int ->` can supply the element type for an empty list.

For a list of `T`, the body receives one `T` as `it` or as a name before
`->`. The last expression supplies the result. A body that produces a
`String` gives you a list of type `[String]`. An empty input produces an
empty list without running the body. An absent optional list skips the
body and yields `none` with `?.map`.

### What survives a wait?

The receiver is evaluated once. Items run in order, and each gets fresh
local bindings. An outer `var` keeps its updated value between items
and after the call. Here the host delivers a timer event for each price.

<code-block lang="text" src="../examples/lists/map-total.re"/>

At the second wait, the first sum is already 3. Restarting from that
checkpoint restores the partial list, the running total and the current
amount. The second addition runs once, producing 6.

If the body creates a request and waits for it, the next request starts
only after the current item finishes. Warning `RL2031` points to `map`
even when a helper performs the wait. Here the example worker replies
to each `echo` with its argument. It receives 3 first and 5 only after
the first reply. A failed reply would exit through `catch return`.

<code-block lang="text" src="../examples/lists/map-requests.re"/>

For independent operations, you
can map the inputs to handles first and then [await the list](reference-list-await.md).
This starts work for every item, including items a failure might otherwise skip.

Creating a child and immediately awaiting it also runs the items in order.
The step host below starts the second child only after the first child
reports its result. `RL2031` covers action requests. It stays silent for
child creation and timers.

<code-block lang="text" src="../examples/lists/map-children.re"/>

### Leaving a traversal

Use the final expression to supply each value. An explicit `return`,
including `catch return`, exits the enclosing function and skips the
rest of every nested map in that function. A return inside a named helper
exits only the helper. To skip individual items with `continue` or stop
with `break`, use a [loop](reference-loops.md). Neither jump can cross
the body boundary. Pass the body directly to `map`. You cannot store it
in a variable or pass it to an ordinary function.

## Searching a list

Lists support `find`, `any` and `all` with a predicate. Use an explicit item name
or the implicit `it`. A predicate cannot use `wait` or `await` directly.

<code-block lang="text" src="../examples/lists/predicates.re"/>

`find` returns the first matching item or `none`. Use `any` when you only need
to know whether a match exists. Use `all` to check a condition for every item.
On an empty list, `any` is false and `all` is true.

<code-block lang="text" src="../examples/lists/find.re"/>

See [loops](reference-loops.md) for processing items in order.

### How much of the list is visited?

For a list of `T`, `find` gives `T?` and `any` and `all` give `Bool`.
The predicate must produce a Boolean. Each method stops as soon as the
answer is known. The zero in this example is never used as a divisor.

<code-block lang="text" src="../examples/lists/short-circuit.re"/>

### Predicates and suspension

You cannot write `wait` or `await` directly in the predicate. A named function
called by the predicate can suspend. On restart the worker continues
with the same item. The example visits 1 and 2, then stops at the
first match without waiting a third time.

<code-block lang="text" src="../examples/lists/suspended-predicate.re"/>

The compiler follows the call to `accepted` when [inferring suspension](reference-functions.md#which-calls-can-suspend).
Stopping early can reduce the number of waits on a particular run.

Name the outer item when nesting predicates. The inner `it` denotes the
inner item. Use an ordinary loop if the body needs to await an operation.
