---
name: tooling
description: Synchronize ReLang LSP, TextMate, VS Code and IntelliJ for language changes or investigate mismatches between editors and core.
---

# Keep language tools consistent

Use a shared source fixture containing a valid construct, an incomplete edit, a semantic error and a correction. Identify the actual language ID, file extensions, transport and advertised server capabilities.

- **LSP**. Start the real server. Exercise initialization, document open, versioned edits, close and shutdown. Assert diagnostic ranges using the negotiated position encoding, including non-ASCII text. Wait for the matching update and verify stale diagnostics clear. Check relevant completion, hover, definitions and symbols. Use core analysis for semantics.
- **TextMate**. Edit the shared grammar and language configuration in `relang-textmate`. Assert scopes with a tokenizer, including adjacent operators, identifiers, strings and comments. Run the VS Code `copy-grammar` script twice in an isolated copy with a source edit between runs. Compare the grammar at the manifest path with the shared source and check for nested copies. Inspect the copy steps in both editors and verify packaged grammar contents.
- **VS Code**. Inspect `relang-vscode/package.json` and its lockfile. Use the declared npm scripts for compilation and packaging. Test activation, server lifecycle, diagnostics, corrections, configuration and relevant commands in an extension host. Smoke-test the VSIX in an isolated profile.
- **IntelliJ**. Inspect `relang-intellij/build.gradle` and LSP4IJ registration. Build the plugin and exercise file recognition, highlighting and the same edits in an IDE test sandbox with the required plugins.

Report protocol, tokenization, packaging and actual host checks separately. Identify the first layer that diverges. A successful package build alone leaves editor behavior unverified.
