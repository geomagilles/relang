import com.relang.RuntimeIdentity;
import com.relang.bytecode.StepException;
import com.relang.bytecode.StepProgram;
import com.relang.bytecode.StepWire;
import com.relang.conformance.EventScenario;
import com.relang.module.ModuleBundle;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.ReLangTimestamp;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.ResumableStateProtos.LocalValue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Build-time oracle. The standalone C client needs only these files and librelang. */
public final class RunnerFixtures {
    public static void main(String[] args) throws Exception {
        if (args[0].equals("check-failure")) {
            var out = Path.of(args[1]);
            var origin = Files.readAllLines(out.resolve("origin.txt"));
            var result = LocalValue.parseFrom(Files.readAllBytes(out.resolve("failure.pb")));
            var failure = (ReLangFailure) StateValueCodec.fromProto(result, null);
            var meta = (com.relang.nodes.ReLangRecord) failure.member("meta");
            var time = ((ReLangTimestamp) meta.getField("failedAt")).toEpochMillis();
            var expected = ReLangFailure.host(origin.getFirst(), origin.getLast(), time, "echo", "denied");
            if (!failure.equals(expected)) throw new AssertionError("Wrong typed failure or operation identity");
            return;
        }
        var queued = EventScenario.discover(Path.of(args[0])).stream()
                .filter(s -> s.id().equals("queued")).findFirst().orElseThrow();
        var out = Files.createDirectories(Path.of(args[1]));
        Files.writeString(out.resolve("semantics"), RuntimeIdentity.VERSION);
        var root = Path.of(args[0]).resolve("../../examples/bindings").normalize();
        var payments = ModuleBundle.load(root, root.resolve("checkout.relang"), java.util.Map.of());
        Files.write(out.resolve("payments.rbc"), StepProgram.compileModule(payments, "checkout.process"));
        var fetch = ModuleBundle.load(root, root.resolve("fetch.relang"), java.util.Map.of());
        Files.write(out.resolve("http.rbc"), StepProgram.compileModule(fetch, "fetch.load"));
        var signals = root.resolveSibling("signals");
        var approval = ModuleBundle.load(signals, signals.resolve("approval.relang"), java.util.Map.of());
        Files.write(out.resolve("approval.rbc"), StepProgram.compileModule(approval, "approval.decide"));
        Files.write(out.resolve("signal-budget.rbc"), StepProgram.compileModule("orders", """
                type Payload { n: Int }
                signal Reply { payload: Payload }
                fn main(): Int | Failure {
                    let reply = await receive<Reply>() catch return
                    return reply.payload.n
                }
                """, "orders.main"));
        Files.write(out.resolve("timer.rbc"), StepProgram.compile("await timer(1ms);"));
        var draws = "let saved = random(); await timer(0ms); [saved, random()]";
        Files.writeString(out.resolve("draws.re"), draws);
        Files.write(out.resolve("draws.rbc"), StepProgram.compile(draws));
        Files.write(out.resolve("spawn.rbc"), StepProgram.compile("""
                fn child(caller: String = self.id): String? { await timer(1ms); self.parentId }
                await spawn child()
                """));
        Files.write(out.resolve("spawn-external.rbc"), StepProgram.compile("""
                fn send(): Int { dispatch("echo", 1); 1 }
                fn child(): Int = send()
                await spawn child()
                """));
        var panic = StepProgram.compile("let n = 0; 1 / n;");
        Files.write(out.resolve("panic.rbc"), panic);
        Files.write(out.resolve("record-cast.rbc"), StepProgram.compile(
                "type Row { id: Int } ({ \"id\": false }) as Row;"));
        Files.write(out.resolve("numeric-cast.rbc"), StepProgram.compile("1.5 as Int;"));
        Files.write(out.resolve("list-bounds.rbc"), StepProgram.compile("[7][1];"));
        Files.write(out.resolve("typed-map.rbc"), StepProgram.compile("let m: Map<Int, Int?> = { 1: none }; m.put(2, 42)"));
        for (var fixture : List.of("direct-join", "direct-race", "positional-await")) {
            Files.write(out.resolve(fixture + ".rbc"), StepProgram.compile(
                    Files.readString(Path.of(args[0], fixture, "program.re"))));
        }
        var start = StepWire.request(queued.trace(0, "queued-0").getFirst().request());
        var response = StepWire.step(StepProgram.load(panic), start);
        if (!StepWire.response(response).getState().hasPanic()) throw new AssertionError("Expected terminal panic");
        Files.write(out.resolve("panic.output"), response);
        var fault = StepProgram.compile("var d = dispatch(\"probe\", 1).value(); d = \"bad\"; let bad: Int = d!; bad;");
        try {
            StepWire.step(StepProgram.load(fault), start);
            throw new AssertionError("Expected a rejected step rather than a terminal panic");
        } catch (StepException expected) {
            if (expected.kind() != StepException.Kind.PROGRAM_FAILED) throw expected;
        }
        Files.write(out.resolve("fault.rbc"), fault);
        Files.write(out.resolve("queued.rbc"), StepProgram.compile(Files.readString(queued.directory().resolve("program.re"))));
        Files.write(out.resolve("transfer.rbc"), StepProgram.compileModule("transfer", """
                type Batch { prices: [Float] }
                fn hold(items: [Batch]): [Batch] { await dispatch("echo", 1); items }
                """, "transfer.hold"));
        // A named entry that must persist its argument across the first wait.
        Files.write(out.resolve("linked.rbc"), StepProgram.compileModule("linked", """
                type Node { next: Node? }
                fn hold(n: Node): Node { await dispatch("echo", 1); n }
                """, "linked.hold"));
        if (queued.orders().size() != 2) throw new AssertionError("Expected both queued orders");
        for (int order = 0; order < queued.orders().size(); order++) {
            var steps = queued.trace(order, "queued-" + order);
            if (steps.size() != 4 || steps.getLast().response().getState().getResult().getLongValue() != 705
                    || steps.stream().mapToInt(step -> step.response().getCommandsCount()).sum() != 3) {
                throw new AssertionError("Expected start, three dispatches, three replies and result 705");
            }
            for (int i = 0; i < steps.size(); i++) {
                var step = steps.get(i);
                var prefix = order + "-" + i;
                Files.write(out.resolve(prefix + ".input"), StepWire.request(step.request()));
                Files.write(out.resolve(prefix + ".output"), StepWire.frame(step.response()));
                Files.write(out.resolve(prefix + ".state"), step.response().getState().toByteArray());
            }
        }
    }
}
