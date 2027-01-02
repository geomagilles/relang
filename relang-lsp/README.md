# ReLang LSP

This standalone server accepts LSP messages over TCP on `127.0.0.1:8123`.
It runs the same parser and type checker as the core without executing the program.
Each connection has its own session. Use a local connection because the transport has no authentication.

## Running the server

From the repository root, run one of these commands with the project JDK.

```sh
./gradlew :relang-lsp:run
./gradlew :relang-lsp:run --args="--host 127.0.0.1 --port 8124"
```

The server prints its address after binding. Use port `0` for an available port.
To run outside Gradle, build with `./gradlew :relang-lsp:installDist` and start
`relang-lsp/build/install/relang-lsp/bin/relang-lsp`. Stop with Ctrl+C.

## Editor support

Open a local `.re` script or `.relang` module with the [VS Code extension](../relang-vscode/README.md).
The [IntelliJ plugin](../relang-intellij/README.md) provides local highlighting.
Connecting an external LSP client there requires separate setup.

- The language ID is `relang`. Send UTF-8 JSON-RPC messages framed by a
  `Content-Length` header in bytes. Document positions use UTF-16.
- Module names are relative to the local workspace `rootUri` when the path under
  it forms a valid module name. For external files, invalid directory names or
  a missing workspace root, the server uses the file's parent as the source root.
  With no imports or re-exports, an invalid filename still produces a diagnostic
  alongside source errors. If loading dependencies fails, fix the reported path
  or duplicate file before checking the linked source.
  Hover over the declaration name in `const N = 3`
  to see `const N: Int`. The server checks declarations without launching an entry.
- Hover over a named function or call to see its result, possible suspension,
  purity and snapshot reads. For example, in the [effects fixture](../relang-textmate/test/effects.re)
  the call `rows()` can suspend while evaluating the omitted default.
  Change it to `rows(5)` to see a pure call that does not suspend.
  Call summaries exclude effects of explicitly supplied arguments.
- Send `textDocument/inlayHint` with a UTF-16 range. Hints mark calls that
  may suspend and show inferred list and map types after calls or on
  unannotated local names for other initializers. Configure both options
  under `initializationOptions` or `workspace/didChangeConfiguration` settings,
  for example `{"relang":{"inlayHints":{"implicitWaits":true,"collectionTypes":false}}}`.
  Both default to true. Clients advertising `workspace.inlayHint.refreshSupport`
  receive `workspace/inlayHint/refresh` requests after a settings change
  or a change to an open module that affects another open document.
- Use **Go to Definition** on module references, including imported aliases,
  to open the original declaration through re-exports. Set the workspace
  root to the source root used by the launcher.
- Full-document open and change events publish syntax or type diagnostics with
  the document version. Unsaved modules override disk sources in the current
  connection. Editing a dependency refreshes its importers. Closing it restores
  the disk source. Errors in unopened dependencies use their own URI and
  UTF-16 ranges, as do notes that point across files.
- For `let n: Int = "oops";`, `RL2001` selects `"oops"` and links to `Int` in
  `relatedInformation`. The message includes any help text. The diagnostic
  `data` object carries `relangHelp`, `relangExpected` and `relangActual` when available.
  Use the guidance to choose a declaration, argument or conversion yourself.
- In the [list access fixture](../relang-textmate/test/list-access.re),
  `part` has type `[Item]?`, `label` has type `String` and the strict slice
  `head` has type `[Int]`. Change `items?[0..=1]` to `items?["bad"]` to see
  `RL2001` on the string literal. The checker validates the index even when
  the receiver is absent.
- In the [unwrap fixture](../relang-textmate/test/unwrap.re), hover over
  `total` to see `Int` and `outcome` to see `Failure | Int`. Removing the
  `?` from `!Int?` produces `RL2006` at the final `!`. The server suggests
  a fallback or early return but leaves the choice to the author.
- In the [optional access fixture](../relang-textmate/test/optionals.re),
  hover over `score` to see `Float?` even though both the receiver and its
  field are optional. The safe cast and fallback in `score as? Int ?? 0`
  give `total` type `Int`. Changing `amount` in `reading?.amount` to an
  unknown field puts `RL2010` on that field alone.
- In the [handle example](../relang-textmate/test/handle-sources.re), hover
  over `alarm` to see `Awaitable<Timestamp, *Timestamp>` and `hidden` to
  see `*Timestamp`. Both names identify one operation. Comparing lists of
  handles instead produces `RL2006` across the comparison.
- In the [selection example](../relang-textmate/test/wait-await.re),
  the prefixes `wait` and `await` yield a handle and its result respectively.
  After `catch return`, hover shows `*Timestamp` for `selected` and `Timestamp`
  for `fired`. The server reports `RL2008` on `wait hidden`.
- In the [list collection example](../relang-textmate/test/list-await.re),
  hover over `visible` for the combined source type and `merged` for the
  result-only type. The hint on `outcomes` shows `[Failure | Int]`.
- In the [race example](../relang-textmate/test/race.re), hover shows
  `*Timestamp` for `winner` and `Timestamp` for `fired`. Trying `wait hidden`
  produces `RL2008` because that alias hides the source.
- In the [join example](../relang-textmate/test/join.re), hover shows
  `*Timestamp & *Timestamp` for `selected` and `Timestamp & Timestamp`
  for `values`. Only `pair` retains the source needed for `wait`.
- In the [cancellation example](../relang-textmate/test/cancel.re),
  hover over `stopped` to see `Unit`. Replacing `tasks.cancel()` with
  `[1, 2].cancel()` produces `RL2010` on the entire call.
- In the [comparison example](../relang-textmate/test/equality.re), hover
  over `rounded`, `exact`, `ordered` and `distinct` to see `Bool`. Comparing
  `next > cursor` directly produces `RL2006` over the full comparison.
  Converting `next` to `Float` rounds it down to the value of `cursor`.
  Converting `cursor` to `Int` preserves the difference. The server leaves
  that choice to the author.
- In the [fallback example](../relang-textmate/test/fallible.re), hover
  over `total` to see `Int`, `first` to see `Timestamp` or the handler name
  `problem` to see `Failure`. Replacing
  `read(42)` with `42` produces `RL2006` on `catch`.
- In the [failure example](../relang-textmate/test/failures.re), hover
  over `joined` to see `AndFailed` and over the destructured `sourceId`
  to see `String`. Calling `Failure("error")` produces `RL2004` on
  `Failure`. Only the runtime can construct a failure.
- In the [transfer example](../relang-textmate/test/transfer.re),
  replace the second argument to `request` with `timer(1m)`. The server
  reports `RL2030` on that expression. Restoring `payload` clears the error.
  Hover over its declaration to see `let payload: Update`.
- In the [record decoding example](../relang-textmate/test/record-decoding.re),
  hover over `candidate` and `decoded` to see `User?` and `User`. If a field
  contains a handle, `RL2022` highlights the target of either cast, even
  when the field is optional.
- For [numeric casts](../relang-textmate/test/casts.re), hover over the
  declared name in `let n = 1.5 as? Int` to see `let n: Int?`. The checker
  rejects unsupported pairs with `RL2022`. Whether a supported cast yields
  `none` depends on the value at runtime.
- For a missing required field, `RL2011` selects the constructor name.
  Supply the field yourself. The server never guesses a value or inserts
  an argument into a later block, lambda or match arm.
- For repeated positional types, `RL2023` shows the arguments and suggests
  labels from the first affected argument onward. A group of arguments
  with the same parameter type stays silent when every argument is a bare
  identifier matching its parameter name exactly. Check the mapping before editing. For example,
  `Point(1, 3)` can become `Point(x: 1, y: 3)` when the fields are `x`
  and `y`. The server leaves the choice of labels to you.
- To request a quick fix, return the original diagnostics including `data` in
  `textDocument/codeAction`. Use increasing integer versions on full changes.
  The server checks the current URI, version, text and requested range. Closing
  and reopening the file invalidates earlier diagnostics, even at the same version.
- For `let n = 1;;`, the server can remove the duplicate final semicolon if
  the resulting document has no errors. Warnings such as `RL2027` on
  `var n = 1;;` still allow the edit. The edit uses versioned
  `documentChanges`. Clients must check the version before applying the edit.
- For `let n = 1; n = 2;`, `RL2026` flags the write. The server can offer
  a versioned edit that replaces the declaration keyword with `var` if
  the corrected document passes analysis. Parameters and loop variables
  stay immutable. Several writes to the same binding need just one edit.
- [Dispatch limits](../relang-textmate/test/dispatch-limit.re) preserve
  the list type on hover. RL2032 marks a limit applied after commitment.
  RL2033 points to a possible earlier suspension inside a mapping helper.
- In the [fold and sort example](../relang-textmate/test/fold-sort.re),
  hover over `total`, `names` and `ranked` for `Int`, `[String]` and `[Float]`.
  The server marks an incompatible accumulator result or unsupported sort key
  with `RL2001`. A helper that starts and awaits a request for each item
  triggers `RL2031` on `reduce` or `sortedBy`. The latter computes each key
  once in input order. Awaiting previously created handles clears the warning.
- In the [predicate example](../relang-textmate/test/immediate-predicates.re),
  hover over `kept`, `first`, `some` and `every` for `[Int]`, `Int?`, `Bool`
  and `Bool`. A predicate must yield `Bool`. A fresh request followed by
  a wait in the same invocation produces `RL2031` on the method name,
  including when a helper performs the wait. Creating a request alone
  or observing an existing handle leaves the warning clear.
- The [sequential map example](../relang-textmate/test/immediate-map.re)
  reports warning `RL2031` on `map`. Its helper creates and awaits a new
  request on every iteration. Awaiting handles from an earlier traversal
  clears the warning. The server offers no automatic change to request order.
- A [compound assignment](../relang-textmate/test/compound-assignment.re)
  such as `total += 2` counts as a write. For an immutable target the
  diagnostic selects `total`. For `var total = 10; total += 0.5` the mixed
  numeric types produce `RL2006` on `+=`.
- A `var` with no later assignment produces warning `RL2027`. Quick Fix can
  replace its declaration keyword with `let`. Other warnings do not prevent
  either binding correction. The corrected document must have no errors.
- Hover over a local declaration name in a valid document to see its
  binding kind and type, for example `var count: Int`. In the
  [arithmetic fixture](../relang-textmate/test/arithmetic.re), hover over the
  declarations of `parsed` and `total` to see the inferred `Int?` type.
  In the [product fixture](../relang-textmate/test/products.re), hover over
  `left` or `price` in the binding to see `let left: Int` or `for price: Int`.
  In the [record fixture](../relang-textmate/test/records.re), hover
  over `x` in `let { x }` or `y` in `for { y }` to see the
  declared field type. In a module, Go to Definition on a constructor
  follows its import alias to the type declaration.
- In the [match fixture](../relang-textmate/test/match.re), hover over
  `rejection: Declined` to see the whole variant binding. Hover over the field
  binding `reason` inside its arm to see `let reason: String`. If you remove
  the second arm, `RL2028` highlights `match` and names `Declined`. The server
  leaves the choice of handling future variants with `_` to you.
- Completion suggests visible record and signal constructors by prefix, including
  transparent aliases. In [choices.relang](../relang-textmate/test/modules/choices.relang),
  request completion at `Al` to see `Allow` or after `D.` to see `Approved`,
  `Declined` and `Ordinary`. Supply the constructor arguments yourself. Partial identifiers
  work when the surrounding declarations and imports resolve and the rest of
  the file parses.
- Document symbols are unavailable. Definition requests use
  module bindings. They do not resolve local variables or script references.

## Testing the LSP

Run `./gradlew :relang-lsp:test`. The [module fixture](../relang-textmate/test/modules/main.relang)
checks an alias through a re-export, including unsaved edits after emoji and
CRLF, stale versions, closed documents and diagnostics from disk.
The [identifier fixture](../relang-textmate/test/identifiers.re) checks that local
bindings and ordinary functions can use `checkpoint`, `pending` and `resolved`.
The TCP test checks the UTF-16 diagnostic ranges for unbound uses of those names.
It also checks list loops, the range of an orphan `break` after an emoji,
and the inferred `Unit` result of a function ending in a declaration. It also checks
that moving a return value back onto the `return` line clears a result type error.
The test initializes a session, sends a
valid document, incomplete edits, the [shared type error](../conformance/diagnostics/type/program.re)
and a non-ASCII example. It checks the UTF-16 range of `none` in a required Int
binding and verifies that replacing the document with [valid scalar expressions](../relang-textmate/test/scalars.re)
clears diagnostics. It checks that `RL2014` selects `@` after an emoji in the
[invalid interpolation](../conformance/diagnostics/interpolation-lexer/program.re).
It compares CLI and LSP output [after an emoji and CRLF](../conformance/diagnostics/type-unicode/program.re),
checks the versioned edit and rejection of stale actions, then closes the document and shuts down.
To check the launcher and a real client together, run the
[VS Code host test](../relang-vscode/README.md#verification).

## Map access

In the [map example](../relang-textmate/test/map-access.re), hover over `updated` for `Map<String, Int>?` and `payload` for `Json`. A numeric key on `counts` produces RL2001 even when the map is absent.
