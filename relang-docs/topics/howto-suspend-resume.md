# Save and resume a checkpoint

Save the [shipping example](tutorial-execution-control.md) as `order.re`. Work in a
directory where `run.json`, `run.json.inbox`, `run.json.blobs` and `run.json.lock` are all unused. Run each command separately in a shell
that accepts nonzero exit codes.

## Start a new execution

```bash
./gradlew :relang-runner:installDist
bin=./relang-runner/build/install/relang-core/bin/relang-core
"$bin" order.re --trace --state-out run.json
echo "$?"
```

Look for `State saved to: run.json` and exit code 75. Keep `run.json`,
`run.json.inbox` and the directory `run.json.blobs` together. The second file records events and commands. Leave the sibling `run.json.lock` file in place so processes lock the same file. Resume with
the same runtime build, source and host bindings. A plain Gradle `run` task treats 75 as a build failure.

## Check the saved timer

```bash
"$bin" --inspect-state run.json
```

The [summary](reference-cli.md#inspecting-a-checkpoint) shows `Suspended`
with a `Wait` blocker. Match the timer's `operationId` in `outstanding`
to the command in the start trace. Even when the timer is due, repeating
this command leaves the same revision in place.

## Continue in another process

Wait at least one second so that the timer is due when the worker restarts.

```bash
sleep 1
"$bin" order.re --trace --state-in run.json --state-out run.json
echo "$?"
```

Expect `Result: 42` and exit code 0. Inspect again to see `Completed`
and the timer in `history`. For a program
with more timers, repeat the resume command when each timer becomes due.

Compare the [trace records](reference-cli.md#tracing-a-saved-execution) on standard
error. The timer operation ID from the first process identifies the firing in
the second. Omit `--trace` on either invocation to skip tracing in that process.

If a program waits on an unresolved operation, the host must deliver the event first.
Repeatedly restarting a blocked program can leave it waiting indefinitely.

## Change the encoding

For a new execution, use a fresh path such as `run.pb` and add `--state-format protobuf`
when starting, inspecting and resuming. Renaming a file does not convert it. See [state formats](reference-state-format.md)
for compatibility checks.
