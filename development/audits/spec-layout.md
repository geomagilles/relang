# v0.1 layout comparison

The specification tree at the previous planning target `1a2bbc0` matches the PR base
`b5d5261`. The new target is `2f7998c`. Completed increments and prior audits retain
their original evidence. No delivery status changes.

## What was checked

- Of 31 v0.1 files outside the old plan, 28 are byte-identical. Only link destinations
  changed in the guide, design decisions and review. The canonical draft, grammar
  and failure model are unchanged.
- All 13 governance files retain their text, including draft status and historical labels.
  Compare Markdown after removing link destinations and retaining fragments.
  The CSV is byte-identical, including all 16 IDs and statuses. The 55 recovery rows
  retain their order and content.
- Contracts 01, 08 and 10 and policy 05 moved to [contracts](../../specs/v0.1/contracts/).
  The matrix and recovery material moved to [conformance](../../specs/v0.1/conformance/).
  Diagnostic guidance 06–07 and ADR 09 moved to [decisions](../decisions/).
  The review template, sprint deltas and bytecode migration moved to [history](../history/).
- ADR 15.1 relies on [S11](../../specs/v0.1/conformance/S11-diagnostics-devexp.md). Its protected diagnostic checks
  remain available. Historical sprint scheduling has no authority over the roadmap.

## Retired records

The [former plan](https://github.com/geomagilles/relang/tree/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/Plan)
assigned implementation work. Its own precedence rule defers to the canonical draft
and failure model. S1–S10 and the ticket exports retire with that schedule, including
superseded numeric promotion examples. Their delivery estimates and process gates
are outside the language contract. The previous index classified the entire
exploratory folder as non-normative. Six drafts moved to [proposals](../../proposals/v0.2/).
The old index, duplicate functions proposal and TODO list remain available in Git.

This checks preservation of the specified behavior. It makes no claim about implementation coverage.
