---
name: docs
description: Synchronize ReLang documentation and executable examples with implemented features, or reorganize developer guides.
---

# Docs Command

## Mandatory ReLang example checks

Apply these rules in both modes to every ReLang example, including short programs,
tutorial steps and deliberate errors. Names, signatures and syntax notation may appear
in prose. Describe future behavior in prose until the current implementation supports it.

1. Give each example its own complete `.re` script or `.relang` entry module. It must
   run independently of earlier examples, hidden declarations and shared execution state.
   For an import example, include every dependency as a separate file alongside the entry
   under one source root. Document the entry, arguments and any required host events.
2. Publish the exact tested source. In Writerside, include files from `relang-docs/examples/`
   using the [file conventions](../../../relang-docs/README.md#check-the-examples).
   For repository READMEs and `SCRIPTING.md`, [regenerate linked displays](../../../relang-docs/README.md#publish-an-example-in-a-repository-guide)
   with `./gradlew :relang-docs:syncGuideExamples`. Elsewhere link to the tested file or
   generate the display from it. Never maintain a
   hand-copied program or extract an inline snippet for testing.
3. Check each positive example with the current ReLang parser and type checker, then
   execute it in a fresh context. Assert the displayed result against the expectation
   in the file. For suspending programs verify the documented events, resumes and final
   outcome. Check that the explanation agrees with the observed behavior.
4. Allow invalid syntax or semantics only when teaching that specific error. Explain
   the cause and correction. Record the expected diagnostic in the file (`// Error: RL…`
   with the actual code) and assert the first diagnostic matches. An earlier unrelated
   error, unexpected success or different diagnostic fails the example. Test a corrected
   program separately if shown.
5. Register every file with the applicable automated checks. Run
   `./gradlew :relang-docs:checkExamples` and, for Writerside, `./gradlew :relang-docs:build`
   from the repository root. Verify the rendered source and links. If a case is outside
   the harness, add a focused test. Report any skipped or failing check and leave
   verification open until it passes.

## Feature synchronization

For language changes and documentation corrections, use this mode alone. Read `relang-docs/AGENTS.md`
and the nested `doc-writer` skill before editing Writerside topics. Trace current behavior to tests and
`development/LANGUAGE.md`. If a behavior lacks inventory or compliance rows, cite a current test
or run the example and report its observed result. A missing row means unassessed.
Treat `specs/` as strictly read-only. Update affected reference topics, tutorials, CLI help examples and READMEs.
Document current usage directly. Omit pre-release upgrade guides unless requested.
Apply the [Language Guide criteria](../../../relang-docs/AGENTS.md#language-guide).
Check each changed rule against a specific section and its examples. In a read-only audit report
accuracy, coverage and navigation separately. List omitted concepts even when every example passes.

## Developer guide reorganization

The remaining instructions apply only to requested reorganization of Markdown developer guides.

Reorganize the documentation for the topic or directory requested by the user.

Example topics:

- "resumability system and checkpoint execution"
- "Truffle Bytecode DSL operations and resume points"
- "parser pipeline and ANTLR grammar"
- "the entire docs/ directory"

## Objectives

1. **AI Token Efficiency**: No document should exceed 200 lines (target 100-150)
2. **Single Responsibility**: Each file covers ONE focused topic
3. **Self-Contained Guides**: Minimal cross-references, readable standalone
4. **Clear Separation**: Concepts (why) vs Implementation (how)
5. **Strong Index**: README.md for navigation

For interpreter changes, check [Adding a language operation](../../../relang-core/README.md#adding-a-language-operation).

## Documentation Structure

ReLang uses a flat documentation structure:

```
docs/
├── README.md                    # Index + quick reference
├── architecture.md              # High-level system design
├── bytecode.md                     # Bytecode compilation and execution
├── parser.md                    # ANTLR grammar and parsing
├── resumability.md              # Checkpoint/resume system
├── types.md                     # Type checking and runtime values
└── extending.md                 # Adding new language features
```

**Key principles**:

- **Flat structure**: No nested folders within docs
- **Naming convention**: lowercase with hyphens
- Each doc has a **clear single purpose**
- **README.md** serves as the index with quick reference tables

## Document Guidelines

### README.md (Index)

````markdown
# ReLang Documentation

ReLang is a custom programming language built on GraalVM's Truffle framework with support for resumable execution via checkpoints.

## Documentation Index

| Document | Description | When to Read |
|----------|-------------|--------------|
| [architecture.md](architecture.md) | System overview | Understanding the big picture |
| [bytecode.md](bytecode.md) | Bytecode compilation and execution | Adding operations |
| [resumability.md](resumability.md) | Checkpoint system | Understanding suspend/resume |

## Quick Reference

### Key Classes

| Class | Location | Purpose |
|-------|----------|---------|
| `ReLang` | `com.relang/` | Language entry point |
| `ReLangContext` | `com.relang/` | Per-context state |
| `DurableRoot` | `com.relang.bytecode/` | Bytecode operations |
| `BytecodeProgram` | `com.relang.bytecode/` | Calls, capture and resume |
| `ResumableState` | `com.relang.nodes/` | Checkpoint state container |

### Common Tasks

| Task | Documentation |
|------|---------------|
| Add new operator | [bytecode.md](bytecode.md#operators) |
| Add checkpoint support | [resumability.md](resumability.md) |

## Commands

```bash
./gradlew build
./gradlew test
./gradlew generateGrammarSource
```
````

**Target**: 50-80 lines, **max 100 lines**

### Topic Document

```markdown
# ReLang - {Topic}

This document covers {topic} for the ReLang language.

## Overview

[Brief overview paragraph]

## Key Files

| File | Purpose |
|------|---------|
| `path/File.java` | Brief purpose |

---

## Main Content

[Organized with ## headers for major sections]

---

## Best Practices / Common Patterns

[If applicable]

---

## Troubleshooting

[If applicable - common issues table]

| Issue | Check |
|-------|-------|
| Problem | Solution |
```

**Target**: 80-150 lines, **max 200 lines**

## Specific Instructions

### Step 1 — Audit

Inspect the requested directory and its index. Scope paths to that directory. Use the validation
command below to identify missing or oversized files before editing.

### Step 2 — Create a document

Create only the guides needed for the requested split. Preserve existing links and filenames where possible.

### Step 3: Move Content

**For splits (1 file -> many files)**:

- Create new files with focused content
- Add comment at top: `<!-- Split from: {original-file}.md -->`
- Update README.md index

### Step 4: Update README.md Index

After adding/moving docs:

- Add entry to Documentation Index table
- Add relevant entries to Quick Reference
- Add to Common Tasks if applicable

### Step 5 — Validate

Set `guide_dir` to the requested directory. Check links and run this check for Markdown guides.

```bash
python3 - "$guide_dir" <<'PYTHON'
from pathlib import Path
import sys
root = Path(sys.argv[1])
if not sys.argv[1] or not (root / "README.md").is_file():
    raise SystemExit("Missing guide directory or README.md")
oversized = [str(p) for p in root.rglob("*.md")
             if len(p.read_text(encoding="utf-8").splitlines()) > (100 if p.name == "README.md" else 200)]
if oversized:
    raise SystemExit("\n".join(oversized))
PYTHON
```

## Line Count Limits

| File Type | Target | Max | If Exceeds Max |
|-----------|--------|-----|----------------|
| README.md (index) | 50-80 | 100 | Reduce quick start, link more |
| {topic}.md | 80-150 | 200 | Split into multiple focused docs |

**Philosophy**: If a file exceeds max, split into multiple focused documents.

## When to Use This Command

**Use when**:

- Any single file exceeds 150 lines
- Adding documentation for a new feature
- Content doesn't fit existing documents
- Reorganizing after significant changes

**Don't use when**:

- Docs are already well-organized
- File is <150 lines and focused
- Minor updates to existing docs
