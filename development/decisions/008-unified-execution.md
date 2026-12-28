# 008 — Unified execution and a separate relang-runner

**2026-12-28 · Accepted · [061](../versions/061-execution-protocol/README.md) → [062](../versions/062-transition-engine/README.md) → [063](../versions/063-runner-module/README.md)**

## Why before 013

Today [StepProgram](../../relang-core/src/main/java/com/relang/bytecode/StepProgram.java)
accepts a step request and returns state and dispatches. [DurableWorker](../../relang-core/src/main/java/com/relang/nodes/DurableWorker.java)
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

```text
CLI / managed JVM host  ──→ relang-runner ──→ relang-core
native step library     ───────────────────→ relang-core
relang-compiler         ──→ relang-runner ──→ relang-core
native interpreter      ──→ relang-runner ──→ relang-core
LSP                     ───────────────────→ relang-core
```

- **relang-core** owns checked programs, evaluation, semantic state and its codecs,
  event validation, handle resolution, eligibility, ordered commands and redacted
  descriptions. Keep the bytecode and interpreter evaluators behind the same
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
UTC observation time and applicable policy facts. Save these inputs before retry.
Creation time stays fixed. Derive operation IDs from execution identity and the
saved creation ordinal. Carry existing IDs through adapters without renumbering.
Never mutate input state. Equal logical inputs yield equal decisions, state,
command identities and order, independent of process and host.

| Input family | Core decision | Host action |
| --- | --- | --- |
| Start(entry, checked arguments, initial blockers) | Create the root once. Save a blocked start or evaluate to the first wait or outcome. | Make the ID visible after commit. |
| Resume, SetBlockers | Revalidate the indicated reason. Run only a ready, unblocked continuation. | Supply explicit policy evidence. Never resend start arguments. |
| Completion(operation, outcome), delivery evidence | Correlate with the pending attempt. Resolve aliases and propagate the result before continuing. | Record the reply durably. Preserve conflicting evidence for diagnosis. |
| Withdrawn(operation, attempt) | Remove a provisional attempt only on proof from the original sender before provider invocation. Resume a ready continuation and preserve any resulting commands. | Fence the original sender and preserve the attempt budget. |
| SignalAccepted(id, payload), SignalMatched(receive, id) | Deduplicate acceptance and separately verify the FIFO match against the saved receive. | Enqueue a match as another event even when input is buffered. |
| TimerFired(operation, observed time) | Validate the saved deadline and live registration. Resolve at most once. | Rebuild scheduling from durable registrations. |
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
- Blocked with Retain commits only the suspension reason and diagnostic over the last
  good state, retaining the exact input unconsumed for explicit retry. Emit
  no commands and suppress automatic retries. Keep revalidation and cancellation
  accessible. A valid initially blocked Start is Applied. The 013 resource
  limit case uses Blocked for a breach during evaluation.
- On a breach during initial evaluation, Blocked with ResumeFromStart
  consumes Start and saves the validated start record, execution ID,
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
and ABI 1. This draft allocates no fields or tags. In 061 map every input,
state field and command to its current representation. Identify any missing
durable context or evidence. Require a reviewed allocation amendment with
fresh identifiers and concrete fixtures before implementing a changed wire
format or stored invariant. Follow the [policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md),
[snapshot contract](../../specs/v0.1/contracts/08-snapshot-v1.md) and
[runtime contract](../../specs/v0.1/contracts/10-runtime-compatibility.md).
Track canonical discrepancies separately. Recheck [decision 007](007-arbitrary-integer-snapshots.md)
against the final 063 layout before 013.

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
