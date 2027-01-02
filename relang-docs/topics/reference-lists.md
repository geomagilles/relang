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

To bound active requests after the map finishes, apply
[`concurrency`](reference-operations.md#limiting-a-batch-of-actions)
to the list of handles before awaiting it.

## Searching a list

Use `filter` to keep every matching item in input order. For a list of
`T`, the result is another list of `T`. Both passing scores survive here,
even though they have the same value.

<code-block lang="text" src="../examples/lists/filter.re"/>

Name the item before the arrow or use the implicit `it`. The last
expression must produce a `Bool`. Adding one produces an integer and
triggers `RL2013`. Use a comparison as in the passing scores example, or
use [map](#mapping-each-item) to produce new values.

<code-block lang="text" src="../examples/lists/invalid-predicate.re"/>

Use `find` to get the first match as `T?`. It gives `none` when no item
matches. Use `any` to ask whether a match exists and `all` to ask
whether every item matches. Both give a `Bool`.

<code-block lang="text" src="../examples/lists/find.re"/>

<code-block lang="text" src="../examples/lists/predicates.re"/>

An empty list runs no predicate. Filtering it produces an empty list,
`find` gives `none`, `any` gives `false` and `all` gives `true`.
On an absent optional list, `?.` skips the body and gives `none` for
all four methods.

<code-block lang="text" src="../examples/lists/filter-empty.re"/>

### How much of the list is visited?

`filter` checks each item. `find` and `any` stop at the first true
result. `all` stops at the first false result. The zero in this example
is never used as a divisor.

<code-block lang="text" src="../examples/lists/short-circuit.re"/>

Each invocation has fresh local bindings. An assignment to an outer
variable is visible to the next invocation. An explicit `return` exits
the enclosing [function](reference-functions.md), skipping the remaining
items even in nested traversals. A named helper returns to its caller.
Use a [loop](reference-loops.md) for `break` or `continue`.

<code-block lang="text" src="../examples/lists/predicate-return.re"/>

A record field can have the same name as a traversal. When two blocks
follow a condition, put parentheses around the condition to make the
boundary clear. Here the first block belongs to `if`. The empty map is
the function’s fallback result.

<code-block lang="text" src="../examples/lists/predicate-field.re"/>

### Predicates and suspension

A predicate can use `wait` or `await` directly or call a helper that
suspends. The compiler follows the call to `accepted` when
[inferring suspension](reference-functions.md#which-calls-can-suspend).
This search visits 1 and 2, then stops without a third wait.

<code-block lang="text" src="../examples/lists/suspended-predicate.re"/>

Name the outer item when nesting predicates. Here `it` is the inner
candidate. The three scores take two, one and two visits respectively.
At the last wait, the worker can restart with 2 already kept, the current
score 3 and the counter at five. It resumes the comparison without
incrementing the counter again.

<code-block lang="text" src="../examples/lists/filter-resume.re"/>

Warning `RL2031` points to a method that waits for a new request on each
visit, even through a helper. Here the [example worker](reference-recovery.md) echoes 3 and then 8.
The match at 8 prevents a request for 9. A failure exits through
`catch return`.

<code-block lang="text" src="../examples/lists/find-request.re"/>

Keep the request inside the predicate when later work depends on earlier
answers. Creating all the handles first would also start the request for 9.
Observing [existing handles](reference-list-await.md) alone gives no such
warning. Stopping a search leaves already queued work under the same
[ownership rules](reference-cancellation.md#when-the-execution-ends). An external
action can still run after the execution finishes successfully.

## Reducing a list

Use `reduce(initial)` to combine the items into one value.
The signature is `[T].reduce(A) { A, T -> A } -> A`. The accumulator
type `A` is also the result type. Name both
parameters, with the accumulator first and the current item second.
The body runs from left to right. Its final expression replaces the
accumulator. Here the same list of integers produces a sum and a string.

<code-block lang="text" src="../examples/lists/reduce.re"/>

The initial value sets the accumulator type unless you supply a type
on the first parameter. Each replacement must fit that type. Returning
text for an integer accumulator produces `RL2001`. To collect text,
start with an empty string as in the second reduction above.

<code-block lang="text" src="../examples/lists/reduce-invalid.re"/>

To build a list from `[]`, annotate the accumulator parameter.
A type on the result variable alone cannot supply the element type
of the initial list. Here `out: [Int]` lets the body append each doubled
value to the list built so far.

<code-block lang="text" src="../examples/lists/reduce-list.re"/>

The receiver runs first, then the initial expression runs once, even
for an empty list. An empty list skips the body and gives back the
initial value. Use safe indexing to read the first and last items
when the list might be empty.

<code-block lang="text" src="../examples/lists/reduce-empty.re"/>

The body may suspend. During the second wait below, the saved total
is 3 and the current amount is 5. After a restart, the worker finishes
that addition once and continues with 2.

<code-block lang="text" src="../examples/lists/reduce-resume.re"/>

## Sorting a copy

Use `sorted()` for ascending values. Its signature is `[T].sorted() -> [T]`.
The result is a new list.
The original order remains available.

<code-block lang="text" src="../examples/lists/sorted.re"/>

Use `sortedBy` when you need a key for each item. Its signature is
`[T].sortedBy { T -> K } -> [T]`, where `K` is the key type. It evaluates the
selector once per position in input order, even for an already sorted
list. It then compares the saved keys. Equal keys retain input order.
Here the keys are computed in order A, B, C. B comes first in the
result, and A stays ahead of C because they share priority 2.

<code-block lang="text" src="../examples/lists/sorted-by.re"/>

If the worker restarts during the second wait, it keeps the first key
and the current selector’s progress. It does not append B to the log
again. A panic or an explicit `return` stops later visits. As with
[map](#leaving-a-traversal), the return exits the enclosing function.
The same rule applies to `reduce`. A `break` or `continue` cannot
cross either body boundary.

Choose a single ordering type for the elements of `sorted()` or the
keys of `sortedBy`.

- `Int` uses exact integer order.
- `Float` treats positive and negative zero as equal and puts NaNs
  last in their original order.
- `String` uses Unicode scalar order, independent of the host locale.
  This ordering applies to sorting. The
  [comparison operators](reference-operators.md#comparing-values) still
  require numbers for ordering.

An optional, a mixture of numeric types or a Boolean key produces
`RL2001`. To sort by the score itself, use `sorted()` as above.
Use [filter](#searching-a-list) to keep only passing scores.

<code-block lang="text" src="../examples/lists/sort-invalid.re"/>

Both sorts return an empty list for a typed empty input. A singleton
still runs its selector once. With an absent optional receiver, `?.`
skips the initial expression and body of a reduction or the selector
of a sort and returns `none`.

### Requests during a traversal

`RL2031` warns when a reduction or key selector waits for a new request,
including one made by a helper. Here the [example worker](reference-recovery.md)
echoes 3, 1 and 2 in sequence. A failed request would supply a key of zero.

<code-block lang="text" src="../examples/lists/sort-request.re"/>

When the requests are independent and every input needs one, you can
create the handles with [map](#mapping-each-item) first. Waiting for
those existing handles alone does not produce the warning.
