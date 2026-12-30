package com.relang.bytecode;

import com.relang.module.ModuleBundle;
import com.relang.module.ModuleLaunch;
import com.relang.nodes.IntegerLimits;
import com.relang.nodes.NumericRequirements;
import com.relang.proto.ResumableStateProtos.IntegerProfile;
import com.relang.proto.StepProtos.StepRequest;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class IntegerAccountingTest {
    private static final StepRequest START = StepRequest.newBuilder().setStart("tiny")
            .setIntegerProfile(IntegerLimits.defaults().toBuilder().setMagnitudeBits(1)).build();

    @Test
    void directEvalRejectsDefaultInputOverflowAndHonorsAnExplicitLargerProfile() {
        var limit = IntegerLimits.defaults().getNumericInputBytes();
        var source = Source.create("relang", "0".repeat(Math.toIntExact(limit)) + "1;");
        try (var context = Context.create("relang")) {
            var failure = assertThrows(PolyglotException.class, () -> context.eval(source));
            assertFalse(failure.isInternalError());
            assertEquals("ResourceLimit: input at literal@0", failure.getMessage());
            var larger = IntegerLimits.defaults().toBuilder().setNumericInputBytes(limit + 1).build();
            assertEquals(1, IntegerLimits.evaluate(larger, () -> context.eval(source)).asLong());
            assertThrows(PolyglotException.class, () -> context.eval(source));
        }
    }

    @Test
    void directEvalChecksMagnitudeInSkippedBranchesAndCachedSources() {
        var tiny = IntegerLimits.defaults().toBuilder().setMagnitudeBits(7).build();
        var source = Source.create("relang", "if false { let n = 128; }; 1;");
        try (var context = Context.create("relang")) {
            for (int attempt = 0; attempt < 2; attempt++) {
                var failure = assertThrows(PolyglotException.class,
                        () -> IntegerLimits.evaluate(tiny, () -> context.eval(source)));
                assertFalse(failure.isInternalError());
                assertEquals("ResourceLimit: bits at literal@19", failure.getMessage());
                assertEquals(1, context.eval(source).asLong());
            }
        }
    }

    @Test
    void cachedNamedEntryRechecksRawArgumentsUnderTheActiveProfile() {
        var bits = IntegerLimits.defaults().toBuilder().setMagnitudeBits(7).build();
        var input = IntegerLimits.defaults().toBuilder().setNumericInputBytes(2).build();
        var scalar = ModuleLaunch.prepare("app", "fn main(x: Int): Int = x", "app.main", "[128]");
        var nested = ModuleLaunch.prepare("app", "fn main(x: [Int]): Int = 1", "app.main", "[[128]]");
        var spelled = ModuleLaunch.prepare("app", "fn main(x: [Float]): Int = 1", "app.main", "[[1.000]]");
        try (var context = Context.create("relang")) {
            assertEquals(128, context.eval(scalar).asLong());
            assertEquals(1, context.eval(nested).asLong());
            assertEquals(1, context.eval(spelled).asLong());
            assertGuestLimit(context, scalar, bits, "bits at arguments[0]");
            assertGuestLimit(context, scalar, input, "input at arguments[0]");
            assertGuestLimit(context, nested, bits, "bits at arguments[0][0]");
            assertGuestLimit(context, nested, input, "input at arguments[0][0]");
            assertGuestLimit(context, spelled, input.toBuilder().setNumericInputBytes(3).build(),
                    "input at arguments[0][0]");
            assertEquals(128, context.eval(scalar).asLong());
        }
    }

    @Test
    void directArithmeticReportsGuestResourceLimit() {
        var source = Source.newBuilder("relang", "1 + 1;", "math.re").buildLiteral();
        try (var context = Context.create("relang")) {
            assertGuestLimit(context, source, START.getIntegerProfile(), "bits at math.re:2");
            assertEquals(2, context.eval(source).asLong());
        }
    }

    @Test
    void fusedCompoundUpdateChecksTheResultBeforeTheStore() {
        var source = Source.newBuilder("relang", "var n = 1; n += 1; n", "update.re").buildLiteral();
        try (var context = Context.create("relang")) {
            assertGuestLimit(context, source, START.getIntegerProfile(), "bits at update.re:13");
            assertEquals(2, context.eval(source).asLong());
        }
    }

    private static void assertGuestLimit(Context context, Source source, IntegerProfile profile, String detail) {
        var failure = assertThrows(PolyglotException.class,
                () -> IntegerLimits.evaluate(profile, () -> context.eval(source)));
        assertTrue(failure.isGuestException());
        assertFalse(failure.isInternalError());
        assertEquals("ResourceLimit: " + detail, failure.getMessage());
    }

    @Test
    void importedLiteralUsesOriginalFileAndUtf16OffsetAcrossReload() throws IOException {
        var lib = "// 🍋\r\nfn f(): Int = -70000";
        var bundle = new ModuleBundle("app", Map.of(
                "app", "// 🍋\nimport f from lib\nfn main(): Int = f()", "lib", lib));
        var checked = ModuleLaunch.validate(bundle, "app.main");
        var program = StepProgram.load(StepProgram.compileModule(bundle, "app.main"));
        for (var profile : java.util.List.of(IntegerLimits.defaults().toBuilder().setMagnitudeBits(8).build(),
                IntegerLimits.defaults().toBuilder().setNumericInputBytes(5).build())) {
            var failure = assertThrows(IntegerLimits.Breach.class,
                    () -> NumericRequirements.check(checked, bundle, profile));
            assertEquals("lib.relang:" + lib.indexOf("-70000"), failure.diagnostic().getLocation());
            assertEquals(failure.diagnostic(), program.step(START.toBuilder().setIntegerProfile(profile).build())
                    .getResourceLimit());
            var source = ModuleLaunch.prepare(bundle, "app.main", "[]");
            try (var context = Context.create("relang")) {
                var direct = assertThrows(PolyglotException.class,
                        () -> IntegerLimits.evaluate(profile, () -> context.eval(source)));
                assertEquals(failure.getMessage(), direct.getMessage());
            }
        }
    }

    @Test
    void reportsTheFirstOversizedLiteralInSourceOrder() {
        var profile = IntegerLimits.defaults().toBuilder().setNumericInputBytes(1).build();
        var script = com.oracle.truffle.api.source.Source.newBuilder("relang", "12; 34;", "module.re").build();
        var checked = com.relang.parser.ReLangTypeChecker.parseAndCheck(script);
        var failure = assertThrows(IntegerLimits.Breach.class,
                () -> NumericRequirements.check(checked, profile));
        assertEquals("literal@0", failure.diagnostic().getLocation());
    }

    @Test
    void sourceAndCompiledAdmissionCheckTokenSizeBeforeMagnitude() throws IOException {
        var request = START.toBuilder().setIntegerProfile(START.getIntegerProfile().toBuilder()
                .setNumericInputBytes(1)).build();
        var script = com.oracle.truffle.api.source.Source.newBuilder("relang", "2; 12;", "module.re").build();
        var checked = com.relang.parser.ReLangTypeChecker.parseAndCheck(script);
        var failure = assertThrows(IntegerLimits.Breach.class,
                () -> NumericRequirements.check(checked, request.getIntegerProfile()));
        var program = StepProgram.load(StepProgram.compile("2; 12;"));
        assertEquals("literal@3", failure.diagnostic().getLocation());
        assertEquals(failure.diagnostic(), program.step(request).getResourceLimit());
    }

    @Test
    void checksBuiltinBeforeArithmeticCanHideTheBreach() throws IOException {
        var program = StepProgram.load(StepProgram.compile("bodySize(b\"ab\") - 1;"));
        assertEquals("bits", program.step(START).getResourceLimit().getKind());
    }

    @Test
    void traversalMetadataDoesNotCountAsAnIntegerExpression() throws IOException {
        var program = StepProgram.load(StepProgram.compile("for n in [true, false] { n }; true;"));
        assertTrue(program.step(START).getState().getResult().getBoolValue());
    }
}
