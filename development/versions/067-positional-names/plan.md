# 067 — Work plan

[Scope](README.md) · [Evidence](verification.md)

- [x] Run [067-D1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/design-decisions.md#integration-checklist) with the `Transfer` constructor and an inline function. Compare exact, swapped and unrelated identifiers. Extend the scenario to spawn in 042.
- [x] Update `ReLangTypeChecker.warnRepeatedPositionalTypes` and constructor checks using the original argument tokens before simplification. Test aliases and resolved built-ins. Repeat for actions in 037 and spawn in 042.
- [x] Add warning and silence pairs to core and CLI tests. Compare argument spans, related parameter names and the proposed text in LSP and installed VS Code. Verify stale edits are refused. Update the positional argument and constructor guidance in [Functions and arguments](../../../relang-docs/topics/reference-functions.md) and [Records and constructors](../../../relang-docs/topics/reference-records.md). Explain when matching names silence the warning and how to disambiguate a call. Add the self-contained `ligne(prix, quantite)` example from [#90](https://github.com/geomagilles/relang/issues/90) there and as a compiler regression fixture. Verify `2500` without RL2023 and a warning for swapped names. Check diagnostics separately because multiplication hides a swap.
- [x] Run the [cross-component checks](../../ROADMAP.md#every-increment). Record the tested revision, commands, results, skips and host limitations. Update current examples, the dashboard and both coverage tables on delivery.

## Verification sequence

1. Reproduce #90 with the installed runner and check the warning independently of the result.
2. Run `./gradlew :relang-core:test :relang-compiler:test :relang-lsp:test conformanceJvm`.
   Inspect both repeated groups and the label suffix in the editor fixture.
3. Run `./gradlew --continue verifyFast` before publication and `verifyAll` after review.
   Existing recovery and worker suites exercise unchanged argument evaluation and restart.
   The change consumes parse nodes after binding and adds no grammar, lowering, persisted state,
   command or tokenization changes. Native conformance remains available on request.
