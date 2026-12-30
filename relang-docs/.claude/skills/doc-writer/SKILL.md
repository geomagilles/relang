---
name: doc-writer
description: Write technical documentation for ReLang, a durable execution programming language. Use when creating or editing documentation topics, writing tutorials, how-to guides, reference docs, or explanations about ReLang's awaitable types, coordination operators, checkpoints, or resumability features.
---

# Writing ReLang Documentation

Write world-class technical documentation for ReLang following the Diataxis methodology.

## Quick Reference

| Category | Prefix | Purpose | Tone |
|----------|--------|---------|------|
| Tutorial | `tutorial-` | Teach by doing | Encouraging, step-by-step |
| How-to | `howto-` | Solve specific tasks | Direct, practical |
| Reference | `reference-` | Complete technical details | Precise, structured |
| Explanation | `explanation-` | Build understanding | Conceptual, discursive |

See [DIATAXIS.md](DIATAXIS.md) for detailed guidance on each category.

## Language Specification

Follow `relang-docs/AGENTS.md` and the canonical documents linked from `specs/v0.1/README.md`.
Use explicit `await`, coordinate timeouts with `task or timer(d)`, and distinguish the target
language from runtime-specific checkpoint behavior. Core v0.1 has no retry construct.
Treat older examples in local templates and concept notes as historical material.
Use templates for structure only. Verify each example against the current implementation.
For worker examples, use a real timer, provider request or signal and specify
the expected event count as described in [the example harness](../../../README.md#check-the-examples).

## Language Guide

For language changes follow the [chapter and review criteria](../../../AGENTS.md#language-guide).
Read the current guide and plan before choosing where to expand it. Apply these criteria
over the generic API template and category examples. Check related chapters and host references.

## Workflow

Copy this checklist when writing documentation:

```
Documentation Progress:
- [ ] Step 1: Identify category and create file
- [ ] Step 2: Read relevant spec sections
- [ ] Step 3: Draft content using template
- [ ] Step 4: Verify technical accuracy against spec
- [ ] Step 5: Add to rl.tree
- [ ] Step 6: Cross-link related topics
```

### Step 1: Identify category and create file

Determine which Diataxis category fits:
- **Learning a concept?** → Tutorial
- **Accomplishing a task?** → How-to guide
- **Looking up details?** → Reference
- **Understanding why?** → Explanation

From `relang-docs/`, update existing topics or create a chapter for a new concept. Choose one of these examples.
```bash
touch topics/tutorial-new-topic.md
touch topics/howto-new-task.md
touch topics/reference-new-feature.md
touch topics/explanation-new-concept.md
```

### Step 2: Read relevant spec sections

Read the applicable canonical sections and design decisions. Check the following.
- Exact syntax and semantics
- Edge cases and constraints
- Design rationale (for explanations)

### Step 3: Draft content using template

Use the appropriate template for your category:
- [TEMPLATE-TUTORIAL.md](TEMPLATE-TUTORIAL.md) — Learning-oriented, step-by-step
- [TEMPLATE-HOWTO.md](TEMPLATE-HOWTO.md) — Task-oriented, practical
- [TEMPLATE-REFERENCE.md](TEMPLATE-REFERENCE.md) — Technical details, structured
- [TEMPLATE-EXPLANATION.md](TEMPLATE-EXPLANATION.md) — Conceptual, discursive

### Step 4: Verify technical accuracy

Cross-check all:
- Signatures and availability match the current build. Flag target discrepancies
- Behavior descriptions are accurate
- Every ReLang example passes the [mandatory example checks](../../../../.claude/skills/docs/SKILL.md#mandatory-relang-example-checks)
- Terminology is consistent

### Step 5: Add to rl.tree

Edit `rl.tree` to include the new topic under the correct category:

```xml
<toc-element toc-title="How-to Guides">
    <toc-element topic="howto-existing.md"/>
    <toc-element topic="howto-new-task.md"/>  <!-- Add here -->
</toc-element>
```

### Step 6: Cross-link related topics

Add "See Also" section linking to:
- Related tutorials (for how-to guides)
- Detailed reference (for tutorials)
- Conceptual explanation (for reference)

## Writing Standards

### Code Examples

Give every program, including each tutorial step and negative example, an independent
script (`.re`) or entry module (`.relang`) under `relang-docs/examples/`. Include each
source file on its own line in the topic. Replace template paths with real files.
Never copy a program into Markdown or rely on state from a previous example.

```xml
<code-block lang="text" src="../examples/operations/due-timer.re"/>
```

Parse, type-check and execute each positive example. Assert the result or event trace
shown in the file. Only a deliberate error demonstration may fail. Explain the cause
and correction and verify the exact expected diagnostic code. Follow the
[example conventions](../../../README.md#check-the-examples) for dependencies and host events.

### Terminology

Use consistent terms throughout:

| Correct | Avoid |
|---------|-------|
| awaitable | task, future, promise |
| coordinate | combine, join, merge |
| resolve | complete, finish |
| fail-fast | early termination |
| fail-last | all-or-nothing |

### Voice and Tone

- **Tutorials**: "Let's create...", "You'll learn..."
- **How-to**: "To achieve X, do Y", imperative mood
- **Reference**: Third person, declarative
- **Explanation**: "This works because...", exploratory

## Validation Checklist

Before finalizing any topic:

```
Quality Check:
- [ ] Technical accuracy verified against current behavior and applicable contracts
- [ ] Check independent sources, displayed outcomes and deliberate diagnostics.
- [ ] Run ./gradlew :relang-docs:build from the repository root. Review coverage separately.
- [ ] Consistent terminology used
- [ ] Appropriate for Diataxis category
- [ ] Cross-links to related topics included
- [ ] Added to rl.tree
```
