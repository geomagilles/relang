# 075 — Work plan

[Scope and acceptance](README.md#acceptance) · [Evidence](verification.md)

- [x] Start with `LauncherProcessTest.explicitEventRequiredOnLoad` beside
  `traceSeparatesObservationsFromResultsAcrossRestarts`. Prepare a due timer
  with the worker fixture. Try both preview and update without an input.
  Run `./gradlew :relang-runner:test --tests '*LauncherProcessTest.explicitEvent*'`.
  Reproduce automatic firing first. Require a usage error, zero transitions,
  no trace and byte-identical store files. Check absence of new files too.
- [x] Define the JSON mapping against `ExecutionProtocol.Envelope` and every
  event variant. Document which events each host accepts. Reject unknown
  fields, missing IDs or times, duplicate keys, extra events and mismatched
  start arguments. Keep raw step Tick separate from managed TimerFired.
  Specify how the scheduler obtains committed registrations and deadlines.
  Check the existing journal and snapshot invariants before changing code.
  Follow the [RFC process](../../decisions/README.md) before any change to
  persisted representations, tags or compatibility contracts.
- [x] Share one file-or-inline JSON reader between `--input` (Start) and
  `--event` (continuation). Cover both forms in LauncherProcessTest,
  including leading whitespace, malformed inline objects without file
  fallback, repeated or mixed flags and duplicate delivery across forms.
  Show both forms in CLI help and the file launcher reference.
- [x] In `LaunchOptions`, `FileRunner` and the embedded launcher, validate
  combinations before store access. Require explicit Start with a new
  output and a single supplied event with input and output on continuation.
  Reject event-free copies, event plus inspection and mixed step options.
  Keep `--inspect-state` read-only. Update existing CLI fixtures in place.
- [x] Route the envelope through one validated `DurableWorker` admission.
  Bypass automatic `nextInput`, due-time polling, signal matching and
  provider dispatch loops. Preserve original IDs and timestamps on retry.
  Compare committed commands with the 072 trace and 073 summary. Use a
  clock and provider that fail if called. Exercise explicit Resume after
  deferred Start, Cancel, buffered signals, matched replies and two overdue
  timers in opposite delivery orders. Never infer a second event.
- [x] Run `./gradlew :relang-runner:test :relang-core:test conformanceJvm`.
  Extend journal and fresh-process tests across both codecs. Interrupt before
  and after publication. Require explicit resubmission for unfinished inputs,
  one effect across restart, no duplicate commands, and safe rejection of
  damaged or incompatible state. Verify partially evaluated operands and
  the JVM step API with existing supported events. Keep scheduler APIs intact.
- [x] Update CLI help, repository examples, runner and host READMEs and
  Writerside together. In [File launcher](../../../relang-docs/topics/reference-cli.md)
  show how to supply one envelope and diagnose missing input. In
  [Save and resume](../../../relang-docs/topics/howto-suspend-resume.md)
  show Start, idle inspection, explicit TimerFired and result 42. In
  [Recovery](../../../relang-docs/topics/reference-recovery.md) show how
  to retry without double delivery. In [Native builds](../../../relang-docs/topics/reference-native-builds.md)
  show the same transitions and the standalone inspection limit. Execute
  examples and check generated links. No new Language Guide construct,
  grammar, typing, lowering, guest diagnostic or editor protocol change.
- [x] Run `./gradlew --continue verifyFast` and reviewed
  `./gradlew --continue verifyAll` including Writerside, LSP, TextMate and
  packaged editor hosts as regressions. Complete the [cross-component checks](../../ROADMAP.md#every-increment)
  and refresh both coverage tables, inventory and delivery records with
  tested revisions and limitations.
- [x] For native qualification use `./gradlew --continue verifyNative` at
  the requested delivery stage. Update NativeInterpreterTest and
  CompiledProgramTest to compare explicit start, event-free refusal and
  firing across process restarts with JVM traces. Check shared library,
  external runner and installed SDK regressions. Record separately by SHA.
  Require `verifyRelease` before publication.
