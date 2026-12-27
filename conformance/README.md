# Executable ReLang cases

Each directory has a stable ID of the form `feature/case`. Run from the repository root.

| Command | Boundary under test |
| --- | --- |
| `./gradlew conformanceJvm` | Installed JVM application |
| `./gradlew conformanceNative` | Native interpreter |
| `./gradlew :relang-compiler:compiledProgramTest` | Standalone compilation, including [nested recovery](durability/nested) |
| `./gradlew :relang-native:runnerTest` | JVM step API, native library and reference runner, including [queued events](events/queued) |
| `./gradlew :relang-lsp:test testVSCodeHost` | Shared [type error](diagnostics/type) and live edits |

## File launchers

[check.py](check.py) runs each `program.re` outside the events directory against one executable.
Each `expected.json` describes exactly one of these outcomes.

- `{"result":"3","suspensions":2}` requires two exits with status 75 and nonempty protobuf state,
  followed by exit 0 with exactly one result line, `Result: 3`. Each transition starts a new process.
  The first saves a fresh snapshot. Each subsequent process restores and updates that same file.
  A zero count runs without state options. A failure returned as a value is a normal result.
- `{"diagnostic":"RL2001","at":"1:1"}` requires exit 1 and the code and one-based line and column
  on stderr. RL1xxx denotes parsing and RL2xxx denotes static checking. The CLI exposes the start
  position. Core rendering tests and LSP tests check spans.
- `{"diagnostic":"RL3003"}` checks the runtime code and exit 1. The launcher omits the location
  for this failure.

The adapters check displayed values. JVM unit tests also check types. The compiler builds a binary
per source, so its focused tests reuse the nested case and cover additional standalone programs.
The [verification record](../development/versions/000-baseline/verification.md) distinguishes the suites.

## Command host

`events/queued` uses `scenario.json` and [CheckReference](../experiments/native-runtime/tests/CheckReference.java).
The initial array identifies commands by unique echo arguments. Each order starts afresh. Each step
selects a single reply by argument, uses its operation ID and compares the outstanding commands
in order. The final step also checks the result. A new process reloads the committed state at each
transition. The raw step API returns newly emitted commands, while the host retains outstanding work.
See the [runner instructions](../experiments/native-runtime/README.md) for a manual run and clock settings.
