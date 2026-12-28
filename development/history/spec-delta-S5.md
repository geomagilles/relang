# Phase 4 review of S5

2026-12-26 · ReLang runtime

[Coverage](../../specs/v0.1/conformance/conformance-matrix-v0.1.csv) includes durable creation, chained waits,
stale writer rejection, aliases and interrupted predicates in both interpreters.
The local store requires advisory locks, atomic rename and file and directory sync.
It assumes a single authoritative path for each execution. It does not fence copies
of a file on different hosts. Keep distributed storage outside rollout until S7.
Use the [snapshot RFC](../../specs/v0.1/contracts/08-snapshot-v1.md) for build routing and rollback.

The grammar supports list traversal for the three golden predicates. The remainder
of the collection library is outside this review. A host must use the managed worker
to commit creation and reads. Direct polyglot evaluation remains available for
in-memory use and caller-managed snapshots.
