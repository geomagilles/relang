---
name: test
description: Write JUnit tests for requested ReLang features, including checkpoint and resume behavior.
---

# Test Command

Create comprehensive tests for the requested feature or code.

Use JUnit for implementation behavior, including frame state and error paths. For observable language
contracts, reuse fixtures from the `conformance` skill across adapters. For stateful changes consult
`durability` and distinguish in-memory resume from restoration through the persisted format.
Run the focused tests and check the report for discovery, skips and failures.

For every confirmed code defect, including review findings, add or extend a regression test.
Reproduce the failure before the fix when feasible, then run the same case after the fix.
Check results, diagnostic ranges and relevant restart or event traces against the current contract.
Use the working revision for these checks. No archived build is needed for routine regression tests.
Probe adjacent uses of the same code path, including typed uses of inferred values and restoration
where applicable. Run the smallest affected suite during fixes and `verifyFast` for changes across
components. Leave the full delivery suites to the reviewed final candidate.

## ReLang Tests (JUnit 5)

**Location & Naming:**
- Test worker recovery in `relang-runner` with `./gradlew :relang-runner:test`. Use a real wait and deliver its event. Check both the pending handle and the settled result.
- Location for this fixture: `relang-core/src/test/java/com/relang/nodes/`
- Run: `./gradlew :relang-core:test`
- Debug: `./gradlew :relang-core:test --tests "com.relang.nodes.YourFeatureTest" --info`

Adapt this deterministic timer fixture from `com.relang.nodes.EngineReplayTest`.
For locals and nested calls, save a value before the await and check it in the returned product.
Use a named dispatch with a controlled completion for compiled step programs.

```java
package com.relang.nodes;

import com.relang.execution.ExecutionProtocol.*;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class YourFeatureTest {
    private static final Envelope START = new Envelope("job", "start", 100,
            new Start("job", List.of(), List.of(), false));

    private static <S> Applied<S> applied(Result<S> result) {
        if (result instanceof Applied<S> applied) return applied;
        throw new AssertionError(result);
    }

    @Test
    void delayedTimerUsesItsObservationForTheValueAndEmissionForTheContinuation() {
        var script = Source.create("relang", "let fired = await timer(1s); fired & now();");
        var waiting = applied(ManagedTransition.apply(script, "v1", null, START));
        var id = waiting.state().getAwaitedHandleId();
        assertEquals(List.of(new RegisterTimer(id, 1100)), waiting.commands());
        var early = new Envelope("job", "early", 2000, new TimerFired(id, 1099));
        assertInstanceOf(Rejected.class, ManagedTransition.apply(script, "v1", waiting.state(), early));
        var firing = new Envelope("job", "due", 2000, new TimerFired(id, 1500));
        var result = applied(ManagedTransition.apply(script, "v1", waiting.state(), firing));
        assertEquals(result, ManagedTransition.apply(script, "v1", waiting.state(), firing));
        var times = result.state().getTerminalResult().getProductValue();
        assertEquals(1500, times.getComponents(0).getTimestampMillis());
        assertEquals(2000, times.getComponents(1).getTimestampMillis());
        assertEquals(result, ManagedTransition.apply(script, "v1", result.state(), firing));
    }

}
```

## Best Practices

**Test structure:**
- Use descriptive names: `shouldDoSomethingWhenCondition`
- One assertion per test when practical
- Arrange-Act-Assert pattern
- Use `@BeforeEach` for context setup, `@AfterEach` for cleanup

**What to test:**
- Happy path execution
- Edge cases (empty blocks, zero values, max values)
- Error scenarios (division by zero, undefined variables)
- Checkpoint/resume state preservation
- Frame state across function boundaries

**What to avoid:**
- Testing ANTLR parser internals
- Testing Truffle framework behavior
- Brittle tests dependent on implementation details

**Test checklist:**
- [ ] Basic functionality works
- [ ] Edge cases handled
- [ ] Await suspends on a live operation
- [ ] Resume restores state correctly
- [ ] Nested function calls preserve state
- [ ] Loop iteration state preserved

**Run tests:**
```bash
# All tests
./gradlew test

# Specific test class
./gradlew :relang-core:test --tests "com.relang.ReLangTest"

# Specific test method
./gradlew :relang-core:test --tests "com.relang.ReLangTest.testArithmetic"

# With debug output
./gradlew :relang-core:test --tests "com.relang.nodes.YourFeatureTest" --info --stacktrace
```
