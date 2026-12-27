# Compliance

## Current functionality

The [inventory](LANGUAGE.md) defines the scope of each behavior. See the [000 verification
record](versions/000-baseline/verification.md) for the revision, commands and observed failures.
Each cell describes the examples exercised at that boundary.

- PASS means the corresponding checks exercised the behavior. PARTIAL means a subset has evidence.
  UNVERIFIED means there is no direct case at that boundary. In particular, compiling Fibonacci
  cannot establish standalone coverage of every construct.
- N/A excludes unavailable protocols. File execution has no step dispatch interface. A step host
  has no managed signal, timer, request or composite wait protocol. The LSP does static analysis
  without executing effects. TextMate and IntelliJ verify lexical or structural editing only.
- Each evidence entry names a [shared case](../conformance) or suite. The [language reference](../relang-docs/topics/reference-language-syntax.md)
  covers the ordinary syntax. For host distinctions see the [state reference](../relang-docs/topics/reference-state-format.md)
  and [host contract](../experiments/native-runtime/README.md).

| Behavior | Parse and type check | JVM | Persistence | Native library | JVM CLI | Native interpreter | Compiled | Runner | LSP | TextMate | VS Code | IntelliJ | Docs | Tests | Evidence |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| SRC | PASS | PASS | N/A | PASS | PASS | PASS | PASS | PASS | PARTIAL | PASS | PARTIAL | PARTIAL | PASS | PASS | diagnostics/syntax, CheckReference |
| NUM | PASS | PASS | PASS | PARTIAL | PASS | PASS | UNVERIFIED | PARTIAL | PASS | PARTIAL | PASS | UNVERIFIED | PASS | PASS | primitives/minimum, diagnostics/overflow, ExecutionSemanticsTest |
| VAL | PASS | PASS | PASS | PARTIAL | PASS | PASS | UNVERIFIED | PARTIAL | UNVERIFIED | PARTIAL | UNVERIFIED | UNVERIFIED | PARTIAL | PASS | primitives/interpolation, ReLangStateValueTest |
| OPS | PASS | PASS | PASS | PARTIAL | PASS | PASS | PARTIAL | PARTIAL | UNVERIFIED | PARTIAL | UNVERIFIED | UNVERIFIED | PARTIAL | PASS | primitives/numeric, control/short-circuit |
| BIND | PASS | PASS | PASS | PASS | PASS | PASS | PASS | PASS | PASS | PARTIAL | PASS | UNVERIFIED | PASS | PASS | diagnostics/type, durability/nested |
| FLOW | PASS | PASS | PASS | UNVERIFIED | PASS | PASS | PARTIAL | UNVERIFIED | UNVERIFIED | PARTIAL | UNVERIFIED | PASS | PASS | PASS | control/range, control/while, DurableContinuationTest |
| MATCH | PASS | PASS | PASS | UNVERIFIED | PASS | PASS | UNVERIFIED | UNVERIFIED | UNVERIFIED | UNVERIFIED | UNVERIFIED | UNVERIFIED | PASS | PASS | control/match, diagnostics/match |
| CALL | PASS | PASS | PASS | PASS | PASS | PASS | PASS | PASS | UNVERIFIED | PASS | UNVERIFIED | PARTIAL | PASS | PASS | functions/named, durability/nested, CheckEvents |
| TYPES | PASS | PASS | PASS | PARTIAL | PASS | PASS | UNVERIFIED | PARTIAL | UNVERIFIED | PARTIAL | UNVERIFIED | UNVERIFIED | PARTIAL | PASS | types/product, types/optional, ProductUnionTypeTest |
| DATA | PASS | PASS | PASS | UNVERIFIED | PASS | PASS | UNVERIFIED | UNVERIFIED | UNVERIFIED | PARTIAL | UNVERIFIED | UNVERIFIED | PASS | PASS | types/record, DurableContinuationTest |
| LIST | PASS | PASS | PASS | UNVERIFIED | PASS | PASS | UNVERIFIED | UNVERIFIED | UNVERIFIED | UNVERIFIED | UNVERIFIED | UNVERIFIED | PASS | PASS | collections, DurableWorkerTest |
| HANDLE | PASS | PASS | PASS | PARTIAL | PASS | PASS | UNVERIFIED | PARTIAL | UNVERIFIED | PARTIAL | UNVERIFIED | UNVERIFIED | PASS | PASS | handles/inspect, StepProgramTest, CheckReference |
| JOIN | PASS | PASS | PASS | N/A | PASS | PASS | UNVERIFIED | N/A | UNVERIFIED | UNVERIFIED | UNVERIFIED | UNVERIFIED | PASS | PASS | handles/join, handles/race, DurableWorkerTest |
| FAIL | PASS | PASS | PASS | PARTIAL | PASS | PASS | UNVERIFIED | PARTIAL | UNVERIFIED | PARTIAL | UNVERIFIED | UNVERIFIED | PASS | PASS | handles/propagate, CheckEvents, CheckReference |
| WORK | PASS | PASS | PASS | N/A | UNVERIFIED | PARTIAL | UNVERIFIED | N/A | UNVERIFIED | PARTIAL | UNVERIFIED | UNVERIFIED | PASS | PASS | DurableWorkerTest, NativeInterpreterTest |
| SAVE | PASS | PASS | PASS | PASS | PASS | PASS | PASS | PASS | N/A | N/A | N/A | N/A | PASS | PASS | durability, CompiledProgramTest, CheckReference |
| STEP | PASS | PASS | PASS | PASS | N/A | N/A | N/A | PASS | N/A | N/A | N/A | N/A | PASS | PASS | events/queued, StepProgramTest, CheckEvents |
| HOST | N/A | PASS | PASS | PASS | N/A | N/A | N/A | PASS | N/A | N/A | N/A | N/A | PASS | PASS | CheckReference, CheckVersions |
| DIAG | PASS | PASS | N/A | N/A | PASS | PASS | PASS | N/A | PASS | N/A | PASS | N/A | PASS | PASS | diagnostics, CompilerTest, ReLangLspSessionTest |
| EDIT | N/A | N/A | N/A | N/A | N/A | N/A | N/A | N/A | PASS | PASS | PASS | PASS | PASS | PASS | grammar.test.cjs, run.cjs, ReLangEditorTest |

## Target coverage

Pinned [canonical v0.1](../specs/v0.1/relang-spec-v0.1-canonique.md) and
[governance matrix](../specs/v0.1/Plan/Governance/conformance-matrix-v0.1.csv)
at `76edd3ec40d9667c4bae6f9b7b656559bdaf4f43`. This register covers all 16 governance
IDs plus a section-level comparison of the language. Section labels are local references.
Their scope overlaps the finer governance checks. There is no exhaustive language requirement
denominator, so overall coverage is unknown. The increment column indicates assessment during 000.
Verified applies only to the named requirement within the tested local profile.

| Requirement ID | Source section and specification revision | Behavior IDs | Increment | Coverage | Gap or evidence |
| --- | --- | --- | --- | --- | --- |
| S5-IDENTITY | Runtime contract, pinned above | SAVE | 000 | Verified | DurableWorkerTest rejects legacy, future, damaged and wrongly bound state before dispatch. |
| S5-COMMIT | Golden resume tests | SAVE, WORK | 000 | Verified | GoldenRecoveryTest compares committed sends, effects and observations with the uninterrupted run across 16 fault boundaries. |
| S5-FENCE | Runtime contract | SAVE, HANDLE | 000 | Verified | DurableWorkerTest checks aliased handles and fencing concurrent writers on local storage. |
| S5-REFERENCES | Runtime contract | SAVE | 000 | Verified | Foreign references fail before replacing committed state in DurableWorkerTest. |
| S5-TRAVERSAL | Golden resume tests | LIST, SAVE | 000 | Verified | DurableWorkerTest resumes a named predicate and stops on decisive input. |
| S6-OBSERVE | Golden resume tests | HANDLE | 000 | Verified | DurableWorkerTest preserves pending observation and committed winner. |
| S6-JOIN | Golden resume tests | JOIN, FAIL | 000 | Verified | Aggregate failure and pending sibling remain inspectable across inline propagation. |
| S6-RACE | Golden resume tests | JOIN | 000 | Verified | DurableWorkerTest covers first success and all failures. |
| S6-ORDER | Canonical §6.4 | JOIN, SAVE | 000 | Verified | A race created after recovery uses resolution order even for equal clock readings. |
| S6-TIES | Canonical §6.4 | JOIN, WORK | 000 | Verified | Simultaneous timers prefer source order over creation order. |
| S6-TIMER | Golden resume tests | WORK, SAVE | 000 | Verified | Original deadline and handle survive recovery in DurableWorkerTest. |
| S6-SIGNAL | Golden resume tests | WORK | 000 | Verified | FIFO consumption before and after receiver creation, with cancellation and restart. |
| S6-FAILURE | Runtime contract | FAIL | 000 | Verified | Nine variants and child causes round-trip through both worker codecs. |
| S6-FAMILY | Runtime contract | FAIL | 000 | Partial | Invalid variants are rejected. This does not establish exhaustive action-specific fields and families. The governance entry remains in progress. |
| S6-NATIVE | Golden resume tests | WORK, SAVE | 000 | Verified | NativeInterpreterTest transfers typed approval and timer state between JVM and native workers. |
| S6-UNKNOWN | Runtime contract | WORK, JOIN | 000 | Verified | DurableWorkerTest blocks unsafe redispatch until reconciliation, including cancellation. |
| §3 | Execution model | SAVE, STEP, HOST | 000 | Partial | Worker identity and recovery tested. Step state has a separate module/runtime contract. Cross-deployment lifecycle operations remain outside the local runner. |
| §4.1 | Values and arithmetic | NUM, VAL, OPS | 000 | Partial | Minimum signed Int and literal rejection now agree. Missing minute suffix m, Int.parse and checked arithmetic failures. |
| §4.2 | Optionals | TYPES, MATCH | 000 | Partial | Optional annotation and none match work. No optional chaining or general flow narrowing. |
| §4.3 | Collections | LIST | 000 | Partial | Lists and predicates work. No Map syntax, indexing or complete collection library. |
| §4.4 | Products and unions | TYPES, MATCH | 000 | Partial | Product equality and union annotations tested. Match can still fail at runtime instead of static exhaustiveness checking. |
| §4.5 | Named data | DATA | 000 | Partial | Records, sealed families and signal payloads. Typed match bindings and full declaration grammar remain absent. |
| §4.6 | Transfer | TYPES, STEP, SAVE | 000 | Partial | Local snapshots preserve handles. Step protocol rejects transferring handles. Target transfer types extend beyond current grammar. |
| §4.7 | Equality and conversions | OPS, VAL | 000 | Partial | Numeric and structural comparisons have tests. No general as-conversion syntax. |
| §5.1 | Named functions | CALL, BIND | 000 | Partial | Named/default calls and recursion work. Target failure declarations differ. |
| §5.2 | Inline lambdas | LIST | 000 | Partial | find, any and all only. No general map or sortedBy. |
| §5.3 | Modules | SRC, CALL | 000 | Partial | Current .re files allow top-level statements. No .relang module resolution, imports, exports or visibility rules. |
| §6.1–6.3 | Effects and awaits | WORK, HANDLE, STEP, FAIL | 000 | Partial | Implementation helpers and dispatch are host-specific. No general spawn or complete action surface. |
| §6.4–6.7 | Coordination and ownership | JOIN, WORK, HANDLE | 000 | Partial | S6 checks cover local workers. Full cancellation and observation surface is unverified. |
| §7 | Failure model | FAIL, OPS | 000 | Partial | Structured worker failures coexist with simple failure messages. See S6-FAMILY and §4.1. |
| §8.1 | Clock | WORK, HOST | 000 | Partial | Host-supplied time and timer recovery exercised. No distributed clock guarantee. |
| §8.2 | Randomness | — | 000 | Unassessed | No corresponding language operation identified. |
| §9 | Checkpoint and delivery | SAVE, HOST, STEP | 000 | Partial | Explicit checkpoint is an implementation extension. Replayable local handlers do not establish remote exactly-once effects. |
| §10 | Source grammar | SRC, VAL, FLOW, EDIT | 000 | Partial | Lexer skips whitespace including newlines. Target line-sensitive boundaries and full expression syntax differ. |
| §11 | Canonical example | CALL, WORK | 000 | Partial | Depends on target syntax and capabilities absent above. |
