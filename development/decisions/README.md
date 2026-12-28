# Implementation decisions

- [001 — Typed function and signal compatibility](001-typed-function-and-signal-compatibility.md) (proposed)

Use a numbered `NNN-slug.md` for a consequential implementation decision. Record the date, status,
affected increments, constraints, alternatives, decision, consequences and verification or rollback
strategy. Link superseded decisions. Keep proposals clearly marked until accepted.

Reference the governing specification by revision and section. Record discrepancies as open questions.
An implementation decision does not change the target language.

## Snapshot and runtime compatibility RFCs

Draft new RFCs and proposed amendments to governance documents 08 and 10 here as numbered decisions.
Link the affected contract and revision, the implementation increment and the
[snapshot policy](../../specs/v0.1/Plan/Governance/05-snapshot-rfc-policy.md). Describe the exact
schema or invariant change, migration, fallback or explicit rejection, rollout and rollback.
Include concrete passing backward, forward and crash recovery tests and link the reviewed RFC in
the implementation PR. A draft cannot satisfy the policy's pre-merge review requirement.

Maintainers update canonical governance files in a separate specification PR on explicit request.
Link that work when a runtime tag or contract changes. Keep implementation-facing READMEs accurate
for the delivered revision and flag discrepancies while the canonical update is pending.
