# Implementation roadmap

Target [v0.1](../specs/v0.1/README.md). Increment 000 is complete. Its [scope](versions/000-baseline/README.md) pins the assessed revision.
No feature increment has been selected. Use the [verified inventory](LANGUAGE.md) and
[target gaps](COMPLIANCE.md#target-coverage) when planning the sequence.

| ID | Increment | Requires | Status | Plan | Evidence |
| --- | --- | --- | --- | --- | --- |
| 000 | [Functional baseline](versions/000-baseline/README.md) | None | Done | [Checklist](versions/000-baseline/plan.md) | [Full verification](versions/000-baseline/verification.md) |

## Selection rules

- Reserve 000 for the baseline. Assign subsequent increments permanent, zero-padded numeric IDs.
  Reorder rows without renumbering. Link planned entries to their scope as soon as the plan exists.
- Use **Not started**, **In progress**, **Blocked** or **Done**. Record blockers and their resolution
  in the increment plan. Planning alone leaves the status unchanged.
- Until 000 passes the [Definition of Done](../AGENTS.md#definition-of-done), report it as the prerequisite
  for both named and automatic feature implementation. Planning and analysis remain available.
  Never start it implicitly. Then resume an active eligible increment before selecting the first
  unblocked unfinished row whose dependencies have verified completion.
- Check for missing dependencies, cycles, stale evidence and later regressions. If no entry qualifies,
  explain why. An empty queue does not prove complete specification coverage.
- Record external requirement or ticket IDs as references. All progress updates belong in this directory.
