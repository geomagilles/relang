# RFC 027 — Replayable random draws

Accepted 2027-01-01 for [044](../versions/044-replay-random/README.md).

Under pinned §8.2 and execution §7, expose random() returning Float
in [0, 1). For position n starting at zero, hash the UTF-8 bytes of
the execution ID followed by n as eight big-endian bytes with SHA-256.
Interpret the first 53 bits as an unsigned integer and scale by 2^-53.
This is a deterministic sampling function. Never use it for secrets.

Persist the next position with live results in the same commit.
Restoring a value consumes no draw. Retry and panic discard speculative
advances. Each child starts at zero under its own ID. Keep the counter
separate from operation IDs. Reject a missing or negative counter,
a nonzero position before start and attempts to advance past Long.MAX_VALUE.

Use managed snapshot version 8 with mandatory random_counter in the
header and ReLang-step/19 with mandatory int64 StepState.random_counter
(field 20). Reject earlier and later versions. Restore matching code,
journal and checkpoints together. Drain older stores before upgrade.
Any change to this mapping requires a compatibility review. Keep
canonical references in a separate specification change.

## Wire checks

SnapshotHeader.random_counter is int64 field 22 with presence.
JSON header.randomCounter is a canonical nonnegative decimal string.
The raw step counter also requires presence at zero. Readers reject
overflow and malformed positions. An exhausted counter can be loaded
but cannot issue another draw. RandomTransitionTest covers both codecs.
EngineReplayTest, StepProgramTest and OrderedProductTest check version
refusal. GoldenRecoveryTest interrupts before terminal publication.
See [verification](../versions/044-replay-random/verification.md).
