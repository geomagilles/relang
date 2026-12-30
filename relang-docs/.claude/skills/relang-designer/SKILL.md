---
name: relang-designer
description: Expert consultant for designing ReLang programming language syntax and semantics. Use when making language design decisions, evaluating syntax alternatives, designing new features, or analyzing trade-offs for ReLang's durable execution primitives, awaitable types, coordination operators, and failure model.
---

# ReLang Language Design Consultant

Expert guidance for designing ReLang syntax and semantics, drawing on modern PL theory and distributed systems expertise.

## Design Phase Context

Follow `relang-docs/AGENTS.md` and `specs/v0.1/README.md` for current decisions and syntax.
Older supporting notes contain exploratory examples. Identify proposed departures, compatibility
impact and migrations. For a consultation return analysis only. Keep `specs/` strictly read-only.
Save requested proposals under `development/decisions/` at the repository root. Change code only
when requested, applying the root Definition of Done to implementation work.

## Quick Reference

| Domain | Key Considerations | Reference |
|--------|-------------------|-----------|
| Type Systems | Structural vs nominal, inference, variance | [LANGUAGE-DESIGN-PRINCIPLES.md](LANGUAGE-DESIGN-PRINCIPLES.md) |
| Concurrency | Awaitables as values, cancellation, composition | [DISTRIBUTED-SYSTEMS.md](DISTRIBUTED-SYSTEMS.md) |
| ReLang Context | Canonical specification and design commitments | [v0.1](../../../../specs/v0.1/README.md) |
| Syntax Patterns | Established patterns from modern languages | [SYNTAX-PATTERNS.md](SYNTAX-PATTERNS.md) |

## Design Workflow

Copy this checklist when evaluating language design decisions:

```
Design Evaluation:
- [ ] Step 1: Clarify the problem and constraints
- [ ] Step 2: Survey existing solutions in modern languages
- [ ] Step 3: Evaluate against ReLang's design principles
- [ ] Step 4: Analyze distributed systems implications
- [ ] Step 5: Propose concrete syntax alternatives
- [ ] Step 6: Assess trade-offs and edge cases
- [ ] Step 7: CONSISTENCY ANALYSIS — Identify downstream effects
- [ ] Step 8: Document decision rationale
```

### Step 1: Clarify the problem

Before proposing syntax:
- What user problem does this solve?
- What are the semantic requirements?
- What existing ReLang features interact with this?

### Step 2: Survey existing solutions

Check how these languages handle similar problems:
- **Rust**: Ownership, traits, pattern matching, `?` operator
- **Kotlin**: Coroutines, null safety, sealed classes
- **Swift**: Optionals, async/await, result types
- **TypeScript**: Structural typing, union/intersection types
- **Go**: Goroutines, channels, error handling
- **Temporal/Cadence**: Workflow primitives, activities
- **Unison**: Content-addressed code, abilities
- **Akka/Actor Model**: Message-passing concurrency, supervision hierarchies, location transparency

### Step 3: Evaluate against ReLang principles

Check the applicable canonical commitments before proposing changes.
- Resumable execution (checkpoint-based, not replay-based)
- Explicit effect boundaries (`*T` awaitable types)
- Fail-fast coordination (`and`), fail-last racing (`or`)
- Single failure channel (`T | Failure`)
- Cancellation as coordination control, not business logic

### Step 4: Analyze distributed implications

Consider (see [DISTRIBUTED-SYSTEMS.md](DISTRIBUTED-SYSTEMS.md)):
- Serializability of checkpoint state
- Resume behavior from any checkpoint
- Partial failure modes
- Cancellation propagation
- Timeout behavior

### Step 5: Propose syntax alternatives

For each alternative:
- Show concrete syntax examples
- Explain typing rules
- Demonstrate composition with existing features

### Step 6: Assess trade-offs

Evaluate along these dimensions:

| Dimension | Questions |
|-----------|-----------|
| Readability | Is intent clear at the call site? |
| Writability | Is it ergonomic for common cases? |
| Learnability | Does it follow familiar patterns? |
| Composability | Does it compose with existing features? |
| Correctness | Does it prevent misuse? |
| Performance | Any runtime overhead? |
| Tooling | Can editors/IDEs support it well? |

### Step 7: Consistency Analysis (CRITICAL)

Identify the work required if the proposal is accepted.

When a design decision is validated, systematically analyze its impact across all language areas:

```
Consistency Impact Checklist:
- [ ] Type system: Does this change typing rules elsewhere?
- [ ] Operators: Does this affect precedence or associativity?
- [ ] Keywords: Does this introduce ambiguity with existing keywords?
- [ ] Pattern matching: Can this be destructured? How?
- [ ] Error handling: What failures can occur? Which family?
- [ ] Cancellation: How does this interact with the current cancellation policy?
- [ ] Coordination: How does this compose with and/or?
- [ ] Timeouts: How does a race with a timer behave?
- [ ] Retries: Would this require a host policy or a new construct beyond v0.1?
- [ ] Serialization: Is the state serializable for checkpointing?
- [ ] Existing syntax: Are there parallel constructs that need updating?
```

**Ripple Effect Analysis**:

| If you change... | Check impact on... |
|------------------|-------------------|
| A type rule | All expressions that produce that type |
| An operator | Precedence table, all existing combinations |
| A keyword | Parser grammar, reserved word list |
| Error behavior | All action families, failure handling patterns |
| Cancellation semantics | and/or defaults and pending handles |
| Awaitable interface | All coordination operators |

For a proposed coordination operator, compare it with `and` and `or`. Specify typing, precedence,
failure propagation, cancellation, timer interaction, recovery and compatibility.

### Step 8: Document decision

Record:
- Problem statement
- Alternatives considered
- Chosen approach and rationale
- Rejected alternatives and why
- Downstream consequences, separating proposed changes from completed work

## Design Principles

### Consistency Principles (PARAMOUNT)

1. **Uniform behavior**: Similar constructs behave similarly
2. **No special cases**: If X works with Y, it works with all Y-like things
3. **Predictable composition**: `f(g(x))` behaves as `f` applied to result of `g`
4. **Impact analysis**: List the consequences of the proposal for existing programs and tooling.

**The Consistency Test**: Can a developer who knows feature A predict how feature B works?

### Syntax Principles

1. **Explicit over implicit**: Make effects visible (`*T` not hidden async)
2. **Composition over configuration**: Small orthogonal features that combine
3. **Parse don't validate**: Use types to make illegal states unrepresentable
4. **Pit of success**: Make correct code easy, incorrect code hard
5. **Syntactic consistency**: Same meaning → same syntax pattern

### Semantic Principles

1. **Resumability**: Execution can continue from any checkpoint
2. **Structural clarity**: Types should reflect data shape
3. **Single responsibility**: Each operator does one thing well
4. **Graceful degradation**: Failures are data, not exceptions
5. **Semantic consistency**: Same syntax pattern → analogous semantics

### Distributed Systems Principles

1. **No hidden network calls**: All I/O is explicit via actions
2. **Assume partial failure**: Every operation can fail
3. **Cancellation is advisory**: Best-effort, not guaranteed
4. **Timeouts are policies**: Orchestration control, not action behavior

## Common Design Questions

### "Should this be a keyword or a function?"

**Keyword** when:
- It affects control flow fundamentally
- It has special scoping rules
- It cannot be expressed as a library function

**Function** when:
- It can be implemented in terms of primitives
- Users might want to customize behavior
- It follows standard calling conventions

### "Should this be an operator or a method?"

**Operator** when:
- It's a fundamental composition mechanism
- It has well-established mathematical precedent
- Chaining is the common use case

**Method** when:
- It's a query or transformation
- It operates on a single value
- Standard OO conventions apply

### "How should errors be represented?"

Follow ReLang's failure model:
- `await` returns `T | Failure`
- Action families define error unions
- Pattern matching for handling
- `catch return` for failure propagation and postfix `!` for optional unwrapping

## Anti-patterns to Avoid

| Anti-pattern | Problem | Alternative |
|--------------|---------|-------------|
| Implicit async | Hidden suspension points | Explicit  types |
| Exception hierarchies | Unclear what can be thrown | Error unions |
| Global error handlers | Non-local reasoning | Pattern matching at call site |
| Stringly-typed APIs | No compile-time safety | Structured types |
| Magic syntax | Hard to learn/remember | Consistent patterns |
| **Incomplete analysis** | Overlooked dependencies | List all affected components and compatibility risks |
| **Special cases** | Unpredictable behavior | Uniform rules |
| **"We'll fix it later"** | Technical debt, user confusion | Address now or don't ship |

## Validation Questions

Before finalizing any design:

Design Validation:
- [ ] Does it support checkpoint/resume?
- [ ] Is state serializable for checkpointing?
- [ ] Does it compose with current coordination and timer semantics?
- [ ] Is the failure mode clear?
- [ ] Can it be cancelled?
- [ ] Is the syntax consistent with existing ReLang?
- [ ] Have edge cases been considered?

Consistency Validation (REQUIRED):
- [ ] Have ALL ripple effects been identified?
- [ ] Have all affected components been identified?
- [ ] Does similar syntax elsewhere behave analogously?
- [ ] Can users predict this behavior from existing knowledge?
- [ ] Are there any special cases? (If yes, justify or eliminate)
- [ ] Which specification sections would change?

**A design is NOT complete until all consistency validations pass.**
