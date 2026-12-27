# ReLang signals

A signal carries a typed external message to one execution. The [canonical draft](relang-spec-v0.1-canonique.md) defines the portable runtime operations. Transport, authentication and wire encoding belong to the runtime.

## 1. Declare the payload

```relang program
signal Approval {
    approved: Bool
    reviewer: String
}

signal Cancel {}
```

The type argument of `receive<T>()` must name a declared signal. Its fields must be serializable across executions. Ordinary records, local awaitable handles and untyped messages cannot act as signal types. The fully qualified declaration name identifies the channel, so two modules can declare different signals with the same short name.

Build signal payloads with [constructor calls](relang-types-proposal.md#21-nominal-records). `Approval(true, "Sam")` and `Approval(reviewer: "Sam", approved: true)` produce the same named fields. A fieldless payload uses `Cancel()`. Constructing a payload alone sends no message.

A message named `Cancel` has no privileged effect. The workflow can decide how to respond. Execution cancellation uses a separate runtime operation.

## 2. Sending and acknowledgement

An external client supplies the target execution ID, a stable sender-selected message ID and a typed payload. The following example illustrates a runtime call.

```text
runtime.signal("exec-42", "approval-17", orders.Approval(approved: true, reviewer: "Sam"))
```

1. Validate the target, signal declaration and payload against the target execution's code version. Reject unknown targets, unknown types and malformed payloads.
2. Use `(executionId, signalId)` for deduplication across all channels of that execution. A retry with the same qualified type and payload returns the original acknowledgement. Conflicting reuse is rejected. Retries must preserve the ID even after an acknowledgement is lost.
3. Accept new messages only while the target execution is live, including while suspended. Reject new messages for a terminal execution. Retain the deduplication record with the execution so a matching retry can recover a lost acknowledgement.
4. Commit acceptance, including the deduplication record and queued message, before acknowledging. The sender can receive an acknowledgement while the message is still waiting for a match.

## 3. Delivery order and recovery

For each execution and qualified type, maintain a FIFO of accepted messages and a FIFO of pending receives. Order concurrent sends by the runtime's durable acceptance order. Order competing receives by creation order. Different types have independent queues.

`receive<T>()` returns a pending `*T` and queues a registration. Even an early message stays buffered until the registration commits. Pair the oldest unconsumed message with the oldest eligible receive on its channel. An accepted ID can resolve at most one handle. Reading that handle again returns the saved value.

Process one delivery at a time across the execution's channels. If it wakes the workflow, run to the next suspension or termination. Commit consumption, resolution, any explicit withdrawals and the resulting continuation or outcome together. Only then select the next eligible pair. A crash before commit retries the same event. A committed delivery survives a restart and cannot be undone by cancellation. Closing an execution ends delivery of remaining messages.

When a timer wakes the caller, a losing receive stays pending unless the caller cancels it. Calling `cancel()` before suspending again withdraws it before another message can match, even if a message is already queued. If the caller waits for another operation first, that receive can consume a signal during the wait. See [the driver dispatch example in ADR 4.4](design-decisions.md#adr-44--separate-selection-from-cancellation).

### Two buffered approvals

```relang statements
let pair = receive<Approval>() and receive<Approval>()
let (first & second) = await pair catch return
```

Suppose approvals A and B have already arrived in that order. At `await pair` the runtime registers both receives in creation order. The first delivery gives A to the left receive. The join still needs B, so the workflow stays suspended. After a crash at this point, recovery restores both handles. The next delivery gives B to the right receive and resumes the workflow with `(A & B)`.

### Early approval

1. The runtime accepts `approval-17` for `exec-42` while the workflow is still processing payment.
2. A sender retries after losing the acknowledgement. The retry leaves one queued approval.
3. The workflow creates the handle. At `await approvalTask` the runtime commits its registration and the wait.
4. Delivery of the buffered approval resumes the workflow. A crash after commit preserves that delivery. A second receive waits for a new ID.

```relang statements
let approvalTask = receive<Approval>()
match await approvalTask {
    a: Approval -> if a.approved { continueFlow() } else { rejectFlow() }
    f: Failure -> handleFailure(f)
}
```

## 4. Approval deadline

```relang statements
let winner = await (receive<Approval>() or timer(24h))
match winner {
    a: Approval -> onApproval(a)
    ts: Timestamp -> onApprovalTimeout()
    f: Failure -> handleFailure(f)
}
```

Name the receive when the workflow continues after the timer. Reuse that handle for the next wait instead of creating a second receive, or cancel it.

```relang statements
let approval = receive<Approval>()
while true {
    match await (approval or timer(24h)) {
        a: Approval -> return onApproval(a)
        ts: Timestamp -> remind()
        f: Failure -> return f
    }
}
```

An explicit rejection is an `Approval` with `approved == false`. It wins the race as a successful delivery. The timer returns the firing timestamp. If both operands fail, the race yields `OrFailed`. See [Timers](relang-timers-proposal.md) for the behavior of `or` and `earliest(1)` when both inputs fail.

## 5. Failures

Directly awaiting a canceled receive yields `ActionCanceled` with `actionType` equal to `"receive"`. An inline helper can return it as data or propagate it unchanged with `catch return`. A child returning that failure directly resolves a pending spawn handle with `FunctionFailed` and the child failure in `cause`. Match the variant directly as described in the [failure model](relang-failures-proposal.md).

## 6. Summary

The sender selects an execution and a message ID. The signal type determines the FIFO channel. The runtime durably records acceptance before acknowledging and preserves consumption across restarts.
