---
name: commit
description: Create a Git commit when the user requests one, respecting any specified scope.
---

# Git Commit Command

You are tasked with committing the current changes to git with an appropriate commit message.

Use the optional scope supplied with the commit request.

## Instructions

IMPORTANT: If a scope is provided, then restrict the commit to the given scope

1. **Check git status** to see what files have been modified, added, or deleted
2. **Analyze your history and the changes** to understand what was done
3. **Draft a commit message** that:
    - Contains "why" and "what" sections, accurately reflecting the changes and their purpose
    - Uses imperative mood (e.g., "Add", "Update", "Fix", "Implement")
    - Does NOT mention Claude, AI, or automated tools
    - Follows the repository's commit message style (check recent commits)
4. **Stage the requested changes** and review the staged diff for unrelated edits
5. **Commit** only the requested changes with the drafted message, preserving unrelated staged work
6. **Verify success** with `git show --stat HEAD`, `git diff --cached` and `git status`. For a scoped commit with unrelated staged files, use `git commit --only -- <paths>` only if all changes in those paths belong to the request. Isolate mixed hunks separately.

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
