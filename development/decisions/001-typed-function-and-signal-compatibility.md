# 001 — Typed function and signal compatibility

**2026-12-28 · Accepted by the maintainer · [Increment 005](../versions/005-function-contracts/README.md)**

The [pinned specification](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#51-named-functions)
requires explicit conversions at typed boundaries and preserves supplied
argument order across suspension. Release 004 accepts some integer values for
Float slots and rejects required parameters following a default. In the worker,
accepting a Long for a Float signal field can leave an integer value in a saved
record and change arithmetic after restoration.

## Accepted contract

Check numeric types before accepting source and at managed signal admission.
Admit the existing integer tag for an Int field and the existing binary64 tag
for a Float field. Return an error before enqueuing a mismatch. Preserve the
stored type and value of each accepted field through both worker codecs.

A legacy host reply with a dynamic type must match its typed destination
before it enters a binding, argument, field, or return, or a dependent expression
can emit a command. Numeric values keep their original tags. The
step API reports an error without returning a new state when a resumed binding
rejects the value. If the rejected event was the reply for the current wait,
the host can submit the correct result from the prior state. The generic step
protocol can record an early reply before execution reaches a typed use. A
stored early reply remains immutable and is checked when consumed. Hosts that
submit early replies own validation against their action contract.

A binding inferred from an empty list keeps its unknown element type through
reassignment. An annotated binding, argument, field or return checks the
current list at runtime. Add an annotation to the original binding when the
element type should be checked on every assignment or used for overload
selection.

Lower a declared default with one omission flag. Store arguments in parameter
order and flags in default declaration order, after the arguments. Earlier
builds could only emit defaults in contiguous suffixes. The slot and flag order
for those functions stays the same. The serialized field set, value tags and
codec versions stay the same.

New compiled modules can contain the `CHECK_BINDING` operator and a type
descriptor in the existing string constant encoding. Deploy them with their
matching runtime. An earlier loader cannot decode the operator name and
rejects the module before executing it. This restriction is separate from the
snapshot codec version.

## Compatibility, rollout and rollback

Existing recovery pins continue to select the original source, exact runtime
build and binding version. Keep those artifacts installed or archived for active
executions and pending operations. Refuse states from a different build under
the existing identity checks. Recompiling source with an added conversion
creates a new build for new executions. Keep its artifacts if rollout is rolled
back, and direct new executions back to the previous build.

## Verification for review

- Run the existing recovery and archive tests for matching and mismatched builds.
- Restore a checkpoint between supplied arguments and between defaults in an
  independent process. Compare argument order, saved values and effect counts.
- Reject Long input for Float and Double input for Int before queue mutation,
  then accept a matching payload. Restore with JSON and Protobuf and verify the
  field values, tags and floating-point quotient.
- Drive the step library and the reference runner one event at a time and verify
  that a converted Float survives a later suspension. Reject a Float reply at
  a resumed `Int | Failure` binding, then resubmit a valid result from the prior state.

The [verification record](../versions/005-function-contracts/verification.md) documents passing recovery, compatibility and rollback checks.
