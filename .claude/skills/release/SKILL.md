---
name: release
description: Generate user-oriented release notes for a new version
---

## Usage

```
/release <version> [--from <tag>] [--draft | --update-changelog]
```

## Arguments

- `<version>` - The version number (e.g., `0.5.3`, `1.0.0`)

## Options

- `--from <tag>` - Previous version tag to compare from (default: latest tag)
- `--draft` - Generate a draft template without fetching git history
- `--update-changelog` - Explicitly request a changelog update alongside the release notes

## Examples

```bash
# Generate release notes for v0.5.3
/release 0.5.3

# Specify the previous version explicitly
/release 1.0.0 --from v0.9.5

# Generate a draft template to fill in manually
/release 0.6.0 --draft
```

## Instructions

Keep `specs/` strictly read-only. For release notes, check `development/COMPLIANCE.md` and `verifyRelease` evidence for the target revision.
Report a missing matrix as a gap. The governance CSV tracks separate specification requirements.
Distinguish shipped behavior from planned or partial work. Document user-visible limitations and any
snapshot or host migration requirements. Report the evidence and gaps separately to the requester.
For `--draft`, leave verification unclaimed and skip history and evidence collection.

For a draft, use only the Step 4 template with placeholders. Skip the following history and verification steps. For a regular release run the workflow below.

1. **Gather git history** to understand what changed
2. **Categorize changes** by type (features, fixes, improvements)
3. **Transform to user-oriented language** focusing on benefits
4. **Generate release notes** following the structure below

---

## Workflow

### Step 1 — Gather changes

Resolve the requested tag as the target, or use HEAD for a clearly upcoming release. Verify ambiguous
refs before proceeding. Honor an explicit `--from`. Otherwise check tag conventions and shallow history.
For v-prefixed versions, list candidates with
`git tag --merged <target> --list 'v[0-9]*' --sort=-version:refname`. This includes merged hotfixes.
For a tagged release exclude only the requested tag itself. For an upcoming release include a tag
on HEAD, even when that leaves an empty range. Use the latest applicable preceding release in the
requested series, respecting the project's prerelease policy. If the history has several release
lines, check the candidate ranges and document the choice.

Use `git log <previous>..<target>`
and inspect the actual diff. For a confirmed initial release use `git log <target>` and omit the compare
link. Report missing history separately. Never silently substitute HEAD for a missing historical release.

### Step 2: Categorize by Type

| Commit Pattern | Section |
|----------------|---------|
| `Add`, `Implement` | New Features |
| `Fix` | Bug Fixes |
| `Improve`, `Refactor` | Improvements |
| `BREAKING` | Breaking Changes |
| `docs`, `test` | Evaluate individually |

### Step 3: Transform to User-Oriented Language

Focus on:

- **What changed?** - The feature or fix
- **Why does it matter?** - The benefit to users
- **How do I use it?** - Example code if applicable

**Before (developer):** `Add Protocol Buffers serialization for ResumableState`

**After (user):** `Checkpoint state can now be serialized to Protocol Buffers format for efficient storage and transmission`

### Step 4: Generate Release Notes

````markdown
# ReLang {version} Release Notes

## Summary
<!-- For MINOR/MAJOR: 2-4 sentences on release theme -->

## New Features

### {Feature Name}
{Description}

#### Example
```relang
// Example code using the new feature
```

## Bug Fixes

- **{Area}**: {What was fixed} - {User impact}

## Improvements

- **{Area}**: {What improved} - {Measurable benefit}

## Breaking Changes

None.
<!-- Or list breaking changes with migration steps -->

## Full Changelog

Compare: https://github.com/{org}/relang/compare/{prev-tag}...{target-tag}
````

### Step 5: Verify Against Checklist

Before publishing a release, require a passing `./gradlew --continue verifyRelease`
run on the exact candidate revision. This includes `verifyAll` and the
[`$native`](../native/SKILL.md) suite. Use a matching local run or the CI workflow
with **Include native verification** enabled on the candidate. A release tag also
triggers the combined checks. A failed, skipped or missing suite leaves release
readiness open. Report the tested revision, platform, reports and any gaps.

Apply the [`$verify release` evidence rules](../verify/SKILL.md#release-evidence)
to all pending native cases, including unlisted deferrals, even with green CI. Require passing
evidence for each case on the exact release revision. Missing or failed cases
block readiness. For notes only, inspect existing evidence and report gaps
without running builds or editing the dashboard. During authorized release
preparation, obtain missing results through `$verify release`. The release owner
clears only proven entries in a follow-up record update. For post-merge cases,
require the initial result and, after a defect, evidence of integrated correction
as well. Preserve both SHAs. A green later release alone cannot clear these cases.

Confirm:

- [ ] All user-facing changes documented
- [ ] Code examples tested and working
- [ ] Breaking changes section present (even if "None")
- [ ] Links are valid
- [ ] Consistent formatting throughout
- [ ] No internal jargon without explanation

---

## ReLang-Specific Categories

### Language Features
- New syntax additions (operators, statements, expressions)
- Type system changes
- Built-in function additions

### Resumability
- Checkpoint/resume improvements
- State serialization changes
- Frame state handling

### Performance
- Execution speed improvements
- Memory usage optimizations
- Truffle compilation improvements

### Tooling
- Grammar changes
- Parser improvements
- Test infrastructure

---

## Output

Return notes only by default. Drafts never write files. Only with `--update-changelog` or an
explicit request to update the changelog, reconcile
`development/CHANGELOG.md` with the verified increments included in the target. Group only shipped
entries under an existing release tag. Keep upcoming entries Unreleased. Preserve earlier history,
link evidence and follow the root specification protection checks. Never publish or tag implicitly.
