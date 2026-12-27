# gRPC Action Family

*Typed RPC calls to gRPC services*

---

## Overview

The `grpc` family provides typed RPC calls to gRPC services.

### Scope

- Unary calls only (request-response)
- No streaming (client, server, bidirectional)
- Metadata support (headers/trailers)
- Generated clients from protobuf

This guide follows the [action contract](relang-actions-proposal.md). Plain text blocks describe built-in interfaces and generated bindings. ReLang blocks are source fragments. A runtime timeout or effective cancellation can produce `ActionTimedOut` or `ActionCanceled` once any [delivery uncertainty](relang-actions-proposal.md#91-resume-semantics) has cleared. A timer winning an `or` race returns a `Timestamp` without canceling the action. The action may still be queued or running. Keep the handle to request cancellation with `cancel()`. The action can still succeed after that request. If both branches fail, handle `OrFailed`.

---

## Error Types

```relang program
sealed type GrpcError = ConnectionFailed | Unavailable | DeadlineExceeded | GrpcStatus

type ConnectionFailed : GrpcError {
    target: String
    message: String?
}

type Unavailable : GrpcError {
    target: String
    message: String?
}

type DeadlineExceeded : GrpcError {
    deadline: Duration
}

type GrpcStatus : GrpcError {
    code: Int                      // GrpcCode wire value
    message: String
    details: Bytes?
    trailers: Json?
}
```

### Status Codes

The binding exposes these `GrpcCode` wire values. A remote `CANCELLED` status is a `GrpcStatus` in `ActionFailed.actionError` when the provider rejects the RPC independently of runtime cancellation. A server deadline can similarly produce `DeadlineExceeded`. The runtime's own timeout produces `ActionTimedOut`.

```text
GrpcCode {
    OK = 0
    CANCELLED = 1
    UNKNOWN = 2
    INVALID_ARGUMENT = 3
    DEADLINE_EXCEEDED = 4
    NOT_FOUND = 5
    ALREADY_EXISTS = 6
    PERMISSION_DENIED = 7
    RESOURCE_EXHAUSTED = 8
    FAILED_PRECONDITION = 9
    ABORTED = 10
    OUT_OF_RANGE = 11
    UNIMPLEMENTED = 12
    INTERNAL = 13
    UNAVAILABLE = 14
    DATA_LOSS = 15
    UNAUTHENTICATED = 16
}
```

---

## Service Definition Pattern

gRPC services are defined via protobuf and generate typed clients.

### Protobuf Definition

```protobuf
// users.proto
service UserService {
    rpc GetUser(GetUserRequest) returns (User);
    rpc CreateUser(CreateUserRequest) returns (User);
    rpc ListUsers(ListUsersRequest) returns (ListUsersResponse);
}
```

### Generated ReLang Client

The generated operations accept a trailing optional `GrpcOptions` argument. The binding also generates a concrete metadata response for each operation.

```text
// Auto-generated from users.proto
action family userService : grpc {
    errors: GrpcError
    target: "users.example.com:443"

    fn getUser(request: GetUserRequest): *User
    fn createUser(request: CreateUserRequest): *User
    fn listUsers(request: ListUsersRequest): *ListUsersResponse
}
```

---

## Core API

### Generated Client Usage

```relang statements
let user = await userService.getUser(GetUserRequest { userId: "123" }) catch return
```

### With Options

```relang statements
let user = await userService.getUser(
    GetUserRequest { userId: "123" },
    GrpcOptions {
        metadata: { "x-request-id": requestId },
        deadline: 5s
    }
) catch return
```

### Options Type

```relang program
type GrpcOptions {
    metadata: Json?
    deadline: Duration?
    target: String?
    authority: String?
    credentials: GrpcCredentials?
}

sealed type GrpcCredentials = Insecure | ServerTls | MutualTls | Token
type Insecure : GrpcCredentials {}
type ServerTls : GrpcCredentials { ca: Bytes? }
type MutualTls : GrpcCredentials { ca: Bytes?, cert: Bytes, key: Bytes }
type Token : GrpcCredentials { token: String }
```

### Response with Metadata

```relang program
type GetUserResponse {
    data: User
    metadata: Json
    trailers: Json
}
```

```relang statements
let resp: GetUserResponse = await userService.getUser.withMetadata(request) catch return
let user = resp.data
let metadata = resp.metadata
```

### Dynamic Calls

Use serialized request bytes when no generated client is available.

```relang statements
let response: Bytes = await grpc.call(
    target: "users.example.com:443",
    service: "users.UserService",
    method: "GetUser",
    request: encodedRequest,
    options: options
) catch return
```

Prefer the generated client for compile-time request checks.

---

## Usage Examples

### Simple Unary Call

```relang statements
let user = await userService.getUser(GetUserRequest { userId: id }) catch return
```

### Timeout Pattern (v0.1 Core)

```relang statements
let winner = await (userService.getUser(request) or timer(5s))
match winner {
    user: User -> processUser(user)
    ts: Timestamp -> timeoutExceeded()
    f: Failure -> handleFailure(f)
}
```

### Parallel Calls

```relang statements
let (user & orders) = await (
    userService.getUser(GetUserRequest { userId: id }) and
    orderService.listOrders(ListOrdersRequest { userId: id })
) catch return
```

### Error Handling

```relang statements
match await userService.getUser(request) {
    user: User -> processUser(user)
    f: Failure -> match f {
        t: ActionTimedOut -> reportTimeout(t.timeout)
        c: ActionCanceled -> reportCancellation(c.reason)
        af: ActionFailed -> match af.actionError {
            s: GrpcStatus -> match s.code {
                5 -> createNewUser()     // NOT_FOUND
                7 -> reportAccessDenied() // PERMISSION_DENIED
                _ -> reportError(s.message)
            }
            _ -> reportError(f)
        }
        _ -> reportError(f)
    }
}
```

### Multiple Services

```relang statements
// Coordinate across services
let (user & account & preferences) = await (
    userService.getUser(userReq) and
    accountService.getAccount(accountReq) and
    preferencesService.get(prefReq)
) catch return
```

---

## Design Decisions

| Decision | Rationale |
|----------|-----------|
| Unary only | Streaming requires different execution model; out of orchestrator scope |
| Generated clients | Type safety, IDE support, compile-time validation |
| `GrpcStatus` carries a numeric code | Match the provider’s wire value |
| Separate `metadata` from response | Most calls don't need it; `.withMetadata()` opt-in |
| Dynamic `grpc.call()` escape hatch | Flexibility for untyped scenarios |

---

## Comparison with Serverless Workflow

| Feature | Serverless Workflow | ReLang |
|---------|---------------------|--------|
| Proto definition | `proto.endpoint` (runtime) | Compile-time code generation |
| Service reference | `service.name`, `service.host` | Generated client with default target |
| Method call | `method` + `arguments` | Typed method with request object |
| Authentication | `service.authentication` | `GrpcCredentials` in options |
| Metadata | N/A | `metadata` in options |
| Target override | Inline in call | `target` in options |

**Key difference**: ReLang uses compile-time code generation for full type safety, while Serverless Workflow uses runtime proto loading.

---

*End of gRPC action family*
