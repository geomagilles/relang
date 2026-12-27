---
name: cloud
description: Inspect, provision, check or fully verify the private ReLang Codex Cloud environment. Use for ReLang cloud environment requests. Ordinary delivery and local verification run independently.
---

# ReLang on Codex Cloud

Default to `$cloud status`. Report unknown modes without taking action.
Return results in chat. Never select an increment, start baseline or
delivery, edit source or development records, commit, push or open a PR.

Keep all of `specs/` and its index entries strictly read-only. Follow the
[root protection rules](../../../AGENTS.md#specification-protection) in each
checkout, including setup machines. Capture the fingerprint before any writes,
check it again with `--expect` on exit, and report drift without restoring files.

## Status

`$cloud status` is read-only. Inspect the saved **ReLang** configuration for
`geomagilles/relang` when available. Follow all pages. Report its repository,
ref, visibility, publication and runnable state. Distinguish the saved configuration
from the machine attached to this task. Mark unavailable facts unknown.

On a managed machine, use the `cloud-environment` plugin's
`cloud-environment-runtime` guidance and `cloud_environment.environment_status`
when available. Compare the instance's source version with the latest published
version and inspect the effective network policy. Recheck after changes.
Use observable task and repository evidence if the plugin is unavailable.
Never infer the active machine from a directory name or a saved configuration alone.

## Setup

`$cloud setup` creates or repairs the private environment. Only an explicit setup
request authorizes changes to its configuration. Inspect it first,
reuse a matching configuration and preserve unrelated settings. Follow the
[setup guide](references/cloud.md#setup) and use the available environment
editor or setup integration. Change only what the user authorized. Record what
was applied to this session and what was published for future tasks. If access
is missing, identify the unavailable operation and the remaining steps.

## Check

`$cloud check` runs the [prerequisite checks](references/cloud.md#prerequisite-checks)
on the attached ReLang machine. Check status and revision first. Report each
result, affected suites and missing prerequisites. Stop before any builds,
installation, configuration changes or publication. Passing probes establish
prerequisite availability only.

## Verify

`$cloud verify` qualifies the published environment. Use a fresh ReLang task
and clean checkout of the requested revision. Check status and confirm the
[environment and revision](references/cloud.md#environment). If the machine
cannot be tied to the latest published version or the checkout differs from
the requested revision, report the blocker before running builds.

Run [`$verify full`](../verify/SKILL.md) once. Report the configuration version,
SHA, commands, evidence paths, counts, skips and blockers. Keep setup results
and GitHub Actions separate. Qualify the environment only after all required
checks pass on that machine.

## Running other skills

Choose **Cloud → ReLang** when starting the task, select the intended revision
and invoke the requested skill as usual, for example `$verify fast` or
`$deliver next`. Each retains its own scope and permissions. If a cloud operation
requires an attached ReLang machine and the session is local, mismatched or
unconfirmed, report the blocker and the command to run there. Never substitute
local results or silently switch environments.
