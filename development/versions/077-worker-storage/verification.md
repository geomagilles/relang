# 077 — Verification

## 2027-01-01 UTC — Focused and fast verification

Implementation `58b2c05136bc8ad80aad49b9fe873324c4b94a40` from `b0f094233d9cbb4995f337f2e3b10519b270295b`.
The [pinned scope](README.md) matches the target specification tree.

The first WorkerStoreTest compilation reproduced missing storage APIs.
A shared suite exercises SQLite JDBC 3.54.1.0 and PostgreSQL 17 in Docker
with JDBC 42.7.13. It covers concurrent startup, version 0 and 2 refusal,
competing revisions, immutable code, corrupt checkpoints, conflicting
receipts, ordered publication intents, rollback, and fresh JVM crashes
on each side of commit. The recovered right operand completes the saved
sum with 42. Identical replay leaves the revision unchanged.

Independent review led to Unicode identifier validation, revision-bounded
reads across writers, a valid replacement module test and explicit pool
requirements. The new history call initially failed compilation and the
revised tests passed. See the [database guide](../../../relang-docs/topics/reference-worker.md#storing-a-step-in-sqlite-or-postgresql)
and [RFC 028](../../decisions/028-worker-storage.md). Applied Lemline's
caller-owned transaction pattern independently of its workflow payloads.
This host-only addition uses the existing byte count example and changes
no grammar, diagnostics, editor behavior, managed file format or native ABI.

Ran `./gradlew --no-daemon --continue :relang-worker:test verifyExecutionGraph`
and `./gradlew --no-daemon --continue verifyFast` on macOS arm64 with the Java 21
toolchain, Node 24 and Python 3.13. Aggregate checks used an isolated copy
of indexed inputs excluding unrelated untracked delivery examples.
15 worker tests passed, including 12 SQLite and PostgreSQL cases, with 275 JVM conformance cases.
All five independent review perspectives cleared. Skill, roadmap,
automation and specification checks passed. Claude review and full
verification pending.

## Native qualification

077 UNVERIFIED through 088. Run verifyNative on the combined reviewed
candidate to compare Core interpreter and compiled step recovery,
the managed runner, shared library and Python hosts. The worker module
targets the JVM.
