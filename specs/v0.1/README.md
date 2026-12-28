# ReLang v0.1

[Start with a workflow](#a-first-workflow) · [Canonical specification](relang-spec-v0.1-canonique.md) · [Failure model](relang-failures-proposal.md) · [Review decisions](review-v0.1.md)

ReLang is a draft language for durable orchestration. A workflow starts external work, waits for typed outcomes and resumes from committed state after interruption. Its primary use cases are long-running business processes, service coordination, human approvals, distributed batches and recovery after a crash.

## A first workflow

Suppose an order needs a manual decision within 24 hours. Save the following module as `orders.relang` under the source root. The example uses only a signal and a timer, so no payment provider is needed to understand the wait.

```relang program
signal Approval { approved: Bool, reviewer: String }

fn decide(): !String {
    let approval = receive<Approval>()
    let deadline = timer(24h)
    match await (approval or deadline) {
        a: Approval -> if a.approved { "approved" } else { "declined" }
        fired: Timestamp -> "escalate"
        f: Failure -> f
    }
}
```

The host starts a fresh execution and sends the decision using its ID. These calls describe the host contract. The wire format depends on the runtime.

```text
id = runtime.start("orders", "decide", [])
runtime.signal(id, "decision-17", orders.Approval(approved: true, reviewer: "Sam"))
runtime.describe(id)
```

The sender can submit a decision before `receive` runs. The runtime keeps it until a matching receive is available. If an acknowledgement is lost, reuse `decision-17` with the same payload. See [signal delivery](relang-signals-proposal.md).

Creating the handles queues two commands. At `await`, the runtime registers the receive and arms the timer in the same transaction. It then processes one event at a time. `or` takes the first successful result. A negative decision is still a successfully delivered signal. If the timer wins, the workflow escalates. If both branches fail, the last arm returns `OrFailed` directly, so the host sees `Failed(f)` with that failure.

The race requests no cancellation. Here the losing receive or timer is released when the workflow completes. If the workflow continues, it can [cancel a pending receive](design-decisions.md#adr-44--separate-selection-from-cancellation) before the next suspension. An external action that loses a race may still finish, even if the workflow requests cancellation.

### Add an external action

The HTTP binding returns a handle. Use `await` to observe it. The result type `!HttpResponse` means `HttpResponse | Failure`. Return the whole outcome when the caller can decide what to do. Use `catch return` when success has more work to do here.

```relang program
fn loadOrder(url: String): !HttpResponse {
    return await http.get(url)
}

fn submit(url: String): !Int {
    let child = spawn loadOrder(url)
    let response = await child catch return
    return response.status
}

fn statusOr(url: String, default: Int): Int {
    return submit(url) catch default
}
```

`default` is an ordinary parameter. Use `catch cachedStatus(url)` to defer work until failure, or `catch { f -> ... }` to inspect the failure. A successful `none` passes through. See [handling failures](relang-failures-proposal.md#42-handling-failures).

An inline `loadOrder(url)` returns the original failure to its caller. A caller cannot tell from the spelling that the call may wait, but the compiler knows. A failed child observed by `submit` produces `FunctionFailed` with the original failure as its `cause`. See [payment outcomes](relang-actions-proposal.md#52-payment-outcomes) for an adapter that separates business refusals from infrastructure errors.

### Reverse a successful effect

```relang statements
let flight = bookFlight(trip).compensateWith { cancelFlight(it.id) }
let ticket = await flight catch return
let room = await bookHotel(trip) catch { f -> return flight.compensate(f) }
```

The registration stays on the flight handle. If the hotel fails, the explicit call waits for cancellation of the booking and preserves the hotel failure. If reversing the booking fails too, `CompensationFailed` carries both errors. For parallel bookings, see [compensating a group](relang-awaitables-proposal.md#61-compensating-a-group).

### Recover and deploy

A restart restores the existing handle and any recorded result. A missing provider record can mean that the first request is still in transit. If the outcome cannot be established and no safe retry remains, the runtime suspends for reconciliation. Even a [winning timer](relang-timers-proposal.md#when-a-charge-is-in-doubt) cannot release the workflow while the charge remains uncertain. Keep the original build and bindings available while executions or surviving work need them. A version mismatch refuses portable resume and leaves the saved state intact. See [recovery and delivery](relang-spec-v0.1-canonique.md#9-checkpoint-and-delivery-rules).

## Reading the draft

The [language design decisions](design-decisions.md) explain the choices integrated here. The [integration status](design-decisions.md#integration-status) maps proposed ADR 10.6 and the original 73 validated ADRs to the draft, including two deferrals. The [three remaining questions](design-decisions.md#integration-checklist) concern compensation and the lifecycle of child executions. This record is informative.

The [canonical specification](relang-spec-v0.1-canonique.md), its [ANTLR source grammar](ReLangV01.g4) and the [failure model](relang-failures-proposal.md) are normative. The guides below illustrate their use. If a guide disagrees with a normative rule, follow the normative rule. The draft describes intended behavior, and the current interpreter implements a subset.

The [implementation plan](../../development/ROADMAP.md) tracks work separately. For numeric typing, [ADR 10.2](design-decisions.md#adr-102--require-explicit-numeric-conversions) supersedes the older promotion examples in [S2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/Plan/S2-types-primitives-optionnels.md) and ticket RL-S2-102. The compiler must reject `42 == 42.0`.

| Topic | Informative guides |
|---|---|
| Execution | [Snapshots and host operations](relang-execution-model.md), [awaitables](relang-awaitables-proposal.md), [handle lifecycle](relang-lifecycle-proposal.md), [timers](relang-timers-proposal.md), [signals](relang-signals-proposal.md) |
| Actions | [Bindings, retries and recovery](relang-actions-proposal.md), [HTTP](action-http.md), [gRPC](action-grpc.md), [OpenAPI](action-openapi.md), [shell](action-shell.md), [container](action-container.md) |
| Data | [Types](relang-types-proposal.md), [primitives](relang-primitives-proposal.md), [variables](relang-variables-proposal.md), [tuples](relang-tuples-proposal.md), [lists and maps](relang-collections-proposal.md), [optionals](relang-null-safety-proposal.md) |
| Expressions and control flow | [Operators](relang-operators-proposal.md), [equality](relang-equality-proposal.md), [conditionals](relang-conditionals-proposal.md), [loops](relang-loops-proposal.md) |
| Organization | [Functions](relang-functions.md), [lambdas](relang-lambdas-proposal.md), [modules](relang-modules-proposal.md) |

## Checking the examples

Run the following command at the repository root.

```sh
./gradlew :relang-core:test --tests com.relang.spec.SpecificationGrammarTest
```

Markdown fences labeled `relang program` contain declarations. `relang statements` contains a function-body fragment. `relang reject` marks a whole input that must fail to parse. The grammar test checks these categories as part of the core test suite. It parses braced interpolations separately and checks selected parse trees for [ambiguous syntax](relang-spec-v0.1-canonique.md#101-statement-and-brace-boundaries). Name lookup, type checking and runtime behavior require separate verification. Examples may assume application types and helper functions. Bare `relang` blocks illustrate excerpts, alternatives or static errors. Plain text blocks include binding signatures and tooling sketches.

## Scope decisions

- Built-ins accept inline collection lambdas, deferred selection predicates and compensation handlers. First-class functions and user generics remain deferred.
- [Immediate collection lambdas](design-decisions.md#adr-92--allow-effects-in-immediate-collection-lambdas) run sequentially, even across a wait. They share the enclosing function's bindings and return boundary. `find`, `any` and `all` can skip later invocations. Stopping observation leaves previously created work under ordinary ownership rules.
- For [dynamic batches](relang-collections-proposal.md#8-dynamic-batches), `await tasks` preserves input positions. `earliest` selects successes by default. A predicate can accept any handle, including pending work. A shortfall yields `none`. Use [`tasks.concurrency(n)`](relang-spec-v0.1-canonique.md#610-limiting-action-dispatch) before suspension to cap active external actions independently of the wait.
- For `h: Awaitable<T, S>`, `wait h` selects direct handles (`!S`) and `await h` collects outcomes (`!T`). `*T` hides `S`. Both prefixes preserve early exit with `catch return`. See [the approval race](design-decisions.md#adr-411--compose-temporal-selections-with-earliest).
- Local panics bypass `catch`. Explicit panic and assertion primitives, lexical task scopes and detached spawns remain outside v0.1.
- Retry policy belongs to deployment configuration, where the runtime can evaluate provider guarantees. Streaming and a general cross-runtime consistency protocol are outside the v0.1 delivery model.
- Portable cross-version migration and general queries are deferred. Matching builds and `describe` cover the initial operational contract.
