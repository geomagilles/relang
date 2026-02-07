# ReLang v0.1 Canonical

Status: Normative draft
Path: `specs/v0.1/relang-spec-v0.1-canonique.md`
Companion: `specs/v0.1/relang-failures-proposal.md`

## 1. Objective

ReLang is a durable orchestration language.
A ReLang program:

1. executes deterministic business logic,
2. creates explicit external effects,
3. checkpoints its state at effect boundaries,
4. resumes exactly from the last checkpoint.

This version v0.1 fixes a coherent and implementable core.

## 2. Normative choices (slices)

1. `await` is an explicit keyword: `await e` (never implicit).
2. Optionals: surface language = `T?` + `none` value. No `Some/None` on surface.
3. User types are immutable. No field mutation `x.field = ...`.
4. No executable code at module top-level.
5. Single failure model `Failure` (unique shape).
6. `and`/`or` are polymorphic by operand type, but single logical precedence.
7. `now()` follows a natural clock (wall-clock UTC of the executing machine), compatible with the snapshot model.
8. No `checkpoint` keyword on the language surface.
9. No `retry` construct in v0.1 core (runtime/configuration policy).

## 3. Execution model

### 3.1 Principles

1. Durable execution by snapshots.
2. Every local value must be serializable.
3. Every external operation returns an awaitable `*T`.
4. A checkpoint is an internal runtime mechanism created at each `await` that consumes an unresolved awaitable.

### 3.4 Operational clarifications (normative)

1. Awaitables have immediate logical startup semantics at creation.
2. The runtime may defer physical execution (scheduling, quotas, limits) without changing the observable behavior of the program.
3. Every execution is tied to a runtime `codeVersion`.
4. Resume by default: only with the same `codeVersion`.
5. If the `codeVersion` changes:
   1. resume refused without explicit migration,
   2. migration allowed only via state version mechanism (e.g., `stateVersion` + migrator).

### 3.2 Execution state

Minimal state:

1. execution identity (`self.id`, `self.parentId`, `self.createdAt`),
2. call stack + local variables,
3. program counter (PC),
4. table of created awaitables (id, status, result),
5. workflow clock,
6. state version metadata.

### 3.3 Resume

On resume:

1. runtime reloads the last snapshot,
2. restores stack/locals/PC,
3. restores already-resolved results,
4. continues execution without replaying resolved effects.

## 4. Types

### 4.1 Primitives

`Int`, `Float`, `Bool`, `String`, `Bytes`, `Duration`, `Timestamp`, `Json`, `Unit`, `Failure`.

### 4.2 Optionals

`T?` is syntactic sugar for `T | none` (internal representation possible as `None`).
Absence value on surface: `none`.

### 4.3 Collections

`[T]` (homogeneous list), `Map<K, V>`.

### 4.4 Products and unions

1. Product (tuple): `A & B`, value `(a & b)`.
2. Union: `A | B`.

Note: the canonical tuple syntax is `&` (not comma tuple).

### 4.5 User types

1. `type` = immutable nominal record.
2. `sealed` = exhaustive group of variants.
3. No general inheritance.

## 5. Functions and modules

### 5.1 Functions

1. `fn` top-level only.
2. Closed functions: access only to parameters and local variables.
3. Two call modes:
   1. `f(...)` inline, returns `T`,
   2. `spawn f(...)`, returns `*T`.

### 5.2 Lambdas

1. Inline lambdas allowed for built-in collection operations.
2. No first-class function type in v0.1.
3. No storage/return/passing of lambda outside built-ins.

### 5.3 Modules

1. One file = one module.
2. Top-level declarations only (no top-level expressions).
3. Explicit imports.

## 6. Effects, awaitables and coordination

### 6.1 Effect boundary

An effect is a non-deterministic observable operation:

1. external action (`http`, `grpc`, `openapi`, `shell`, `container`, etc.),
2. timer (`timer(...)`),
3. incoming signal (`receive<T>()`).

All return `*T`.

Normative clarification:

1. `*T` is a first-class awaitable handle type.
2. `*T` is **not** an alias for `T | Failure`.
3. `T | Failure` is produced only by `await` on an awaitable.

Note v0.1:

1. `timer(...)` is the canonical temporal primitive.
2. No `timeout(...)` primitive is defined in the core.
3. The timeout pattern is expressed by coordination: `(task or timer(d))`.

### 6.2 `await`

Typing rule:

```relang
await : *T -> T | Failure
```

Propagation:

```relang
await e!    // sugar for (await e)!
```

`x!` unpacks success, otherwise propagates `Failure`.

### 6.3 Startup and identity

1. Primitive awaitables start eagerly at creation.
2. Primitive awaitable: stable identity (`id`, `createdAt`).
3. Composite awaitable (`and`/`or`): no user-facing identity.
4. Runtime may assign an internal id for composed awaitables (used by failure `sourceId` and diagnostics/helpers).

### 6.4 Coordination

```relang
*A and *B : *(A & B)
*A or  *B : *(A | B)
```

Semantics:

1. `and`: all must succeed; if any branch fails, result is `AndFailed`.
2. `or`: first success wins; if all branches fail, result is `OrFailed`.
3. Loser cancellation: best-effort.
4. If `or` finds a winner:
   1. losers do not add error to language result,
   2. their details remain in runtime/observability layer.
5. Branch introspection for composed awaitables is done via typed helpers (e.g. `awaitables()`), not via payload fields in `OrFailed` / `AndFailed`.

## 7. Canonical failure

### 7.1 Unique type

```relang
sealed type Failure =
    ActionFailed
  | ActionTimedOut
  | ActionCanceled
  | FunctionFailed
  | FunctionTimedOut
  | FunctionCanceled
  | OrFailed
  | AndFailed

type FailureMeta {
  id: String
  sourceId: String?
  failedAt: Timestamp
  execution: ExecutionRef
}

type ActionFailed : Failure {
  meta: FailureMeta
  actionType: String
  actionName: String?
  actionError: ActionError
}

type ActionTimedOut : Failure {
  meta: FailureMeta
  actionType: String
  actionName: String?
  timeout: Duration
}

type ActionCanceled : Failure {
  meta: FailureMeta
  actionType: String
  actionName: String?
  canceledAt: Timestamp
  reason: CancellationReason
}

type FunctionFailed : Failure {
  meta: FailureMeta
  functionName: String
  childExecutionId: String
  cause: Failure
}

type FunctionTimedOut : Failure {
  meta: FailureMeta
  functionName: String
  timeout: Duration
}

type FunctionCanceled : Failure {
  meta: FailureMeta
  functionName: String
  canceledAt: Timestamp
}

type OrFailed : Failure {
  meta: FailureMeta
}

type AndFailed : Failure {
  meta: FailureMeta
}

type ExecutionRef {
  executionId: String
  functionName: String?
  parentExecutionId: String?
}
```

`actionError` in `ActionFailed` is specialized by action family contract (e.g., `HttpError`).

Normative invariants:

1. `FunctionFailed` requires `cause != none`.
2. `OrFailed` requires `meta.sourceId != none`.
3. `AndFailed` requires `meta.sourceId != none`.
4. Leaf errors (`ActionFailed`, `ActionTimedOut`, `ActionCanceled`, `FunctionTimedOut`, `FunctionCanceled`) have no embedded child failure.

Action family contract:

1. `ActionError` is a sealed type specific to the family (`HttpError`, `DbError`, etc.).
2. For `ActionFailed`, `actionError` belongs to that family.
3. Attempt-level telemetry is runtime monitoring data, not part of language `Failure`.

Propagation rules (inline vs distributed):

1. Inline call `f(...)`: same execution, the `Failure` propagates as-is (no wrapper).
2. Distributed call `await spawn f(...)`: execution boundary, the `Failure` observed by the parent is `FunctionFailed` with `cause = child failure`.

Root termination rule:

1. An unhandled `Failure` at the root terminates execution in state `Failed(Failure)`.
2. No exception mechanism outside the language model is required for ReLang semantics.

Language/runtime boundary for diagnostics:

1. `Failure` is the language contract (portable, stable, serializable).
2. Machine/operational details (host, worker, pod, region, trace, retries/attempts, raw exceptions) belong to runtime monitoring, not the language type.
3. The runtime may expose these details via a separate report, linked by `failure.id`.
4. Language matching behavior must not depend on runtime diagnostics presence/retention.

### 7.2 Business/infrastructure separation

1. Business errors: domain values (`Declined`, `InsufficientFunds`, etc.), handled by `match`.
2. Infra/execution errors: always via `Failure`.

## 8. Time and determinism

### 8.1 Natural clock (`now()`)

1. `now()` reads the current UTC clock of the machine executing the instruction.
2. ReLang does not impose strict time-based replay; it relies on state snapshots.
3. If the value returned by `now()` is stored in a variable before checkpoint, it is restored identically after resume.
4. A new call to `now()` after resume reads the current time (thus potentially different).
5. Timers use an absolute deadline (`fireAt`) persisted in the state.

Recommended implementation constraints:

1. Use UTC for all `Timestamp` values.

### 8.2 Randomness

`random*` is deterministic (seed derived from `self.id` + logical counter) and snapshot-safe.

## 9. Checkpoint rules

Mandatory checkpoint at:

1. `await` on unresolved awaitable,
2. awaitable status transitions observed by runtime,
3. before long suspension (`receive`, non-elected timer).

Snapshot content:

1. locals/stack/PC,
2. awaitable table + resolutions,
3. `self` context,
4. version metadata.

## 10. Minimal EBNF (v0.1)

```ebnf
Program        = { Decl } ;
Decl           = TypeDecl | SealedDecl | FnDecl | ImportDecl ;

ImportDecl      = "import" ImportSpec "from" ModuleRef ;
ImportSpec      = "*" | "*" "as" Ident | Ident { "," Ident } ;

TypeDecl        = "type" Ident "{" { FieldDecl } "}" ;
SealedDecl      = "sealed" Ident ;
 FieldDecl       = Ident ":" Type [ "=" Expr ] ;

FnDecl          = { Annotation } "fn" Ident "(" [ Params ] ")" [ ":" Type ] FnBody ;
Params          = Param { "," Param } ;
Param           = Ident ":" Type [ "=" Expr ] ;
FnBody          = Block | "=" Expr ;

Block           = "{" { Stmt } [ Expr ] "}" ;
Stmt            = LetStmt | AssignStmt | ReturnStmt | ExprStmt | IfStmt | MatchStmt
                | ForStmt | WhileStmt | BreakStmt | ContinueStmt ;

LetStmt         = "let" Pattern "=" Expr ;
AssignStmt      = LValue "=" Expr ;
ReturnStmt      = "return" Expr ;
ExprStmt        = Expr ;

IfStmt          = "if" Expr Block [ "else" Block ] ;
MatchStmt       = "match" Expr "{" { MatchArm } "}" ;
MatchArm        = Pattern "->" (Block | Expr) ;

ForStmt         = "for" Pattern "in" Expr Block ;
WhileStmt       = "while" Expr Block ;

Expr            = AwaitExpr | SpawnExpr | BinaryExpr | UnaryExpr | PrimaryExpr ;
AwaitExpr       = "await" Expr [ "!" ] ;
SpawnExpr       = "spawn" CallExpr ;
CallExpr        = PrimaryExpr "(" [ Args ] ")" ;
Args            = Arg { "," Arg } ;
Arg             = [ Ident ":" ] Expr ;

PrimaryExpr     = Literal | Ident | "(" Expr ")" | TupleExpr | ListExpr | MatchExpr | IfExpr ;
TupleExpr       = "(" Expr "&" Expr { "&" Expr } ")" ;
ListExpr        = "[" [ Expr { "," Expr } ] "]" ;

Type            = SimpleType | OptionalType | ListType | MapType | ProductType | UnionType ;
SimpleType      = Ident ;
OptionalType    = Type "?" ;
ListType        = "[" Type "]" ;
MapType         = "Map" "<" Type "," Type ">" ;
ProductType     = Type "&" Type { "&" Type } ;
UnionType       = Type "|" Type { "|" Type } ;
```

## 11. Short canonical example

```relang
type Order { id: String, total: Int }
type Receipt { id: String }

fn charge(order: Order): *Receipt {
  payments.charge(order)
}

fn process(order: Order): Receipt | Failure {
  let payment = await charge(order)
  match payment {
    r: Receipt -> r
    f: Failure -> f
  }
}
```

## 12. Out of scope v0.1

1. First-class function types.
2. User operator overloading.
3. gRPC/HTTP streaming.
4. Detailed distributed multi-runtime consistency model (to be specified v0.2+).
5. Retry syntax in language (`retry { ... }`, etc.).

Retry in v0.1:

1. managed by runtime/configuration policies per action family,
2. visible through runtime monitoring/diagnostic reports (not language `Failure` fields),
3. without dedicated keyword in the core.
