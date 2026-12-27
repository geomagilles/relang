# File launcher reference

The JVM distribution provides `relang-core`. The native interpreter is named `relang`.
With no source file the JVM launcher starts an interactive session.

```text
relang [options] [file.re]
```

## Options

| Option | Meaning |
| --- | --- |
| `--state-in PATH` | Read and verify a worker snapshot. Used alone, this leaves the input file unchanged. |
| `--state-out PATH` | Save suspended or completed worker state. Use a new path when starting. To update an existing execution, supply the same path for both options. |
| `--state-format FORMAT` | Select `json` (default) or `protobuf` for both state paths. |
| `--inspect` | Enable the Chrome DevTools inspector. |
| `--inspect.port N` | Choose the inspector port. The default is 4711. Use 0 for an available port. |
| `-h`, `--help` | Print usage. |

## File execution status

| Exit code | Meaning |
| --- | --- |
| 0 | Evaluation finished. An ordinary result can itself be a failure value. |
| 1 | An error prevented completion, for example a parse error, invalid state or missing file. |
| 75 | Execution suspended at a checkpoint or unresolved wait. A state file is written only with `--state-out`. |

See [Run a program](howto-run-programs.md) and [Save and resume a checkpoint](howto-suspend-resume.md).
