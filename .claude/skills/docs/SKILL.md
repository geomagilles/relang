---
name: docs
description: Synchronize ReLang user documentation and runnable examples with implemented behavior. Reorganize Markdown developer guides only on explicit request.
---

# Update ReLang documentation

Use feature synchronization for language changes and corrections. For an explicit
request to restructure developer guides, follow the [reorganization procedure](references/reorganization.md).
Keep `specs/` read-only and follow [repository protections](../../../AGENTS.md#specification-protection).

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
4. Build with Writerside. During feature work, use the real build in that
   increment's full verification. Report it as pending until the build succeeds.
   A placeholder task cannot establish success.

Return changed pages, example commands and outcomes, link and build results,
and remaining gaps. Explain any inapplicable updates. If review changes behavior,
recheck the affected examples and pages before handing back the revision.
