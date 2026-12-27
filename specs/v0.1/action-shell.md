# Shell Action Family

*Shell command execution*

---

## Overview

The `shell` family executes shell commands and captures their output.

### Scope

- Non-interactive command execution only
- Capture stdout, stderr, exit code
- Working directory and environment control
- No interactive sessions

This guide follows the [action contract](relang-actions-proposal.md). Plain text blocks describe built-in interfaces and generated bindings. ReLang blocks are source fragments. A runtime timeout or effective cancellation can produce `ActionTimedOut` or `ActionCanceled` once any [delivery uncertainty](relang-actions-proposal.md#91-resume-semantics) has cleared. A timer winning an `or` race returns a `Timestamp` without canceling the action. The action may still be queued or running. Keep the handle to request cancellation with `cancel()`. The action can still succeed after that request. If both branches fail, handle `OrFailed`.

---

## Error Types

```relang program
sealed type ShellError = ExecutionFailed | CommandNotFound | PermissionDenied

type ExecutionFailed : ShellError {
    exitCode: Int
    stdout: String
    stderr: String
}

type CommandNotFound : ShellError {
    command: String
}

type PermissionDenied : ShellError {
    path: String
}
```

---

## Response Type

```relang program
type ShellOutput {
    exitCode: Int
    stdout: String
    stderr: String
    duration: Duration
}
```

The following output modes are binding constants. The qualified `None` mode discards output but still waits for completion and exposes failures. The default signature uses `All`. A different mode must be known at compile time so the binding can select the success type.

| Mode | Return Type | Use Case |
|------|-------------|----------|
| `All` | `ShellOutput` | Need everything (default) |
| `Stdout` | `String` | Just stdout |
| `Stderr` | `String` | Just stderr |
| `Code` | `Int` | Just exit code |
| `None` | `Unit` | Wait for completion and discard output |

---

## Core API

### Direct Execution (Recommended)

```text
// Direct execution - no shell interpretation
shell.run(program: String, args: [String]): *ShellOutput
shell.run(program: String, args: [String], options: ShellOptions): *ShellOutput
```

Executes the program directly without shell interpretation. Arguments are passed as-is, avoiding injection risks.

### Shell Interpretation

```text
// Shell interpretation - for pipes, redirects, globs
shell.command(command: String): *ShellOutput
shell.command(command: String, options: ShellOptions): *ShellOutput
```

Passes the command string to a shell for interpretation. Use when you need shell features like pipes (`|`), redirects (`>`), globs (`*`), or variable expansion.

---

## Options Type

```relang program
type ShellOptions {
    cwd: String?                  // Working directory
    env: Map<String, String>?     // Environment variables
    appendEnv: Bool?              // Merge with parent env (default: true)
    stdin: String?                // Standard input content
    shell: String?                // Shell to use (default: /bin/sh)
    successCodes: [Int]?          // Exit codes considered success (default: [0])
    output: ShellOutputMode?      // Output selection (default: All)
}
```

---

## Usage Examples

### Simple Command

```relang statements
let result = await shell.run("echo", ["hello world"]) catch return
print(result.stdout)  // "hello world\n"
```

### With Options

```relang statements
let environment: Map<String, String> = { "NODE_ENV": "production" }
let result = await shell.run("npm", ["install"], ShellOptions {
    cwd: "/app",
    env: environment
}) catch return
```

### Git Status Check

```relang statements
let result = await shell.run("git", ["status", "--porcelain"], ShellOptions {
    cwd: repoPath
}) catch return

if result.stdout != "" {
    print("Repository has uncommitted changes")
}
```

### Shell Interpretation (Pipes and Globs)

```relang statements
// Use shell.command() for pipes, redirects, globs
let result = await shell.command("find . -name '*.txt' | wc -l") catch return
let count: Int? = Int.parse(result.stdout.trim())
```

### Error Handling

```relang statements
match await shell.run("make", ["build"]) {
    out: ShellOutput -> print("Build succeeded in ${out.duration}")
    f: Failure -> match f {
        t: ActionTimedOut -> reportTimeout(t.timeout)
        c: ActionCanceled -> reportCancellation(c.reason)
        af: ActionFailed -> match af.actionError {
            e: ExecutionFailed -> {
                print("Build failed with exit code ${e.exitCode}")
                print("stderr: ${e.stderr}")
            }
            _ -> reportError(f)
        }
        _ -> reportError(f)
    }
}
```

### Multiple Exit Codes as Success

```relang statements
// grep: 0 = found, 1 = not found (both OK for checking)
let result = await shell.run("grep", ["pattern", "file.txt"], ShellOptions {
    successCodes: [0, 1]
}) catch return
```

### Output Modes

```relang statements
// Just get stdout as String
let output: String = await shell.run("cat", ["data.txt"], ShellOptions {
    output: ShellOutputMode.Stdout
}) catch return

// Just check exit code
let code: Int = await shell.run("test", ["-f", path], ShellOptions {
    output: ShellOutputMode.Code,
    successCodes: [0, 1]
}) catch return

// Wait for completion and discard output
await shell.run("cleanup", ["--quiet"], ShellOptions {
    output: ShellOutputMode.None
}) catch return
```

### Parallel Commands

```relang statements
let (build & lint & test) = await (
    shell.run("make", ["build"]) and
    shell.run("make", ["lint"]) and
    shell.run("make", ["test"])
) catch return
```

### With Timeout

```relang statements
let winner = await (shell.run("./long-script.sh", []) or timer(5m))
match winner {
    out: ShellOutput -> handle(out)
    ts: Timestamp -> timeoutExceeded()
    f: Failure -> handleFailure(f)
}
```

### Stdin Piping

```relang statements
// Pass data via stdin
let result = await shell.run("wc", ["-l"], ShellOptions {
    stdin: fileContent
}) catch return

// Chain with previous output
let files = await shell.run("find", [".", "-name", "*.txt"]) catch return
let count = await shell.run("wc", ["-l"], ShellOptions {
    stdin: files.stdout
}) catch return
```

---

## Security Considerations

### Command Injection Risk

```relang statements
// UNSAFE: Command injection risk with shell.command()
let result = await shell.command("cat ${userInput}") catch return  // DON'T DO THIS
```

### Safe Alternative

```relang statements
// SAFE: Use shell.run() with explicit arguments
let result = await shell.run("cat", [userInput]) catch return
```

### When Shell Interpretation is Needed

```relang statements
// If you must use shell.command(), validate input first
if isValidFilename(userInput) {
    let result = await shell.command("cat '${userInput}'") catch return
}

// Or use shell features with no user input
let result = await shell.command("ls -la | grep '.txt\$'") catch return
```

---

## Design Decisions

| Decision | Rationale |
|----------|-----------|
| Non-interactive only | Orchestrator scope; interactive sessions require complex state management |
| `shell.run()` as primary | Safe by default; explicit arguments prevent injection |
| `shell.command()` for shell features | Named to indicate shell interpretation; use when pipes/globs needed |
| Output modes | Flexibility; common case is just stdout or exit code |
| Exit code semantics | Non-zero as error is conventional; `successCodes` for exceptions |
| Partial output in errors | Debugging aid; shows what happened before failure |
| `stdin` support | Enable data piping between commands |

---

## Comparison with Serverless Workflow

| Feature | Serverless Workflow | ReLang |
|---------|---------------------|--------|
| Shell command | `run.shell.command` | `shell.command(cmd)` |
| Safe execution | N/A | `shell.run(prog, args)` |
| Stdin | `stdin` expression | `stdin` in options |
| Arguments | `arguments` array | Second arg to `shell.run()` |
| Environment | `environment` map | `env` in options |
| Working directory | Via `cd` in command | `cwd` in options |
| Output selection | `return` property | `output` mode |

---

*End of Shell action family*
