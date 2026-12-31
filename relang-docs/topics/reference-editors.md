# Editor diagnostics and navigation

Open a local `.re` script or `.relang` module with the ReLang extension in VS Code.
The language server checks open documents as you edit. IntelliJ provides local
highlighting through the ReLang plugin. The server features below require a
separately configured language client there.

## Reading function effects

Hover over the name of a function at its declaration or a call. In this
example `prices` returns a list of integers, is pure and does not suspend.
`shipping` returns an integer and may suspend. The example worker fires the
timer once, then the list contains the first price and the shipping fee.

<code-block lang="text" src="../examples/editors/hints.re"/>

The declaration includes all possible defaults. At a call the server
includes only [omitted defaults](reference-functions.md#when-a-default-suspends).
Check calls inside supplied arguments separately. A function can create
work without waiting. Hover also identifies [snapshot reads](reference-functions.md#purity-and-snapshot-reads),
including a conditional read such as checking a handle only on the right
side of a Boolean `and`. If one read always runs, hover reports that
the function reads the snapshot. An earlier return from an omitted
default can make a later read conditional.

When the compiler cannot tell whether `and` or `or` combines handles
or tests Boolean values, hover shows `purity unproven`. It still reports
known waits and snapshot reads.

For [handles](reference-awaitables.md#keeping-the-source-type), hover over
the binding name to check which type the declaration exposes. A timer
can show `Awaitable<Timestamp, *Timestamp>` while a second name for the
same operation shows `*Timestamp` after an explicit annotation.
In the [timer example](reference-awaitables.md#selecting-a-handle-or-reading-its-result),
hover over `selected` to see the handle and `fired` to see the timestamp.
Using `wait` on a handle whose source is hidden produces `RL2008`.

In the [mixed list example](reference-list-await.md#mixing-handle-types),
hover over `visible` to see the union of the two source types.
The alias `hidden` hides the source in `merged`. Hover over `outcomes`
to see that each result can be a failure. Applying `wait` to the list
produces `RL2008`. Use `await` and handle failures by position.

In the [race example](reference-coordination.md#racing-for-the-first-success),
hover over `winner` to see `*Timestamp` and `fired` to see `Timestamp`.
Calling `race.awaitables()` produces `RL2010` on the entire call.
Keep the original handles and use `wait race` for the winner. The
source-hiding annotation on `hidden` prevents `wait hidden`.

In the [join example](reference-coordination.md#selecting-the-original-handles),
hover over `selected` to see `*Timestamp & *Timestamp` and over `values`
to see `Timestamp & Timestamp`. The alias `hidden` omits the source,
so only `pair` supports both prefixes.

In the [list cancellation example](reference-cancellation.md#canceling-several-operations),
hover over `stopped` to see `Unit`. Replacing `tasks.cancel()` with
`[1, 2].cancel()` marks the entire call with `RL2010`.
Keep the handles in the list so the runtime can identify each operation.

### Inlay hints

Enable inlay hints in VS Code to see annotations alongside the source.
The ReLang extension offers two independent settings, both on by default.

| VS Code setting | Example |
| --- | --- |
| `relang.inlayHints.implicitWaits` | `may suspend` at the ordinary call to `shipping()`. It needs no extra `await`. |
| `relang.inlayHints.collectionTypes` | `[Int]` for `prices()` and the inferred binding `charges`. |

Collection hints show list and map types. When a call supplies the entire
initializer, look for its type at the call. Turning off a hint leaves the
program and hover information unchanged.

Other LSP clients can pass the same two Boolean options under
`relang.inlayHints` in initialization options or in the settings of
`workspace/didChangeConfiguration`. Clients that support inlay hint refresh
can request fresh annotations after a change to settings or an imported file.

## Changing a binding

The following assignment deliberately produces `RL2026`. The initializer gives
`count` an integer value, but `let` forbids replacing it.

<code-block lang="text" src="../examples/bindings/immutable-local.re"/>

If the value should change, request a quick fix on the assignment. The server
can change the declaration to `var`. The following program reads back the new value.

<code-block lang="text" src="../examples/editors/count.re"/>

The reverse edit is useful when you only read a mutable local.

<code-block lang="text" src="../examples/editors/constant.re"/>

The addition reads `count` and leaves the binding unchanged. The result is 2,
and `RL2027` warns that the variable is never reassigned. Change `var` to `let`
to express that intent. Hover over the declared name to check the inferred type.

## When a quick fix is available

A diagnostic can explain a problem even when the editor cannot safely fix it.
For example, the server can remove the second semicolon in a final `;;` if the
unexpected token is exactly that last semicolon. Only whitespace may follow.
The server offers no such fix inside a block, before another statement or
before a trailing comment.

For both punctuation and binding edits, the server checks the proposed source
again. A remaining error prevents the edit. A warning can remain. For a numeric
mismatch, choose the conversion yourself after considering [rounding and range](reference-casts.md).

If `read()` returns `!Int`, the server marks the final `!` in `read()!`
with `RL2006`. The operand has no [optional value to unwrap](reference-optionals.md#unwrapping-an-optional).
The diagnostic suggests handling the failure locally or returning it to
the caller. Choose the [failure policy](reference-failures.md) yourself.

If an action disappears after editing, wait for fresh diagnostics and select
the reported range again. Clients must return the original diagnostic, including
`data`, with the code action request. The server checks the file, version, text
and range. Reopening the file invalidates earlier diagnostics.

## Reloading an action signature

The CLI and language server check the same linked declarations.
For the [transfer example](reference-operations.md#choosing-transfer-arguments),
change both the `recipient` field and the corresponding function parameter
in `payments.relang` from `AccountId` to `PaymentId`. Reload the module.
The unchanged call with two accounts now has a type error at the second
account. Adding a label cannot address this error. Supply a `PaymentId`
instead. The two nominal types are distinct even though both contain
one string field.

## Navigating unsaved modules

Open the source root used by [the launcher](reference-cli.md#module-arguments)
as your workspace. Save the two files below in that directory.

<code-block lang="text" src="../examples/editors/prices.relang"/>

<code-block lang="text" src="../examples/editors/receipt.relang"/>

The caller returns 7. Use Go to Definition on `price` in the call to
find `label` in `prices.relang`. The [import alias](reference-modules.md#imports-and-re-exports)
only changes the name used by the caller. Hover over `price` to see the
result type and effects of `label`. The server uses the open version of
the dependency, so a change to its body can change these effects without
an edit to the caller.

1. Insert a blank line above the definition in the open dependency. Navigate
   again from the caller. The target moves with the unsaved declaration.
2. To see a type mismatch, temporarily change both occurrences of `Int`
   in `prices.relang` to `String`. The function still returns its argument,
   but the caller passes an integer. The server refreshes `receipt.relang`.
   Look for `RL2001` on the argument and a note pointing to the parameter.
3. Discard the change and close the dependency. The server reads its saved
   contents again and clears errors caused by the discarded edit.

Open documents override disk contents within the same connection. The file
launcher reads disk files. Save changes before comparing the two.
[Diagnostic positions](reference-cli.md#reading-a-diagnostic) use UTF-16 in both,
with zero-based positions in the editor protocol.
