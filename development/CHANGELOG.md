# Implementation changelog

## Unreleased

### 2027-01-02 — Qualify worker recovery across all four transports

[088](versions/088-worker-recovery/verification.md) The JVM worker recovers across all four transports with matching command identities and provider receipts.

### 2027-01-02 — Limit action dispatch

[048](versions/048-dispatch-limit/verification.md) Set `concurrency(n)` before suspension to bound the number of outstanding actions. Restart retains the queue and reservations. Managed snapshot 9, step/20 and WorkflowRunner format 7 require matching hosts.

### 2027-01-02 — Deliver typed signals through a durable inbox

[087](versions/087-worker-signals/verification.md) The JVM worker accepts typed signals durably, preserves original receipts and schedules explicit FIFO matches.

### 2027-01-02 — Reduce lists and sort by stable keys

[047](versions/047-fold-sort/verification.md) Start a reduction with an initial value. Sort a copy with `sorted()` or compute keys once in input order with `sortedBy`. Resume with the saved accumulator or key prefix.

### 2027-01-02 — Create and recover child executions

[086](versions/086-worker-children/verification.md) The JVM worker fences local child creation, schedules independent checkpoints and reports durable terminal outcomes.

### 2027-01-02 — Connect action runners and recover uncertain requests

[085](versions/085-worker-actions/verification.md) The JVM worker sends linked payment and HTTP commands through the runner and reconciles uncertain attempts before retry.

### 2027-01-01 — Filter and search lists across suspension

[046](versions/046-filter-predicates/verification.md) Use `filter` to keep matching items. All predicates can suspend directly. Short-circuiting skips later requests and preserves earlier work.

### 2027-01-01 — Schedule durable timers and deadlines

[084](versions/084-worker-timers/verification.md) The JVM worker queues explicit timer firings and deadline ticks and preserves inputs during deployment policy repair.

### 2027-01-01 — Map lists in order across suspension

[045](versions/045-immediate-map/verification.md) List `map` resumes at the active item with earlier results intact. RL2031 warns about waiting for a fresh request on each item.

### 2027-01-01 — Commit one event and its outgoing commands atomically

[083](versions/083-worker-transitions/verification.md) WorkerLoop commits a single explicit event with evidence and ordered intents. The relay publishes eligible commands after commit.

### 2027-01-01 — Deliver events and commands through RabbitMQ

[082](versions/082-worker-rabbitmq/verification.md) RabbitMQ workers use confirmed mandatory routing, lazy consumption, bounded prefetch and delayed retries.

### 2027-01-01 — Deliver events and commands through Kafka

[081](versions/081-worker-kafka/verification.md) Kafka workers publish execution-keyed frames and commit acknowledged partition prefixes.

### 2027-01-01 — Deliver through PostgreSQL and PGMQ

[080](versions/080-worker-pgmq/verification.md) PostgreSQL workers can send PGMQ frames atomically with state and settle individual claims.

### 2027-01-01 — Run embedded queues on SQLite

[079](versions/079-worker-sqlite/verification.md) SQLite hosts can atomically enqueue frames with state and reclaim expired leases.

### 2027-01-01 — Define transport contracts and shared delivery tests

[078](versions/078-worker-messaging/verification.md) The JVM worker exposes versioned event and command frames, confirmed publication and durable handoff with an in-memory test transport.

### 2027-01-01 — Persist worker transactions in SQLite and PostgreSQL

[077](versions/077-worker-storage/verification.md) The JVM worker stores typed checkpoints, pending inputs, receipts and ordered intents in SQLite or PostgreSQL.

### 2027-01-01 — Define the worker boundary and Lemline reuse

[076](versions/076-worker-boundary/verification.md) The JVM WorkerEngine validates compiled state without advancing it and applies one explicit input through Core.

### 2027-01-01 — Replayable random values

[044](versions/044-replay-random/verification.md) adds `random(): Float`. Draws use the execution ID and a saved
position. Replaying a step consumes the same positions, including across
a suspension inside an operand. Use managed snapshots v8 and ReLang-step/19
with matching artifacts.

### 2027-01-01 — Competing child deadlines and cancellation

[043](versions/043-child-deadlines/verification.md) adds deployment deadlines for child functions proven unable to leave
external effects. A winning deadline records FunctionTimedOut and requests
cancellation together. The child retains its own terminal outcome.

### 2027-01-01 — Spawn an isolated named child

[042](versions/042-spawn/verification.md) adds named child executions. Evaluate arguments and omitted defaults
in the parent, then commit one creation intent with its integer profile.
Recover children independently. Deliver a terminal report explicitly and
retain the original cause of a failure.

### 2027-01-01 — Durable signals and approval deadlines

[041](versions/041-approval-signals/verification.md) adds durable signal delivery to compiled steps.
Commit a typed message before acknowledging it. A separate event matches
one eligible receive. Retried IDs keep their original receipts after closure.
The receiver's saved integer budget applies before admission.

### 2026-12-31 — HTTP request and business response

[039](versions/039-http-action/verification.md) adds a deterministic GET adapter. A successful response includes status,
headers and body bytes. A final 404 produces HttpStatus. A malformed URL
fails locally. The host can replay the outcome without another GET.

### 2026-12-31 — Reconcile uncertain external outcomes

[038](versions/038-reconciliation/verification.md) keeps a timer winner while the host reconciles multiple lost replies.
Guest code waits for every uncertain operation, including discarded handles.
A retry requires evidence that the earlier send had no effect and cannot
take effect later. The reference runner records attempts and keeps late
provider evidence after closure.

### 2026-12-31 — UTC reads and absolute timers

[040](versions/040-durable-clock/verification.md) adds explicit timer events to raw steps, the reference runner
and Python. A timer keeps its absolute UTC deadline after restart.
A delayed firing returns its observation time. The next clock read uses
the event emission time. Loading saved state never fires a timer.

### 2026-12-31 — Typed actions and captured delivery policy

[037](versions/037-action-bindings/verification.md) links payment calls to typed orders, receipts and declines.
A provider outage returns a family failure. Each action keeps its captured
budget and deadline after restart. Invalid deployment settings keep the
event available for repair. Invalid caller deadlines fail locally.

### 2026-12-31 — Supply each managed CLI event explicitly

[075](versions/075-explicit-cli-events/verification.md) requires `--input` for Start and
`--event` for each continuation. Both accept a JSON file or an inline
object. A saved execution stays idle until the host delivers an event,
even after a timer deadline. Use `--inspect-state` to find the pending
operation and send `TimerFired` with its observed firing time.

### 2026-12-31 — Inspect a saved execution

[073](versions/073-state-inspection/verification.md) adds `--inspect-state`
to the JVM launcher and native interpreter. Match outstanding operations
and delivery history to trace IDs without resuming the execution or
repairing the store. A failed root exposes only its failure category and ID.
JSON and Protobuf checkpoints use the same JSON summary.

### 2026-12-31 — Trace managed execution

[072](versions/072-execution-trace/verification.md) adds `--trace` with `--state-out` on the JVM. Follow ordered
commands, dispatch attempts, duplicate deliveries and suspension reasons
on standard error. [Native trace checks](versions/073-state-inspection/verification.md#combined-native-qualification) passed with 073.

### 2026-12-31 — Native checks through 036

The [combined run](versions/036-positional-await/verification.md#combined-native-qualification) on
merged 036 passed on macOS arm64. It closes the native holds recorded
at delivery below. Both interpreters passed the same 275 cases.


### 2026-12-31 — 036 Collect a list by input position

- Collect one outcome per input position, including repeated handles,
  failures and cancellations. Typed empty lists complete immediately.
- Check the retained positions and cursor on recovery. Reserve nesting
  space for the result on both hosts. [RFC 019](decisions/019-positional-await.md)
  covers module tag 16 and the worker continuation.
- See [the guide](../relang-docs/topics/reference-list-await.md) for examples.
- [Standard verification](versions/036-positional-await/verification.md)
  passed. Native qualification remains pending through 036.

### 2026-12-31 — 035 Stable winners without implicit cancellation

- Select the original winning handle with `wait (a or b)` and collect
  its value with `await (a or b)`. Preserve repeated causes and nested
  groups. Retain the operands instead of calling `awaitables()`.
- Keep losing work live across decisions and restarts. Explicitly
  cancel pending work before another event if timing matters.
- Use worker snapshot 7 and ReLang-step/15 with shared resolution
  positions under [RFC 018](decisions/018-direct-races.md).
- [Standard verification](versions/035-direct-races/verification.md)
  passed. Native qualification remains pending through 036.

### 2026-12-31 — 034 Join without canceling siblings

- Select original handles in operand order with `wait (a and b)`.
  Collect ordered results with `await (a and b)`. Preserve nested groups
  and leave siblings live after the first failure.
- Recover step joins across replies under [RFC 017](decisions/017-step-composites.md).
  Flat step joins support up to 48 scalar operands. Structured replies
  must fit the remaining depth.
- [Standard verification](versions/034-direct-joins/verification.md)
  passed. Native qualification remains pending through 036.

### 2026-12-31 — 033 Explicit cancellation and owner closure

- Call `h.cancel()` or `tasks.cancel()` to withdraw local waits and
  proven unsent work. Keep pending sends and late outcomes across restart.
- [RFC 016](decisions/016-explicit-cancellation.md) introduces worker
  snapshot 6 and module tag 13. Keep outstanding stores paired with
  their original runtime.
- [Standard verification](versions/033-explicit-cancel/verification.md)
  passed. Native qualification remains pending through 036.

### 2026-12-31 — 032 Primitive selection and collection

- Select a primitive with `wait h`. The selection retains its identity
  even if the operation returns no data. Collect the result with
  `await h` or `await (wait h)` and preserve failures across restarts.
- Keep the source visible when selecting. An explicit `*T` permits
  collection only.
- [Standard verification](versions/032-wait-await/verification.md)
  passed. Native qualification remains pending through 036.

### 2026-12-31 — 031 Handle sources and identity

- Preserve direct source information in `Awaitable<T, S>`. Use `*T` to
  expose just the success type. A cast cannot recover a hidden source.
- Compare handles by identity across aliases and restarts. Inspect
  metadata and resolution through either annotation without waiting.
- [Standard verification](versions/031-handle-sources/verification.md)
  passed. Native qualification remains pending through 036.

### 2026-12-30 — 030 Transitive suspension and purity

- Hover over a function or call in VS Code to inspect the result,
  possible suspension, purity and snapshot reads. Call hints account
  for omitted defaults and changes in imported functions.
- Configure implicit wait and collection type hints independently.
  Ordinary calls preserve all inline callers when a helper suspends.
- [Standard verification](versions/030-effect-inference/verification.md)
  passed. Native qualification remains pending through 036.

### 2026-12-30 — 029 Optional unwrapping

- Postfix `!` requires an optional. Absence panics and a present failure
  remains available for inspection. Use `catch return` to propagate it.
- `await task!` unwraps an optional handle before waiting.
  `(await task catch return)!` unwraps an optional successful reply.
- [JVM and editor verification](versions/029-optional-unwrap/verification.md)
  passed. Native qualification remains pending through 036.

### 2026-12-30 — 028 Bound handlers and early return

- Use `await h catch return` to return the original failure immediately.
  A handler such as `reply catch { f -> f.meta.id }` can instead recover
  locally and retain the same failure across waits.
- [JVM and editor verification](versions/028-catch-return/verification.md)
  passed. Combined native qualification follows the merge of 036.

### 2026-12-30 — 027 Fallible signatures and lazy catch

- Use `!T` for a fallible result and `await h catch 0` for a lazy default.
  Successful absence skips the default. Group a wait before applying
  postfix `!` to its result. A suspended backup resumes once.
- Compiled step modules use /12 to preserve failure-free replies. See
  [RFC 015](decisions/015-catch-success.md) and
  [verification](versions/027-fallible-defaults/verification.md).

### 2026-12-30 — 068 Compound assignment

- Update a mutable local with `+=`, `-=`, `*=`, `/=` or `%=`. The original
  value survives an inner write and suspension. An early exit skips the outer
  store. See [verification](versions/068-compound-assignment/verification.md).

### 2026-12-30 — 026 Runtime-owned failures and root outcomes

- Preserve typed failures and their operation identities through propagation,
  composite decisions, retries and recovery. A direct failure closes the root
  as Failed. Nested failures remain data. Unwrapping an absent optional panics
  at the bang. See [verification](versions/026-runtime-failures/verification.md)
  and [RFC 014](decisions/014-runtime-failures.md) for compatibility limits.

### 2026-12-30 — 067 Matching positional names

- Suppress RL2023 when every positional argument in a repeated type group is a
  bare identifier matching its parameter. Preserve warnings for swapped or
  parenthesized arguments and suggest labels from the first affected argument.
  See [verification](versions/067-positional-names/verification.md).

### Awaitable inspection

- Read the recorded decision with `hasSucceeded()` and `hasFailed()`. Both return false while pending. `isResolved()` still covers both outcomes.

- Use `handle.value()` to read the current success value without waiting. The old `handle.data()` call is rejected. Pending and failed handles still yield `none`.

### Union aliases

- Use `type Decision = Approved | Declined` and declare each record independently. The compiler rejects parent declarations and the former `sealed type` syntax. A single-record alias resolves to its constructor.
- Check every alternative before transfer and retain qualified record tags on restart. The module declaration slot formerly used for the parent must be empty. Checkpoint layouts and built-in failure handling are unchanged.
- Completion offers visible record and signal constructors and their aliases. Hovers show expanded union types.

### Inferred record bindings

- Write `let { price, quantity } = book` or `for { price } in books`. The same rule applies to `var` and nested product bindings. A type name before the braces is a syntax error.
- Narrow a union to one concrete record before selecting fields. Constructor calls and `match` patterns keep their existing syntax.

### 2026-12-30 — 025 Recursive transfer checks

- Keep handles local, including shared references in a saved pair. RL2030 rejects a request, dispatch or signal field that can contain a handle, even in an empty collection or inactive alternative.
- Check every declared field and numeric tag before accepting data or resuming work. [RFC 013](decisions/013-transfer-contract.md) adds linked declarations and the result type to ReLang-step/10. Use matching artifacts. Worker and step snapshots, ABI 3 and RLS3 stay unchanged.
- [Verification](versions/025-transfer-boundary/verification.md) covers JVM and native recovery and the combined 017–025 qualification.

### 2026-12-30 — 024 Decode JSON into typed records

- Decode nested records and lists with `as` or `as?`. An invalid optional field fails the whole conversion. Missing and null optional fields become `none`. Integer decoding requires an exact whole number.
- A strict mismatch reports `INVALID_RECORD_CAST` with a bounded path, expected type and observed kind. The [RFC 010 amendment](decisions/010-panic-record.md#record-decoding-in-024) adds field 6 to PanicRecord.
- [Verification](versions/024-record-decoding/verification.md) covers both codecs and crash recovery. Native checks follow in 025.

### 2026-12-30 — 022 Structural equality and numeric comparisons

- Use an explicit cast to compare an Int with a Float. Ordering binds before equality.
- Compare records, lists, maps, products, failure metadata and exact JSON numbers recursively. Map key order does not affect equality. Use a typed binding for dynamic replies. Unions with indistinguishable alternatives and data containing handles report `RL2006`.
- [Verification](versions/022-equality/verification.md) checks operand order and numeric precision across JVM recovery. Native checks follow in 025. The saved formats are unchanged.

### 2026-12-30 — 021 Immutable maps and JSON object literals

- Use `m.put(k, v)` to produce a new map. Maps keep Int or String keys in insertion order. Missing entries and stored `none` both return `none` on lookup. An absent receiver skips the key in `m?[key()]`.
- Build JSON objects with exact numbers. Inserting a nonfinite Float raises `NONFINITE_JSON` before dispatch.
- [RFC 011](decisions/011-immutable-map-snapshots.md) changes snapshot, compiled and runner versions and introduces ABI 3 and RLS3. [Verification](versions/021-map-json/verification.md) covers JVM recovery. Native qualification follows in 025.

### 2026-12-30 — 020 List construction, indexing and slices

- Use `xs[-1]` for the last item or `xs[1..]` for the tail. Append returns a new list. Give empty literals an element type and omit the trailing comma.
- Strict invalid bounds close execution with `LIST_BOUNDS`. Use `xs?[i]` for an optional result. An absent receiver skips the selector. A present receiver evaluates both supplied bounds even if the first is absent.
- [Verification](versions/020-list-access/verification.md) covers JVM restarts, including crashes before and after checkpoint writes. The [RFC 010 amendment](decisions/010-panic-record.md#list-bounds-in-020) reuses the saved fields. Native checks follow in 025.

### 2026-12-30 — 019 Lazy defaults and optional navigation

- Use `person?.name ?? backup()` to evaluate a fallback only for absence. A present zero, empty string or false value skips it.
- Compare an optional with `none` in either order. A presence guard allows a required read until a possible write. Check the member name even if the receiver is absent.
- Resume a guarded branch with the types proven at that suspension point. [Verification](versions/019-optionals/verification.md) covers JVM restarts and rejection of forged absence before dispatch. The persisted format is unchanged. Native checks follow in 025.

### 2026-12-29 — 018 Exhaustive match and type tests

- Test expressions with `is` and `is not`. Use `is Type` and typed bindings in ordered match arms. A missing alternative now fails statically with RL2028. Subjectless conditions require a final wildcard. Bind whole records and extract fields in the body.
- Match the saved subject once. Keep pattern values and selected bindings across waits. The existing codecs and runtime tags are unchanged.
- VS Code highlights `match` and names missing alternatives. Inspect pattern bindings with LSP hover. [Verification](versions/018-exhaustive-match/verification.md) covers JVM recovery. Batch native checks follow in 025.

### 2026-12-29 — 017 Closed variant declarations

- Replace open family declarations with `sealed type Status = Pending | Paid`. Declare every member exactly once as a record in the same module with matching visibility.
- LSP and VS Code suggest visible sealed variant constructors, including aliases. IntelliJ requires a separately configured language client for these suggestions.
- Imported constructors keep the original nominal tag across suspension. Snapshot fields are unchanged. See [017 verification](versions/017-sealed-variants/verification.md).

### 2026-12-29 — 016 Constructor calls and field defaults

- Write `Point(1, y: 2)` or `Marker()`. The former brace constructor is rejected. Use `let Point { x } = p` and `for Point { x } in points` to read fields by name.
- Supplied arguments run once in written order. Omitted fields use defaults in declaration order, then implicit absence where allowed. A default cannot exit the constructor.
- Record names and fields keep their existing encoding. See [recovery and host verification](versions/016-record-construction/verification.md).

### 2026-12-29 — 023 Strict and optional numeric casts

- Convert a finite integral Float to the exact stored integer with `as Int`. Use `as? Int` for absence on fractional or nonfinite inputs. A resource limit still blocks execution.
- Identity casts preserve the value. `as Float` rounds large integers. Casts accept typed replies after validation. Group the cast before using a postfix operation.
- Invalid strict conversions persist `INVALID_NUMERIC_CAST` with the operator location. See [RFC 010](decisions/010-panic-record.md#numeric-casts-in-023) and [verification](versions/023-numeric-casts/verification.md). No format or ABI bump.

### 2026-12-29 — 015 Aliases, unions and ordered products

- Name a type with `type Row = Int & Int`. Use `None` for the type of `none`. Unions remove duplicate alternatives and preserve distinct numeric tags.
- Parenthesize product values. Write `(a & (b & c))` to keep the last pair together. Destructure nested pairs in bindings and loops. Product expressions in match arms use product equality.
- A contiguous `and` chain groups collected values to the left. A named or parenthesized inner join retains its grouped value.
- Use worker snapshot 4, ReLang-step/8, reference snapshot 5 and ReLang-runner/6. See [RFC 012](decisions/012-ordered-products.md) and [verification](versions/015-type-algebra/verification.md). The native ABI stays at 2.

### 2026-12-29 — 014 Parse integers and guard individual operators

- Parse signed decimal text with `Int.parse(s: "1_999")`. Invalid text within budget returns `none`.
- Use `+?`, `-?`, `*?`, `/?` and `%?` to guard an individual operation. Both operands run, even when the first is absent. A field access binds before unary minus.
- Guarded integer division by zero and checked time overflow return `none`. Float division retains IEEE behavior. Operand panics and resource limits still propagate.
- See [recovery and verification](versions/014-safe-arithmetic/verification.md). The persisted layout is unchanged.

### 2026-12-29 — 013 Exact integers and terminal panic

- Compute signed integers exactly within the selected resource profile. Convert
  Int to Float explicitly for mixed arithmetic. Time stays in signed 64-bit milliseconds.
- Commit a single located panic for evaluated integer division or remainder by zero,
  time division by zero and time overflow. Stop new sends while retaining provider evidence.
- Check numeric inputs, integer magnitude and checkpoint size. Retain oversized
  receipts and replay the original event after a sufficient profile increase.
- Rebuild modules and use matching SDK and native ABI 2 artifacts. See
  [formats and recovery checks](versions/013-integer-panic/verification.md).

### 2026-12-29 — 065 Python SDK

- Build one platform wheel with the production library. Use `relang.core`
  for direct compiled steps and `relang.runner` for async actions with
  native checkpoint recovery.
- Register handlers, keep delivery identities across restarts and reconcile
  receipts without rerunning the action. The managed runner checks nested
  values and pending joins before replacing a checkpoint.
- Rebuild matching artifacts after this core identity change. No new
  language syntax, ABI version or persisted format.
- [SDK and examples](../relang-python/README.md) · [Verification](versions/065-python-sdk/verification.md)

### 2026-12-29 — 064 Core and runner in one librelang

- Embed the file-backed runner through its own C API alongside direct step ABI 1.
  Core and runner remain separate modules. Both use the same execution engine.
- Poll for newly authorized work, reconcile uncertain attempts and use
  `nextWakeAt` and `recovery` to schedule the next call. Reading the result
  again never repeats a command.
- Managed ABI 1 accepts scripts and excludes signal ingress and named entry points.
  Existing saved formats and runtime tags are unchanged.
- [Native API](../relang-native/README.md) · [RFC 009](decisions/009-native-runner.md) · [Verification](versions/064-native-runner/verification.md)

### 2026-12-29 — 066 Remove manual checkpoints and handle helpers

- Remove the `checkpoint` statement and the built-ins `resolved(value)` and
  `pending()`. These names are available for ordinary declarations.
  Create handles through operations and inspect them with `isResolved()`.
- Suspension at a wait still saves the continuation with `--state-out`.
  An input-only resume can preview one event without committing progress.
- Keep the existing wire layouts. Reject manual stop markers before dispatch.
  See [operation waits and recovery](versions/066-remove-checkpoint-and-helpers/verification.md).

### 2026-12-29 — 063 Separate relang-runner module

- Move the managed worker, file stores and launcher into `relang-runner`.
  Embedders can still run the transition engine with `relang-core` alone.
- Persist the event and its first emission time before evaluation. Recover
  commands with their original keys and reconcile uncertain deliveries.
  An admitted deadline prevents a competing send on the same request.
- Keep the checkpoint and its new `ReLang-managed-inbox/1` sidecar together.
  See the [crash and replay checks](versions/063-runner-module/verification.md).
  The compiled module format and native step ABI are unchanged.

### 2026-12-29 — 062 Deterministic transition engine

- Resolve aliases and decide whether to resume in one shared engine.
  Within an event, `now()` returns its first emission time. Replaying a
  confirmed receipt preserves checkpoint bytes and emits no new work.
- Keep a losing timer live while its owner runs. Delay signal matching
  when a ready continuation awaits reconciliation. Preserve committed
  evidence if awakened code fails. See the [recovery tests](versions/062-transition-engine/verification.md).
- No new wire fields or ABI changes. The managed runner does not yet
  persist the event envelope before evaluation.

### 2026-12-29 — 061 Unified execution protocol

- Project compiled steps and managed worker snapshots into typed events,
  ordered commands and four input outcomes. Derive command keys from the
  final batch and reject foreign envelopes.
- Verify first-emission deadlines, blocked inputs and delivery retries in
  [protocol fixtures](versions/061-execution-protocol/verification.md).
  The shared engine and durable managed inbox remain scheduled for 062 and 063.
  Guest syntax, checkpoint formats and the native ABI are unchanged.

### 2026-12-29 — Same-line statement separators

- Separate consecutive statements with a newline or `;`, including after a
  control block. Write `while ready { run() }; finish()`. A missing separator
  reports `RL1002` at the second statement. This includes numeric prefixes
  such as `1e` that leave an identifier. A trailing `;` preserves the result.

### 2026-12-28 — 012 Execution identity and host lifecycle

- Read `self.id`, `self.createdAt` and the absent root `self.parentId`.
  Inspect their types in the language server. Compare timestamps and test
  optional strings for absence.
- Persist checked starts before execution. Inspect suspension reasons and
  pending work without raw payloads. Keep blocked resumes unchanged.
  Cancel an owner while preserving later evidence and fencing new sends.
- Use worker snapshot 2, step snapshot 3 and `ReLang-runner/4`.
  See [RFC 006](decisions/006-execution-lifecycle.md) and
  [verification](versions/012-execution-lifecycle/verification.md).

### 2026-12-28 — 011 Commit one event and its whole command batch

- Commit a single reply, signal match or timer firing with the resulting
  continuation and commands. Preserve arrival order across restarts.
- Keep the terminal result fixed while surviving commands finish. Failed
  owners suppress new sends. Reconcile interrupted sends by operation ID.
- Submit one protobuf request per process with `--step`. See [RFC 005](decisions/005-event-commit.md)
  and [verification](versions/011-event-commit/verification.md) for the new
  step snapshot, runner journal and limits on retained operation history.

### 2026-12-28 — 010 Resume the matching build

- Reject mismatched compiler identities before loading step modules. Verify
  the saved format, libraries, module and action signatures before delivery.
- Keep rejected records intact. Restore the original build and bindings to
  resume. New starts require matching compiler output. See [RFC 004](decisions/004-matching-build.md)
  and [verification](versions/010-build-identity/verification.md).

### 2026-12-28 — 009 Imports, visibility and re-exports

- Resolve aliases, namespaces and re-exports across source-root-relative files.
  Keep private bindings local and reject cycles, ambiguity and incomplete sealed exports.
- Preserve the original file and position through linking. Refresh dependent LSP
  diagnostics and definition navigation when unsaved modules change.
- Pin the selected entry and complete bundle for recovery. See
  [RFC 003](decisions/003-linked-module-bundles.md) and [verification](versions/009-module-graph/verification.md).

### 2026-12-28 — 008 Run a named module function

- Select a public entry from a source-root-relative `.relang` module with scalar constants.
- Check transferable signatures and positional arguments before defaults or commands.
  Resume the same entry and inputs. See [RFC 002](decisions/002-named-entry-contracts.md).
- Compile standalone programs to a fresh destination and run them without the source tree.
- Open modules and scripts in both editors. See [verification](versions/008-module-entry/verification.md).

### 2026-12-28 — 007 Lines, blocks and loop control

- Start calls and return values on the same line as the preceding name or keyword.
  A leading minus starts a new expression. A trailing minus continues subtraction.
- End a block with an expression to produce a value. A final statement yields Unit.
- Iterate lists in order with fresh immutable bindings. Preserve the list, position and pending operands across suspension.
- Keep `break` and `continue` inside the current collection predicate. Targeting a loop outside `find`, `any` or `all` produces RL2017.
- Convert proven integers with `as Float` through field chains, fields of loop or traversal items and lists returned by calls.
- See [verification](versions/007-statement-boundaries/verification.md) for editor, worker and native results.

### 2026-12-28 — 006 Immutable let and mutable var

- Declare a mutable local with the reserved keyword `var`. Keep `let`, parameters and iteration variables immutable.
- Warn when a mutable local has no assignments. Resolve nested writes to the nearest binding.
- Show a local declaration's type on hover and offer checked edits from `let` to `var` for reassignment and from `var` to `let` for unwritten locals.
- See [verification](versions/006-visible-mutation/verification.md) for editor and recovery evidence.

### 2026-12-28 — 005 Typed functions and ordered defaults

- Bind positional and named arguments to required slots, including a required slot after a default.
- Evaluate supplied arguments in source order and omitted defaults in declaration order. Preserve progress across suspension.
- Check declared function results and exact numeric tags at typed destinations. Use a Float literal or an explicit conversion for a Float slot.
- Warn once per resolved call with repeated positional parameter types and suggest labels in source order.
- See [verification](versions/005-function-contracts/verification.md) for host evidence and checkpoint compatibility.

### 2026-12-28 — 004 Located diagnostics across hosts

- Locate static and runtime diagnostics at the relevant expression. Include type information, related locations and numeric guidance.
- Show uncertain fixes as advice. Recheck a duplicate final semicolon against the current document before offering a versioned edit.
- Identify an unclosed string at the opening quote. Report invalid escapes separately.
- See [verification](versions/004-diagnostic-locations/verification.md) for host coverage and limitations.

### 2026-12-28 — 003 Checked string interpolation

- Interpolate `$name` and balanced `${expression}` once in source order. Retain the prefix across recovery.
- Escape literal dollars and physical line breaks. RL2014 identifies malformed embedded input.
- See [verification](versions/003-interpolation/verification.md) for host coverage and limitations.

### 2026-12-27 — 002 Scalar tokens and explicit conversion to Float

- Convert a proven Int with `as Float`. Large integers can round.
- Rename bindings called `as`, use one separator between digits and
  declare optional slots for absent values. Keep byte literals on one line.
- See [verification](versions/002-literal-boundaries/verification.md) for host coverage and limitations.

### 2026-12-27 — 001 Minute literals and digit separators

- Write `1m` for `1min` or `1_0m` for ten minutes. All duration units accept
  single underscores between digits. Overflow still reports RL2021.
- Separate a number from a following identifier with a newline or semicolon
  when upgrading scripts such as `let m = 7; 1m`. Keep the matching build for
  existing executions. See [migration and host checks](versions/001-duration-minutes/verification.md).

### 2026-12-27 — 000 Functional baseline

- Accept the minimum signed Int, report RL2021 for overflowing integer and duration literals,
  and preserve large Float values in interpolated strings.
- Repair compiler distribution and exact source embedding. Keep the compiler's sibling
  dependencies together. Retain the matching runtime for existing worker snapshots.
  The snapshot schema and step ABI are unchanged.
- Add a local reference runner that delivers one correlated reply at a time. Exercise shared
  cases on JVM and native launchers and test recovery across processes.
- Correct language server diagnostics and fixes, TextMate scopes, VS Code lifecycle and
  IntelliJ editing. Test the packaged integrations and execute the documentation examples.
- Add `verifyFast` and `verifyAll` to Gradle and CI. See the [plan](versions/000-baseline/plan.md),
  [verification](versions/000-baseline/verification.md) and [coverage limits](COMPLIANCE.md).
