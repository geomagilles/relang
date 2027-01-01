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

## 2027-01-01 UTC — PR #123 review

077 includes a durable inbox before start. Added admission, conflicting
redelivery refusal and ordered consumption in the checkpoint transaction.
RFC 028 assigns integration of the distinct first emission time to 083.
Set deferred follow-up transactions for SQLite before commit or rollback,
restoring the configured mode afterward. Bound both IDs to 1024 UTF-8 bytes.
Focused tests and verifyFast passed with 18 worker tests and 275 JVM cases.
Independent rechecks cleared after correcting the receipt time guidance.

## 2027-01-01 UTC — PR #123 review

Added explicit permanent rejection with identity retention and a priority
lane for trusted controls after committed start. Both database tests
cover rejected starts, retained replies and clearing InvalidPolicy.
ResourceLimit requires a profile migration so the control test uses
InvalidPolicy. Independent review caught pre-start control overtaking,
reproduced on both engines and fixed under the owner lock. Focused
tests, independent rechecks and verifyFast passed with 20 worker tests.

## 2027-01-01 UTC — Standard verification

Claude cleared `d4be9573a3e49c77cb573cb194c0790a2ec2c990`. Ran
`./gradlew --no-daemon --continue verifyAll` on that revision in the
environment above. All required checks passed including 275 JVM cases,
packaged editors and Writerside. Optional Kotlin configuration and searchable
options tasks skipped. TextMate and native default tests have no sources.
Dedicated tokenization checks passed. Native execution remains deferred
to 088. Only development records changed afterward.

Review batches passed fast verification on inputs committed in
4179d394 and d4be9573 respectively. Final results include 20 worker tests,
43 IntelliJ tests and 181 Writerside inspections. RFC 028 adds database
storage independently of the managed file journal under RFC 008 and 009.
The host owns durable first emission until 083. No broker support claimed.
