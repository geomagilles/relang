# Scripts and blocks

## Source files

Use a script to run statements directly. Use a [module](reference-modules.md)
to expose functions that other files can import.

In a `.re` script, declare types before functions and top-level statements. The launcher evaluates
top-level code in source order. The last expression can supply a result.
Use `//` for a line comment. Separate consecutive statements with a newline or `;`.
On one line, write `let x = 1; x + 2`. This also applies after a control block,
as in `if ready { run() }; finish()`. A trailing `;` leaves the result unchanged.
An expression can still span lines, and `else` belongs to the preceding `if`.

<code-block lang="text" src="../examples/source/separators.re"/>

<code-block lang="text" src="../examples/source/missing-separator.re"/>

<code-block lang="text" src="../examples/source/scale.re"/>

## Identifiers and comments

Names are case-sensitive. Start a name with an ASCII letter or underscore,
then use letters, digits or underscores. Keep language keywords such as
`let`, [`wait` and `await`](reference-awaitables.md#writing-the-prefixes) out of names. A word inside a longer name is fine.
The built-in type constructor [`Awaitable`](reference-awaitables.md#keeping-the-source-type)
is also reserved. A line comment begins with `//` and ends at the next line break.

<code-block lang="text" src="../examples/source/names.re"/>

An unquoted name reads a binding. Quoting it gives you a [string](reference-strings.md).
The names `pending`, `resolved` and `checkpoint` can be ordinary identifiers.
A word such as `checkpoint` on its own does not save execution. See
[suspension and recovery](reference-suspension.md).

The keyword `catch` introduces a [failure fallback](reference-failures.md#choosing-a-fallback).
Using it as a variable name produces `RL1001`. Rename the variable to
`default`, for example, as in the [optional result](reference-failures.md#absence-in-a-fallible-result).

<code-block lang="text" src="../examples/source/reserved-catch.re"/>

## Lines and block results

Start a call's opening parenthesis on the same line as the function name.
A leading dot can continue a chain on the next line. The parser reads
the longest expression allowed by these rules.

A minus at the start of a new line begins a separate expression.
In this script the last expression negates `2`.

<code-block lang="text" src="../examples/source/leading-minus.re"/>

For subtraction across lines, put `-` or `-?` after the left operand.
At the start of a new line, either operator negates the following value.
This holds inside parentheses, lists, call arguments, record fields and
collection predicates. The following grouping produces a syntax error
because the leading minus starts a second expression.

<code-block lang="text" src="../examples/source/invalid-group.re"/>

Move the minus to the end of the first line.

<code-block lang="text" src="../examples/source/subtraction.re"/>

## Block results and return

A block or script that reaches its end yields its final expression.
An empty block or one ending in a declaration, assignment, loop or
`if` without `else` yields `unit`. Use both branches when an `if`
must supply a value. End a block with a read of a local to yield its value.

<code-block lang="text" src="../examples/source/final-expression.re"/>

<code-block lang="text" src="../examples/source/missing-result.re"/>

Start a return value on the same line as `return`. A bare `return` exits
the function with `unit`. The next line is a separate statement.

A value after `return` must be an expression. The parser rejects a
declaration or assignment on the same line, including `return let x = 1`,
`return total = 1` and the compound update below.

<code-block lang="text" src="../examples/bindings/compound-return-error.re"/>

Here `RL1002` marks `total` as the start of a separate statement.
First update the variable, then return its value as in
[compound assignment](reference-bindings.md#compound-assignment).
A statement on the next line after a bare `return` parses separately
and never runs.

<code-block lang="text" src="../examples/source/bare-return.re"/>

## Returning from a script

A top-level `return` finishes the script. Inside a function it ends only
that call. A bare return yields `unit`. Put a return value on the same
line as the keyword even when it starts a multiline expression.

<code-block lang="text" src="../examples/source/early-return.re"/>

## Reading an error

Start with the first highlighted expression. A missing separator can change
how the parser reads the following line. Fix that before investigating types.

| Example | What to check | Correction |
| --- | --- | --- |
| `RL1002` between statements | Did two commands share a line? | Insert a newline or semicolon. |
| `RL2002` on a name | Is it visible here, with exactly this spelling? | Declare it before use in the enclosing scope. |
| `RL2001` on a result | Does its type fit the destination? | Change the expression or the annotation. |
| `RL3001` during execution | Which operation failed for this input? | Inspect the operands and choose an explicit fallback if appropriate. |

Warnings permit execution. For instance, `RL2027` suggests replacing an
unchanged `var` with `let`. See the [launcher example](reference-cli.md#reading-a-diagnostic)
for source ranges and the difference between warnings and errors.
