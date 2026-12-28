# 011 — Commit one event and its whole command batch

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5`

[§3.1](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#31-principles) · [§3.2](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#32-execution-state) · [§3.3](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#33-resume) · [§6.1](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#61-effect-boundary) · [§9.1](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§6.3](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#63-startup-and-identity)

**Requires** 010

**Inventory** [SAVE, WORK, STEP, HOST](../../LANGUAGE.md)

## Acceptance

- Queue A and B, observe a ready value, then block on A. Publish both commands only after commit. Event B records its result without advancing A.
- Crash on either side of commit with a second reply waiting. Retry the interrupted event first, fence a stale writer and reject foreign operation IDs.

## Compatibility and limits

Preserve existing runner transports. Add a versioned test path where an event kind is missing. Require an RFC for changed transaction or replay invariants.
