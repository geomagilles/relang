# 008 — Run a named module function

- [ ] Start from [FunctionParameterTest](../../../relang-core/src/test/java/com/relang/functions/FunctionParameterTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Resolve root-relative dotted module names and scalar constants. Feed the same selected function and arguments to launchers, compiler, step loader and editor workspace.
- [ ] Bind the module, entry and initial arguments to the execution. Resume a suspended function with its original inputs. Refuse an incompatible entry before any effect.
- [ ] Run `./gradlew :relang-core:test --tests '*.FunctionParameterTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
