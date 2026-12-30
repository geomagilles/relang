# 011 — Immutable map snapshots

**Initial design approved by the maintainer on 2026-12-29. Revised allocations accepted by delegation on 2026-12-30 after [JVM recovery checks](../versions/021-map-json/verification.md). Native qualification is scheduled in 025.**

Apply [v0.1 §§3.4, 4.3 and 5.1 at 3195b86](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#43-collections) and the [snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md). Amend [contract 08](../../specs/v0.1/contracts/08-snapshot-v1.md) and [contract 10](../../specs/v0.1/contracts/10-runtime-compatibility.md) on the map-capable line. Extend [007](007-arbitrary-integer-snapshots.md) and [010](010-panic-record.md). At c0ddd49, [012](012-ordered-products.md) already occupies worker 4, step 5, compiled format 8 and runner 6. LocalValue field 18 remains free.

## Version boundary

Use worker snapshot 5, step snapshot 6, ReLang-step/9/truffle-25.6.5.1 and ReLang-runner/7. Require step and managed ABI 3 and RLS3 framing. Preserve the existing API shapes, operation names, ownership rules, argument order, result reads, event and command identity. The new versions prevent clients without map support from treating a map as an absent or unknown value. Pin the exact build through the existing identity checks. Keep ReLang-host/1 and ReLang-managed-inbox/2 as the outer manifest and journal layouts do not change. Check versions and build identity before interpreting embedded values. Refuse mismatches on admission and recovery before any effect. Keep the two Gradle modules and one native library.

Use the current execution profile and event times. Store keys and values under the same numeric and snapshot accounting as other entries. Preserve a blocked input and the original event time. Report nonfinite JSON insertion with NONFINITE_JSON at the insertion expression under 010. Emit the shortest round-tripping decimal representation for finite Float values and normalize signed zeros.

## Value representation

Add LocalValue oneof map_value at field 18. MapValue has required key_kind field 1 (enum unspecified 0, STRING 1, INT 2), and repeated ordered Entry field 2. Each Entry has a required LocalValue key at 1 and a required LocalValue value at 2. Only plain string or canonical 007 integer keys matching key_kind are legal. Never use a protobuf map or stringify a key. An empty map retains its key kind. An absent value uses the explicit None representation. A missing entry has no row.

For worker JSON use a closed tagged object with __type equal to map, keyKind STRING or INT, and value an array of two-element arrays holding the encoded key and value. Use the same typed encodings as for frame values. Keep ordinary Json text distinct. Do not interpret dollar-prefixed names inside Json as integer tags.

Evaluate values in source order. Retain the evaluated prefix, pending key or value position, and receiver in a suspended expression. Preserve entry order on restore. Replacing a key preserves its position, adding a key appends it. Compare completed maps independent of order. Check raw fields before collecting entries. Reject duplicate decoded keys, malformed presence, wrong key types, unsupported values, unknown tags and noncanonical integers before effects. Apply magnitude, input and snapshot limits recursively, preserving local handle aliases and enforcing the separate host boundary.

## Review and evidence

Compare empty and populated maps across both codecs and each applicable host. Include integer 1 versus string "1", signed keys beyond 64 bits, duplicates 1 and 01, escaped dollar keys and nested stored None. Demonstrate that skipping an absent receiver skips the key even when it would panic, while a present empty map evaluates the key. Kill before and after the commit while computing a key, a value and put arguments. Check one request, stable identity, no extra sends and the same result as uninterrupted execution. Reject mismatched builds both ways before effects. Preserve the old checkpoint when validation fails. Roll back matching binaries and stores together. No upgrade path.
