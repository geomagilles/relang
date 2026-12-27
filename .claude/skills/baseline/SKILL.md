---
name: baseline
description: Establish or repair end-to-end functional consistency for the current ReLang language. Use when implementation and repository-wide remediation are requested.
---

# Establish the functional baseline

Read the root Definition of Done. Run the `compliance` workflow before editing and capture initial `verify full` results. Reuse existing records or create `development/language-inventory.md` and `development/compliance-matrix.md` for the audit outputs. Preserve historical evidence separately from current results.

- Freeze the scope around supported behavior and intended but partial or broken current constructs. Document disagreements with the target spec. Escalate consequential design choices while proceeding with independent repairs.
- Turn each discrepancy into a reproducible case using `conformance`. Fix shared semantics in core first and check `durability`. Preserve working syntax and existing test expectations unless evidence establishes a defect.
- Address missing host capabilities through `native` and `runner`. Implement the smallest usable embedding interface and reference runner for current effects. Keep future distributed execution outside this milestone.
- Apply `tooling` and `docs` to current behavior. Verify packaged artifacts, runnable examples and a real documentation build.
- Wire reproducible fast and full checks into the build and CI where missing. Include npm and actual host tests. Make missing required suites visible and fail full verification when they cannot run. Document prerequisites and commands for a clean checkout.

Rerun affected checks after each repair, then run `verify full`. Refresh the inventory and matrix with evidence. Report remaining blockers and leave the baseline open while required checks remain outstanding. Record milestone 000 in the inventory and any existing roadmap with the audited revision, evidence links and unresolved blockers. Reconcile applicable governance ReqIDs using the compliance rules. Close 000 only on full success. Stop at this milestone.
