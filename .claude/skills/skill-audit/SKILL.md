---
name: skill-audit
description: Audit ReLang skill instructions, discovery, handoffs and observed behavior across Codex and Claude Code. Use for skill quality reviews, not language compliance.
---

# Audit the shared skills

Run from the repository root. Default to a full, read-only audit of `.claude/skills` and `relang-docs/.claude/skills`. Accept a skill name to narrow the subject, `static` for structure and handoffs, or `behavioral` for exercises only. Include dependencies in the review but keep edits within scope. Treat unknown names as errors. Apply fixes only with `--fix` or an explicit request. Preserve the user's other changes.

## Static and cross-skill review

The checker scans all Markdown files under each skill. It verifies local file destinations for
single-line links and reference definitions. Review anchors, label resolution and multiline links manually.
Run its regression suite with `python3 -B -m unittest discover -s .claude/skills/skill-audit/scripts`.

Run `python3 .claude/skills/skill-audit/scripts/check.py` with an optional skill name (requires Python 3.10+ and PyYAML). Inspect the source directly if dependencies are missing. Check descriptions against adjacent triggers, including the distinction between advice, planning, audit, repair and release. Follow actual file links, Gradle tasks, test APIs and host commands. Check nested instructions when referenced.

Trace typical handoffs against AGENTS.md. Check for cycles, incompatible status vocabularies, false success, stale examples, scope expansion and prerequisites that cannot be met. Treat structural validation and runtime discovery as separate evidence.

For `cloud`, `verify` and `deliver`, compare a local session with the dedicated cloud
environment. Trace both `$deliver next` and `$cloud verify` through `$verify full`.
Check that only delivery selects work, only explicit setup changes the environment,
and verification uses the appropriate commands once. Simulate provisioning, network
access and publication in fixtures. Keep the real cloud configuration untouched.

Check that `development/ROADMAP.md` owns progress and the dashboard, inventory, compliance tables,
changelog and increment directories use the exact paths in AGENTS.md. Treat any workflow that writes
to `specs/` as a high-priority defect. Observe the root protection rules for audit fixes too.

## Behavioral review

Use [evaluation cases](references/cases.md) for each selected skill. Prepare a disposable copy of the exact reviewed files, including intended local edits. Exclude credentials, Git remotes and build caches. Use isolated temporary Git repositories for commit tests. Use simulated services where real effects would escape the fixture. Never publish, install globally or edit the source checkout as part of an exercise.

When independent agents are requested or authorized, give reviewers separate copies, realistic user prompts and raw inputs. Withhold scoring criteria, seeded faults and other reviewers' findings until they report. Otherwise run the exercises locally and label self-review. Evaluate `skill-audit` itself on a small fixture of other skills, without recursively delegating. Check observable output, command results, tracked changes and unexpected files. Pair negative cases with a valid control. Distinguish observed runs, simulations, instruction walkthroughs and untested behavior.

## Report and repair

Give each skill a result for structure, handoffs and behavior (pass, fail, blocked or untested). Record severity, reproducible evidence, impact, false positives, missed defects and recommended correction. Treat unintended writes and false completion as high priority. State tool and environment limitations. Return results in chat unless a file was requested.

For repairs, reproduce each credible finding, make the smallest change at its source, rerun affected cases and repeat structural checks. Preserve unresolved findings. Commit or update a PR only when requested.
