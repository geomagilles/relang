# 086 — Create and recover child executions

- [x] Turn the [acceptance case](README.md#acceptance) into a failing test. Record the baseline and affected consumers.
- [x] Evaluate Lemline ParentRepository and fork correlation patterns against SpawnWorkerTest and ChildDeadlineWorkerTest. Preserve the existing creation fence.
- [x] Drive spawn from a committed parent intent. Use the operation ID as child ID, maintain independent checkpoints and send ChildReported from the durable terminal outcome.
- [x] Serialize parent and child updates in consistent lock order. Exercise suspending defaults, successful parent closure, a winning deadline and late child panic. Keep child execution outside action runners.
- [x] Compare uninterrupted and fresh-process recovery. Update current examples, host documentation and fixtures. Follow the [RFC policy](../../decisions/README.md) before changing persistence or compatibility.
- [x] Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done). Record commands, results, exclusions and backend versions in [verification](verification.md).
- [x] Run `./gradlew :relang-worker:test verifyExecutionGraph`, `verifyFast` and `verifyAll`. Defer combined native checks to 088.
