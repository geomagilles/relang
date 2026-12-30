# Variables and scope

Declare a name with `let` to keep its value fixed or with `var` to allow
reassignment. The keyword `var` cannot be used as an identifier.
Both declarations require an initializer. An assignment
must match the declared or inferred type. For example, a `Float` variable
accepts `2.0` or `2 as Float`. Assigning `2` produces `RL2001`.

<code-block lang="text" src="../examples/bindings/reassign-float.re"/>

## Updating a binding

An assignment replaces the whole value. For [lists](reference-lists.md)
and [maps](reference-maps.md), assign the result of `append` or `put`.
An earlier binding still refers to the previous collection.

<code-block lang="text" src="../examples/bindings/append-copy.re"/>

The initializer sets the inferred type. If you want to clear a number
later, declare `var price: Int? = 7`. A variable initialized with `7`
alone accepts only integers. An annotation checks the initializer too.

## Shadowing and visibility

An assignment updates the nearest binding of that name. A declaration
in an inner block shadows the outer binding for the rest of the block.
Here the inner `count` starts with the outer value. Only the copy changes.

<code-block lang="text" src="../examples/bindings/shadowing.re"/>

Reassigning a `let` or a `for` iteration variable produces `RL2026`.
Function parameters are also immutable. Assigning to one produces
`RL2012`. To accumulate a result, declare a `var` outside the loop as in
[branches and loops](reference-loops.md).

<code-block lang="text" src="../examples/bindings/immutable-local.re"/>

If no assignment targets a `var` after its declaration, the compiler
warns with `RL2027` and execution can continue. Replace `var` with `let`
in that case. An assignment in a conditional branch counts even when
that branch does not run. A write to a shadowing variable counts only
for that inner variable. See [editor fixes for bindings](reference-editors.md#changing-a-binding).

## Choosing a binding pattern

Use a name for the entire value. If only some parts matter, bind a
[record](reference-records.md) by field name or a [product](reference-products.md)
by position. Both forms evaluate the source once.

<code-block lang="text" src="../examples/bindings/patterns.re"/>

## Scope across a wait

A local declared inside a branch belongs to that branch. To use its value
outside, return it as the block result or assign to an enclosing `var`.
During a wait, the worker preserves the live bindings. Here the old value
is read before the request, and the assignment finishes after the reply.

<code-block lang="text" src="../examples/bindings/saved-balance.re"/>
