# 012 — Ordered product snapshots

**2026-12-29 · Accepted by delegation for 015 subject to recovery verification.**

Apply [v0.1 §§4.2, 4.4, 4.5 and 9.1 at 3195b86](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#44-products-and-unions)
and the [snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md).
Follow [08](../../specs/v0.1/contracts/08-snapshot-v1.md) and
[10](../../specs/v0.1/contracts/10-runtime-compatibility.md) on the
development line. Preserve the journal and resource rules in [010](010-panic-record.md).
This decision implements the pinned grouping rules without changing the specification.

## Representation and admission

A flat sequence loses the distinction between `((1 & 2) & 3)` and
`(1 & (2 & 3))`. Keep LocalValue.product_value at field 13 and the
existing JSON product tag. Require exactly two ordered children at every
product node, including nested operands, signals, results and replies.
Preserve repeated components, references and explicit absence. Typed
destinations validate the declared shape. A list remains a list.
Reject malformed arity rather than guessing the grouping.

Fold longer source products to the left. Keep explicit grouping. Legacy
composites keep their original direct child IDs and delivery order.
Fold the published handle projection and successful join values to the
left, preserving any product already carried by a child. For a join of n
direct children, reserve two protobuf levels for each pair above a leaf.
The first two leaves sit under n − 1 pairs, the last under one. Propagate
the maximum required reserve through shared descendants. Do not publish
work from a checkpoint that cannot be read back.

## Compatibility and rollback

Use worker snapshot 4, ReLang-step/8/truffle-25.6.5.1, reference runner
snapshotFormat 5 and ReLang-runner/6. Keep the existing StepState fields
and pin exact module bytes. In /8 write one declaration table after
the resume points and before numeric requirements. Include records and
sealed variants reachable through saved slot types. Use the existing
binding descriptor layout with a count, sorted UTF name, kind and parent
(empty when absent), field count and sorted UTF field names with recursive
types. For binary constant tag 4, append two booleans after the optional
location for AND and OR only. They indicate whether to flatten the left
and right operands respectively. Only flatten a known projection of the
same operator. For AND this requires a contiguous chain. A named or
parenthesized join retains its ID and grouped result. OR keeps its
existing projection rules pending 035.
A product type has two component types. This permits checking saved
fields without repeating the table per slot. Keep ReLang-host/1, ReLang-managed-inbox/2,
ABI 2 and RLS2. Both native entry points already transport recursive
values. No new union tag, frame operation or ownership rule is required.
Reject incompatible artifacts, snapshots, stores and identities before
effects. Require the exact build and separate stores and catalogs. Rebuild
the development fixtures. Roll back by restoring the matching build and
its own untouched store. Do not reinterpret a flattened record.

## Verification gate

Before merge record concrete [015 evidence](../versions/015-type-algebra/verification.md)
for rejection of unsupported older and newer format tags, malformed
products, both nested shapes, fresh-process restoration in both worker
codecs, step reload, interrupted commits and a managed three-child join.
Exercise the JVM and native entry points and the installed SDK. Under
the pre-release policy use incompatible fixtures on the current build.
The tentative allocations in the map proposal for 021 must be rechecked
after 020.
