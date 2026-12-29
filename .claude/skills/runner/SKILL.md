---
name: runner
description: Implement or test the ReLang reference host that executes commands and returns events to the engine one at a time.
---

# Run external effects

Start with event-driven execution in `relang-core/README.md` and the prototype in `experiments/native-runtime/README.md`. Inspect the engine boundary, command types, event contract and snapshot semantics. Distinguish CLI file launchers from a host that drives execution. The [managed runner](../../../relang-runner/README.md) owns `DurableWorker`, the file launcher, checkpoint storage and publication. Keep language evaluation inside core.

Use `./gradlew :relang-runner:run` for the JVM launcher or `./gradlew :relang-runner:installDist` for `relang-runner/build/install/relang-core/bin/relang-core`. For managed recovery keep the checkpoint and `<checkpoint>.inbox` together with the matching runtime build, source and bindings. Check the original emission time on replay, stable `Request.commandKey()` across attempts and provider evidence before retrying an uncertain send.

Compare `StepProgramTest` and the prototype runner tests. A raw `StepResponse` lists newly emitted commands. `WorkflowRunner` returns outstanding unacknowledged commands, including earlier ones. Publish durably before acknowledging. Test duplicate replies and the crash window before acknowledgement.

Use the JVM step API and worker in routine verification. Use
[`$native`](../native/SKILL.md) when running the external runner against a built step library.

1. Start or restore using the public execution interface. Inspect status, state and newly emitted commands together.
2. Respect the commit boundary before dispatching effects. Track command identity and outstanding work according to the host contract. Keep dispatch separate from event delivery.
3. Queue completed outcomes, including failures. Multiple commands may be active. Select **one** eligible event, correlate it and make exactly one engine transition.
4. Observe the resulting state, terminal status and any new commands before selecting another event. If suspended with no ready event, wait or return control without spinning. Stop delivery on completion or failure. Follow the specified policy for outstanding work.

Use simulated time and deterministic handlers. Test immediate completion, sequential effects, two already queued events in both orders, a command emitted after the first event, terminal state with a queued event, idle waits, failures and process restart. Assert the intermediate state after each delivery. Cover unknown, duplicate and late events according to the contract. Flag undefined retry guarantees.

For a new runner document CLI start, state inspection and resume, and test the public interface end to end.
