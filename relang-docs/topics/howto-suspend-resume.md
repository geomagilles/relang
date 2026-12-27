# Save and resume a checkpoint

Save the [shipping example](tutorial-execution-control.md) as `order.re`. Work in a
directory where `run.json` does not exist. Run each command separately in a shell
that accepts nonzero exit codes.

## Start a new execution

```bash
./gradlew :relang-core:installDist
bin=./relang-core/build/install/relang-core/bin/relang-core
"$bin" order.re --state-out run.json
echo "$?"
```

Look for `State saved to: run.json` and exit code 75. Keep this file and the exact
source. A plain Gradle `run` task treats 75 as a build failure.

## Continue in another process

```bash
"$bin" order.re --state-in run.json --state-out run.json
echo "$?"
```

Expect `Result: 42` and exit code 0. The file now records completion. For a program
with more manual checkpoints, repeat this second command after each pause.

If a program waits on an unresolved operation, the host must deliver the event first.
Repeatedly restarting a blocked program can leave it waiting indefinitely.

## Change the encoding

For a new execution, use a fresh path such as `run.pb` and add `--state-format protobuf`
to both commands. Renaming a file does not convert it. See [state formats](reference-state-format.md)
for compatibility checks.
