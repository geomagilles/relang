# ReLang v0.1 review at 1a2bbc0

**2026-12-27** · [Revised plan](../../../ROADMAP.md) · [Earlier review](../README.md)
· [Target specification](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/README.md)

All 60 planned IDs remain. Start with [001](../../../versions/001-duration-minutes/README.md).
The three compensation and lifecycle questions still prevent a release. This planning
review leaves the delivered language and the baseline evidence unchanged.

Eight independent reviewers examined the same revised plan in three waves. They
covered normative and grammar coverage, dependency order, intermediate language
behavior, compiler feasibility, runtime and recovery, native and editor hosts, tests
and acceptance evidence, and increment size. Each worked from the pinned Git objects.
Three fresh reviewers then challenged the language, runtime and dependency corrections.
A fourth checked the resulting changes to early casts, parsing, typed fixtures, defaults
and join recovery. Reviewers distinguished existing implementations from proposed checks.

| Record | Purpose |
| --- | --- |
| [Findings](findings.md) | Defects, counterexamples and decisions |
| [Coverage](coverage.md) | Source inventory and owners of 67 decision scenarios and 55 recovery traces |
| [Dependencies](dependencies.md) | Before and after each increment and seven workflow simulations |
| [Verification](verification.md) | Scope, checks and limitations |
