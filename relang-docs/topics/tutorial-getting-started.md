# Run your first program

Use a checkout of the repository, a JDK 21 installation for Gradle's Java toolchain and a
POSIX shell. Run commands from the repository root. The Gradle wrapper downloads the build
dependencies on first use.

## Build the launcher

```bash
./gradlew :relang-runner:installDist
```

## Write a program

Save the following as `hello.re` at the repository root.

<code-block lang="text" src="../examples/tutorial-getting-started/hello.re"/>

The type defines a record with one field. The function inserts the value of
`name` into the greeting using [string interpolation](reference-strings.md#string-interpolation).
The final expression reads that field. The launcher evaluates top-level expressions in order. A
function named `main` runs only if you call it.

## Run and change it

```bash
./relang-runner/build/install/relang-core/bin/relang-core hello.re
```

Look for `Result: Hello, ReLang`. Replace `"ReLang"` with your name and run the same
command. You can edit the source without rebuilding the launcher.

Try passing `42` in place of the name. The type checker reports `RL2001` because
`greet` expects a string. Restore the string before continuing.

Next, [work with an awaitable](tutorial-awaitables.md) or
[explore the language syntax](reference-language-syntax.md).
