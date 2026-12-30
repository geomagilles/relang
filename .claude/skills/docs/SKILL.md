---
name: docs
description: Synchronize ReLang user documentation and runnable examples with implemented behavior. Validate Markdown guides read-only or reorganize them on explicit request.
---
> For published ReLang examples, follow the [mandatory file and execution checks](references/relang-examples.md).
> Extract snippets only to check a display against its tested source or to validate existing prose
> during a read-only audit. Every published program needs its own independent source file.

# Update ReLang documentation

Keep `specs/` read-only and follow [repository protections](../../../AGENTS.md#specification-protection).

- For language changes and corrections, use [feature synchronization](#feature-synchronization).
- For `$docs validate a guide`, use [read-only validation](#validate-a-guide).
- Only for explicit restructuring, follow the [reorganization procedure](references/reorganization.md).

## Validate a guide

Set `guide_dir` to the requested Markdown directory. From the repository root run
`python3 -B .claude/skills/docs/scripts/check_guide.py "$guide_dir"`.
The [checker](scripts/check_guide.py) requires a README and enforces 100 lines
per README and 200 per other Markdown file. Check links and anchors separately.
Report results and locations in chat. Leave files unchanged.

## Feature synchronization

For each increment, include the edits in its own PR. Start with the changed
behavior, relevant tests and `development/LANGUAGE.md`. Read
[documentation instructions](../../../relang-docs/AGENTS.md) and
[doc-writer](../../../relang-docs/.claude/skills/doc-writer/SKILL.md) before editing Writerside topics.

1. Trace the old syntax, example or diagnostic across reference topics, tutorials,
   CLI help, READMEs and examples. Update each affected occurrence in place.
   Label future syntax and omit pre-release migration guides unless requested.
2. Ground each claim in a current test or observed example. Missing inventory or
   compliance rows mean unassessed. Flag conflicts with the pinned contract for
   the implementation owner and avoid promising unverified behavior.
3. Keep complete examples in the executable corpus or run extracted snippets with
   their stated setup. Compare values, output and diagnostic ranges with the text.
   Check links and anchors after edits.
4. For feature work, consume the Writerside result from `$verify full`.
   Keep it pending until the real build passes. For standalone synchronization,
   request the scoped Writerside check from `$verify`. Reject placeholder tasks.

Return changed pages, example commands and outcomes, link and build results,
and remaining gaps. Explain any inapplicable updates. If review changes behavior,
recheck the affected examples and pages before handing back the revision.
