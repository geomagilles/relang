package com.relang.conformance;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.Strictness;
import com.relang.bytecode.StepProgram;
import com.relang.bytecode.StepWire;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.Continue;
import com.relang.proto.StepProtos.Control;
import com.relang.proto.StepProtos.Dispatch;
import com.relang.proto.StepProtos.SetBlockers;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** An ordered echo fixture shared by the worker, command host and one-event launchers. */
public record EventScenario(String id, Path directory, List<Long> initial, List<List<Event>> orders) {
    private record Spec(List<Long> initial, List<List<Event>> orders) {}
    public record Event(long deliver, Boolean fail, List<Long> pending, Long result) {}
    public record Transition(StepRequest request, StepResponse response, List<Dispatch> pending) {}

    public static List<EventScenario> discover(Path root) throws IOException {
        var scenarios = new ArrayList<EventScenario>();
        try (var entries = Files.list(root)) {
            for (var directory : entries.filter(Files::isDirectory).sorted().toList()) {
                var file = directory.resolve("scenario.json");
                var json = new GsonBuilder().setStrictness(Strictness.STRICT).create();
                var text = Files.readString(file);
                var spec = json.fromJson(text, Spec.class);
                // Reject missing fields and unrecognised event types instead of silently ignoring them.
                if (spec == null || !json.toJsonTree(spec).equals(json.fromJson(text, JsonElement.class))
                        || !Files.isRegularFile(directory.resolve("program.re"))) {
                    throw new IllegalArgumentException("Invalid event fixture " + file);
                }
                var scenario = new EventScenario(directory.getFileName().toString(), directory, spec.initial(), spec.orders());
                scenario.validate();
                scenarios.add(scenario);
            }
        }
        if (scenarios.isEmpty()) throw new IllegalArgumentException("No event scenarios in " + root);
        return List.copyOf(scenarios);
    }

    private void validate() {
        var first = new HashSet<Long>();
        if (initial.isEmpty() || Set.copyOf(initial).size() != initial.size() || orders.isEmpty()) {
            throw new IllegalArgumentException("Expected unique initial commands and reply orders in " + directory);
        }
        for (var events : orders) {
            if (events.isEmpty()) throw new IllegalArgumentException("Empty order in " + directory);
            first.add(events.getFirst().deliver());
            var pending = initial;
            var emitted = new HashSet<>(initial);
            for (int i = 0; i < events.size(); i++) {
                var event = events.get(i);
                var remaining = pending.stream().filter(value -> value != event.deliver()).toList();
                var consumed = remaining.size() < pending.size();
                pending = event.pending();
                var terminal = i == events.size() - 1;
                if (!consumed
                        || pending.size() < remaining.size() || !pending.subList(0, remaining.size()).equals(remaining)
                        || pending.subList(remaining.size(), pending.size()).stream().anyMatch(value -> value == null || !emitted.add(value))
                        || pending.isEmpty() != terminal || (event.result() != null) != terminal) {
                    throw new IllegalArgumentException("Invalid reply " + event + " in " + directory);
                }
            }
        }
        if (!first.equals(Set.copyOf(initial))) throw new IllegalArgumentException("Missing first reply in " + directory);
    }

    /** Run every event in a fresh process, carrying the previous process's own state forward. */
    public void checkProcess(List<String> launcher, Path work) throws Exception {
        var input = work.resolve("request.pb");
        var output = work.resolve("response.pb");
        var errors = work.resolve("stderr.txt");
        var command = new ArrayList<>(launcher);
        command.addAll(List.of("--step", input.toString()));
        var builder = new ProcessBuilder(command).redirectOutput(output.toFile()).redirectError(errors.toFile());
        for (int order = 0; order < orders.size(); order++) {
            StepResponse previous = null;
            var expected = trace(order, id + "-" + order);
            for (int i = 0; i < expected.size(); i++) {
                var step = expected.get(i);
                var request = step.request().toBuilder();
                if (previous != null) request.setState(previous.getState());
                Files.write(input, StepWire.request(request.build()));
                var context = launcher.getFirst() + " " + id + " order " + order + " step " + i;
                run(builder, context, 0, errors);
                previous = StepWire.response(Files.readAllBytes(output));
                if (!previous.equals(step.response())) {
                    throw new AssertionError(context + " expected " + step.response() + " received " + previous);
                }
            }
        }
        lifecycle(builder, input, output, errors);
        Files.write(input, new byte[]{(byte) 0x80});
        run(builder, id + " malformed request", 1, errors);
        if (Files.size(output) != 0 || !Files.readString(errors).contains("Invalid RLS3 frame")) {
            throw new AssertionError(id + " expected a rejection without state " + Files.readString(errors));
        }
    }

    private void lifecycle(ProcessBuilder builder, Path input, Path output, Path errors) throws Exception {
        var program = StepProgram.load(StepProgram.compile(Files.readString(directory.resolve("program.re"))));
        var empty = Continue.getDefaultInstance();
        var events = List.of(StepRequest.newBuilder().setStart("root").setValidateOnly(true),
                StepRequest.newBuilder().setStart("root").setDeferStart(true),
                StepRequest.newBuilder().setResume(empty), StepRequest.newBuilder().setResume(empty));
        StepResponse previous = null;
        for (int i = 0; i < events.size(); i++) {
            var event = events.get(i).setNowMillis(100 + i);
            if (previous != null && previous.hasState()) event.setState(previous.getState());
            var request = StepWire.request(event.build());
            Files.write(input, request);
            var context = id + " lifecycle " + i;
            run(builder, context, 0, errors);
            var actual = StepWire.response(Files.readAllBytes(output));
            var state = actual.getState();
            if (!actual.equals(StepWire.response(StepWire.step(program, request)))
                    || actual.getValidated() != (i == 0) || actual.hasState() != (i > 0)
                    || i > 0 && (state.getCreatedAt() != 101 || !state.getExecutionId().equals("root"))
                    || state.hasStart() != (i == 1) || state.hasCheckpoint() != (i >= 2)
                    || actual.getCommandsCount() != (i == 2 ? initial.size() : 0)
                    || i == 3 && !state.equals(previous.getState())) {
                throw new AssertionError(context + " " + actual);
            }
            if (i == 2 && id.equals("direct-race")) reconcileRace(builder, input, output, errors, actual);
            previous = actual;
        }
        // Blocker changes and cancellation belong to the host. A guest request cannot override them.
        for (var invalid : List.of(StepRequest.newBuilder().setStart("root").addBlockers("InvalidPolicy"),
                StepRequest.newBuilder().setState(previous.getState()).setSetBlockers(SetBlockers.getDefaultInstance()),
                StepRequest.newBuilder().setState(previous.getState()).setCancel(empty))) {
            Files.write(input, StepWire.request(invalid.build()));
            run(builder, id + " host-only control", 1, errors);
            if (Files.size(output) != 0 || !Files.readString(errors).contains("Invalid step request encoding or control")) {
                throw new AssertionError(id + " expected a control rejection " + Files.readString(errors));
            }
        }
    }

    private static void reconcileRace(ProcessBuilder builder, Path input, Path output, Path errors,
                                      StepResponse start) throws Exception {
        var commands = start.getCommandsList();
        if (commands.size() != 2) throw new AssertionError("Expected both commands before reconciliation");
        var state = start.getState();
        for (int i = 0; i < commands.size(); i++) {
            var command = commands.get(i);
            var control = Control.newBuilder().setLifecycle("Running").setGeneration(1).setRevision(i + 1);
            commands.stream().skip(i).map(Dispatch::getOperationId).sorted().forEach(control::addUncertainOperationIds);
            var event = StepRequest.newBuilder().setState(state).setNowMillis(110 + i).setControl(control)
                    .setCompletion(Completion.newBuilder().setOperationId(command.getOperationId())
                            .setValue(command.getArgument()));
            Files.write(input, StepWire.request(event.build()));
            run(builder, "reconcile race " + i, 0, errors);
            var response = StepWire.response(Files.readAllBytes(output));
            state = response.getState();
            if (response.getCommandsCount() != 0 || state.getReconciliationReady() != (i == 0)
                    || !state.getJoins(0).getWinner().equals(commands.getFirst().getOperationId())
                    || i == 0 && !state.getCheckpoint().getAwaitedHandleId().equals(
                            start.getState().getCheckpoint().getAwaitedHandleId())
                    || i == 1 && state.getResult().getLongValue() != 42) {
                throw new AssertionError("Unexpected reconciliation result " + response);
            }
        }
    }

    private static void run(ProcessBuilder builder, String context, int expected, Path errors) throws Exception {
        var process = builder.start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError(context + " timed out");
        }
        if (process.exitValue() != expected) throw new AssertionError(context + " " + Files.readString(errors));
    }

    /** Compare each JVM transaction with the independent fixture before using it as a process oracle. */
    public List<Transition> trace(int order, String executionId) throws IOException {
        var program = StepProgram.load(StepProgram.compile(Files.readString(directory.resolve("program.re"))));
        var events = orders.get(order);
        var pending = new LinkedHashMap<Long, Dispatch>();
        var ids = new HashSet<String>();
        var trace = new ArrayList<Transition>();
        var request = StepRequest.newBuilder().setStart(executionId).build();
        for (int index = 0; index <= events.size(); index++) {
            var response = StepWire.response(StepWire.step(program, StepWire.request(request)));
            var expected = index == 0 ? initial : events.get(index - 1).pending();
            var state = response.getState();
            var context = id + " order " + order + " step " + index;
            for (var command : response.getCommandsList()) {
                if (!command.getAction().equals("echo") || !command.getArgument().hasLongValue()
                        || command.getOperationId().isBlank() || !ids.add(command.getOperationId())
                        || pending.putIfAbsent(command.getArgument().getLongValue(), command) != null) {
                    throw new AssertionError(context + " unexpected dispatch " + command);
                }
            }
            if (!List.copyOf(pending.keySet()).equals(expected) || !state.getExecutionId().equals(executionId)
                    || !state.getModuleId().equals(program.id())) throw new AssertionError(context + " " + response);
            trace.add(new Transition(request, response, List.copyOf(pending.values())));
            if (index == events.size()) {
                var result = LocalValue.newBuilder().setLongValue(events.getLast().result()).build();
                if (!state.getResult().equals(result)) throw new AssertionError(context + " expected " + result + response);
            } else {
                if (!state.hasCheckpoint()) throw new AssertionError(context + " expected suspension " + response);
                var event = events.get(index);
                var command = pending.remove(event.deliver());
                var outcome = Boolean.TRUE.equals(event.fail())
                        ? StateValueCodec.toProto(ReLangFailure.dispatch(executionId, command.getOperationId(), 0,
                                command.getAction(), "offline"))
                        : command.getArgument();
                request = StepRequest.newBuilder().setState(state).setCompletion(Completion.newBuilder()
                        .setOperationId(command.getOperationId()).setValue(outcome)).build();
            }
        }
        return List.copyOf(trace);
    }
}
