# RFC 023 — Bind deterministic HTTP GET

Accepted 2026-12-31 for 039 after independent review and focused recovery checks. Follow [contract 05](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md)
and the matching-build policy in RFC 004.

Reuse the 037 intent, attempt and reconciliation formats. Reserve http.get, family http,
binding http-v1, String URL and nominal http.HttpResponse. Managed hosts pin
http-v1/http.get and http-v1/HttpResponse. The existing record, JSON and bytes
encodings carry headers and bodies. InvalidRequest, HttpStatus and InvalidResponse
are typed action errors. This expands accepted values without changing protobuf
fields, opcodes, snapshot versions or C signatures.

Validate policy and argument before dispatch. Invalid URLs settle locally.
Save the selected policy and deadline, require matching identities, and replay the
recorded result after restart. A lost reply remains uncertain until reconciled.
The local fixture never contacts a server. An untyped dispatch would lose
the response contract and allow a final 404 as success.

Deploy compiler, runtime, runner, SDK and host together. Reject unknown bindings
and incompatible artifacts in either direction. Drain active runs before upgrade
or rollback, keeping their original build and store together. No migration.

## Verification

See the [039 pin and contract sections](../versions/039-http-action/README.md)
and [verification](../versions/039-http-action/verification.md). StepHttpBindingTest
refuses both http-v0 and http-v2 for the same wait. HttpWorkerTest rejects
impossible confirmed replies even with a recomputed checksum. Its JSON and
protobuf runs preserve lost replies through restart. HttpScenario starts
another process for each event including duplicates. Keep the matching-build
gates of StepProgramTest and EngineReplayTest for both version directions.
The endpoint qualifies native consumers separately. Canonical edits to
contracts 08 and 10 remain separate maintainer work.
