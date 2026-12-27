# Container Action Family

*Run container workloads*

---

## Overview

The `container` family runs container workloads and captures their output.

### Scope

- Run-to-completion model
- Capture stdout, stderr, exit code
- Mount volumes and set environment
- Pull images as needed

### Unsupported operations

- Long-running services
- Container networking
- Container exec after start
- Log streaming

This guide follows the [action contract](relang-actions-proposal.md). Plain text blocks describe built-in interfaces and generated bindings. ReLang blocks are source fragments. A runtime timeout or effective cancellation can produce `ActionTimedOut` or `ActionCanceled` once any [delivery uncertainty](relang-actions-proposal.md#91-resume-semantics) has cleared. A timer winning an `or` race returns a `Timestamp` without canceling the action. The action may still be queued or running. Keep the handle to request cancellation with `cancel()`. The action can still succeed after that request. If both branches fail, handle `OrFailed`.

---

## Error Types

```relang program
sealed type ContainerError = ImageNotFound | ImagePullFailed | ContainerFailed | ResourceExhausted

type ImageNotFound : ContainerError {
    image: String
    registry: String?
}

type ImagePullFailed : ContainerError {
    image: String
    message: String
}

type ContainerFailed : ContainerError {
    containerId: String
    exitCode: Int
    stdout: String
    stderr: String
}

type ResourceExhausted : ContainerError {
    resource: String
    limit: String
    requested: String?
}
```

---

## Response Type

```relang program
type ContainerOutput {
    containerId: String
    exitCode: Int
    stdout: String
    stderr: String
    duration: Duration
}
```

The following output modes are binding constants. The qualified `None` mode discards output but still waits for completion and exposes failures. The default signature uses `All`. A different mode must be known at compile time so the binding can select the success type.

| Mode | Return Type | Use Case |
|------|-------------|----------|
| `All` | `ContainerOutput` | Need everything (default) |
| `Stdout` | `String` | Just stdout |
| `Stderr` | `String` | Just stderr |
| `Code` | `Int` | Just exit code |
| `None` | `Unit` | Wait for completion and discard output |

---

## Core API

### Container Execution

```text
container.run(image: String): *ContainerOutput
container.run(image: String, options: ContainerOptions): *ContainerOutput

container.run(image: String, command: [String]): *ContainerOutput
container.run(image: String, command: [String], options: ContainerOptions): *ContainerOutput
```

### Options Type

```relang program
type ContainerOptions {
    // Execution
    command: [String]?
    args: [String]?
    workdir: String?
    user: String?
    stdin: String?               // Data to pipe to stdin

    // Environment
    env: Json?
    envFrom: [EnvSource]?

    // Storage
    mounts: [Mount]?

    // Resources
    memory: String?              // e.g., "512Mi"
    cpu: String?                 // e.g., "500m"

    // Image
    pullPolicy: PullPolicy?      // Default: IfNotPresent
    pullSecret: String?

    // Kubernetes integrations
    namespace: String?
    serviceAccount: String?
    nodeSelector: Json?
    tolerations: [Toleration]?
    labels: Json?
    annotations: Json?

    // Output
    output: ContainerOutputMode? // Default: All
}

type Mount {
    source: String
    target: String
    readOnly: Bool?
}

sealed type EnvSource = SecretRef | ConfigMapRef
type SecretRef : EnvSource { name: String, key: String? }
type ConfigMapRef : EnvSource { name: String, key: String? }
```

The built-in `PullPolicy` constants are `Always`, `IfNotPresent` (default) and `Never`.

---

## Usage Examples

### Simple Container Run

```relang statements
let result = await container.run("alpine:latest", ["echo", "hello"]) catch return
print(result.stdout)  // "hello\n"
```

### Run with Options

```relang statements
let result = await container.run("python:3.11", ["python", "script.py"], ContainerOptions {
    mounts: [Mount { source: "./scripts", target: "/app", readOnly: true }],
    workdir: "/app",
    env: { "PYTHONUNBUFFERED": "1" },
    memory: "256Mi",
    cpu: "500m"
}) catch return
```

### Build Process

```relang statements
let build = await container.run("node:18", ["npm", "run", "build"], ContainerOptions {
    mounts: [
        Mount { source: "./src", target: "/app/src", readOnly: true },
        Mount { source: "./dist", target: "/app/dist" }
    ],
    workdir: "/app",
    memory: "1Gi"
}) catch return
```

### Error Handling

```relang statements
match await container.run("tests:latest") {
    out: ContainerOutput -> print("Tests passed in ${out.duration}")
    f: Failure -> match f {
        t: ActionTimedOut -> reportTimeout(t.timeout)
        c: ActionCanceled -> reportCancellation(c.reason)
        af: ActionFailed -> match af.actionError {
            e: ContainerFailed -> {
                print("Tests failed with exit code ${e.exitCode}")
                print("stderr: ${e.stderr}")
            }
            i: ImageNotFound -> print("Image not found: ${i.image}")
            _ -> reportError(f)
        }
        _ -> reportError(f)
    }
}
```

### Parallel Container Runs

```relang statements
let (build & lint & test) = await (
    container.run("builder:latest", ["make", "build"]) and
    container.run("linter:latest", ["make", "lint"]) and
    container.run("tester:latest", ["make", "test"])
) catch return
```

### With Timeout

```relang statements
let winner = await (
    container.run("heavy-job:latest") or
    timer(10m)
)
match winner {
    out: ContainerOutput -> handle(out)
    ts: Timestamp -> timeoutExceeded()
    f: Failure -> handleFailure(f)
}
```

### Environment from Secrets

```relang statements
let result = await container.run("app:latest", ContainerOptions {
    envFrom: [
        SecretRef { name: "db-credentials" },
        ConfigMapRef { name: "app-config" }
    ]
}) catch return
```

### Data Processing Pipeline

```relang statements
// Process data in isolated containers
let extracted = await container.run("extractor:v1", ["extract", inputPath], ContainerOptions {
    mounts: [Mount { source: dataDir, target: "/data" }]
}) catch return

let transformed = await container.run("transformer:v1", ["transform"], ContainerOptions {
    mounts: [Mount { source: dataDir, target: "/data" }]
}) catch return

let loaded = await container.run("loader:v1", ["load", outputPath], ContainerOptions {
    mounts: [Mount { source: dataDir, target: "/data" }]
}) catch return
```

### Output Modes

```relang statements
// Just get stdout
let output: String = await container.run("processor:v1", ContainerOptions {
    output: ContainerOutputMode.Stdout
}) catch return

// Wait for completion and discard output
await container.run("cleanup:v1", ContainerOptions {
    output: ContainerOutputMode.None
}) catch return
```

### Stdin Piping

```relang statements
// Pass data to container via stdin
let result = await container.run("jq:latest", [".items[]"], ContainerOptions {
    stdin: jsonData
}) catch return
```

---

## Kubernetes Integration

Kubernetes bindings accept the additional fields on [ContainerOptions](#options-type). The binding supplies the platform-specific `Toleration` record.

### Kubernetes Example

```relang statements
let result = await container.run("gpu-job:latest", ContainerOptions {
    namespace: "ml-jobs",
    serviceAccount: "gpu-runner",
    nodeSelector: { "gpu": "true" },
    memory: "16Gi",
    labels: { "job-type": "training" }
}) catch return
```

---

## Design Decisions

| Decision | Rationale |
|----------|-----------|
| Run-to-completion only | Orchestrator scope; services are complex lifecycle |
| Output modes | Flexibility; often only need stdout or exit code |
| Exit code in error | Non-zero typically means failure |
| Partial output on timeout | Available through runtime diagnostics when captured |
| Explicit mounts | Security; no implicit host access |
| Resource limits | Prevent runaway containers |
| `stdin` support | Enable data piping into containers |

---

## Comparison with Serverless Workflow

| Feature | Serverless Workflow | ReLang |
|---------|---------------------|--------|
| Image | `image` | `image` |
| Command | `command` (string) | `command` (list) |
| Arguments | `arguments` | `args` |
| Environment | `environment` | `env` |
| Volumes | `volumes` | `mounts` |
| Pull policy | `pullPolicy` | `pullPolicy` |
| Stdin | `stdin` expression | `stdin` in options |
| Output selection | `return` property | `output` mode |
| Lifecycle | `lifetime` config | Run-to-completion only |

---

*End of Container action family*
