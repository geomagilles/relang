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

A message named `Cancel` has no privileged effect. The workflow can decide how to respond. Execution cancellation uses a separate runtime operation.

## 2. Sending and acknowledgement

An external client supplies the target execution ID, a stable sender-selected message ID and a typed payload. The following example illustrates a runtime call.

```text
runtime.signal("exec-42", "approval-17", orders.Approval { approved: true, reviewer: "Sam" })
```

1. Validate the target, signal declaration and payload against the target execution's code version. Reject unknown targets, unknown types and malformed payloads.
2. Use `(executionId, signalId)` for deduplication across all channels of that execution. A retry with the same qualified type and payload returns the original acknowledgement. Conflicting reuse is rejected. Retries must preserve the ID even after an acknowledgement is lost.
3. Accept new messages only while the target execution is live, including while suspended. Reject new messages for a terminal execution. Retain the deduplication record with the execution so a matching retry can recover a lost acknowledgement.
4. Commit acceptance, including the deduplication record and the queued message or matched delivery, before acknowledging. Acceptance means the runtime has taken durable responsibility for the message. The workflow may still be suspended.

## 3. Delivery order and recovery

For each execution and qualified type, maintain a FIFO of accepted messages and a FIFO of pending receives. Order concurrent sends by the runtime's durable acceptance order. Order competing receives by creation order. Different types have independent queues.

Pair the oldest unconsumed message with the oldest eligible receive. With no matching receive, keep the message buffered. With no message, `receive<T>()` returns a pending `*T` and awaiting it suspends. Atomically consume the message, record the successful handle resolution and checkpoint the continuation. Recovery restores either the unconsumed message or its recorded delivery. An accepted ID can resolve at most one handle. Reading the same resolved handle again returns its saved value.

Cancellation and matching are serialized. A receive canceled before delivery leaves its message available for the next receiver. Once delivery commits, cancellation cannot undo it. In particular, a receive that loses a race to a timer stays pending. It consumes the next matching message unless the workflow cancels it first, and a message can arrive between the timer win and the `cancel()` call. The original handle then holds that message. Closing an execution ends delivery of any remaining buffered messages.

### Two buffered approvals

```relang statements
let pair = receive<Approval>() and receive<Approval>()
let (first & second) = await pair catch return
```

Suppose approvals A and B have already arrived in that order. The left operand creates the first receive and takes A. Its checkpoint retains the first handle and the position of the right operand. After a crash at that point, the workflow creates only the second receive, which takes B. The resulting pair is `(A & B)` in both runs.

### Early approval

1. The runtime accepts `approval-17` for `exec-42` while the workflow is still processing payment.
2. A sender retries after losing the acknowledgement. The retry leaves one queued approval.
3. The workflow creates `receive<Approval>()`. The runtime delivers the buffered approval to that handle.
4. A crash after delivery restores the approval. A second receive waits for a new ID.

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

An explicit rejection is an `Approval` with `approved == false`. It wins the race as a successful delivery. The timer returns the firing timestamp. If both operands fail, the race yields `OrFailed`. See [Timers](relang-timers-proposal.md) for the distinction between first success and first completion.

## 5. Failures

Directly awaiting a canceled receive yields `ActionCanceled` with `actionType` equal to `"receive"`. An inline helper can return it as data or propagate it unchanged with `catch return`. A child returning that failure directly resolves a pending spawn handle with `FunctionFailed` and the child failure in `cause`. Match the variant directly as described in the [failure model](relang-failures-proposal.md).

## 6. Summary

The sender selects an execution and a message ID. The signal type determines the FIFO channel. The runtime durably records acceptance before acknowledging and preserves consumption across restarts.
