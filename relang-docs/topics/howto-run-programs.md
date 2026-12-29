# Run a program

Use a JDK 21 toolchain and a shell at the repository root. Build the JVM launcher once
and set a shortcut in this shell.

```bash
./gradlew :relang-runner:installDist
bin=./relang-runner/build/install/relang-core/bin/relang-core
```

## Run a source file

Save this program as `total.re`.

```relang
fn total(price: Int, quantity: Int): Int = price * quantity;
total(quantity: 2, price: 21)
// Result: 42
```

```bash
"$bin" total.re
```

Check for `Result: 42` and exit code 0. For a build-time smoke test you can also use
`./gradlew :relang-runner:run --args="$PWD/total.re"`. Pass an absolute path because
the Gradle application task runs in the module directory.

## Try one expression

Run `"$bin"` without a file and enter `21 * 2` at the prompt. Use a file for
[checkpoint recovery](howto-suspend-resume.md).

## Inspect a program

Run `"$bin" --inspect --inspect.port 0 total.re` and open the printed URL in Chrome
DevTools. The inspector waits for a debugger. Step over the function call and inspect
the local bindings. To run without waiting, omit both options.

See the [CLI reference](reference-cli.md) or [native build instructions](reference-native-builds.md).
