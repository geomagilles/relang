# How recovery works

A process can stop between issuing a request and receiving its reply. Recovery has
two parts. The interpreter remembers what the program was computing. The host tracks
what happened outside the process.

## Where the program stopped

At an explicit `checkpoint;` or a blocked `await`, the interpreter can yield a
continuation. Each saved frame identifies its suspension site and live local values.
The [shipping tutorial](tutorial-execution-control.md) pauses in a function while a
caller holds the left operand of an addition.

After validating the snapshot, the runtime resumes the innermost frame first. Its
return value flows back into the caller. A manual checkpoint can continue immediately.
A blocked handle needs a resolution. The saved awaitable table lets subsequent reads
observe the recorded outcome.

## What happened outside the process

Suppose a provider processed a payment just before a worker crashed. Sending it
again may charge the customer twice. With `DurableWorker`, a recorded request intent
and a missing receipt leave an uncertain outcome. The host can confirm a verified result
or invalidate an attempt once the provider guarantees it had no effect and cannot
take effect later. The provider can use `Request.commandKey()` to recognize a
duplicate delivery across worker restarts. A new attempt of the same command
keeps that key. See
[runtime versioning and compatibility](explanation-runtime-versioning.md).

For the [step protocol](reference-state-format.md), the host stores new commands
and state together. It uses operation IDs to deduplicate external work and correlates
each completion with one command. A checkpoint alone cannot give a remote service
exactly-once behavior.
