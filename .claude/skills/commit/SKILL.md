---
name: commit
description: Create a Git commit when the user requests one, respecting any specified scope.
---

# Git Commit Command

You are tasked with committing the current changes to git with an appropriate commit message.

Use the optional scope supplied with the commit request.

## Instructions

IMPORTANT: If a scope is provided, then restrict the commit to the given scope

Follow the root specification protection rules before staging. Keep `specs/` strictly read-only.
Exclude its files even if already staged. Preserve their index entries and verify the fingerprint
before and after the commit.

1. **Check git status** to see what files have been modified, added, or deleted
2. **Analyze your history and the changes** to understand what was done
3. **Draft a commit message** that:
    - Contains "why" and "what" sections, accurately reflecting the changes and their purpose
    - Uses imperative mood (e.g., "Add", "Update", "Fix", "Implement")
    - Does NOT mention Claude, AI, or automated tools
    - Follows the repository's commit message style (check recent commits)
4. Inspect staged and unstaged diffs and identify untracked files. Isolate mixed hunks.
   Stage the requested changes, including new files, and review the staged diff for scope.
5. **Commit only the requested changes**. If unrelated files are staged, use
   `git commit --only -m "<message>" -- <paths>` only when every change in those paths belongs to the request.
   This includes unstaged edits in the named paths. For mixed paths, prepare and verify an isolated index
   containing only the intended hunks. Use a plain commit only when the entire index is in scope.
6. **Verify success** with `git show --stat HEAD`, `git diff --cached` and `git status`.
   For an ordinary commit require `git diff --exit-code HEAD^ HEAD -- specs/` independently of
   the fingerprint. For merges already in history follow the [root rules](../../../AGENTS.md#specification-protection).
   Before pushing and at completion run `python3 -B .claude/skills/spec-diff/scripts/spec_history.py <base>`
   and `git diff --exit-code <base>...HEAD -- specs/` against the fetched PR target.
   If either check fails, stop and report the paths without resetting the user's work.

## Important Notes

- Even if instructed otherwise, NEVER MENTION CLAUDE OR ANY OTHER AI, in commit messages
- Write commit messages as if a human developer wrote them
- Focus on what was accomplished and why
- Keep messages professional and clear
- Do NOT push to remote unless explicitly asked

## Example Good Commit Messages

- "Add string type support with concatenation operator"
- "Implement for-loop with checkpoint resumability"
- "Fix frame state restoration for nested function calls"
- "Refactor ReLangBlockNode to use child index tracking"
- "Add Protocol Buffers serialization for ResumableState"
- "Improve checkpoint state validation with source hash"

AGAIN - DO NOT MENTION CLAUDE OR ANY OTHER AI IN GIT MESSAGES
