# ReLang v0.1 roadmap audit

**2026-12-27** · [Original plan](https://github.com/geomagilles/relang/tree/726de8e9543c82443cf64220f3b7bc29e26ad90c/development)
· [Specification pin](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/README.md)
· [Revised roadmap](../../ROADMAP.md)

The original graph was acyclic. Its acceptance criteria still let incompatible changes
ship together. For example, 026 required rejecting failures that the current optional
unwrap would keep producing through 028. The revised plans retire that producer at
the codec change and make later propagation changes separately testable.

| Record | Purpose |
| --- | --- |
| [Findings](findings.md) | Reproducers, severity, remedies and unresolved decisions |
| [Coverage](coverage.md) | Source inventory and primary assignments for 62 decision examples and 55 recovery scenarios |
| [Dependency review](dependencies.md) | Before and after each of 60 increments, plus seven workflow simulations |
| [Verification](verification.md) | Checks, observations, review limits and preservation of the historical baseline |

## Review method

Eight independent reviewers examined the original plan against the same committed design.
Their assignments covered normative requirements, dependency order, language evolution,
compiler feasibility, durability and the runner, native and editor integrations, testing
and conformance, and increment granularity. Reviewers read the pinned Git objects directly.
The checkout used for the audit had an earlier specification tree. The implementation and
the separately pinned grammar test have different provenance.

Fresh reviewers challenged the language and runtime corrections, then rechecked sequencing,
host evidence, scenario assignments and the audit skill. The review separated reproduced
behavior from simulated workflows and proposed future tests.

## Result and limits

Keep the 60 stable IDs. The main changes concern the first step responsible for a behavior,
the order of upgrades and executable checks. The split between 048 and 049 lets one
dispatch limit work before shared groups. The split between 052 and 055 lets the first
correction demonstrate success, failure and recovery before adding multi-result handlers.

The next candidate remains [001](../../versions/001-duration-minutes/README.md).
The [three open design questions](findings.md#decisions-reserved-for-maintainers)
still prevent full release readiness. The scope restrictions proposed for earlier
increments must be checked before enabling those features. This audit makes no new
claim about language delivery. Future implementation evidence belongs in each increment.
