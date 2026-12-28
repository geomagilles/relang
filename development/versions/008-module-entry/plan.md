# 008 — Run a named module function

- [x] Start from [FunctionParameterTest](../../../relang-core/src/test/java/com/relang/functions/FunctionParameterTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Resolve root-relative dotted module names and scalar constants. Feed the same selected function and arguments to launchers, compiler, step loader and editor workspace.
- [x] Bind the module, entry and initial arguments to the execution. Resume a suspended function with its original inputs. Refuse an incompatible entry before any effect.
- [x] Fix ReLangCompiler output derivation before supporting .relang. In a disposable directory run `relangc orders.relang` without -o, require a distinct executable and unchanged source bytes. Reject explicit and implicit output paths aliasing any source (including links) before invoking Native Image. Retest the .re default.
- [x] Bundle entry code and argument contract in EmbeddedRunner. Move the executable away from its source directory and exercise valid and invalid arguments without source access. Require the standalone binary itself to produce the result.
- [x] Extend conformance/check.py and DocumentationTest to discover named modules, entry arguments and expected values. Check the discovered examples against the list of affected READMEs and topics. Resolve stale or untested samples such as the compiler counter before conversion.
- [x] Register both suffixes in TextMate, VS Code and IntelliJ. Exercise real open, edit and close flows, tokenization and diagnostics, including a reopened legacy script.
- [x] Reject the wrong numeric tag at a typed entry before any command. Test 42 and 42.0 with Int and Float parameters on each host and verify no implicit widening in argument parsing.
- [x] Define a typed launch input for each host, including the step ABI whose start currently carries only an ID. Check signature and values recursively before creating a durable root, evaluating defaults or publishing state. Until 025 reject any external signature whose transfer safety cannot be established. Test an empty list for `[*Int]`, an Int supplied for `Int | *Int` and absence for Int. No state publication or user effects. Preserve legal local handles.
- [x] Run `./gradlew :relang-core:test --tests '*.FunctionParameterTest'` and the new focused tests.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

## Integration decisions

Use [RFC 002](../../decisions/002-named-entry-contracts.md) for the step
artifact and launch input. Verify the selected entry against the exact
module digest and reject changes before effects. Validate the numeric tags
at the JSON and Protobuf boundaries. Use a fresh destination for compiler
output, including tests with links and a source-free standalone executable.
The target at `775156e` adds None terminology without changing the pinned
single-module acceptance criteria. Imports and re-exports belong to 009.
