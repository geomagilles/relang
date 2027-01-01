package com.relang.docs;

import com.relang.bytecode.StepProgram;
import com.relang.bytecode.StepProtocol;
import com.relang.proto.StepProtos.ChildReported;
import com.relang.proto.StepProtos.ChildTimeout;
import com.relang.proto.StepProtos.Tick;
import com.relang.module.ModuleBundle;
import com.relang.module.ModuleLaunch;
import com.relang.nodes.CheckpointStore;
import com.relang.nodes.DurableWorker;
import com.relang.nodes.HttpBinding;
import com.relang.nodes.StateValueCodec;
import com.relang.nodes.Operation;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.ReLangList;
import com.relang.nodes.ReLangRecord;
import com.relang.proto.StepProtos.Continue;
import com.relang.proto.StepProtos.Control;
import com.relang.proto.StepProtos.Dispatch;
import com.relang.proto.StepProtos.SignalAccepted;
import com.relang.proto.StepProtos.SignalMatched;
import com.relang.proto.StepProtos.StepState;
import com.relang.proto.StepProtos.TimerFired;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.StepRequest;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class DocumentationTest {
    static final Pattern INCLUDE = Pattern.compile(
            "<code-block lang=\"text\" src=\"(\\.\\./examples/[\\w./-]+\\.re(?:lang)?)\"/>");
    private static final Pattern ENTRY = Pattern.compile("// (?:Step module|Module): ([\\w.]+)\\.\\w+(?: .*)?");
    private static final Pattern DIAGNOSTIC = Pattern.compile("\\[(RL\\d{4})]");
    @TempDir Path temp;
    private final Set<String> traces = new HashSet<>();
    private final java.util.concurrent.atomic.AtomicInteger executed = new java.util.concurrent.atomic.AtomicInteger();

    @org.junit.jupiter.api.AfterEach
    void reportCount() {
        System.out.println("Executed " + executed.get() + " examples including " + traces);
    }

    @Test
    void rejectsIncorrectExampleOutcomes() {
        assertThrows(AssertionError.class, () -> verify("6 * 7\n// Result: 43", null));
        assertThrows(AssertionError.class, () -> verify("let n: Int = false;\n// Error: RL2002", null));
        assertThrows(AssertionError.class, () -> verify("42\n// Error: RL2001", null));
        assertThrows(AssertionError.class, () -> verify("42", null));
        assertThrows(PolyglotException.class, () -> verify("let n = ;\n// Result: 42", null));
    }

    @Test
    void rejectsUnverifiedTopicPrograms() throws IOException {
        var topic = temp.resolve("topic.md");
        Files.writeString(topic, "```relang\n42\n```\n");
        assertThrows(AssertionError.class, () -> collectTopic(topic, new ArrayList<>()));
        Files.writeString(topic, "<code-block lang=\"text\" src=\"../examples/missing.re\"/>\n");
        assertThrows(AssertionError.class, () -> collectTopic(topic, new ArrayList<>()));
    }

    @TestFactory
    List<DynamicTest> examples() throws IOException {
        var tests = new ArrayList<DynamicTest>();
        var published = new HashSet<Path>();
        try (var topics = Files.walk(Path.of("topics"))) {
            for (var file : topics.filter(p -> p.toString().endsWith(".md")).sorted().toList()) {
                published.addAll(collectTopic(file, tests));
            }
        }
        assertFalse(tests.isEmpty(), "No ReLang examples in Writerside topics");
        try (var sources = Files.walk(Path.of("examples"))) {
            var unused = sources.filter(Files::isRegularFile).filter(p -> p.toString().matches(".*[.]re(lang)?"))
                    .filter(p -> !published.contains(p)).toList();
            assertTrue(unused.isEmpty(), "Unpublished ReLang examples: " + unused);
        }
        try (var files = Files.walk(Path.of("../examples"))) {
            var sources = files.filter(p -> p.toString().matches(".*[.]re(lang)?")).sorted().toList();
            var covered = new HashSet<Path>();
            for (var file : sources) {
                var source = Files.readString(file);
                ModuleBundle bundle = null;
                if (file.toString().endsWith(".relang")) {
                    var header = source.lines().findFirst().orElseThrow();
                    if (header.startsWith("// File: ")) continue;
                    bundle = loadModule(file, header, covered);
                } else {
                    covered.add(file);
                }
                addExample(file.toString(), source, bundle, tests);
            }
            assertEquals(new HashSet<>(sources), covered, "Every example dependency needs an entry");
        }
        assertTrue(traces.contains("topics/reference-state-format.md orders.notify"), "Missing lifecycle module example");
        assertTrue(traces.contains("../examples/guides/dispatch.re script"), "Missing two-command example");
        return tests;
    }

    private Set<Path> collectTopic(Path topic, List<DynamicTest> tests) throws IOException {
        var files = new HashSet<Path>();
        for (var line : Files.readAllLines(topic)) {
            var include = INCLUDE.matcher(line.strip());
            if (include.matches()) {
                var path = topic.resolveSibling(include.group(1)).normalize();
                assertTrue(path.startsWith("examples") && Files.isRegularFile(path), topic + ": " + path);
                files.add(path);
            } else {
                assertFalse(line.contains("<code-block") || line.matches("(?i)\\s*(?:`{3,}|~{3,})\\s*re(?:lang)?\\b.*"),
                        topic + ": use a ReLang source file for " + line);
            }
        }

        var covered = new HashSet<Path>();
        for (var path : files.stream().sorted().toList()) {
            var source = Files.readString(path);
            var header = source.lines().findFirst().orElseThrow();
            ModuleBundle bundle = null;
            if (path.toString().endsWith(".relang")) {
                if (header.startsWith("// File: ")) continue; // Only an importing entry can cover this file.
                bundle = loadModule(path, header, covered);
            } else {
                assertFalse(header.startsWith("// Module:") || header.startsWith("// Step module:"), path.toString());
                covered.add(path);
            }
            addExample(topic + " " + path, source, bundle, tests);
        }
        assertEquals(files, covered, topic + ": include every dependency and its entry on the same page");
        return files;
    }

    private static ModuleBundle loadModule(Path path, String header, Set<Path> covered) throws IOException {
        var launch = ENTRY.matcher(header);
        assertTrue(launch.matches(), path + ": missing module entry");
        var suffix = Path.of(ModuleBundle.path(launch.group(1)));
        assertTrue(path.endsWith(suffix) && path.getNameCount() > suffix.getNameCount(), path + ": expected " + suffix);
        var root = path.subpath(0, path.getNameCount() - suffix.getNameCount());
        var bundle = ModuleBundle.load(root, path, Map.of());
        for (var module : bundle.sources().keySet()) {
            var relative = ModuleBundle.path(module);
            var dependency = root.resolve(relative);
            if (!dependency.equals(path)) {
                assertEquals("// File: " + relative, bundle.sources().get(module).lines().findFirst().orElseThrow(),
                        dependency + ": show the source-root-relative path");
            }
            covered.add(dependency);
        }
        return bundle;
    }

    private void addExample(String name, String source, ModuleBundle bundle, List<DynamicTest> tests) {
        if (source.startsWith("// Step module: ")) {
            traces.add(name.split(" ", 2)[0] + " " + source.substring("// Step module: ".length()).split(" ", 2)[0]);
        } else if (source.startsWith("// Step script\n")) {
            traces.add(name.split(":", 2)[0] + " script");
        }
        tests.add(DynamicTest.dynamicTest(name, () -> {
            verify(source, bundle);
            executed.incrementAndGet();
        }));
    }

    private static Source program(String source, ModuleBundle bundle) {
        var header = source.lines().findFirst().orElseThrow();
        if (!header.startsWith("// Module: ")) return Source.create("relang", source);
        var launch = header.substring("// Module: ".length()).split(" ", 2);
        var entry = launch[0];
        assertTrue(entry.lastIndexOf('.') > 0, "Expected a qualified module entry");
        var module = entry.substring(0, entry.lastIndexOf('.'));
        var args = launch.length == 1 ? "[]" : launch[1];
        return bundle == null ? ModuleLaunch.prepare(module, source, entry, args)
                : ModuleLaunch.prepare(bundle, entry, args);
    }

    private static void trace(String source, ModuleBundle bundle) throws IOException {
        var header = source.lines().findFirst().orElseThrow();
        var start = StepRequest.newBuilder().setStart("job-1");
        byte[] bytes;
        if (header.equals("// Step script")) {
            bytes = StepProgram.compile(source);
        } else {
            var launch = header.substring("// Step module: ".length()).split(" ", 2);
            var entry = launch[0];
            bytes = bundle == null ? StepProgram.compileModule(entry.substring(0, entry.lastIndexOf('.')), source, entry)
                    : StepProgram.compileModule(bundle, entry);
            start.addAllArguments(ModuleLaunch.arguments(launch[1]).stream().map(StateValueCodec::toProto).toList());
        }
        var commands = new ArrayList<Dispatch>();
        var timerIds = new ArrayList<String>();
        var receiveIds = new ArrayList<String>();
        StepState state = null;
        var lines = source.lines().dropWhile(line -> !line.startsWith("// Event: ")).toList();
        assertFalse(lines.isEmpty(), "Missing event trace");
        for (var line : lines) {
            assertTrue(line.startsWith("// Event: "), line);
            var event = line.substring("// Event: ".length()).split(" ", 3);
            var request = state == null ? start : StepRequest.newBuilder().setState(state);
            request.setNowMillis(Long.parseLong(event[0]));
            if (state == null) {
                if (event[1].equals("defer")) request.setDeferStart(true);
                else if (event[1].startsWith("start=")) {
                    var policy = event[1].substring("start=".length()).split("@", 2);
                    request.addChildTimeouts(ChildTimeout.newBuilder().setFunction(policy[0])
                            .setTimeoutMillis(Long.parseLong(policy[1])));
                } else assertEquals("start", event[1]);
            } else if (event[1].startsWith("tick=")) {
                request.setTick(Tick.newBuilder().setFiredAt(Long.parseLong(event[1].substring("tick=".length()))));
            } else if (event[1].startsWith("child=")) {
                var spawn = commands.get(Integer.parseInt(event[1].substring("child=".length())));
                assertTrue(spawn.getIsSpawn(), line);
                var id = spawn.getOperationId();
                var child = StepProgram.load(bytes).step(StepProtocol.childStart(state, id, request.getNowMillis()));
                assertTrue(child.getState().hasResult(), "Expected an immediate child outcome");
                assertEquals(id, child.getState().getExecutionId());
                assertEquals(state.getExecutionId(), child.getState().getChild().getParentId());
                request.setChildReported(ChildReported.newBuilder().setOperationId(id)
                        .setValue(child.getState().getResult()));
            } else if (event[1].startsWith("accept=")) {
                var parts = event[1].split("=", 3);
                var value = assertInstanceOf(ReLangRecord.class,
                        ModuleLaunch.arguments("[" + parts[2] + "]").getFirst());
                request.setSignalAccepted(SignalAccepted.newBuilder().setExecutionId(state.getExecutionId())
                        .setSignalId(parts[1]).setType(value.getTypeName()).setValue(StateValueCodec.toProto(value)));
            } else if (event[1].startsWith("match=")) {
                var parts = event[1].substring("match=".length()).split("@", 2);
                request.setSignalMatched(SignalMatched.newBuilder().setSignalId(parts[0])
                        .setOperationId(receiveIds.get(Integer.parseInt(parts[1]))));
                assertEquals(StepProgram.nextSignal(state), request.getSignalMatched(), line);
            } else if (event[1].startsWith("fire=")) {
                var firing = event[1].substring("fire=".length()).split("@", 2);
                request.setTimerFired(TimerFired.newBuilder()
                        .setOperationId(timerIds.get(Integer.parseInt(firing[0])))
                        .setFiredAt(Long.parseLong(firing[1])));
            } else if (event[1].startsWith("fixture=")) {
                var command = commands.get(Integer.parseInt(event[1].substring("fixture=".length())));
                assertEquals("http.get", command.getAction());
                var reply = HttpBinding.fixture(state.getExecutionId(), command.getOperationId(),
                        request.getNowMillis(), command.getArgument().getStringValue());
                request.setCompletion(Completion.newBuilder().setOperationId(command.getOperationId())
                        .setValue(StateValueCodec.toProto(reply)));
            } else if (event[1].equals("resume")) {
                request.setResume(Continue.getDefaultInstance());
            } else if (event[1].equals("cancel")) {
                request.setCancel(Continue.getDefaultInstance());
            } else {
                var reply = event[1].split("=", 2);
                var command = commands.get(Integer.parseInt(reply[0]));
                request.setCompletion(Completion.newBuilder().setOperationId(command.getOperationId())
                        .setValue(StateValueCodec.toProto(ModuleLaunch.arguments("[" + reply[1] + "]").getFirst())));
            }
            if (event[2].startsWith("unknown=")) {
                var fields = event[2].split(" ", 2);
                var uncertain = java.util.Arrays.stream(fields[0].substring("unknown=".length()).split(","))
                        .map(index -> commands.get(Integer.parseInt(index)).getOperationId()).sorted().toList();
                request.setControl(Control.newBuilder().setGeneration(1).setRevision(request.getNowMillis())
                        .setLifecycle("Running").addAllUncertainOperationIds(uncertain));
                event[2] = fields[1];
            }
            var response = StepProgram.load(bytes).step(request.build());
            state = response.getState();
            var trace = new ArrayList<String>();
            for (var command : response.getCommandsList()) {
                commands.add(command);
                if (command.getIsSpawn()) {
                    assertEquals(command.hasDeadlineMillis(), command.hasTimeoutMillis());
                    if (command.hasDeadlineMillis()) {
                        assertEquals(request.getNowMillis() + command.getTimeoutMillis(), command.getDeadlineMillis());
                    }
                    trace.add("spawn(" + command.getAction() + ")"
                            + (command.hasDeadlineMillis() ? "@" + command.getDeadlineMillis() : ""));
                } else trace.add(command.getAction() + "(" + StateValueCodec.fromProto(command.getArgument(), null) + ")");
            }
            for (var timer : response.getTimersList()) {
                assertFalse(timerIds.contains(timer.getOperationId()), "Repeated timer registration");
                timerIds.add(timer.getOperationId());
                trace.add("timer(" + timer.getDeadlineMillis() + ")");
            }
            if (request.hasSignalAccepted()) {
                var accepted = request.getSignalAccepted();
                assertEquals(accepted.getSignalId(), response.getAcceptedSignalId(), line);
                assertEquals(request.getState().getCheckpoint(), state.getCheckpoint(), line);
                var queued = state.getSignalsList().getLast();
                assertEquals(accepted.getSignalId(), queued.getId(), line);
                assertEquals(accepted.getValue(), queued.getValue(), line);
                assertTrue(queued.getConsumedBy().isEmpty(), line);
                trace.add("ack=" + response.getAcceptedSignalId());
            }
            if (request.hasSignalMatched()) {
                var match = request.getSignalMatched();
                assertTrue(state.getSignalsList().stream().anyMatch(s -> s.getId().equals(match.getSignalId())
                        && s.getConsumedBy().equals(match.getOperationId())), line);
            }
            for (int i = receiveIds.size(); i < state.getReceivesCount(); i++) {
                var receive = state.getReceives(i);
                receiveIds.add(receive.getOperationId());
                trace.add("receive(" + receive.getType() + ")");
            }
            for (var operation : state.getOperationsList()) {
                if (operation.getCommand().getIsSpawn() && operation.getCancellationRequested()) {
                    trace.add("cancel=" + commandIndex(commands, timerIds, receiveIds, operation.getCommand().getOperationId()));
                }
            }
            if (state.hasStart()) trace.add("deferred");
            else if (state.hasResult()) trace.add("result=" + StateValueCodec.fromProto(state.getResult(), null));
            else if (state.hasCanceled()) trace.add("canceled");
            else {
                assertTrue(state.hasCheckpoint());
                var checkpoint = state.getCheckpoint();
                assertTrue(checkpoint.hasAwaitedHandleId(), "Suspension needs a wait");
                var awaited = checkpoint.getAwaitedHandleId();
                var join = state.getJoinsList().stream().filter(j -> j.getId().equals(awaited)).findFirst();
                if (state.getReconciliationReady()) {
                    var decision = join.orElseThrow();
                    assertTrue(decision.getResolutionOrder() > 0);
                    trace.add("ready=" + commandIndex(commands, timerIds, receiveIds, decision.getWinner()));
                } else if (join.isPresent()) {
                    assertEquals(0, join.get().getResolutionOrder());
                    var kind = join.get().getRace() ? "race" : "join";
                    trace.add("wait=" + kind + "(" + String.join(",", join.get().getChildrenList().stream()
                            .map(id -> commandIndex(commands, timerIds, receiveIds, id)).toList()) + ")");
                } else {
                    trace.add("wait=" + commandIndex(commands, timerIds, receiveIds, awaited));
                }
            }
            assertEquals(event[2], String.join(" ", trace), line);
        }
        assertTrue(state.hasResult() || state.hasCanceled(), "Incomplete trace");
    }

    private static String commandIndex(List<Dispatch> commands, List<String> timerIds,
                                       List<String> receiveIds, String id) {
        int receive = receiveIds.indexOf(id);
        if (receive >= 0) return "receive" + receive;
        int timer = timerIds.indexOf(id);
        if (timer >= 0) return "timer" + timer;
        for (int i = 0; i < commands.size(); i++) {
            if (commands.get(i).getOperationId().equals(id)) return Integer.toString(i);
        }
        throw new AssertionError("Unknown command " + id);
    }

    private static DurableWorker worker(Path path, Source source, AtomicLong clock) {
        return new DurableWorker(new CheckpointStore(path, "json"), source, "docs", clock::get, ignored -> {});
    }

    private void verify(String source, ModuleBundle bundle) throws IOException {
        if (source.startsWith("// Step module: ") || source.startsWith("// Step script\n")) {
            trace(source, bundle);
            return;
        }
        var text = source.stripTrailing();
        var expectation = text.substring(text.lastIndexOf('\n') + 1).strip();
        var program = program(source, bundle);
        var resumes = java.util.regex.Pattern.compile("// After (?:(\\d+) resumes|resume): (.*)").matcher(expectation);
        if (resumes.matches()) {
            int count = resumes.group(1) == null ? 1 : Integer.parseInt(resumes.group(1));
            assertTrue(count > 0);
            var directory = Files.createTempDirectory(temp, "checkpoint");
            var file = directory.resolve("run.json");
            var clock = new AtomicLong(1000);
            var run = worker(file, program, clock).run(null);
            for (int i = 0; i < count; i++) {
                assertFalse(run.state().closed());
                assertNotNull(run.state().getAwaitedHandleId());
                var restarted = worker(file, program, clock);
                var state = restarted.load().state();
                var next = state.getAwaitableTable().getAll().values().stream()
                        .filter(h -> h.isPending() && (h.operation().kind() == Operation.Kind.REQUEST
                                || h.operation().kind() == Operation.Kind.TIMER
                                || h.operation().kind() == Operation.Kind.RECEIVE))
                        .findFirst().orElseThrow();
                if (next.operation().kind() == Operation.Kind.TIMER) {
                    clock.accumulateAndGet(next.operation().deadline(), Math::max);
                    run = restarted.fireTimer(next.getId());
                } else if (next.operation().kind() == Operation.Kind.RECEIVE) {
                    assertEquals("Approval", next.operation().name(), "Unknown example signal");
                    restarted.signal("approval-" + i, "Approval", new ReLangRecord("Approval", Map.of("id", 42L)));
                    run = restarted.run(restarted.load());
                } else {
                    run = restarted.dispatch(next.getId(), request -> switch (request.name()) {
                        case "echo" -> request.argument();
                        case "stock" -> ReLangFailure.host(state.header().getExecutionId(), next.getId(),
                                clock.get(), request.name(), "inventory unavailable");
                        default -> fail("No example provider for " + request.name());
                    });
                }
            }
            assertTrue(run.state().closed());
            var expected = resumes.group(2);
            if (expected.startsWith("Root ")) {
                var saved = worker(file, program, clock).load().state();
                assertEquals(run.state().terminalResult(), saved.terminalResult());
                var summary = switch (saved.terminalResult()) {
                    case ReLangFailure failure -> failure.getMessage();
                    case ReLangList list -> list.elements().stream()
                            .map(item -> assertInstanceOf(ReLangFailure.class, item).getMessage()).toList().toString();
                    default -> String.valueOf(saved.terminalResult());
                };
                assertEquals(expected, "Root " + saved.header().getLifecycle() + " " + summary);
            } else {
                assertEquals(expected, String.valueOf(run.state().terminalResult()));
            }
        } else {
            try (var context = Context.newBuilder("relang").option("engine.WarnInterpreterOnly", "false").build()) {
                if (expectation.startsWith("// Error: ")) {
                    var error = assertThrows(PolyglotException.class, () -> context.eval(program));
                    var code = expectation.substring("// Error: ".length());
                    var diagnostic = DIAGNOSTIC.matcher(error.getMessage());
                    assertTrue(diagnostic.find(), error::getMessage);
                    assertEquals(code, diagnostic.group(1), error::getMessage);
                } else {
                    assertTrue(expectation.startsWith("// Result: "), "Missing expected result");
                    assertEquals(expectation, "// Result: " + context.eval(program));
                }
            }
        }
    }
}
