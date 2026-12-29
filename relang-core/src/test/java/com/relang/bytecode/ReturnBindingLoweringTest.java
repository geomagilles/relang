package com.relang.bytecode;

import com.oracle.truffle.api.source.Source;
import com.relang.nodes.SuspendedResult;
import com.relang.parser.ReLangTypeChecker;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.PolyglotException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReturnBindingLoweringTest {
    @Test
    void staticallyCheckedReturnsNeedNoRuntimeGuard() {
        var plan = lower("""
                fn block(xs: [Int]): [Int] { xs }
                fn expression(xs: [Int]): [Int] = xs;
                fn branched(flag: Bool, xs: [Int]): [Int] { if flag { xs } else { [1] } }
                fn explicit(flag: Bool, xs: [Int]): [Int] { if flag { return xs; } else { return [1]; } }
                """);
        assertEquals(0, bindingChecks(plan, "block"));
        assertEquals(0, bindingChecks(plan, "expression"));
        assertEquals(0, bindingChecks(plan, "branched"));
        assertEquals(0, bindingChecks(plan, "explicit"));
    }

    @Test
    void dynamicReturnsAndTypedStoresEachCheckTheValueOnce() {
        var plan = lower("""
                fn block(): [Int] { await request("items", 1, 1, 5s) }
                fn expression(): [Int] = await request("items", 1, 1, 5s);
                fn mixed(flag: Bool): [Int] { if flag { [1] } else { await request("items", 1, 1, 5s) } }
                fn declaration(): [Int] { let xs: [Int] = await request("items", 1, 1, 5s); xs }
                fn assignment(): [Int] { var xs: [Int] = [1]; xs = await request("items", 1, 1, 5s); xs }
                """);
        assertEquals(1, bindingChecks(plan, "block"));
        assertEquals(1, bindingChecks(plan, "expression"));
        assertEquals(1, bindingChecks(plan, "mixed"));
        assertEquals(1, bindingChecks(plan, "declaration"));
        assertEquals(1, bindingChecks(plan, "assignment"));
    }

    @Test
    void dynamicBranchStillRejectsAnInvalidValueAfterRestoration() throws Exception {
        var source = """
                fn mixed(flag: Bool): [Int] { if flag { [1] } else { await request("items", 1, 1, 5s) } }
                mixed(false);
                """;
        SuspendedResult saved;
        try (var context = Context.newBuilder("relang").allowAllAccess(true).build()) {
            SuspendedResult suspended = context.eval("relang", source).asHostObject();
            saved = SuspendedResult.fromProtoBytes(suspended.toProtoBytes());
        }
        var state = saved.state();
        state.getAwaitableTable().get(state.getAwaitedHandleId()).resolve("wrong");
        try (var context = Context.newBuilder("relang").allowAllAccess(true).build()) {
            context.getPolyglotBindings().putMember("resumeState", saved);
            var failure = assertThrows(PolyglotException.class, () -> context.eval("relang", source));
            assertTrue(failure.getMessage().contains("A typed binding requires [Int], got String."), failure::getMessage);
        }
    }

    private static BytecodePlan lower(String source) {
        var input = Source.newBuilder("relang", source, "return-binding.re").build();
        return BytecodeLowering.lower(ReLangTypeChecker.parseAndCheck(input));
    }

    private static long bindingChecks(BytecodePlan plan, String name) {
        var function = plan.functions().stream().filter(fn -> fn.name().equals(name)).findFirst().orElseThrow();
        return BytecodePlan.operations(function.body())
                .filter(op -> op instanceof BytecodePlan.Binary binary
                        && binary.operator().kind() == BytecodePlan.BinaryKind.CHECK_BINDING)
                .count();
    }
}
