# ReLang VS Code extension

Open a local `.re` script or `.relang` module to activate ReLang. The shared TextMate grammar provides
syntax highlighting, bracket pairing and line comments. The optional
[language server](https://github.com/geomagilles/relang/blob/specs/relang-lsp/README.md)
adds syntax and type diagnostics and quick fixes. For `let n: Int = "oops";`,
the Problems panel highlights `"oops"` and links to the `Int` annotation.
Review the guidance before choosing values or numeric conversions. For
`let n = 1;;`, Quick Fix can remove the duplicate final semicolon after
the server checks the corrected program.

Hover over a function declaration or call to see its result type, possible
suspension, purity and snapshot reads. In `fn rows(n: Int = read()) = [n]`,
a wait inside `read` can suspend `rows()`. Passing `rows(5)` skips the default.
Open an imported helper and change its body to refresh the caller's hints.

With editor inlay hints enabled, `relang.inlayHints.implicitWaits` marks
ordinary calls that may suspend. `relang.inlayHints.collectionTypes` shows
list and map types after calls and on unannotated local names for other
initializers. Both ReLang settings default to true. Toggle each separately
without restarting the language server.

The [batch limit](https://github.com/geomagilles/relang/blob/main/relang-textmate/test/dispatch-limit.re)
retains the list type on hover. Look for RL2032 on a late limit and
RL2033 on a possible suspension inside the map.

In the [fold and sort example](https://github.com/geomagilles/relang/blob/main/relang-textmate/test/fold-sort.re),
hover over `total`, `names` and `ranked` to see the accumulator type and the
two list types. Warning `RL2031` points to `reduce` or `sortedBy` when a helper
starts and awaits a request per item. Each sort key runs once in input order.
The warning clears when the helper only observes an existing handle.

In the [predicate example](https://github.com/geomagilles/relang/blob/main/relang-textmate/test/immediate-predicates.re),
hover over `kept` and `first` to compare the list returned by `filter` with
the optional item returned by `find`. Both `any` and `all` return `Bool`.
Warning `RL2031` also applies to these methods. Moving a request before a
short-circuiting predicate could start work on items the predicate would skip.

The [sequential map example](https://github.com/geomagilles/relang/blob/main/relang-textmate/test/immediate-map.re)
shows warning `RL2031` on `map` because `fetch` waits for a new request
before the next item starts. Hover over `fetch` to see that it may suspend.
If the requests are independent, create the handles in one traversal
and await them in a second traversal. The warning then clears.

If you reassign a local declared with `let`, review the `RL2026`
diagnostic. When you intend to change the value, Quick Fix can replace
`let` with `var` at its declaration. Hover over the declaration name to
check its type. One edit covers every write to the same binding.
Compound assignments such as `count += 1` count as writes. For
`var count = 1; count += 0.5`, the editor highlights `+=` because
`Int` and `Float` require an explicit conversion.
A `var` that is never reassigned produces warning `RL2027`. Use Quick Fix
to change it to `let`. The server checks the corrected program for errors
before offering either edit.

Construct a record with parentheses, for example `Point(x: 1, y: 3)`.
If a required field is missing, `RL2011` highlights the constructor name.
If multiple positional arguments share a type, `RL2023` suggests labels
for review. With two `Int` fields named `x` and `y`, `Point(x, y)` stays silent.
Both `Point(y, x)` and `Point((x), y)` warn. Choose the field values and
labels yourself. Hover over `x`
in `let { x } = point` to check its type.

In the [failure example](https://github.com/geomagilles/relang/blob/main/relang-textmate/test/failures.re),
hover over `sourceId` in the field binding to see `String`. Use a typed
match arm to inspect a variant such as `AndFailed`. A call to
`Failure("error")` produces `RL2004` on the constructor name.

In the [fallback example](https://github.com/geomagilles/relang/blob/main/relang-textmate/test/fallible.re),
hover over `total` to see the successful type `Int`. Replace `read(42)`
with `42` to see `RL2006` on `catch`. Hover over the handler binding `problem` to see `Failure`.

In the [handle example](https://github.com/geomagilles/relang/blob/main/relang-textmate/test/handle-sources.re),
hover over `alarm` to see `Awaitable<Timestamp, *Timestamp>`. The alias
`hidden` shows `*Timestamp`. Comparing the handles yields `Bool`.
Removing the second type argument from `Awaitable` produces `RL2020`.

In the [selection example](https://github.com/geomagilles/relang/blob/main/relang-textmate/test/wait-await.re),
hover over `selected` to see `*Timestamp` and `fired` to see `Timestamp`.
Replacing `wait alarm` with `wait hidden` produces `RL2008` because
`hidden` exposes only the result type.

In the [list collection example](https://github.com/geomagilles/relang/blob/main/relang-textmate/test/list-await.re),
the hints on `visible` and `merged` show how one hidden source changes
the element type. Hover over `outcomes` to see `[Failure | Int]`.
Applying `catch` to the entire list produces `RL2006`.

In the [race example](https://github.com/geomagilles/relang/blob/main/relang-textmate/test/race.re),
hover over `winner` to see `*Timestamp` and `fired` to see `Timestamp`.
Replacing `wait race` with `wait hidden` produces `RL2008`.

In the [join example](https://github.com/geomagilles/relang/blob/main/relang-textmate/test/join.re),
hover over `selected` to see `*Timestamp & *Timestamp` and `values` to see
`Timestamp & Timestamp`. Replacing `wait pair` with `wait hidden` produces `RL2008`.

In the [cancellation example](https://github.com/geomagilles/relang/blob/main/relang-textmate/test/cancel.re),
hover over `stopped` to see `Unit`. Replacing `tasks.cancel()` with
`[1, 2].cancel()` produces `RL2010` on the entire call.

In the [unwrap example](https://github.com/geomagilles/relang/blob/main/relang-textmate/test/unwrap.re),
`item!.count!` unwraps two optional values. Hover over `outcome` to see
`Failure | Int`. Removing `?` from `!Int?` marks the final `!` with
`RL2006`. The editor leaves the choice of failure handling to you.

## Installing the extension

Use Node.js 24 and npm. From the repository root, run

```sh
cd relang-vscode
npm ci
npm run package
```

Select **Extensions → Install from VSIX** and choose the generated `.vsix` file.
Packaging copies the shared grammar and compiles TypeScript. For development, run
`npm run copy-grammar` and `npm run compile` before launching an extension host.

## Configuration

Start the server from the repository root using `./gradlew :relang-lsp:run`.
The extension connects to `127.0.0.1` on `relang.lsp.port` (default 8123).
Use **ReLang: Restart Language Client** after starting a missing server.
Set `relang.lsp.enabled` to `false` for syntax highlighting alone.
Changing either setting restarts or stops the client.
**ReLang: Show Version** displays the extension version.

Try `let n: Int = "oops";` and replace the string with `42`.
The type error should disappear. Hover is available on local declaration names in valid documents.

Numeric comparisons require matching operand types. Try these two casts
in a `.re` script.

```relang
let next = 9007199254740993
let cursor = 9007199254740992.0
let rounded = (next as Float) > cursor
let exact = next > (cursor as Int)
(rounded & exact)
```

Both declarations have type `Bool`. The first comparison returns `false`
because the cast rounds `next` to the same binary64 value as `cursor`.
The second returns `true`. Replace either comparison with `next > cursor`
to see `RL2006`. Quick Fix leaves the conversion choice to you.

To check an outgoing payload in the editor, try this inline function.

```relang
signal Update { ids: [Int] }
fn send(ids: [Int]) = request("echo", Update(ids), 1, 1h)
```

Replace `Update(ids)` with `timer(1m)`. The editor marks the timer expression
with `RL2030` because handles belong to their execution. Restoring `Update(ids)`
clears the error. A signal field of type `[*Int]` also triggers `RL2030`,
even if the list is empty.

Decode a JSON object into a record in a `.re` script.

```relang
type User { id: Int, name: String? }
let raw: Json = { "id": 7 }
let candidate = raw as? User
let decoded = raw as User
(candidate & decoded)
```

Hover over `candidate` to see `User?` and `decoded` to see `User`. Both values
have `name = none`. Change `id: Int` to `id: *Int` to see `RL2022` on each
cast target. JSON cannot supply a handle.

Try optional navigation and a safe numeric cast in a `.re` script.

```relang
type Reading { amount: (Float?)? }
let reading: Reading? = none
let score = reading?.amount
let total = score as? Int ?? 0
total
```

Hover over `score` to see `Float?` and `total` to see `Int`. Replace `amount`
after `?.` with `missing`. The editor highlights just `missing` with `RL2010`.

For lists, write the optional marker before the opening bracket on the same
line as the list. In `[Int]?` the marker follows the bracket because it is
part of the type.

```relang
let values: [Int]? = none
let part = values?[0..=1]
let last = part?[-1] ?? 0
last
```

Hover over `part` to see `[Int]?`. Replace `-1` with `"bad"` and the editor
highlights the string even though `part` is absent. Use `values?[0]` for
optional access. The old trailing form `values[0]?` is invalid.

With the server connected, create `decisions.relang` at the workspace root.

```relang
type Decision = Approved | Declined
type Approved {}
type Declined { reason: String }
```

In `main.relang` in the same folder, enter `import * as D from decisions`.
On the next line, type `fn main(): D.Decision = D.` to see `Approved` and
`Declined`. Variant completion inserts the name. Add `()` for `Approved`
or supply a reason as in `D.Declined(reason: "no")`.

Add a function to `decisions.relang` and hover over the binding `rejection`.

```relang
fn describe(value: Decision): String = match value {
    is Approved -> "yes",
    rejection: Declined -> rejection.reason
}
```

Remove the second arm to see `RL2028` on
`match` in the Problems panel. Restore the arm to cover `Declined`. The
extension offers no automatic wildcard edit.

Open the module source root as your workspace. In
`import price as cost from catalog`, use **Go to Definition** on `cost` to
follow the alias and any re-exports. Changes to an open module refresh
diagnostics and definitions in its importers before you save.

## Verification

From the repository root, run

```sh
./gradlew :relang-lsp:installDist
cd relang-vscode
npm ci
npm run lint
npm run compile
npm test
npm run test:host
```

The unit tests tokenize source with Oniguruma and check repeated grammar copies.
The host test requires `unzip` and a display. Use `xvfb-run -a npm run test:host`
on headless Linux. Set `VSCODE_EXECUTABLE_PATH` to a VS Code executable or let the
test use the standard macOS installation or download VS Code.
The test checks the packaged grammar and opens the unpacked extension in a temporary
profile. It then installs the VSIX in a second clean profile and opens a `.re` file
to check automatic activation. Both runs inspect duration, number, byte escape,
cast, safe arithmetic and interpolation scopes. They check inferred `Int?` types
after `Int.parse` and safe arithmetic, plus diagnostic ranges for mixed numeric
operands, an invalid parse argument, duration overflow, `none` in
a required Int binding, malformed bytes and an unsupported cast. They also
check the annotation link after an emoji and CRLF and verify that `RL2014`
points to `@` in `"😀${1@}"` and after a call. They restart the client, check
that an unresolved name offers guidance without an edit, and apply the
duplicate semicolon fix. The server runs on a temporary port.

## Map access

With `let counts: Map<String, Int>? = none`, hover over `score` in `let score = counts?["a"] ?? 0` to see `Int`. Changing the key to `42` produces RL2001 on the key.
