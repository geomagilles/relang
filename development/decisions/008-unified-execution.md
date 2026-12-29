# 008 — Unified execution and a separate relang-runner

**2026-12-28 · Accepted · [061](../versions/061-execution-protocol/README.md) → [062](../versions/062-transition-engine/README.md) → [063](../versions/063-runner-module/README.md)**

## Why before 013

Today [StepProgram](../../relang-core/src/main/java/com/relang/bytecode/StepProgram.java)
accepts a step request and returns state and dispatches. [DurableWorker](../../relang-runner/src/main/java/com/relang/nodes/DurableWorker.java)
also decides when to resume, resolves handles and coordinates storage and providers.
For example, the [queued case](../../conformance/events/queued/scenario.json) uses
`dispatch` in the compiled program and `request` in the worker. A reply can arrive
before the guest reaches its await. Both paths must remember it, issue the next
operation exactly once and keep that decision across a crash. Adding integer
limits and panic to both paths would duplicate the hardest part of 013.

Apply [v0.1 §§3.2–3.5, 6.5–6.7 and 9.1–9.4 at 3195b86](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries).
Preserve [matching builds](004-matching-build.md), [atomic event commits](005-event-commit.md)
and [execution lifecycle](006-execution-lifecycle.md). This decision changes ownership
of those rules and makes one transition contract authoritative.

## Module boundary

[009](009-native-runner.md) amends the native library edge for 064. The diagram below
records the original 063 graph. Core remains independent of the runner.

```text
CLI / managed JVM host  ──→ relang-runner ──→ relang-core
native step library     ───────────────────→ relang-core
relang-compiler         ──→ relang-runner ──→ relang-core
native interpreter      ──→ relang-runner ──→ relang-core
LSP                     ───────────────────→ relang-core
```

- **relang-core** owns checked programs, evaluation, semantic state and its codecs,
  event validation, handle resolution, eligibility, ordered commands and redacted
  descriptions. Keep the compiled step and managed worker paths behind the same
  transition rules. No provider, store, scheduler, ambient clock or random ID
  generator is reachable from a transition.
- **relang-runner** owns DurableWorker, CheckpointStore implementations, journal
  framing and checksums, writer fencing, inbox, outbox, clocks, timer scheduling,
  provider calls and recovery. Move FileRunner and the CLI composition root with
  the worker, including LaunchTarget. EmbeddedRunner stays in relang-compiler
  and uses FileRunner from relang-runner. The native interpreter links the runner
  for ReLangLauncher. Rewire distribution tasks and embedding examples. Keep the installed
  command, options and exit codes. Core tests use in-memory values. Host process
  tests live with the runner.
- Keep the native step ABI as an adapter to core. An independent host such as
  the reference runner implements the same commit protocol. A standalone executable
  needing host services links them at its entry point. Check the Gradle graph for
  reverse dependencies, including test fixtures and generated journal classes.

## Event time and deadlines

The runner assigns each event a UTC timestamp in milliseconds when it first
emits the event to core. Persist the timestamp with the event identity and
payload before evaluation. External receipt (`acceptedAt`) may precede emission.
Preserve receipt order separately. Set root `self.createdAt` to the first
emission timestamp of Start, even for a blocked or deferred start. Keep
that value for the entire execution. Core has no clock.
Every `now()` in the transition, including in awakened code, equals
`event.timestamp`. Context has no independent evaluation time.

Reuse that timestamp on pre-commit crash recovery, retry of a retained input
and [correctNext](005-event-commit.md#reference-store). A new event receives
its own timestamp. In particular, Resume after a consumed, blocked Start
uses the Resume timestamp and preserves the root's creation time. Reopening
a store alone never produces a new event.

Core converts `timer(duration)` to `timer(event.timestamp + duration)`
using checked time arithmetic. Overflow panics before creating a handle or
command. An absolute timestamp passes through unchanged. Emit only
`RegisterTimer(operationId, fireAt)` with an absolute UTC deadline. For
supported action and child timeouts, core likewise supplies the absolute
deadline and retains the original duration where required for typed failures.

The runner schedules committed registrations and rebuilds them on recovery.
An overdue timer is immediately eligible. Emit a distinct `TimerFired` event
with the observed firing time. Core checks the live registration and resolves
it once with that firing time. A delayed delivery never moves the deadline.

For example, an input received at 13:30 and first emitted at 14:00 creates
a one-hour timer due at 15:00 UTC. Recovery at 16:00 yields the same deadline
whether core replays the input or the runner restores a committed registration.
A timer fired at 16:00 resolves to 16:00.

## Idempotency keys

The runner guarantees two scopes of uniqueness across concurrent writers,
restarts and failover.

- `executionId` identifies exactly one execution in the runner's execution
  namespace. Never reassign it to a new execution, even after closure.
- `eventId` identifies exactly one logical input within that execution,
  across all producers and event kinds, including runner-generated events.
  Different executions may use the same `eventId`. Core assumes no global
  event ID allocator.

Persist both IDs before first emission and preserve them on retries and
replay. A replacement runner inherits the original namespace. When independent
namespaces share a provider's deduplication scope, runners must include a
stable namespace discriminator in the external key unless their execution
IDs are already disjoint. The core command tuple stays unchanged.

The runner uses `(executionId, eventId)` as the incoming idempotency key.
Reuse a stable source event ID scoped to its producer, or assign an ID once
at admission and persist its association with the source delivery identity.
Without a stable source identity, a runner-generated ID covers internal replay
only. Equal payloads alone cannot identify duplicates.

An identical redelivery reuses the pending envelope or acknowledges an already
consumed event without applying it again. Commit consumption evidence with the
transition. Reject conflicting reuse without changing the saved input.
[correctNext](005-event-commit.md#reference-store) remains an explicit correction
of an unconsumed input under its original identity and timestamp.

Each outgoing command has a deterministic idempotency key.

```text
commandId = (executionId, eventId, commandIndex)
```

Core assigns zero-based positions in the final ordered batch for that event,
across all command kinds. Use `Applied.commands` or `EvidenceCommitted.cleanup`
after discarding speculative work and before any adapter filtering or routing.
Rejected and Blocked emit nothing. Two identical payments emitted by event E
in execution X receive `(X, E, 0)` and `(X, E, 1)`. Replaying the same transition
reproduces both keys. A later event starts again at zero under its own ID.

Keep `operationId = (executionId, creationOrdinal)` for the logical target
under [§6.3](../../specs/v0.1/relang-spec-v0.1-canonique.md#L374). A cancellation
has its own command ID and references the original operation. Retrying an
existing dispatch, even when triggered by another event, reuses its original
command ID. Never derive a fresh key from an attempt, clock or outbox position.

The runner atomically commits each key and immutable command with the transition
before publication. Retain the original key when routing or recovering a partial
batch. Use an unambiguous encoding scoped to the receiver. Local consumers
atomically record the key with the effect. An identical duplicate returns the
recorded outcome without repeating the effect. Reject a different command under
the same key and preserve the original record. Retain deduplication evidence
throughout the possible redelivery window, including after acknowledgment.
Rebuild timer and receive indexes from live state so replay cannot resurrect
a released registration.

Pass the stable command key to external providers supporting idempotency.

A key alone gives no delivery guarantee. After an uncertain send, apply
[§9.2](../../specs/v0.1/relang-spec-v0.1-canonique.md#L660) before retrying.
Require provider deduplication covering the retry, explicit repeatability or
proof that earlier attempts had no effect and cannot still take effect.

## Host blockers and semantic state

The runner owns the durable set of blockers, diagnostics, revalidation,
profile changes and provider reconciliation. It supplies explicit permission
to advance guest code and the applicable limits and policy facts. Core owns
the continuation, operation resolutions, race winners and terminal outcome.
The runner combines core's redacted description with all active blockers.
Existing snapshot fields may carry host data without transferring ownership.

Core checks intermediate numeric limits and deadline arithmetic. The encoder
checks the encoded size. The runner records `ResourceLimit` for exhaustion
and `InvalidPolicy` for invalid deployment settings, including those detected
by core. The runner establishes and clears `OutcomeUnknown` from delivery
evidence. Core never contacts a provider or chooses a replacement profile.

While blocked, continue recording authorized resolutions, race winners and
cancellations. Core must defer guest execution and slot refill even if a wait
becomes ready. Preserve eligible committed sends and deadlines. Resume guest
code only when the runner clears every blocker and core confirms readiness.

## One event per transition

```text
transition(program, previousState, event, context)
  -> Applied(nextState, orderedNewCommands)
   | Rejected(diagnostic)
   | EvidenceCommitted(nextState, diagnostic, cleanup)
   | Blocked(nextState, diagnostic, Retain(event) | ResumeFromStart)
describe(state) -> redacted status
```

Only Start accepts absent state. Pin the module closure, entry, language semantics,
bindings and execution profile. The host supplies stable execution and event IDs,
the timestamped event and explicit policy facts. Save these inputs before retry.
Creation time stays fixed. Carry existing IDs through adapters without renumbering.
Never mutate input state. Equal logical inputs yield equal decisions, state,
command identities and order, independent of process and host.

| Input family | Core decision | Host action |
| --- | --- | --- |
| Start(entry, checked arguments, initial blockers) | Create the root once. Save a blocked start or evaluate to the first wait or outcome. | Make the ID visible after commit. |
| Resume, SetBlockers | Apply the host's permission to advance only a ready continuation. | Revalidate each blocker independently. Never resend start arguments. |
| Completion(operation, outcome), delivery evidence | Correlate with the pending attempt. Resolve aliases and propagate the result before continuing. | Record the reply durably. Preserve conflicting evidence for diagnosis. |
| Withdrawn(operation, attempt) | Remove a provisional attempt only on proof from the original sender before provider invocation. Resume a ready continuation and preserve any resulting commands. | Fence the original sender and preserve the attempt budget. |
| SignalAccepted(id, payload), SignalMatched(receive, id) | Deduplicate acceptance and separately verify the FIFO match against the saved receive. | Enqueue a match as another event even when input is buffered. |
| TimerFired(operation, firedAt) | Require firedAt at or after the saved deadline and a live registration. Resolve at most once. | Preserve the firing observation separately if emission is delayed. |
| Cancel | Close once, withdraw unsent work and retain evidence of possible sends. | Fence publication and perform committed cancellation requests. |

The names describe the logical API. Map [StepRequest](../../relang-core/src/main/proto/step.proto)
and worker calls explicitly. A host advertises the families it supports and rejects
unsupported operations before effects. The compiled subset gains no implicit timer,
signal or provider support. Keep the effective policy of each source construct.

Commands describe new external work only. Dispatch carries operation ID, action,
evaluated argument, binding and policy including budget and deadline when present.
Timer registration carries ID and deadline. Receive registration carries ID and
signal type. Release and cancellation identify the original target. The runner
projects registrations into local services. Rebuilding an index or retrying a
physical send never creates a new logical command. Completion, waiting and
suspension are state observations. Internal graph propagation consumes no second
event and requires no host round trip.

Preserve entry arguments until initial execution, partial operands and continuation,
aliases, ordered operations, resolutions, deduplication evidence, blockers and
terminal outcome. A duplicate with the same retained identity and value is a no-op.
Withdrawn removes its attempt identity. Reject a repeated withdrawal as
stale because the sender can no longer identify a provisional attempt.
Reject conflicting reuse, invalid arguments and unknown targets without advancing
guest state. Rejected leaves state and input untouched.

- EvidenceCommitted requires an authoritative verdict or the sender's
  proof of non-invocation. If the guest fails after Withdrawn, commit
  removal of the attempt and retain the prior continuation. No attempt
  verdict remains in this case. A managed receipt
  must match the recorded operation and attempt, or prove a fenced no-effect
  outcome or expiry under decision 005. A compiled reply needs trusted
  provenance, correlation and validation against the pinned binding result
  type before it can count as verified. Structural validation alone is
  insufficient. The current raw compiled API carries no such proof.
  EvidenceCommitted consumes the input and atomically saves the verified
  change, any resolution and the prior continuation with zero new work. The cleanup
  list carries only RequestCancellation and Release for existing siblings
  withdrawn by the verdict itself. Commit those withdrawals with the evidence
  so a host can perform them even if the guest never runs again. Discard
  speculative guest work. Report the guest error only after the commit succeeds.
  A crash before commit retries the original input. After commit, never deliver
  the receipt again. This preserves decision 005. A local guest error without
  verified evidence leaves the previous revision retryable.
- A guest error on an unverified custom reply returns Rejected. Keep the
  original head reply and clock for [correctNext](005-event-commit.md#reference-store).
  Preserve the replay, identity and replacement checks for −2, −4 and −6.
  No later reply can overtake it. A successful correction consumes the
  replacement and commits its state and commands together.
- Blocked tells the runner what to persist. With Retain the runner commits
  only the suspension reason and diagnostic over the last
  good state, retaining the exact input unconsumed for explicit retry. Emit
  no commands and suppress automatic retries. Keep revalidation and cancellation
  accessible. A valid initially blocked Start is Applied. The 013 resource
  limit case uses Blocked for a breach during evaluation.
- On a breach during initial evaluation, Blocked with ResumeFromStart
  directs the runner to consume Start and save the validated start record, execution ID,
  creation time, entry, arguments, bindings, blocker and diagnostic together.
  Discard partial evaluation and commands. The root can be described and
  canceled. Reject a second Start. Once all blockers clear under a compatible
  profile, Resume evaluates the saved record without replacing its identity.
  Invalid arguments rejected before admission create no root.

The logical result is independent of the wire response. In 061 characterize
the raw compiled PROGRAM_FAILED path, which returns no state and leaves the
reply queued by the host. Require an evidence-only projection for verified
replies at the shared engine boundary in 062 only when proof is available. Never acknowledge a reply on
a raw error. Review any necessary transport or persistence change first.
A defined
terminal guest outcome commits as Applied. Panic persistence belongs to 013.

## Commit and recovery

1. Validate build, ABI, schema and bindings before any send, including on reopen.
   Read the head event, state and revision under the current writer fence. Select
   one eligible input. Preserve reply order across writer replacement.
2. Apply the event and run all enabled guest work to the next wait or closure.
   For Applied, in one conditional commit consume the input, replace state and append the
   entire command batch with its publication status. A stale writer discards
   its result. A crash before commit retries the same envelope. A crash after
   commit recovers from the outbox without replaying guest code.
3. Serialize dispatch with resolution, cancellation and closure. Recheck the
   fence and eligibility, durably record the attempt before invocation, then
   deliver outside the transaction. A lost acknowledgement requires provider
   reconciliation or a documented safe retry under the same key. Otherwise
   retain uncertainty. This protocol cannot guarantee a single physical call.
4. Blockers pause guest work. Preserve eligible committed sends and deadlines.
   Successful closure releases local waits and retains eligible external work.
   Failed or canceled owners cannot start another attempt. Late evidence may
   settle an operation without changing the owner outcome or waking guest code.

## Format and review boundary

Use one logical state with explicit projections for the currently supported
formats. Keep writer identity, revision, input queue and publication receipts
in host storage. Core owns the semantic operation table. Join both by stable
identity and validate consistency on restore. Moving a codec across modules
must preserve its wire identity and descriptor names.

The baseline is worker v2, step snapshot 3, ReLang-step/6, ReLang-runner/4
and ABI 1. 061 allocates no fields or tags. In 061 map every input,
state field and command to its current representation. Identify any missing
durable context or evidence. Require a reviewed allocation amendment with
fresh identifiers and concrete fixtures before implementing a changed wire
format or stored invariant. Follow the [policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md),
[snapshot contract](../../specs/v0.1/contracts/08-snapshot-v1.md) and
[runtime contract](../../specs/v0.1/contracts/10-runtime-compatibility.md).
### Time decision for 061–063

On 2026-12-28 the maintainer chose first emission time for these increments.
The [pinned language §8.1](../../specs/v0.1/relang-spec-v0.1-canonique.md#81-natural-clock)
describes machine-clock reads. [Decision 007](007-arbitrary-integer-snapshots.md#L529)
calls for a fresh clock on retry. For the unified path, this decision supersedes
that retry rule. Read the host clock once when first emitting a new event.
Record the difference from §8.1 until a separate specification review resolves it.
Reconcile 007's examples and allocations against 063 before implementing 013.
061 defines the logical input. 062 applies it in core. 063 makes it durable
in the managed runner.

### Managed journal amendment for 063

The maintainer approved the following design subject to crash verification.
No 061 wire changes. Keep the existing compiled format, native ABI and
reference journal. Add a sibling file `<checkpoint>.inbox` identified by
`ReLang-managed-inbox/1`. Accept at most one pending guest input per execution.
Use the checkpoint lock and revision fence for every journal change.

1. Before evaluation, validate the build and persist the source identity,
   execution and event IDs, payload, receipt and first emission times, expected
   revision and previous checkpoint digest. Represent a missing root explicitly.
   Atomically replace and sync the journal before entering core.
2. Prepare **every checkpoint replacement** under the same lock, including
   guest results, policy changes, cancellation, dispatch attempts, publication
   acknowledgments and late evidence. Recheck writer, input identity, revision
   and digest. Before replacement, atomically persist and sync the target
   revision and digest, pending entry action (retain, rebind, consume or
   supersede), command keys and publication changes alongside the predecessor
   records. The checkpoint replacement commits state, consumption and outbox
   together. Only then finalize the journal and allow publication. Keep
   committed deduplication and outstanding delivery evidence.
3. Reconcile under lock on open and before further writes. If the checkpoint
   matches the prepared target revision and digest, finish the journal action
   idempotently without re-evaluating or repeating a host action. If it still
   matches the predecessor, discard only the uncommitted preparation. Preserve
   the previous pending status and retry only interrupted guest evaluations.
   Fail closed on any other pair, preserving both files. Park rejected and
   retained inputs until explicit correction or authorized retry. Host changes
   fence the old result. A rebind updates the predecessor revision and digest
   while preserving the original key, payload and timestamp. Cancellation
   supersedes the pending guest input and keeps delivery evidence. A canceled
   execution cannot resume from a leftover journal.
4. Inject process termination before and after each durable write. Exercise
   crashes after checkpoint replacement and before journal finalization
   for policy revalidation, cancellation, dispatch intent and late evidence.
   Cover two competing writers, changed clocks, duplicate and corrected replies,
   canceled blocked starts, partial publication and malformed records. Verify
   no premature send and identical replay identities. Require the tests and
   a concrete encoding inventory in 063 before declaring the amendment verified.
   Roll back the checkpoint, journal and matching binaries together.

## Alternatives and delivery

Sharing only protobuf messages leaves two owners for wake-up and closure.
Moving the entire worker into core couples native evaluation to storage and
scheduling. The split costs adapter mappings and a packaging change.
Keep each stage usable and remove transitional orchestration in 063.

- **061** freeze the contract with executable traces against both current paths.
- **062** route both through the deterministic engine. Compare each transition,
  including the two reply orders yielding 705, blocked starts and late replies.
- **063** extract the module, run CLI and embedding checks, inject crashes on
  both sides of commit and around publication, then retire duplicate host logic.

For each supported codec read a current fixture and round-trip it through the
extracted implementation. Test synthetic lower and higher unsupported versions,
missing builds and corrupt records with zero effects and unchanged source bytes.
Use fresh stores for changed formats during pre-release development. Roll back
matching binaries and their corresponding store together. No historical upgrades.
Keep new language surface, full reconciliation, portable timer and signal support
and child execution in their existing increments. Each implementation requires
passing evidence before merge.
