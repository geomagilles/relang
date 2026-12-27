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

Open a local `.re` file with the [VS Code extension](../relang-vscode/README.md).
The [IntelliJ plugin](../relang-intellij/README.md) provides local highlighting.
Connecting an external LSP client there requires separate setup.

- The language ID is `relang`. Send UTF-8 JSON-RPC messages framed by a
  `Content-Length` header in bytes. Document positions use UTF-16.
- Full-document open and change events publish syntax or type diagnostics with
  the document version. Closing a document clears its diagnostics.
- The server provides quick fixes through `textDocument/codeAction`.
  Preserve diagnostic data when requesting actions. Review inserted values
  such as `0` and replace them with appropriate expressions for your program.
- Completion, hover, definitions and document symbols are unavailable.

## Testing the LSP

Run `./gradlew :relang-lsp:test`. The TCP test initializes a session, sends a
valid document, incomplete edits, the [shared type error](../conformance/diagnostics/type/program.re)
and a non-ASCII example. It checks the UTF-16 range of `none` in a required Int
binding and verifies that replacing the document with [valid scalar expressions](../relang-textmate/test/scalars.re)
clears diagnostics. It checks that `RL2014` selects `@` after an emoji in the
[invalid interpolation](../conformance/diagnostics/interpolation-lexer/program.re).
It also checks a quick fix, close and shutdown.
To check the launcher and a real client together, run the
[VS Code host test](../relang-vscode/README.md#verification).
