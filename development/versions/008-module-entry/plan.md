# 008 — Run a named module function

- [ ] Start from [FunctionParameterTest](../../../relang-core/src/test/java/com/relang/functions/FunctionParameterTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Resolve root-relative dotted module names and scalar constants. Feed the same selected function and arguments to launchers, compiler, step loader and editor workspace.
- [ ] Bind the module, entry and initial arguments to the execution. Resume a suspended function with its original inputs. Refuse an incompatible entry before any effect.
- [ ] Fix ReLangCompiler output derivation before supporting .relang. In a disposable directory run `relangc orders.relang` without -o, require a distinct executable and unchanged source bytes. Reject explicit and implicit output paths aliasing any source (including links) before invoking Native Image. Retest the .re default.
- [ ] Bundle entry code and argument contract in EmbeddedRunner. Move the executable away from its source directory and exercise valid and invalid arguments without source access. Require the standalone binary itself to produce the result.
- [ ] Extend conformance/check.py and DocumentationTest to discover named modules, entry arguments and expected values. Check the discovered examples against the list of affected READMEs and topics. Resolve stale or untested samples such as the compiler counter before conversion.
- [ ] Register both suffixes in TextMate, VS Code and IntelliJ. Exercise real open, edit and close flows, tokenization and diagnostics, including a reopened legacy script.
- [ ] Reject the wrong numeric tag at a typed entry before any command. Test 42 and 42.0 with Int and Float parameters on each host and verify no implicit widening in argument parsing.
- [ ] Define a typed launch input for each host, including the step ABI whose start currently carries only an ID. Check signature and values recursively before creating a durable root, evaluating defaults or publishing state. Until 025 reject any external signature whose transfer safety cannot be established. Test an empty list for `[*Int]`, an Int supplied for `Int | *Int` and absence for Int. No state publication or user effects. Preserve legal local handles.
- [ ] Run `./gradlew :relang-core:test --tests '*.FunctionParameterTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
