package com.relang.bytecode;

import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.MessageLite;
import com.relang.nodes.IntegerLimits;
import com.relang.proto.StepProtos.Control;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

import static com.relang.bytecode.StepException.Kind.INVALID_REQUEST;

/** RLS3 has an unsigned big-endian size. Native calls are bounded by signed int capacities. */
public final class StepWire {
    private static final int MAGIC = 0x524c5333;

    private StepWire() {}

    public static byte[] frame(MessageLite message) {
        int size = message.getSerializedSize();
        if (size < 0 || size > Integer.MAX_VALUE - 8) {
            throw new StepException(StepException.Kind.TRANSPORT_LIMIT, "RLS3 transport limit");
        }
        var bytes = new byte[8 + size];
        ByteBuffer.wrap(bytes).putInt(MAGIC).putInt(size);
        var output = com.google.protobuf.CodedOutputStream.newInstance(bytes, 8, size);
        output.useDeterministicSerialization();
        try {
            message.writeTo(output);
            output.checkNoSpaceLeft();
        } catch (java.io.IOException impossible) {
            throw new java.io.UncheckedIOException(impossible);
        }
        return bytes;
    }

    private static byte[] payload(byte[] frame) {
        var buffer = ByteBuffer.wrap(frame);
        if (frame.length < 8 || buffer.getInt() != MAGIC || buffer.getInt() != buffer.remaining()) {
            throw new StepException(INVALID_REQUEST, "Invalid RLS3 frame");
        }
        return Arrays.copyOfRange(frame, 8, frame.length);
    }

    /** Construct a standalone caller's initial control projection. Stores supply their own locked revision. */
    public static byte[] request(StepRequest request) {
        var builder = request.toBuilder();
        if (!request.hasIntegerProfile()) builder.setIntegerProfile(request.hasState()
                ? request.getState().getIntegerProfile() : IntegerLimits.defaults());
        if (!request.hasControl()) {
            if (request.getState().getReconciliationReady()) {
                throw new StepException(INVALID_REQUEST, "Reconciliation requires the current control projection");
            }
            long revision = request.getValidateOnly() && request.hasStart() ? 0 : 1;
            var control = Control.newBuilder().setLifecycle("Running").setGeneration(revision).setRevision(revision);
            request.getState().getOperationsList().stream().filter(op -> op.getCancellationRequested())
                    .map(op -> op.getCommand().getOperationId()).sorted().forEach(control::addCanceledOperationIds);
            builder.setControl(control);
        }
        return frame(builder.build());
    }

    public static byte[] step(StepProgram program, byte[] input) {
        if (input.length > StepProgram.MAX_REQUEST_BYTES) {
            throw new StepException(StepException.Kind.TOO_LARGE, "RLS3 request exceeds transport capacity");
        }
        var bytes = payload(input);
        try {
            var request = StepRequest.parseFrom(bytes);
            // Preserve incoming map iteration order when checking canonical scalars. Different
            // protobuf runtimes can order map entries differently, but merging duplicates loses bytes.
            if (!Arrays.equals(bytes, request.toByteArray()) || !request.getUnknownFields().asMap().isEmpty()
                    || !request.hasIntegerProfile() || !request.hasControl() || request.hasCancel() && !request.getCanceledByParent()
                    || request.hasSetBlockers() || request.getBlockersCount() != 0) {
                throw new StepException(INVALID_REQUEST, "Invalid step request encoding or control");
            }
            checkControl(request);
            if (request.hasCompletion() && request.getValidateOnly()) return validateReply(program, request);
            try {
                return frame(program.step(request));
            } catch (StepException failure) {
                if (failure.kind() != StepException.Kind.REJECTED_COMPLETION) throw failure;
                return frame(StepResponse.newBuilder().setEventRefused("REJECTED_COMPLETION").build());
            }
        } catch (InvalidProtocolBufferException malformed) {
            throw new StepException(INVALID_REQUEST, "Malformed RLS3 request", malformed);
        }
    }

    private static void checkControl(StepRequest request) {
        var control = request.getControl();
        boolean admission = request.getValidateOnly() && request.hasStart();
        boolean verifyReply = request.getValidateOnly() && request.hasCompletion();
        boolean suspended = verifyReply && control.getLifecycle().equals("Suspended");
        if (!control.getUnknownFields().asMap().isEmpty() || control.hasFaultCode()
                || !suspended && !control.getLifecycle().equals("Running")
                || !verifyReply && control.getBlockerIdsCount() != 0
                || admission != (control.getGeneration() == 0) || admission != (control.getRevision() == 0)
                || request.getValidateOnly() && control.getWithdrawableOperationIdsCount() != 0
                || request.getValidateOnly() && !admission && !verifyReply) {
            throw new StepException(INVALID_REQUEST, "Guest entry requires a live control projection");
        }
        if (verifyReply) StepProgram.uncertainIds(request);
        checkIds(control.getBlockerIdsList());
        checkIds(control.getCanceledOperationIdsList());
        var remaining = new HashSet<>(control.getCanceledOperationIdsList());
        for (var operation : request.getState().getOperationsList()) {
            var id = operation.getCommand().getOperationId();
            boolean canceled = remaining.remove(id);
            if (operation.getCancellationRequested() && !canceled
                    || canceled && !operation.getCancellationRequested() && !operation.getReplyDigest().isEmpty()) {
                throw new StepException(INVALID_REQUEST, "Inconsistent cancellation projection");
            }
        }
        if (!remaining.isEmpty()) throw new StepException(INVALID_REQUEST, "Unknown canceled operation");
    }

    private static void checkIds(List<String> ids) {
        String previous = "";
        for (String id : ids) {
            if (id.isBlank() || previous.compareTo(id) >= 0) {
                throw new StepException(INVALID_REQUEST, "Expected sorted unique control IDs");
            }
            previous = id;
        }
    }

    private static byte[] validateReply(StepProgram program, StepRequest request) {
        var state = request.getState();
        var completion = request.getCompletion();
        if (!state.hasCheckpoint() || !request.getIntegerProfile().equals(state.getIntegerProfile())
                || request.getArgumentsCount() != 0 || request.getDeferStart() || request.getActionTimeoutsCount() != 0
                || !completion.getUnknownFields().asMap().isEmpty() || completion.getOperationId().isBlank()) {
            throw new StepException(INVALID_REQUEST, "Invalid completion context");
        }
        program.validate(state);
        var operation = state.getOperationsList().stream().filter(op ->
                op.getCommand().getOperationId().equals(completion.getOperationId()) && op.getReplyDigest().isEmpty())
                .findFirst().orElseThrow(() -> new StepException(INVALID_REQUEST, "Invalid completion correlation"));
        try {
            program.validateReply(completion, state, operation.getCommand());
            IntegerLimits.checkValue(completion.getValue(), request.getIntegerProfile(), "completion.value", "retain");
        } catch (IntegerLimits.Breach breach) {
            return frame(StepResponse.newBuilder().setResourceLimit(breach.diagnostic()).build());
        } catch (StepException | IllegalArgumentException malformed) {
            return frame(StepResponse.newBuilder().setInvalidReply("INVALID_VALUE").build());
        }
        return frame(StepResponse.newBuilder().setValidated(true).build());
    }

    private static boolean validTimerCommands(StepResponse response) {
        if (response.getTimersCount() > 0 && !response.getState().hasCheckpoint()) return false;
        var ids = new HashSet<String>();
        for (var timer : response.getTimersList()) {
            if (timer.getOperationId().isBlank() || !ids.add(timer.getOperationId())
                    || !timer.getUnknownFields().asMap().isEmpty()) return false;
        }
        for (var id : response.getWithdrawnTimerIdsList()) {
            if (id.isBlank() || !ids.add(id)) return false;
        }
        return true;
    }

    public static StepResponse response(byte[] frame) {
        try {
            var bytes = payload(frame);
            var response = StepResponse.parseFrom(bytes);
            int alternatives = (response.hasState() ? 1 : 0) + (response.hasResourceLimit() ? 1 : 0)
                    + (response.hasInvalidPolicy() ? 1 : 0) + (response.getValidated() ? 1 : 0)
                    + (response.hasTerminalPanic() ? 1 : 0) + (response.getInvalidReply().isEmpty() ? 0 : 1)
                    + (response.getEventRefused().isEmpty() ? 0 : 1);
            if (!Arrays.equals(bytes, response.toByteArray()) || alternatives != 1
                    || !response.getUnknownFields().asMap().isEmpty()
                    || !response.getEventRefused().isEmpty() && !response.getEventRefused().equals("INVALID_EVENT")
                            && !response.getEventRefused().equals("REJECTED_COMPLETION")
                    || !response.getInvalidReply().isEmpty() && !response.getInvalidReply().equals("INVALID_VALUE")
                    || !response.getResourceLimit().getUnknownFields().asMap().isEmpty()
                    || !response.getInvalidPolicy().getUnknownFields().asMap().isEmpty()
                    || !response.getTerminalPanic().getUnknownFields().asMap().isEmpty()
                    || response.hasJoinResolutionTime() && (!response.hasTerminalPanic() || response.getSettledActionsCount() == 0)
                    || response.hasSettledTimer() && (!response.hasTerminalPanic() || response.getSettledActionsCount() != 0
                            || response.getSettledTimer().getOperationId().isBlank() || !response.getSettledTimer().hasFiredAt()
                            || !response.getSettledTimer().getUnknownFields().asMap().isEmpty())
                    || !response.hasState() && (response.getCommandsCount() != 0 || response.getTimersCount() != 0
                            || response.getWithdrawnTimerIdsCount() != 0)
                    || response.hasSettledSignal() && (!response.hasTerminalPanic() || response.hasSettledTimer()
                            || response.getSettledActionsCount() != 0 || !response.getSettledSignal().hasMatchedAt()
                            || response.getSettledSignal().getOperationId().isBlank()
                            || response.getSettledSignal().getSignalId().isBlank()
                            || !response.getSettledSignal().getUnknownFields().asMap().isEmpty())
                    || !response.getAcceptedSignalId().isEmpty() && (response.getCommandsCount() != 0
                            || response.getTimersCount() != 0 || response.getWithdrawnTimerIdsCount() != 0
                            || response.getSettledActionsCount() != 0 || response.getState().getSignalsList().stream()
                                .noneMatch(signal -> signal.getId().equals(response.getAcceptedSignalId())))
                    || !validTimerCommands(response)
                    || !response.hasState() && !response.hasTerminalPanic() && response.getSettledActionsCount() != 0) {
                throw new StepException(INVALID_REQUEST, "Inconsistent step response");
            }
            return response;
        } catch (InvalidProtocolBufferException malformed) {
            throw new StepException(INVALID_REQUEST, "Malformed RLS3 response", malformed);
        }
    }
}
