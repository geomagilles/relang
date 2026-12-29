package com.relang;

import com.oracle.truffle.api.debug.Breakpoint;
import com.oracle.truffle.api.debug.Debugger;
import com.oracle.truffle.api.debug.SuspendedEvent;
import com.relang.nodes.SuspendedResult;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DebuggerTest {
    private static final Source SOURCE = Source.newBuilder("relang", """
            fn work(n: Int): Int {
                let x = n + 1;
                if (n > 0) {
                    let x = n + 2;
                    let inside = x + 3;
                }
                await timer(0ms);
                let answer = x + 1;
                return answer;
            }
            work(40);
            """, "debug.re").uri(URI.create("file:///debug.re")).buildLiteral();

    private record Stop(String function, int line, int column, String text, Map<String, String> locals) {
        static Stop read(SuspendedEvent event) {
            var frame = event.getTopStackFrame();
            var section = event.getSourceSection();
            var locals = new LinkedHashMap<String, String>();
            for (var value : frame.getScope().getDeclaredValues()) locals.put(value.getName(), value.toDisplayString());
            return new Stop(frame.getName(), section.getStartLine(), section.getStartColumn(),
                    section.getCharacters().toString(), locals);
        }
    }

    private static Context context() {
        return Context.newBuilder("relang").allowAllAccess(true).build();
    }

    @Test
    void breakpointAndSingleStepRespectShadowingAndSourcePositions() {
        var stops = new ArrayList<Stop>();
        try (var context = context();
             var session = Debugger.find(context.getEngine()).startSession(event -> {
                 stops.add(Stop.read(event));
                 if (stops.size() < 3) event.prepareStepOver(1);
             })) {
            session.install(Breakpoint.newBuilder(SOURCE.getURI()).lineIs(4).build());
            SuspendedResult paused = context.eval(SOURCE).asHostObject();
            assertEquals(2, paused.state().getFrameCount());
            assertEquals(3, stops.size(), stops.toString());
            assertEquals(new Stop("work", 4, 9, "let x = n + 2;", Map.of("n", "40", "x", "41")), stops.get(0));
            assertEquals(new Stop("work", 5, 9, "let inside = x + 3;", Map.of("n", "40", "x", "42")), stops.get(1));
            assertEquals(new Stop("work", 7, 5, "await timer(0ms);", Map.of("n", "40", "x", "41")), stops.get(2));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void stepsAcrossCallsWithoutExposingTheInternalDriver(boolean resumable) {
        var source = Source.newBuilder("relang", """
                fn twice(n: Int): Int {
                    return n * 2;
                }
                fn work(x: Int): Int {
                    %slet result = twice(x);
                    return result + 2;
                }
                let n = work(20);
                n;
                """.formatted(resumable ? "if (x < 0) { await timer(0ms); }; " : ""),
                "calls.re").uri(URI.create("file:///calls.re")).buildLiteral();
        var stops = new ArrayList<Stop>();
        try (var context = context();
             var session = Debugger.find(context.getEngine()).startSession(event -> {
                 assertNotNull(event.getSourceSection(), "No source for " + event.getTopStackFrame().getName());
                 stops.add(Stop.read(event));
                 event.prepareStepOver(1);
             })) {
            session.install(Breakpoint.newBuilder(source.getURI()).lineIs(8).build());
            assertEquals(42, context.eval(source).asInt());
        }
        assertEquals(8, stops.getFirst().line());
        assertEquals(2, stops.size(), stops.toString());
        assertEquals(new Stop("<entry>", 9, 1, "n;", Map.of("n", "42")), stops.getLast());
    }

    @Test
    void showsTheUpdatedLoopVariableAfterRestoringCompactedLocals() throws Exception {
        var source = Source.newBuilder("relang", """
                var n = 0;
                while n < 2 {
                    n = n + 1;
                    let x = n * 10 + 1;
                    if n == 1 { await timer(0ms); }
                    let y = x + n;
                }
                n;
                """, "loop.re").uri(URI.create("file:///loop.re")).buildLiteral();
        byte[] bytes;
        try (var context = context()) {
            SuspendedResult paused = context.eval(source).asHostObject();
            bytes = paused.toProtoBytes();
        }
        var stops = new ArrayList<Stop>();
        try (var context = context();
             var session = Debugger.find(context.getEngine()).startSession(event -> stops.add(Stop.read(event)))) {
            session.install(Breakpoint.newBuilder(source.getURI()).lineIs(6).build());
            context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(SuspendedResult.fromProtoBytes(bytes)));
            assertEquals(2, context.eval(source).asInt());
        }
        assertEquals(2, stops.size(), stops.toString());
        assertEquals(Map.of("n", "1", "x", "11"), stops.getFirst().locals());
        assertEquals(Map.of("n", "2", "x", "21"), stops.getLast().locals());
    }

    @Test
    void resumeRecursiveAwaitWithoutTheOriginalDebugger() throws Exception {
        var source = Source.newBuilder("relang", """
                fn add(n: Int): Int {
                    if (n == 0) {
                        return await request("echo", 0, 1, 1h);
                    }
                    return 1 + add(n - 1);
                }
                add(20);
                """, "recursive.re").uri(URI.create("file:///recursive.re")).buildLiteral();
        var stops = new ArrayList<Stop>();
        byte[] bytes;
        try (var context = context();
             var session = Debugger.find(context.getEngine()).startSession(event -> stops.add(Stop.read(event)))) {
            session.install(Breakpoint.newBuilder(source.getURI()).lineIs(3).build());
            SuspendedResult paused = context.eval(source).asHostObject();
            assertEquals(22, paused.state().getFrameCount());
            bytes = paused.toProtoBytes();
        }
        assertEquals(1, stops.size());
        assertEquals("add", stops.getFirst().function());
        assertEquals(Map.of("n", "0"), stops.getFirst().locals());
        try (var context = context()) {
            var restored = SuspendedResult.fromProtoBytes(bytes);
            var state = restored.state();
            state.getAwaitableTable().get(state.getAwaitedHandleId()).resolve(22L);
            context.getPolyglotBindings().putMember("resumeState", restored);
            assertEquals(42, context.eval(source).asInt());
        }
    }

    @Test
    void stepsIntoLeafAtUtf16SourceOffset() {
        var source = Source.newBuilder("relang", """
                fn inc(n: Int): Int = n + 1;
                let comment = "😀";
                let answer = inc(41);
                answer;
                """, "unicode.re").uri(URI.create("file:///unicode.re")).buildLiteral();
        var stops = new ArrayList<Stop>();
        try (var context = context();
             var session = Debugger.find(context.getEngine()).startSession(event -> {
                 stops.add(Stop.read(event));
                 if (stops.size() == 1) event.prepareStepInto(1);
             })) {
            session.install(Breakpoint.newBuilder(source.getURI()).lineIs(3).build());
            assertEquals(42, context.eval(source).asInt());
        }
        assertEquals(2, stops.size(), stops.toString());
        assertEquals("let answer = inc(41);", stops.getFirst().text());
        assertEquals("inc", stops.getLast().function());
        assertEquals("n + 1", stops.getLast().text());
        assertEquals(Map.of("n", "41"), stops.getLast().locals());
    }

    @Test
    void attachAfterSuspensionAndStepThroughRestoredFrame() throws Exception {
        byte[] bytes;
        try (var context = context()) {
            SuspendedResult paused = context.eval(SOURCE).asHostObject();
            bytes = paused.toProtoBytes();
        }
        var stops = new ArrayList<Stop>();
        try (var context = context();
             var session = Debugger.find(context.getEngine()).startSession(event -> {
                 stops.add(Stop.read(event));
                 if (stops.size() == 1) event.prepareStepInto(1);
             })) {
            session.install(Breakpoint.newBuilder(SOURCE.getURI()).lineIs(8).build());
            context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(SuspendedResult.fromProtoBytes(bytes)));
            assertEquals(42, context.eval(SOURCE).asInt());
            assertEquals(2, stops.size(), stops.toString());
            assertEquals(new Stop("work", 8, 5, "let answer = x + 1;", Map.of("n", "40", "x", "41")), stops.getFirst());
            assertEquals(new Stop("work", 9, 5, "return answer;", Map.of("n", "40", "x", "41", "answer", "42")), stops.getLast());
        }
    }
}
