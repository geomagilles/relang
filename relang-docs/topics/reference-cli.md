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

## Reading a diagnostic

Save this program as `program.re`. The launcher reports `RL2001` and exits with
status 1 because the initializer is a string and the declaration requires an integer.

```relang
let n: Int = "oops";
// Error: RL2001
```

The diagnostic on standard error includes these lines.

```text
error[RL2001]: Cannot assign String to variable of declared type Int
 --> program.re:1:14
  |
1 | let n: Int = "oops";
  |              ^^^^^^
note: Declared type Int at 1:8
help: Use a value compatible with Int.
```

The carets cover the value, including its quotation marks. The note points to
the annotation. For a count, replace `"oops"` with an integer. If the variable
should hold text, change the annotation to `String`.

File locations count lines and columns from one. The language server starts
both at zero, so the same value occupies offsets 13 through 18 on line zero.
Both count UTF-16 code units. An emoji such as `😀` takes two units, and a
CRLF line ending starts one new line.

A warning allows evaluation to continue. Read the exit status to tell whether
evaluation finished, suspended or failed. Review suggested edits against the
current file. A numeric mismatch requires a decision about precision or range.
For example, `1.5` cannot be represented exactly as an integer. The diagnostic
leaves that choice to you.
