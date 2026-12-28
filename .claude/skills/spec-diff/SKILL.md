---
name: spec-diff
description: Compare ReLang target specifications across revisions or against local drafts and explain impact on implementation increments. Read-only, without replanning or editing specs.
---

# Assess target changes

Read AGENTS.md and `development/README.md`. Never write files, switch branches, stage changes or run
baseline. Treat `specs/` as strictly read-only. Report the actual comparison endpoints.

1. Accept two explicit Git revisions, one base revision against the current worktree, or an increment
   ID whose `development/versions/NNN-slug/README.md` supplies the base specification commit.
   By default use the active increment's pin, then the latest completed pin, then the roadmap planning pin. If no pin exists,
   compare HEAD to local drafts only and state that historical drift is unknown. A missing or
   invalid requested revision is an error. Never silently substitute HEAD for a broken pin.
2. Resolve revisions with `git rev-parse --verify --end-of-options '<ref>^{commit}'`.
   Inspect `git diff --no-ext-diff --no-textconv <base> <target> -- specs/` and the corresponding
   `--name-status` output. For a worktree comparison omit the target, inspect staged and unstaged
   changes separately and list untracked drafts with `git ls-files --others --exclude-standard -- specs/`.
   Read old content via `git show <sha>:specs/...`. Distinguish local drafts from committed changes.
3. Check source precedence in the compared versions. Separate normative changes, clarifications,
   historical proposals and planning-only edits. Track additions, deletions and renames. Never treat a
   governance status change as implementation evidence.
4. Map affected sections and requirement IDs to `development/COMPLIANCE.md`, `LANGUAGE.md`,
   `ROADMAP.md`, individual plans and conformance cases. Identify affected behavior, persistence, host, editor,
   test and documentation implications. Apply the pre-release rule in AGENTS.md to legacy concerns.

Return a table of changes, evidence, affected increments and recommended follow-up. Distinguish
already covered changes from gaps and unknowns. Suggest new increments for changes to delivered
behavior. Leave historical pins, all records and specifications untouched.

The [specification fingerprint helper](scripts/spec_state.py) is for checking worktree and index
preservation during write workflows in an existing checkout. It includes the committed specification
tree, index entries, tracked and non-ignored untracked paths, file modes, contents and symlink targets.
It ignores timestamps and ignored untracked files. Use Git revisions for historical comparisons.

For publication checks, run `python3 -B .claude/skills/spec-diff/scripts/spec_history.py <base>`
against the fetched PR target. The [history helper](scripts/spec_history.py) compares each ordinary
commit with its parent and each merge with its unique merge base with the target at that point.
It then checks the aggregate PR diff. This accepts the exact specification tree inherited from
the target while detecting branch edits even when later reverted. Missing history or multiple
merge bases require investigation. Neither helper changes the checkout.
Run `python3 -B -m unittest discover -s .claude/skills/spec-diff/scripts` for regression tests.
