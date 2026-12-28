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
- Location: `relang-core/src/test/java/com/relang/`
- Run: `./gradlew :relang-core:test`
- Debug: `./gradlew :relang-core:test --tests "com.relang.YourTestClass" --info`

For the current implementation, adapt this complete fixture from `ReLangResumabilityTest`.
The explicit checkpoint exercises the current runtime. Consult the target spec before using it
in language reference docs. Keep test host access confined to trusted fixtures.

```java
package com.relang;

import com.relang.nodes.SuspendedResult;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class YourFeatureTest {
    private final Context context = Context.newBuilder("relang")
            .option("engine.WarnInterpreterOnly", "false")
            .allowPolyglotAccess(org.graalvm.polyglot.PolyglotAccess.ALL)
            .build();

    @AfterEach
    void closeContext() {
        context.close();
    }

    private SuspendedResult suspend(String source) {
        var result = context.eval("relang", source);
        assertTrue(result.isHostObject());
        return assertInstanceOf(SuspendedResult.class, result.asHostObject());
    }

    private long resume(String source, SuspendedResult suspended) {
        context.getPolyglotBindings().putMember("resumeState", suspended);
        return context.eval("relang", source).asLong();
    }

    @Test
    void arithmetic() {
        assertEquals(3L, context.eval("relang", "1 + 2;").asLong());
    }

    @Test
    void variables() {
        assertEquals(30L, context.eval("relang", "let x = 10; let y = 20; x + y;").asLong());
    }

    @Test
    void checkpoint() {
        assertNotNull(suspend("let x = 10; checkpoint; x;").state());
    }

    @Test
    void resumeLocals() {
        var source = "let x = 10; checkpoint; x + 5;";
        assertEquals(15L, resume(source, suspend(source)));
    }

    @Test
    void resumeNestedCall() {
        var source = """
                fn inner() { checkpoint; return 42; }
                fn outer() { let x = inner(); return x + 1; }
                outer();
                """;
        assertEquals(43L, resume(source, suspend(source)));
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
- [ ] Checkpoint suspends correctly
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
./gradlew :relang-core:test --tests "YourTest" --info --stacktrace
```
