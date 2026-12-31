# Save and resume a checkpoint

Save the [shipping example](tutorial-execution-control.md) as `order.re`
at the repository root. Use a shell that accepts nonzero exit codes and
Python 3 for the example scheduler. Start with unused names for `run.json`,
its siblings `.inbox`, `.blobs` and `.lock`, and the files `start.trace` and
`event.json`.

## Start a new execution

Use a test clock starting at 1000 UTC milliseconds. Pass the Start event
as one quoted argument. Capture the [trace](reference-cli.md#tracing-a-saved-execution)
from standard error to find the timer registration.

```bash
./gradlew :relang-runner:installDist
bin=./relang-runner/build/install/relang-core/bin/relang-core
"$bin" order.re --trace --state-out run.json \
  --input '{"executionId":"order-1","eventId":"start","timestamp":1000,"type":"Start"}' 2>start.trace
echo "$?"
cat start.trace
```

Look for `State saved to: run.json` and exit code 75. The trace shows one
`RegisterTimer` command. Its `deadline` is 2000, one second after Start.
Keep `run.json`, `run.json.inbox` and the directory `run.json.blobs` together.
Leave `run.json.lock` in place so processes lock the same file. Use the same
runtime build, source and host bindings for the next event.

## Check the saved timer

```bash
"$bin" --inspect-state run.json
```

The [summary](reference-cli.md#inspecting-a-checkpoint) shows `Suspended`
with a `Wait` blocker. Match the timer's `operationId` in `outstanding`
to the command in the start trace. Repeat the command. The timer stays
pending at revision 1 even after its deadline. Using `--state-in` without
an event gives an error.

## Continue in another process

Act as the scheduler. Advance the test clock to the deadline and create
one event with a new ID. Keep the original execution ID. For this single
timer, the firing time and the event time are the same.

```bash
python3 - <<'PY' >event.json
import json
with open("start.trace") as trace:
    record, = (json.loads(line) for line in trace if line.startswith("{"))
timer, = record["commands"]
assert record["phase"] == "commit" and timer["kind"] == "RegisterTimer"
print(json.dumps({
    "executionId": "order-1", "eventId": "fire-1", "type": "TimerFired",
    "operationId": timer["operationId"], "firedAt": timer["deadline"],
    "timestamp": timer["deadline"]
}))
PY
cat event.json
"$bin" order.re --trace --state-in run.json --state-out run.json --event event.json
echo "$?"
"$bin" --inspect-state run.json
```

Expect `Result: 42` and exit code 0. Check that the second trace names the
same timer and the summary shows `Completed` at revision 2 with the timer
in `history`. You can also pass the JSON inline with `--event "$(cat event.json)"`.
[Retry the same event](reference-recovery.md#retrying-a-cli-event) to verify
that the revision stays at 2.

This example reads a single trace record from a known program. In a real
scheduler, track committed registrations durably. A crash can leave gaps
in a trace, and ordinary diagnostics can also appear on standard error.
Deliver each firing separately with the observed time, even if several
timers are due.

## Change the encoding

For a new execution, use a fresh path such as `run.pb`, choose a new
execution ID in both inputs and add `--state-format protobuf` when starting,
inspecting and resuming. The [event envelopes](reference-cli.md#managed-events)
still use JSON. Renaming a file does not convert it. See [state formats](reference-state-format.md)
for compatibility checks.
