# 076 — Define the worker boundary and Lemline reuse

- [ ] Turn the [acceptance case](README.md#acceptance) into a failing test. Record the baseline and affected consumers.
- [ ] Inventory Lemline queue clients, connectors, SQL repositories, request handling and tests by revision. Record reusable dependencies, extraction candidates, adaptations and exclusions. Resolve licensing and Kotlin, Quarkus and native constraints before importing code.
- [ ] Introduce a buildable relang-worker module with a Core adapter and a test host. Map the existing DurableWorker, CLI, JVM, native and Python entry points before moving responsibilities. Keep action execution in relang-runner.
- [ ] Review RFC 008 and 009 ownership and propose any needed amendment. Preserve local execution throughout the split. Pin one authoritative Core transition API and map missing host operations.
- [ ] Compare uninterrupted and fresh-process recovery. Update current examples, host documentation and fixtures. Follow the [RFC policy](../../decisions/README.md) before changing persistence or compatibility.
- [ ] Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done). Record commands, results, exclusions and backend versions in [verification](verification.md).
- [ ] Run `./gradlew :relang-worker:test verifyExecutionGraph`, `verifyFast` and `verifyAll`. Defer combined native checks to 088.
