# 088 — Qualify worker recovery across all four transports

- [ ] Turn the [acceptance case](README.md#acceptance) into a failing test. Record the baseline and affected consumers.
- [ ] Reuse Lemline integration fixtures, broker startup tests and shutdown scenarios. Publish one backend matrix with exact versions and reproducible commands.
- [ ] Ship a repeatable deployment and recovery suite for the four supported database and messaging pairs. Compare against direct JVM transitions using identical committed event order.
- [ ] Run competing processes on distributed profiles and reopen SQLite independently. Inject duplicate deliveries, stale claims, delayed replies and outages. Show progress after recovery, bounded backlog and no lost committed work. Record every profile separately.
- [ ] Compare uninterrupted and fresh-process recovery. Update current examples, host documentation and fixtures. Follow the [RFC policy](../../decisions/README.md) before changing persistence or compatibility.
- [ ] Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done). Record commands, results, exclusions and backend versions in [verification](verification.md).
