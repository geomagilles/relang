package com.relang;

import com.relang.nodes.AwaitableHandle;
import com.relang.nodes.AwaitableTable;
import com.relang.nodes.ReLangDuration;
import com.relang.nodes.ReLangProduct;
import com.relang.nodes.ResumableState;
import com.relang.nodes.SuspendedResult;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.HostAccess;
import org.graalvm.polyglot.Value;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Checks that every runtime value type survives a checkpoint, in every serialization format.
 * Each resume uses a fresh context, as a separate process would.
 */
public class ReLangStateValueTest {

    enum Format {
        JSON {
            @Override
            SuspendedResult roundTrip(SuspendedResult suspended) {
                return SuspendedResult.fromJson(suspended.toJson());
            }
        },
        PROTOBUF {
            @Override
            SuspendedResult roundTrip(SuspendedResult suspended) throws Exception {
                return SuspendedResult.fromProtoBytes(suspended.toProtoBytes());
            }
        },
        JAVA {
            @Override
            SuspendedResult roundTrip(SuspendedResult suspended) throws Exception {
                var bytes = new ByteArrayOutputStream();
                try (var out = new ObjectOutputStream(bytes)) {
                    out.writeObject(suspended);
                }
                try (var in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
                    return (SuspendedResult) in.readObject();
                }
            }
        };

        abstract SuspendedResult roundTrip(SuspendedResult suspended) throws Exception;
    }

    @ParameterizedTest
    @EnumSource(Format.class)
    void testRestoredMapSupportsWideKeysAndImmutableUpdate(Format format) throws Exception {
        var src = """
                let scores: Map<Int, Int?> = { -18446744073709551616: 40, 1: none };
                await timer(0ms);
                let changed = scores.put(1, 2);
                (scores[-18446744073709551616] ?? 0) + (changed[1] ?? 0) + (scores[1] ?? 0)
                """;
        assertEquals("42", display(format, src));
    }

    @ParameterizedTest
    @EnumSource(Format.class)
    void testRecord(Format format) throws Exception {
        var src = """
                type User { name: String, age: Int }
                let user = User(name: "Ada", age: 36);
                await timer(0ms);
                user;
                """;
        assertEquals("User { name: Ada, age: 36 }", display(format, src));
    }

    @ParameterizedTest
    @EnumSource(Format.class)
    void testRestoredRecordSupportsFieldAccessAndEquality(Format format) throws Exception {
        var src = """
                type User { name: String, age: Int }
                let user = User(name: "Ada", age: 36);
                await timer(0ms);
                if user == User(name: "Ada", age: 36) { user.age + 1 } else { 0 }
                """;
        assertEquals("37", display(format, src));
    }

    @ParameterizedTest
    @EnumSource(Format.class)
    void testNestedRecord(Format format) throws Exception {
        var src = """
                type Retry { delay: Duration, body: Bytes }
                type Job { id: Int, retry: Retry, ratio: Float, note: String? }
                let job = Job(id: 7, retry: Retry(delay: 5min, body: b"ok"), ratio: 2.0, note: none);
                await timer(0ms);
                job;
                """;
        assertEquals(
                "Job { id: 7, retry: Retry { delay: 5min, body: b\"\\x6f\\x6b\" }, ratio: 2.0, note: none }",
                display(format, src));
    }

    @ParameterizedTest
    @EnumSource(Format.class)
    void testDuration(Format format) throws Exception {
        assertEquals("1500ms", display(format, "let d = 1500ms; await timer(0ms); d;"));
    }

    @ParameterizedTest
    @EnumSource(Format.class)
    void testBytes(Format format) throws Exception {
        assertEquals("b\"\\x00\\xff\\x41\"", display(format, "let b = b\"\\x00\\xffA\"; await timer(0ms); b;"));
    }

    @ParameterizedTest
    @EnumSource(Format.class)
    void testTimestamp(Format format) throws Exception {
        var src = "let t = now(); await timer(0ms); t;";
        var suspended = suspend(src);
        var before = suspended.state().peekFrame().getLocals().get("t").toString();
        assertEquals(before, resume(src, format.roundTrip(suspended)));
    }

    @ParameterizedTest
    @EnumSource(Format.class)
    void testJson(Format format) throws Exception {
        assertEquals("[1, 2]", display(format, "let j = json(\"[1, 2]\"); await timer(0ms); j;"));
    }

    @ParameterizedTest
    @EnumSource(Format.class)
    void testFailure(Format format) throws Exception {
        var source = """
                let f = await request("stock", 1, 1, 1h);
                await timer(0ms);
                match f { is ActionFailed -> "ActionFailed", _ -> "unexpected" }
                """;
        var first = suspend(source);
        var table = first.state().getAwaitableTable();
        var id = first.state().getAwaitedHandleId();
        table.get(id).fail(com.relang.nodes.ReLangFailure.host(table.executionId(), id, table.now(), "stock", "offline"));
        try (var context = newContext()) {
            context.getPolyglotBindings().putMember("resumeState", first);
            var wait = assertInstanceOf(SuspendedResult.class, context.eval("relang", source).asHostObject());
            assertEquals("ActionFailed", resume(source, format.roundTrip(wait)));
        }
    }

    @ParameterizedTest
    @EnumSource(Format.class)
    void testProduct(Format format) throws Exception {
        assertEquals("((42 & ok) & 2s)", display(format, "let p = (42 & \"ok\" & 2s); await timer(0ms); p;"));
    }

    @ParameterizedTest
    @EnumSource(Format.class)
    void testNoneAndUnit(Format format) throws Exception {
        assertEquals("(none & unit)", display(format, "let n = none; let u = unit; await timer(0ms); (n & u);"));
    }

    @ParameterizedTest
    @EnumSource(Format.class)
    void testValuesInNestedCallFrames(Format format) throws Exception {
        var src = """
                type Point { x: Int, y: Int }
                fn inner(d: Duration): Duration {
                    let kept = d;
                    await timer(0ms);
                    return kept;
                }
                fn outer(): Int {
                    let p = Point(x: 3, y: 4);
                    let d = inner(10s);
                    return p.x + p.y;
                }
                outer();
                """;
        assertEquals("7", display(format, src));
    }

    @ParameterizedTest
    @EnumSource(Format.class)
    void testAwaitableResult(Format format) throws Exception {
        var src = """
                type User { name: String, delay: Duration }
                let a = request("echo", User(name: "Ada", delay: 3h), 1, 1h); await a;
                await timer(0ms);
                await a;
                """;
        assertEquals("User { name: Ada, delay: 3h }", display(format, src));
    }

    @ParameterizedTest
    @EnumSource(Format.class)
    void testAwaitableResolvedToNone(Format format) throws Exception {
        assertEquals("none", display(format, "let a = request(\"echo\", none, 1, 1h); await a; await timer(0ms); await a;"));
    }

    @ParameterizedTest
    @EnumSource(Format.class)
    void testAwaitableResolvedToAwaitable(Format format) throws Exception {
        // A chain of handle results is local data. Register the outermost first
        // so its references must resolve to entries restored later in the table.
        var table = new AwaitableTable();
        var state = new ResumableState();
        state.setAwaitableTable(table);
        var chain = new AwaitableHandle[4];
        for (int i = 0; i < chain.length; i++) {
            chain[i] = new AwaitableHandle();
            table.register(chain[i]);
        }
        for (int i = 1; i < chain.length; i++) chain[i - 1].resolve(chain[i]);
        chain[chain.length - 1].resolve(new ReLangDuration(5000));

        var restored = format.roundTrip(new SuspendedResult(state)).state().getAwaitableTable();
        Object value = restored.get(chain[0].getId());
        for (var original : chain) {
            assertSame(restored.get(original.getId()), value);
            value = assertInstanceOf(AwaitableHandle.class, value).observe();
        }
        assertEquals(5000, assertInstanceOf(ReLangDuration.class, value).toMillis());
    }

    @ParameterizedTest
    @EnumSource(Format.class)
    void testAwaitableInsideProductKeepsItsIdentity(Format format) throws Exception {
        var src = """
                let a = request("echo", 0, 1, 1h);
                let p = (a & 1);
                await timer(0ms);
                await a;
                """;
        var restored = format.roundTrip(suspend(src));
        var locals = restored.state().peekFrame().getLocals();
        var handle = (AwaitableHandle) locals.get("a");
        assertSame(handle, ((ReLangProduct) locals.get("p")).get(0));
        assertSame(handle, restored.state().getAwaitableTable().get(handle.getId()));
    }

    @ParameterizedTest
    @EnumSource(Format.class)
    void testNonFiniteFloat(Format format) throws Exception {
        assertEquals("Infinity", display(format, "let x = 1.0e308 * 10.0; await timer(0ms); x;"));
    }

    @Test
    void testReadsStatesSavedBeforeRicherValues() {
        var json = """
                {
                  "frames": [{
                    "locals": {
                      "i": 1, "f": 2.0, "b": true, "nil": null,
                      "s": {"__type": "string", "value": "hi"},
                      "n": {"__type": "none"},
                      "u": {"__type": "unit"},
                      "a": {"__type": "awaitable", "id": "h1"}
                    },
                    "executionPath": [1]
                  }],
                  "awaitables": {
                    "h1": {"id": "h1", "createdAt": 5, "status": "RESOLVED", "result": "plain"}
                  }
                }
                """;
        var locals = SuspendedResult.fromJson(json).state().peekFrame().getLocals();
        assertEquals(1L, locals.get("i"));
        assertEquals(2.0, locals.get("f"));
        assertEquals(true, locals.get("b"));
        assertNull(locals.get("nil"));
        assertEquals("hi", locals.get("s"));
        assertEquals("none", locals.get("n").toString());
        assertEquals("unit", locals.get("u").toString());
        assertEquals("plain", ((AwaitableHandle) locals.get("a")).getResult());
    }

    /** Suspends at the checkpoint, round-trips the state, resumes, and returns the displayed result. */
    private static String display(Format format, String src) throws Exception {
        return resume(src, format.roundTrip(suspend(src)));
    }

    private static SuspendedResult suspend(String src) {
        try (var context = newContext()) {
            Value result = context.eval("relang", src);
            while (result.isHostObject() && result.asHostObject() instanceof SuspendedResult wait) {
                var state = wait.state();
                var h = state.getAwaitableTable().get(state.getAwaitedHandleId());
                if (!"echo".equals(h.operation().name())) break;
                h.resolve(h.operation().argument());
                context.getPolyglotBindings().putMember("resumeState", wait);
                result = context.eval("relang", src);
            }
            assertTrue(result.isHostObject(), "Expected a SuspendedResult but got: " + result);
            return result.asHostObject();
        }
    }

    private static String resume(String src, SuspendedResult state) {
        try (var context = newContext()) {
            context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(state));
            var result = context.eval("relang", src);
            return result.isNumber() ? result.as(Number.class).toString() : result.toString();
        }
    }

    private static Context newContext() {
        return Context.newBuilder()
                .option("engine.WarnInterpreterOnly", "false")
                .allowAllAccess(true)
                .allowHostAccess(HostAccess.ALL)
                .build();
    }
}
