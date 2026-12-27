# ReLang Actions

*Side Effects and External Operations*

---

## 1. Overview

An action is a runtime operation that can perform external work such as an HTTP request, a database write or a container launch. Each invocation returns an awaitable `*T`. The workflow can queue several actions before its first `await`.

## 2. Source and binding conventions

Each family guide describes one runtime binding. ReLang blocks show source fragments. Plain text blocks show interface notation or generated metadata, including `action family` signatures and named option constants. Only the binding supplies those operations. User code declares top-level functions and records.

A built-in can have several documented call shapes. The compiler selects one by argument names, arity and static types, taking documented defaults into account. Discard any signature that requires an implicit conversion between `Int` and `Float`, including for literals. Require exactly one match before queueing an action. A union that does not select a single shape must be narrowed first. Each user-defined function name has a single signature in its module. Options that select different response types must be known at compile time. Ordinary runtime options such as URLs and headers may vary.

After selecting a signature, apply the [positional argument warning](relang-functions.md#repeated-positional-types) to the action call. Check any nested request or options constructor independently. Labels and positional arguments follow the same evaluation order.

### 2.1 Durable invocation

1. The runtime queues the request locally with an identity derived from the execution ID and creation ordinal.
2. At suspension or successful closure, it commits all eligible requests, serialized inputs, policies, deadlines and handles with the workflow state. The runtime admits the earliest created eligible action and reserves its slots across [all applicable limits](relang-spec-v0.1-canonique.md#610-limiting-action-dispatch) atomically. The remaining requests stay committed and queued. A provider quota may further delay delivery.
3. It records each resolved result and exposes it through the same handle after recovery. Physical attempts and logical outcomes have distinct guarantees, described in §9.

### 2.2 Error boundary

The family binding maps external responses to the operation's declared result or an [action failure](relang-failures-proposal.md). The runtime owns retry policy, cancellation and attempt diagnostics. An expected domain refusal can be a successful result even when a provider expresses it as a particular HTTP status.

---

## 3. Action Families

### 3.1 What Is an Action Family?

An action family groups operations under a common namespace and defines a shared sealed error type.

### 3.2 Built-in Action Families

| Family | Purpose | Error Type | Specification |
|--------|---------|------------|---------------|
| `http` | HTTP requests | `HttpError` | [action-http.md](action-http.md) |
| `grpc` | gRPC calls | `GrpcError` | [action-grpc.md](action-grpc.md) |
| `openapi` | OpenAPI service clients | `OpenApiError` | [action-openapi.md](action-openapi.md) |
| `shell` | Shell command execution | `ShellError` | [action-shell.md](action-shell.md) |
| `container` | Container operations | `ContainerError` | [action-container.md](action-container.md) |

Each family has a detailed specification document covering API, error types, options, and examples.

### 3.3 Family-Specific Errors

For `ActionFailed`, `actionType` identifies the family and `actionError` must belong to its sealed error type. For example, an HTTP binding can produce `HttpStatus` or `DnsFailure` as declared in [HTTP error types](action-http.md#error-types). The runtime validates these pairs when it constructs or restores failures. A runtime deadline or effective cancellation can resolve a pending action as `ActionTimedOut` or `ActionCanceled` only after any uncertainty about delivery has cleared (§9).

---

## 4. Using Actions

### 4.1 Action Invocation

```relang statements
let task: *HttpResponse = http.get("https://api.example.com/users")
let result: HttpResponse | Failure = await task
```

### 4.2 Common Patterns

Each call below is a separate example. The database, queue and storage examples assume project-specific bindings.

```relang statements
// HTTP
let fetched = await http.get(url) catch return
let created = await http.post(url, body) catch return
let updated = await http.put(url, body) catch return
let deleted = await http.delete(url) catch return

// Database
let user = await db.query("SELECT * FROM users WHERE id = ?", [id]) catch return
let rows = await db.execute("UPDATE users SET name = ? WHERE id = ?", [name, id]) catch return

// gRPC
let result = await userService.getUser(request) catch return

// Queue
let msg = await queue.take("orders") catch return
await queue.send("notifications", message) catch return

// Storage
let data = await storage.read("bucket", "key") catch return
await storage.write("bucket", "key", data) catch return
```

---

## 5. Action Definition

### 5.1 Declaring an Action Family

```text
action family payments {
    errors: PaymentError

    fn charge(card: CardInfo, amount: Money): *ChargeResult
    fn refund(chargeId: String, amount: Money?): *RefundResult
    fn getCharge(chargeId: String): *Charge
}
```

### 5.2 Payment outcomes

This adapter accepts card and amount arguments. The [canonical walkthrough](relang-spec-v0.1-canonique.md#11-short-canonical-example) uses a separate adapter taking an order. Both map a provider's decline code to a business outcome. A connection failure or an unusable protocol response takes the infrastructure path.

```relang program
sealed type ChargeResult = Charged | Declined | InsufficientFunds | InvalidCard
type Charged : ChargeResult { chargeId: String }
type Declined : ChargeResult { reason: String }
type InsufficientFunds : ChargeResult { available: Money, required: Money }
type InvalidCard : ChargeResult { field: String }

sealed type PaymentError = ProcessorError | ProcessorUnavailable
type ProcessorError : PaymentError { code: String, message: String }
type ProcessorUnavailable : PaymentError { endpoint: String }
```

```relang statements
match await payments.charge(card, amount) {
    paid: Charged -> confirm(paid.chargeId)
    declined: Declined -> requestAnotherCard(declined.reason)
    funds: InsufficientFunds -> showBalance(funds.available)
    invalid: InvalidCard -> correctField(invalid.field)
    f: Failure -> match f {
        af: ActionFailed -> reportProcessorError(af.actionError)
        _ -> handleFailure(f)
    }
}
```

A decline resolves the handle successfully. A workflow must inspect the result to decide whether to fulfill the order. The runtime cannot turn a decline into an automatic infrastructure retry.

### 5.3 Action Implementation

The runtime provides the implementation. For example, an email service can expose the following interface.

```text
action family email {
    errors: EmailError

    fn send(to: String, subject: String, body: String): *SendResult
    fn sendTemplate(to: String, template: String, data: Json): *SendResult
}
```

---

## 6. Action Properties

### 6.1 Action Identity

Each invocation has its own identity, even when two invocations use identical arguments. Every handle exposes `id` and `createdAt`, whatever its annotation or origin. `==` compares that identity. See [identity and metadata](relang-awaitables-proposal.md#33-identity-and-metadata).

```relang statements
let task = http.get(url)
task.id         // unique identifier
task.createdAt  // when action was created
```

### 6.2 Action Status

Status reads use local state. The next suspension preserves live observations with the continuation. See [Lifecycle §3](relang-lifecycle-proposal.md#3-ordering-reads-and-recovery).

```relang statements
task.isResolved()   // Bool — has completed (success or failure)
task.isSucceeded()  // Bool — completed successfully
task.isFailed()     // Bool — completed with failure
```

### 6.3 Action Result (after resolution)

```relang statements
task.data()         // T? — success value if succeeded
task.failure()      // Failure? — failure if failed
task.resolvedAt()   // Timestamp? — when resolved
```

---

## 7. Action Options

### 7.1 Timeout Pattern (v0.1 Core)

```relang statements
let request = http.get(url)
let winner = await (request or timer(30s))

match winner {
    r: HttpResponse -> handle(r)
    ts: Timestamp -> timeoutExceeded()
    f: Failure -> handleFailure(f)
}
```

`or` selects the first success. If the request fails first, the timer can still win. If both fail, the race yields `OrFailed`. The request keeps running after a timer win. Call `request.cancel()` to ask for its cancellation, which never guarantees that it stopped.

If recovery parks the execution in `Suspended(OutcomeUnknown)`, the runtime can still record the timer as the winner. The workflow cannot enter `timeoutExceeded()` until reconciliation clears all outstanding uncertainties in that execution. A crash preserves both the winner and the outstanding reconciliation. A late receipt resolves the request without changing the race. If the host cancels the execution first, keep the evidence for reconciliation and never enter the handler.

### 7.2 Retry policy

Operators configure retry limits and backoff per family in the runtime. Look up the effective action policy in deployment configuration or runtime diagnostics. The example below is illustrative configuration. A runtime may use another format.

```yaml
http:
  get:
    maxAttempts: 3
    initialDelay: 1s
    backoff: exponential
```

The limit includes the original attempt. An operation override takes precedence over the family default. The runtime captures the effective policy at creation and persists it with the command batch. Without explicit configuration, it allows one attempt. Retry eligibility still depends on §9. Attempt reports are separate from the terminal `Failure` returned to the workflow.

### 7.3 Headers and Options

```relang statements
let request = http.get(url, HttpOptions(
    auth: Bearer(token: token),
    accept: "application/json"
))

let update = http.post(url, JsonBody(value: data))
```

---

## 8. Action Results

### 8.1 Await Returns Union

```relang statements
let result: HttpResponse | Failure = await http.get(url)
```

### 8.2 Handling Results

```relang statements
match result {
    resp: HttpResponse -> process(resp.body)
    f: Failure -> match f {
        t: ActionTimedOut -> reportTimeout(t.timeout)
        af: ActionFailed -> match af.actionError {
            d: DnsFailure -> reportDnsIssue(d.host)
            _ -> propagateError(f)
        }
        _ -> propagateError(f)
    }
}
```

### 8.3 Propagation

```relang statements
let resp = await http.get(url) catch return   // propagates Failure on error
```

---

## 9. Durability of Action Results

### 9.1 Resume Semantics

The [canonical recovery rules](relang-spec-v0.1-canonique.md#92-recovery-by-operation) govern every family. A committed cancellation prevents a new attempt, and so does closure of the owner as `Failed`, `Canceled` or `Panicked`. Work committed before or at successful closure [may continue](relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation). Preserve evidence of already dispatched requests for reconciliation.

After `Completed`, the runtime continues eligible work without running the parent again. Restore the original binding version, operation ID, arguments, policy, remaining attempts, deadline, queue order and slot reservations. Track delivery separately from the closed execution. A late outcome cannot start a registered correction or change the parent's result. See [runtime diagnostics](relang-spec-v0.1-canonique.md#94-runtime-diagnostics).

| Last known state | Recovery behavior |
|---|---|
| No creation committed | No dispatch was allowed. Execution can recreate the request. |
| Waiting for a concurrency slot | Restore creation order and wait for room in every applicable group. A committed withdrawal prevents dispatch. |
| Admitted or unlimited, definitely unsent | Ensure no previous worker can still send it. Record the attempt before sending the saved request under its original identity. |
| Dispatch possible, provider result uncertain | Reconcile with the provider. Retry only with guaranteed deduplication or an explicitly repeatable operation. Otherwise suspend as `Suspended(OutcomeUnknown)`. |
| Terminal result committed | Restore the saved result, resolution time and continuation. Never issue a new attempt for this handle. |

A limited action retains all its reservations during retries and reconciliation. Its first terminal outcome releases them together. An uncertain outcome can occur after a remote service accepts work, even if the worker has received the reply but has yet to commit it. The runtime must preserve the identity until it establishes the outcome. It cannot infer failure, cancellation or permission to repeat a charge from a missing response.

Suppose a payment request is still in transit when a replacement worker looks up the transaction. The provider can truthfully report no charge and apply the delayed request a moment later. Before sending another unprotected request, persist proof that **every** earlier attempt had no effect and can no longer take effect. For example, the provider could atomically confirm non-execution and permanently reject all earlier attempt IDs, including sends from a stale worker. A worker lease or a negative lookup alone cannot give this guarantee.

Without that proof the result remains uncertain. Apply the retry conditions above, including the saved attempt limit and deadline. Provider deduplication must cover delayed arrivals as well as the new request.

### 9.2 Recorded outcomes

```relang program
fn example(url1: String, url2: String): Result | Failure {
    let a = await http.get(url1) catch return
    let b = await http.get(url2) catch return
    combine(a, b)
}
```

If the process stops while the second request is pending, recovery retains the first resolution. A saved success or failure remains authoritative. Local work since the last durable continuation, including logging, can repeat.

### 9.3 Idempotency Keys

```relang statements
let task = http.post(url, body, HttpOptions(
    idempotencyKey: "order-${orderId}"
))
```

A key helps only when the provider guarantees deduplication for the operation, scope, payload and retry interval. Preserve the same key and payload across attempts. Distinct orders require distinct keys. A fresh key or an expired deduplication window cannot establish the previous result. If permitted attempts run out while the outcome remains unknown, suspend for reconciliation. Without a suitable guarantee, reconcile or suspend a non-repeatable request. A local action ID alone provides no remote guarantee.

For a payment accepted just before a worker crash, look up the original provider transaction or use a guaranteed idempotent retry to recover its receipt. If neither mechanism is available, keep the execution suspended for operator reconciliation. This case is distinct from an explicit decline in §5.2.

---

## 10. Cancellation

A workflow requests cancellation with `task.cancel()`, or `tasks.cancel()` on a list. On a composite the request reaches every pending primitive in its graph. An explicit [compensation call](relang-spec-v0.1-canonique.md#69-explicit-compensation) requests cancellation of its pending registered targets and reverses confirmed effects. The runtime also requests cancellation on failure, cancellation or panic of the owner. Composition and successful closure leave pending external actions eligible to continue. v0.1 has no shielding construct. Withdraw actions still waiting for a slot before admitting replacements. Cancellation of dispatched actions is best effort. A recorded completion wins over a later request. Runtime cancellation that takes effect resolves the handle with `ActionCanceled`.

```relang statements
match await task {
    r: HttpResponse -> handle(r)
    c: ActionCanceled -> reportCancellation(c.reason)
    f: Failure -> handleFailure(f)
}
```

An independent provider refusal follows the family's own error mapping. Cancellation cannot roll back a remote effect. Apply §9 if its outcome is uncertain. [Failures §4.1](relang-failures-proposal.md#41-leaf-failure-creation) lists the reason codes.

---

## 11. Coordination with Actions

### 11.1 Parallel Actions

```relang statements
let t1 = http.get(url1)
let t2 = http.get(url2)
let t3 = http.get(url3)

let (r1 & r2 & r3) = await (t1 and t2 and t3) catch return
```

### 11.2 Racing Actions

```relang statements
let primary = http.get(primaryUrl)
let fallback = http.get(fallbackUrl)

let race = primary or fallback
let winner = wait race catch return
let usedPrimary = winner == primary
let result = await winner catch return
```

A successful race exposes the provider through `wait`. If both fail, `catch return` propagates `OrFailed`. For a one-element list containing the first success or `none` if both fail, use [`earliest(1)`](relang-awaitables-proposal.md#34-selecting-from-a-list). The other request can still complete after a cancellation request.

### 11.3 List of Actions

Use `await tasks` to collect all outcomes in input order. To report each as its position is reached, observe the handles in a loop. The first suspension commits the whole batch. Use `tasks.concurrency(3)` beforehand to admit up to three at a time. An empty list skips the loop. Waiting on one handle allows other actions to start or finish.

```relang statements
let urls = ["url1", "url2", "url3"]
let tasks = urls.map { url -> http.get(url) }
for (index & task) in tasks.enumerate() {
    match await task {
        r: HttpResponse -> recordSuccess(index, r)
        f: Failure -> recordFailure(index, f)
    }
}
```

---

## 12. Custom Action Families

### 12.1 Inventory binding

```text
action family inventory {
    errors: InventoryError

    fn reserve(productId: String, quantity: Int): *ReservationResult
    fn release(reservationId: String): *Unit
}
```

### 12.2 Domain and infrastructure outcomes

```relang program
sealed type ReservationResult = Reserved | OutOfStock | ProductNotFound
type Reserved : ReservationResult { reservationId: String }
type OutOfStock : ReservationResult { available: Int }
type ProductNotFound : ReservationResult { productId: String }

sealed type InventoryError = StoreUnavailable | InvalidStoreResponse
type StoreUnavailable : InventoryError { endpoint: String }
type InvalidStoreResponse : InventoryError { message: String }
```

### 12.3 Usage

The reservation operation decides availability atomically. A caller can handle stock shortages and missing products directly.

```relang statements
match await inventory.reserve(productId, quantity) {
    r: Reserved -> processOrder(r.reservationId)
    missing: ProductNotFound -> showMissing(missing.productId)
    short: OutOfStock -> showAvailable(short.available)
    f: Failure -> handleFailure(f)
}
```

---

## 13. Action Constraints

- An action call produces a handle. Use `await` to consume its outcome.
- The runtime implements each operation. Its interface declares the family, parameters, success type and sealed error type.
- Parameters and results must be serializable across the execution boundary. Local awaitable handles cannot appear in them, even inside another value.
- A top-level function can start actions using its parameters and locals. The closed-function rule concerns variable access. v0.1 has no purity modifier. The compiler infers purity and checks it for [selection predicates](relang-spec-v0.1-canonique.md#68-selecting-from-a-list).

---

## 14. Summary

| Concept | Description |
|---------|-------------|
| Action | External operation returning `*T` |
| Action Family | Group of related actions with shared errors |
| Await | Resolve action to `T \| Failure` |
| Durability | Committed outcomes reused after resume |
| Cancellation | Best-effort request to stop action |
