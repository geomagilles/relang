package com.relang.bytecode;

import com.relang.module.ModuleBundle;
import com.relang.module.ModuleLaunch;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.StepRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class LinkedEntryTest {
    private static final String ROOT = """
            import read as first from left
            import read as second from right
            fn main(): Int = first() + second()
            """;
    private static final String LEFT = """
            // 🍋
            private fn load(): Int { await dispatch("gate", 1); 20 }
            fn read(): Int = load()
            """;
    private static final String RIGHT = LEFT.replace("20", "22");

    private static StepRequest start(String args) {
        return StepRequest.newBuilder().setStart("run").addAllArguments(ModuleLaunch.arguments(args).stream()
                .map(StateValueCodec::toProto).toList()).build();
    }

    private static StepRequest advance(byte[] bytes, StepRequest request) throws Exception {
        var response = StepProgram.load(bytes).step(request);
        assertEquals(1, response.getCommandsCount());
        var gate = response.getCommands(0);
        assertEquals("gate", gate.getAction());
        assertTrue(response.getState().hasCheckpoint());
        return StepRequest.newBuilder().setState(response.getState()).setCompletion(
                Completion.newBuilder().setOperationId(gate.getOperationId()).setValue(gate.getArgument())).build();
    }

    @Test
    void rejectsUnresolvedDependencyBeforeAnyEffects() {
        var error = assertThrows(IllegalArgumentException.class, () ->
                ModuleLaunch.prepare("orders", "import price from shop.items\nfn main(): Int = price()", "orders.main", "[]"));
        assertTrue(error.getMessage().contains("shop.items"), error::getMessage);
    }

    @Test
    void sourceOffsetsUseExactCharactersAcrossMixedLineEndings() throws Exception {
        for (var prefix : java.util.List.of("import g from lib\r", "// 🍋\r\r\nimport g from lib\n")) {
            var bundle = new ModuleBundle("main", Map.of(
                    "main", prefix + "fn main(): Int { g() }",
                    "lib", "// x\nfn g(): Int { await dispatch(\"gate\", 1); 1 / 1 }"));
            var bytes = StepProgram.compileModule(bundle, "main.main");
            var point = ModuleFile.decode(bytes).program().points().values().stream()
                    .filter(pointInfo -> pointInfo.callee() == null).findFirst().orElseThrow();
            var section = point.site().location();
            assertEquals("lib.relang", section.getSource().getName());
            assertEquals(2, section.getStartLine());
            assertEquals("await dispatch(\"gate\", 1)", section.getCharacters().toString());
            var next = advance(bytes, start("[]"));
            assertEquals(1, StepProgram.load(bytes).step(next).getState().getResult().getLongValue());
        }
    }

    @Test
    void privateHelpersKeepTheirOwnSitesAcrossReloads() throws Exception {
        var sources = new HashMap<>(Map.of("orders", ROOT, "left", LEFT, "right", RIGHT));
        var bundle = new ModuleBundle("orders", sources);
        var bytes = StepProgram.compileModule(bundle, "orders.main");
        assertArrayEquals(bytes, StepProgram.compileModule(ModuleBundle.decode(bundle.encode()), "orders.main"));
        var points = ModuleFile.decode(bytes).program().points().values();
        var paths = points.stream().filter(point -> point.function().endsWith(".load") && point.callee() == null)
                .map(point -> {
                    var location = point.site().location();
                    assertEquals(2, location.getStartLine());
                    assertTrue(location.getCharacters().toString().contains("await dispatch"));
                    return location.getSource().getName();
                }).collect(Collectors.toSet());
        assertEquals(Set.of("left.relang", "right.relang"), paths);
        var first = advance(bytes, start("[]"));
        sources.put("right", RIGHT + "// change only the dependency\n");
        var changed = StepProgram.load(StepProgram.compileModule(new ModuleBundle("orders", sources), "orders.main"));
        assertEquals(StepException.Kind.WRONG_MODULE, assertThrows(StepException.class, () -> changed.step(first)).kind());
        var second = advance(bytes, first);
        var done = StepProgram.load(bytes).step(second);
        assertEquals(42, done.getState().getResult().getLongValue());
        assertEquals(0, done.getCommandsCount());
    }

    @Test
    void twoExportsOfOneFunctionStillPinTheSelectedEntry() throws Exception {
        var bundle = new ModuleBundle("orders", Map.of(
                "orders", "export read as first, read as second from prices",
                "prices", LEFT));
        var first = StepProgram.compileModule(bundle, "orders.first");
        var second = StepProgram.load(StepProgram.compileModule(bundle, "orders.second"));
        var suspended = advance(first, start("[]"));
        assertEquals(StepException.Kind.WRONG_MODULE, assertThrows(StepException.class, () -> second.step(suspended)).kind());
        assertEquals(20, StepProgram.load(first).step(suspended).getState().getResult().getLongValue());
    }

    @Test
    void entryChecksTheDeclaringModuleAndFieldType() throws Exception {
        var bundle = new ModuleBundle("orders", Map.of(
                "orders", """
                        import Box as Count from left
                        import Box as Price from right
                        fn read(x: Count, y: Price): Int = x.n
                        """,
                "left", "type Box { n: Int }", "right", "type Box { n: Float }"));
        var program = StepProgram.load(StepProgram.compileModule(bundle, "orders.read"));
        var args = "[{\"$type\":\"left.Box\",\"n\":42},{\"$type\":\"right.Box\",\"n\":2.0}]";
        assertEquals(42, program.step(start(args)).getState().getResult().getLongValue());
        for (var bad : java.util.List.of(args.replace("right.Box", "left.Box"), args.replace("2.0", "2"),
                args.replace("left.Box", "Box"), args.replace("42", "42.0"))) {
            assertThrows(IllegalArgumentException.class, () -> ModuleLaunch.prepare(bundle, "orders.read", bad));
            assertEquals(StepException.Kind.INVALID_REQUEST, assertThrows(StepException.class, () -> program.step(start(bad))).kind());
        }
    }

    @Test
    void importPathSegmentsAreCaseSensitive(@TempDir Path root) throws Exception {
        var file = root.resolve("orders.relang");
        Files.writeString(Files.createDirectory(root.resolve("Shop")).resolve("Items.relang"), "fn read(): Int = 20");
        for (var module : java.util.List.of("shop.Items", "Shop.items", "Shop.Items")) {
            Files.writeString(file, "import read from " + module + "\nfn main(): Int = read()");
            var bundle = ModuleBundle.load(root, file, Map.of());
            if (module.equals("Shop.Items")) ModuleLaunch.validate(bundle, "orders.main");
            else assertThrows(IllegalArgumentException.class, () -> ModuleLaunch.validate(bundle, "orders.main"));
        }
    }

    @Test
    void importCannotTraverseAnExternalDirectoryEvenIfItPointsBackInside(@TempDir Path temp) throws Exception {
        var root = Files.createDirectory(temp.resolve("src"));
        var outside = Files.createDirectory(temp.resolve("outside"));
        var price = Files.writeString(root.resolve("price.relang"), LEFT);
        Files.createSymbolicLink(outside.resolve("items.relang"), price);
        Files.createSymbolicLink(root.resolve("shop"), outside);
        var file = Files.writeString(root.resolve("orders.relang"), "import read from shop.items\nfn main(): Int = read()");
        assertThrows(IllegalArgumentException.class, () -> ModuleBundle.load(root, file, Map.of()));
    }

    @Test
    void closureUsesOverlaysAndRefusesTwoNamesForOneFile(@TempDir Path root) throws Exception {
        var file = Files.writeString(root.resolve("orders.relang"), ROOT);
        var left = Files.writeString(root.resolve("left.relang"), LEFT);
        var right = root.resolve("right.relang");
        var bundle = ModuleBundle.load(root, file, Map.of(right, RIGHT));
        assertEquals(Map.of("orders", ROOT, "left", LEFT, "right", RIGHT), bundle.sources());
        Files.createLink(right, left);
        assertThrows(IllegalArgumentException.class, () -> ModuleBundle.load(root, file, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> ModuleBundle.decode(bundle.encode() + "\nleft:"));
    }
}
