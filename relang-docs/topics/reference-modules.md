# Modules and imports

A `.relang` file contains declarations. Put executable statements inside functions.
The [launcher](reference-cli.md) selects one function by its qualified name.
For example, saving this module as `orders.relang` makes `orders.main` the default entry.

<code-block lang="text" src="../examples/modules/entry/orders.relang"/>

A `const` initializer must be a scalar literal. You can omit its type annotation.
Interpolation, calls and computed expressions are invalid initializers and produce
`RL2020`. Constants are immutable. Use `private` to keep a declaration local to
the module. Selecting a private function as an entry fails before execution.

Keep calculations in functions. For example, `const PRICE = 3 * 7`
is not a scalar literal. Either write `const PRICE = 21` or compute
the price when the function runs. A module entry can take ordinary
typed data, but its parameters and result cannot contain local handles.

## Selecting an entry point

A file's path relative to the source root gives its module name. With
`src` as the root, `src/shop/prices.relang` defines `shop.prices`. Each
directory name and the file stem must be a valid module identifier.
The default root is the entry file's directory. Set `--root` explicitly
when importing a sibling directory.

The first line here tells the example runner to call `shop.prices.total`.
The launcher takes the same arguments as a positional JSON array.

<code-block lang="text" src="../examples/modules/arguments/shop/prices.relang"/>

```bash
relang --root src --entry shop.prices.total --args '[3]' src/shop/prices.relang
```

The omitted fee uses its default. An explicit JSON `null` would supply
`none` and fail the required `Int` check. See [module arguments](reference-cli.md#module-arguments)
for records, products and maps.

## Imports and re-exports

An import reads a public name from another module. Add `as` to choose a local
name. To make a declaration available through another module, use `export`
with a `from` path. A re-export cannot expose a private declaration.

Save each section below in the file indicated by its comment, relative to `src/`.
The launcher reads `shop.items` from `src/shop/items.relang`. Both calls reach the
same function. Only code inside `shop.items` can refer to `UNIT_PRICE` directly.

<code-block lang="text" src="../examples/modules/reexport/shop/items.relang"/>

<code-block lang="text" src="../examples/modules/reexport/catalog.relang"/>

<code-block lang="text" src="../examples/modules/reexport/orders.relang"/>

```bash
relang --root src src/orders.relang
```

Use `import * as Catalog from catalog` to group public names under a namespace.
With `import * from catalog`, you call `retail()` directly. If two wildcard imports
introduce the same name, select names explicitly and give them distinct aliases.
Every import and re-export requires a `from` path. Cycles, missing modules and
duplicate bindings fail before the entry runs.

## Sharing types

Import a type alias to name a set of alternatives. Import the constructors
you want to call separately. Renaming a constructor changes its spelling
in this file. Values retain the identity of their declaring module.

<code-block lang="text" src="../examples/modules/variants/status.relang"/>

<code-block lang="text" src="../examples/modules/variants/report.relang"/>

Use `export * from status` to expose all public names through another
module. Choose explicit exports when consumers should see a smaller set.
On restart, restore the source of every imported module, including those
reached through re-exports. When editing imports, check [which version of an open module the server reads](reference-editors.md#navigating-unsaved-modules).
