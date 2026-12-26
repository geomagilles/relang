package com.relang.bytecode;

import com.google.protobuf.InvalidProtocolBufferException;
import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.oracle.truffle.api.source.Source;
import com.relang.nodes.AwaitableHandle;
import com.relang.nodes.AwaitableTable;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.ResumableState;
import com.relang.nodes.StateValueCodec;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.ReLangTypeChecker.FunctionSignature;
import com.relang.parser.ReLangTypeChecker.ParamSignature;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.Dispatch;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * An immutable loaded module. All mutable workflow data travels in the request and response.
 * The host must commit state and commands together before performing any external work.
 */
public final class StepProgram {
    private final ModuleFile module;

    private StepProgram(ModuleFile module) {
        this.module = module;
    }

    /** Compile on the JVM once. The same bytes load in Java and Native Image. */
    public static byte[] compile(String source) throws IOException {
        var input = Source.newBuilder("relang", source, "module.re").build();
        var unknown = new ReLangType.UnknownType();
        var builtins = List.of(
                new FunctionSignature("dispatch", List.of(
                        new ParamSignature("action", new ReLangType.StringType(), null),
                        new ParamSignature("argument", unknown, null)), 2, new ReLangType.AwaitableType(unknown), null),
                new FunctionSignature("bodySize", List.of(
                        new ParamSignature("body", new ReLangType.BytesType(), null)), 1, new ReLangType.IntType(), null));
        var checked = ReLangTypeChecker.parseAndCheck(input, builtins);
        var plan = BytecodeLowering.lower(checked);
        // The step protocol has no timer, signal or composite-resolution events.
        for (var function : plan.functions()) {
            // Loop bodies are nested inside Repeat operations.
            for (var op : BytecodePlan.operations(function.body()).toList()) {
                var managed = switch (op) {
                    case BytecodePlan.Receive ignored -> true;
                    case BytecodePlan.Invoke call -> switch (call.function().name()) {
                        case "timer", "request" -> true;
                        default -> false;
                    };
                    // Operands of unknown type may be Booleans rather than handles.
                    case BytecodePlan.Binary binary -> binary.target().type() instanceof ReLangType.AwaitableType;
                    default -> false;
                };
                if (managed) throw new IllegalArgumentException("This operation requires a durable worker");
            }
        }
        return ModuleFile.encode(source, BytecodeCompiler.compile(null, plan));
    }

    /** Load trusted compiler output once per deployment or after eviction. */
    public static StepProgram load(byte[] bytes) throws IOException {
        return new StepProgram(ModuleFile.decode(bytes));
    }

    public String id() {
        return module.id();
    }

    /** Wire entry point used directly by the shared library. */
    public byte[] step(byte[] request) throws InvalidProtocolBufferException {
        return step(StepRequest.parseFrom(request)).toByteArray();
    }

    public StepResponse step(StepRequest request) {
        var start = request.hasStart();
        if (start == request.hasState() || request.getEventCase() == StepRequest.EventCase.EVENT_NOT_SET) {
            throw new IllegalArgumentException("Expected a start without state or an event with state");
        }
        var previous = request.getState();
        var execution = start ? request.getStart() : previous.getExecutionId();
        if (execution.isBlank() || previous.getNextOperation() < 0) {
            throw new IllegalArgumentException("Invalid execution or operation counter");
        }
        if (!start && !id().equals(previous.getModuleId())) {
            throw new IllegalArgumentException("State belongs to a different module");
        }
        if (previous.hasResult()) return StepResponse.newBuilder().setState(previous).build();
        if (!start && !previous.hasCheckpoint()) throw new IllegalArgumentException("Missing checkpoint");

        var state = ResumableState.fromProto(previous.getCheckpoint());
        var handles = state.getAwaitableTable();
        handles.beginStep(execution, request.getNowMillis(), previous.getNextOperation());
        var actions = new Actions(handles);
        var run = new BytecodeProgram(module, actions);
        var next = StepState.newBuilder().setExecutionId(execution).setModuleId(id());
        if (request.hasCompletion()) {
            var reply = request.getCompletion();
            if (!complete(handles, reply)) return StepResponse.newBuilder().setState(previous).build();
            if (!reply.getOperationId().equals(state.getAwaitedHandleId())) {
                // A reply arriving early must never advance a different wait or a manual checkpoint.
                next.setCheckpoint(snapshot(state, handles));
                return response(next, actions);
            }
        } else if (request.hasResume() && state.getAwaitedHandleId() != null) {
            throw new IllegalArgumentException("Cannot continue an action wait without its result");
        }

        var result = start ? run.start() : run.resume(state);
        if (result instanceof ContinuationResult) {
            run.capture(result, state);
            next.setCheckpoint(snapshot(state, handles));
        } else {
            next.setResult(external(StateValueCodec.toProto(result)));
        }
        return response(next, actions);
    }

    private static StepResponse response(StepState.Builder next, Actions actions) {
        return StepResponse.newBuilder().setState(next.setNextOperation(actions.handles.nextOperation()))
                .addAllCommands(actions.commands).build();
    }

    private static boolean complete(AwaitableTable handles, Completion reply) {
        var handle = handles.get(reply.getOperationId());
        if (handle == null) throw new IllegalArgumentException("Unknown operation");
        var value = external(reply.getValue());
        if (!handle.isPending()) {
            if (value.equals(StateValueCodec.toProto(handle.getResult()))) return false;
            throw new IllegalArgumentException("Conflicting completion");
        }
        var decoded = StateValueCodec.fromProto(value, null);
        if (decoded instanceof ReLangFailure failure) handle.fail(failure);
        else handle.resolve(decoded);
        return true;
    }

    // External values must be self-contained even inside nested products and records.
    private static LocalValue external(LocalValue value) {
        switch (value.getValueCase()) {
            case VALUE_NOT_SET, AWAITABLE_REF -> throw new IllegalArgumentException("Expected a self-contained value");
            case LIST_VALUE -> value.getListValue().getElementsList().forEach(StepProgram::external);
            case FAILURE -> value.getFailure().getFieldsList().forEach(f -> external(f.getValue()));
            case PRODUCT_VALUE -> value.getProductValue().getComponentsList().forEach(StepProgram::external);
            case RECORD_VALUE -> value.getRecordValue().getFieldsList().forEach(f -> external(f.getValue()));
            default -> {}
        }
        return value;
    }

    private static ResumableStateProto snapshot(ResumableState state, AwaitableTable handles) {
        var graph = new SnapshotHandles();
        for (var frame : state.framesInnermostFirst()) graph.includeFrame(frame);
        for (var handle : handles.getAll().values()) {
            if (handle.isPending()) graph.include(handle);
        }
        state.setAwaitableTable(graph.finish());
        return state.toProto();
    }

    /** Lives for a single call, including all nested guest functions. */
    static final class Actions {
        final AwaitableTable handles;
        private final List<Dispatch> commands = new ArrayList<>();

        Actions(AwaitableTable handles) {
            this.handles = handles;
        }

        AwaitableHandle dispatch(String name, Object argument) {
            if (name.isBlank()) throw new IllegalArgumentException("Missing action name");
            var handle = handles.pending();
            commands.add(Dispatch.newBuilder().setOperationId(handle.getId()).setAction(name)
                    .setArgument(external(StateValueCodec.toProto(argument))).build());
            return handle;
        }

        AwaitableHandle resolved(Object value) {
            var handle = handles.pending();
            handle.resolve(value);
            return handle;
        }
    }
}
