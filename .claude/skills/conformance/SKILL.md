---
name: conformance
description: Create or extend shared executable ReLang scenarios that compare observable language behavior across execution modes.
---

# Build shared conformance cases

Locate the existing corpus and adapters. For a new corpus use `conformance/<feature>/<case>/` with source and machine-readable inputs and expectations. Reuse repository serializers and test infrastructure. When introducing a format, document it and implement a loader that rejects malformed cases, unknown steps and empty discovery.

- Give each case a stable ID. Derive expected results from approved semantics or the current baseline. Resolve disagreements before updating expectations.
- Include success, syntax and type failures, boundary cases and combinations with older constructs. Capture the phase, diagnostic category and source range for errors.
- For durable cases specify initial inputs, expected suspension, commands and correlation IDs, named snapshot and restore steps, individual events and terminal result. Use deterministic clocks and controlled effects.
- Run the case through applicable JVM adapters. Use the same cases for the native library, native interpreter, standalone executable and external runner when running `$native`. Reuse relevant diagnostics and sources in LSP, editor tests and docs. Compare each adapter to independent expectations.
- Normalize only incidental differences such as temporary paths. Preserve order, identity relationships, value types and effect counts. Compare snapshots by restored behavior unless byte stability is contractual.

Show a failing case before fixing a defect where feasible. Report per-adapter case counts, mismatches and unsupported cases. Ensure failures identify the case, mode and first divergent step.
