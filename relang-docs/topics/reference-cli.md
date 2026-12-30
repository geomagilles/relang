# File launcher reference

The JVM distribution provides `relang-core`. The native interpreter is named `relang`.
With no source file the JVM launcher starts an interactive session.

```text
relang [options] [file.re | file.relang]
```

## Options

| Option | Meaning |
| --- | --- |
| `--root DIR` | Resolve the entry module and all imports relative to this directory. Defaults to the source file's parent. |
| `--entry NAME` | Call a qualified module function. Defaults to `<module>.main`. |
| `--args JSON` | Pass a positional JSON array to the module entry. Defaults to `[]`. |
| `--step PATH` | Read one RLS3-framed protobuf `StepRequest` and write an RLS3-framed `StepResponse` to standard output. |
| `--state-in PATH` | Verify the checkpoint with `PATH.inbox` and `PATH.blobs`. A pending event also requires `--state-out` to resume. |
| `--state-out PATH` | Save the checkpoint and its journal on suspension or completion. Use a new path when starting. To update an existing execution, supply the same path for both options. |
| `--state-format FORMAT` | Select `json` (default) or `protobuf` for the checkpoint. The journal always uses Protobuf. |
| `--inspect` | Enable the Chrome DevTools inspector. |
| `--inspect.port N` | Choose the inspector port. The default is 4711. Use 0 for an available port. |
| `-h`, `--help` | Print usage. |

Keep the [checkpoint and journal](reference-state-format.md) together. Resume with the
same build, source and host bindings. Using `--state-in` alone does not save execution progress.

## Module arguments

Save this file as `src/shop/orders.relang`. Each directory under the root and the
file stem must be a valid ReLang identifier. The path gives the module its name,
`shop.orders`. The three module options apply only to `.relang` files.

```relang
// Module: shop.orders.total [2,1.5]
fn total(quantity: Int, price: Float): Float = (quantity as Float) * price
// Result: 3.0
```

```bash
relang --root src --entry shop.orders.total --args '[2,1.5]' src/shop/orders.relang
```

Use `42` for `Int` and `42.0` for `Float`. The launcher preserves that distinction.
JSON strings and booleans supply strings and booleans. Use `null` for `none`, an
array for a list and a tagged object for a record. You can omit trailing arguments
with defaults. An explicit `null` supplies a value.

A map argument contains an ordered `$map` array of key and value pairs.
Specify `keyKind` as `INT` or `STRING`, including for an empty map.
The two key types stay distinct even when their printed forms match.

```relang
// Module: orders.count [{"keyKind":"INT","$map":[[1,42]]},{"keyKind":"STRING","$map":[]}]
fn count(ids: Map<Int, Int>, labels: Map<String, Int>): Int {
    (ids[1] ?? 0) + (labels["1"] ?? 0)
}
// Result: 42
```

For a [product](reference-language-syntax.md#products-and-unions), pass a
`$product` object with exactly two components. Nest the tag to preserve
grouping. Here the second component is a price and quantity pair.

```relang
// Module: orders.total [{"$type":"$product","value":["tea",{"$type":"$product","value":[7,2]}]}]
fn total(line: String & (Int & Int)): Int {
    let (label & (price & quantity)) = line;
    price * quantity
}
// Result: 14
```

In a single file without imports or re-exports, use the record name as the tag,
for example `{"$type":"Item","price":3}`. In a linked program, qualify the tag
with the module that declares the record. This also applies to records in the
entry module. An import alias does not change the tag.

Save these two files under `src/`. The declaration in `shop/items.relang` gives
the record its tag `shop.items.Item`.

```relang
// Module: orders.main [{"$type":"shop.items.Item","price":3}]
// File: shop/items.relang
type Item { price: Int }

// File: orders.relang
import Item from shop.items
fn main(item: Item): Int = item.price
// Result: 3
```

```bash
relang --root src --args '[{"$type":"shop.items.Item","price":3}]' src/orders.relang
```

The launcher checks the signature and all supplied arguments before evaluating
defaults or saving state. A handle anywhere in the entry signature prevents launch,
even with an empty list for `[*Int]` or an integer for `Int | *Int`. Handles can
still be used inside functions. When resuming, supply the same module, entry and
argument text as on the initial launch. The launcher checks every file reached
through [imports and re-exports](reference-language-syntax.md#imports-and-re-exports).
Changing even one imported file prevents resume. Restore its original contents
and retry with the saved state.

## One event per process

Use the JVM launcher or native interpreter with a script or module. For example,
given a binary start request in `request.rls3`, run the queued echo case from the
repository root.

```bash
relang --step request.rls3 conformance/events/queued/program.re > response.rls3
```

This implementation-specific mode uses [the step protocol](https://github.com/geomagilles/relang/blob/specs/relang-core/src/main/proto/step.proto).
Frame each protobuf message with the four ASCII bytes `RLS3` and a four-byte big-endian
payload length. Include the integer profile and a `Running` control projection with positive
generation and revision, sorted canceled operation IDs, no blockers and no fault.
See the [ABI 3 contract](https://github.com/geomagilles/relang/blob/specs/relang-native/README.md#shared-library).

Supply a unique execution ID and arguments on start. Keep the same source, selected entry,
profile and build across invocations. Send the previous state with one completion, tick or
resume event. The host manages cancellation and blockers outside this interface.
Commit the entire response
before dispatching its commands. Use a fresh output path to preserve the
previous commit if a request fails.

A valid response exits with 0 even when the execution is waiting. A rejected
request exits with 1 and reports the error on standard error. Keep `--step`
separate from `--args`, worker state and inspector options. For a compiled
executable, [select step mode at build time](reference-native-builds.md#one-event-programs).

## File execution status

The following codes apply to ordinary file execution.

| Exit code | Meaning |
| --- | --- |
| 0 | Evaluation finished. An ordinary result can itself be a failure value. |
| 1 | An error prevented completion, for example a parse error, invalid state or missing file. |
| 75 | Execution suspended at an unresolved wait. The launcher saves progress only with `--state-out`. |

See [Run a program](howto-run-programs.md) and [Save and resume a checkpoint](howto-suspend-resume.md).

## Reading a diagnostic

Save this program as `program.re`. The launcher reports `RL2001` and exits with
status 1 because the initializer is a string and the declaration requires an integer.

```relang
let n: Int = "oops";
// Error: RL2001
```

The diagnostic on standard error includes these lines.

```text
error[RL2001]: Cannot assign String to variable of declared type Int
 --> program.re:1:14
  |
1 | let n: Int = "oops";
  |              ^^^^^^
note: Declared type Int at 1:8
help: Use a value compatible with Int.
```

The carets cover the value, including its quotation marks. The note points to
the annotation. For a count, replace `"oops"` with an integer. If the variable
should hold text, change the annotation to `String`.

File locations count lines and columns from one. The language server starts
both at zero, so the same value occupies offsets 13 through 18 on line zero.
Both count UTF-16 code units. An emoji such as `😀` takes two units, and a
CRLF line ending starts one new line.

A warning allows evaluation to continue. Read the exit status to tell whether
evaluation finished, suspended or failed. Review suggested edits against the
current file. A numeric mismatch requires a decision about precision or range.
For example, `1.5` cannot be represented exactly as an integer. The diagnostic
leaves that choice to you.
