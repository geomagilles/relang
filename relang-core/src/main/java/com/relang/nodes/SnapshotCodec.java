package com.relang.nodes;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.protobuf.ByteString;
import com.google.protobuf.CodedOutputStream;
import com.google.protobuf.MessageLite;
import com.relang.proto.ResumableStateProtos.*;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/** Both formats use the same canonical protobuf representation for integrity checks. */
final class SnapshotCodec {
    private SnapshotCodec() {}

    static ByteString checksum(MessageLite message) {
        try {
            return ByteString.copyFrom(MessageDigest.getInstance("SHA-256").digest(canonical(message)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] canonical(MessageLite message) {
        try {
            var bytes = new byte[message.getSerializedSize()];
            var out = CodedOutputStream.newInstance(bytes);
            out.useDeterministicSerialization();
            message.writeTo(out);
            out.checkNoSpaceLeft();
            return bytes;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static DispatchLimitsProto proto(DispatchLimits limits) {
        var saved = DispatchLimitsProto.newBuilder();
        for (var group : limits.groups()) {
            saved.addGroups(DispatchGroupProto.newBuilder().setLimit(StateValueCodec.toProto(group.limit()))
                    .addAllMembers(group.members()).addAllOccupied(group.occupied()));
        }
        return saved.build();
    }

    static JsonArray dispatchLimits(DispatchLimits limits) {
        var saved = new JsonArray();
        for (var group : limits.groups()) {
            var item = new JsonObject();
            item.add("limit", StateValueCodec.toJson(group.limit()));
            var members = new JsonArray();
            group.members().forEach(members::add);
            item.add("members", members);
            var occupied = new JsonArray();
            group.occupied().forEach(occupied::add);
            item.add("occupied", occupied);
            saved.add(item);
        }
        return saved;
    }

    static void restoreDispatchLimits(DispatchLimits limits, JsonArray groups) {
        for (var entry : groups) {
            if (!(entry instanceof JsonObject item) || item.size() != 3 || !item.has("limit")
                    || !(item.get("members") instanceof JsonArray members)
                    || !(item.get("occupied") instanceof JsonArray occupied)) {
                throw new IllegalArgumentException("Invalid dispatch group");
            }
            limits.restore(new DispatchLimits.Group(StateValueCodec.fromJson(item.get("limit"), null),
                    ids(members), ids(occupied)));
        }
    }

    private static List<String> ids(JsonArray ids) {
        var result = new ArrayList<String>(ids.size());
        for (var id : ids) {
            if (!id.isJsonPrimitive() || !id.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException("Invalid dispatch member ID");
            }
            result.add(id.getAsString());
        }
        return List.copyOf(result);
    }

    static JsonObject panic(PanicRecord record) {
        var obj = new JsonObject();
        obj.addProperty("panicId", record.getPanicId());
        obj.addProperty("code", record.getCode());
        obj.addProperty("module", record.getModule());
        obj.addProperty("startUtf16", record.getStartUtf16());
        obj.addProperty("endUtf16", record.getEndUtf16());
        if (record.hasRecordError()) obj.addProperty("recordError", record.getRecordError());
        return obj;
    }

    private static PanicRecord panic(JsonObject obj) {
        var record = PanicRecord.newBuilder().setPanicId(obj.get("panicId").getAsString())
                .setCode(obj.get("code").getAsString()).setModule(obj.get("module").getAsString())
                .setStartUtf16(Integer.parseInt(obj.get("startUtf16").getAsString()))
                .setEndUtf16(Integer.parseInt(obj.get("endUtf16").getAsString()));
        if (obj.has("recordError")) {
            var detail = obj.getAsJsonPrimitive("recordError");
            if (!detail.isString()) throw new IllegalArgumentException("Expected a record cast diagnostic");
            record.setRecordError(detail.getAsString());
        }
        return record.build();
    }

    static JsonObject profile(IntegerProfile profile) {
        var obj = new JsonObject();
        obj.addProperty("accountingVersion", profile.getAccountingVersion());
        obj.addProperty("magnitudeBits", Long.toString(profile.getMagnitudeBits()));
        obj.addProperty("numericInputBytes", Long.toString(profile.getNumericInputBytes()));
        obj.addProperty("snapshotBytes", Long.toString(profile.getSnapshotBytes()));
        return obj;
    }

    static IntegerProfile profile(JsonObject obj) {
        var value = IntegerProfile.newBuilder()
                .setAccountingVersion(Integer.parseInt(obj.get("accountingVersion").getAsString()))
                .setMagnitudeBits(Long.parseLong(obj.get("magnitudeBits").getAsString()))
                .setNumericInputBytes(Long.parseLong(obj.get("numericInputBytes").getAsString()))
                .setSnapshotBytes(Long.parseLong(obj.get("snapshotBytes").getAsString())).build();
        if (!profile(value).equals(obj)) throw new IllegalArgumentException("Invalid integer profile");
        return IntegerLimits.validate(value);
    }

    static JsonObject header(SnapshotHeader h) {
        var obj = new JsonObject();
        obj.addProperty("snapshotVersion", h.getSnapshotVersion());
        obj.addProperty("backend", h.getBackend());
        obj.addProperty("frameLayout", h.getFrameLayout());
        obj.addProperty("codeVersion", h.getCodeVersion());
        obj.addProperty("bindingVersion", h.getBindingVersion());
        obj.addProperty("executionId", h.getExecutionId());
        obj.addProperty("randomCounter", Long.toString(h.getRandomCounter()));
        obj.addProperty("createdAt", h.getCreatedAt());
        obj.addProperty("stateVersion", h.getStateVersion());
        obj.addProperty("capturedAt", h.getCapturedAt());
        obj.addProperty("lifecycle", h.getLifecycle());
        obj.addProperty("continuationHash", HexFormat.of().formatHex(h.getContinuationHash().toByteArray()));
        if (h.hasParentExecutionId()) obj.addProperty("parentExecutionId", h.getParentExecutionId());
        if (h.hasChildFunction()) {
            obj.addProperty("childFunction", h.getChildFunction());
            obj.addProperty("childOrdinal", h.getChildOrdinal());
            var args = new JsonArray();
            h.getChildArgumentsList().forEach(arg -> args.add(StateValueCodec.toJson(ManagedTransition.decode(arg))));
            obj.add("childArguments", args);
        }
        if (h.hasCanceledAt()) obj.addProperty("canceledAt", h.getCanceledAt());
        if (h.hasStartEntry()) obj.addProperty("startEntry", h.getStartEntry());
        if (h.hasStartArguments()) obj.addProperty("startArguments", h.getStartArguments());
        var blockers = new JsonArray();
        h.getHostBlockersList().forEach(blockers::add);
        obj.add("hostBlockers", blockers);
        obj.add("integerProfile", profile(h.getIntegerProfile()));
        if (h.hasPanic()) obj.add("panic", panic(h.getPanic()));
        return obj;
    }

    static SnapshotHeader header(JsonObject obj) {
        // Gson's getAsInt truncates fractional and overflowing numbers before the checksum check.
        var version = obj.get("snapshotVersion");
        if (version == null || !version.isJsonPrimitive() || !version.getAsJsonPrimitive().isNumber()
                || !Integer.toString(ResumableState.SNAPSHOT_VERSION).equals(version.getAsString())) {
            throw new SnapshotException(null, "Unsupported snapshot version");
        }
        var counter = obj.get("randomCounter");
        if (counter == null || !counter.isJsonPrimitive() || !counter.getAsJsonPrimitive().isString()) {
            throw new SnapshotException(null, "Missing or malformed random counter");
        }
        long position;
        try {
            position = Long.parseLong(counter.getAsString());
        } catch (NumberFormatException invalid) {
            throw new SnapshotException(null, "Invalid random counter");
        }
        if (!Long.toString(position).equals(counter.getAsString())) {
            throw new SnapshotException(null, "Noncanonical random counter");
        }
        var h = SnapshotHeader.newBuilder()
                .setRandomCounter(position)
                .setSnapshotVersion(ResumableState.SNAPSHOT_VERSION)
                .setBackend(obj.get("backend").getAsString())
                .setFrameLayout(obj.get("frameLayout").getAsString())
                .setCodeVersion(obj.get("codeVersion").getAsString())
                .setBindingVersion(obj.get("bindingVersion").getAsString())
                .setExecutionId(obj.get("executionId").getAsString())
                .setCreatedAt(obj.get("createdAt").getAsLong())
                .setStateVersion(obj.get("stateVersion").getAsLong())
                .setCapturedAt(obj.get("capturedAt").getAsLong())
                .setLifecycle(obj.get("lifecycle").getAsString())
                .setContinuationHash(ByteString.copyFrom(HexFormat.of().parseHex(obj.get("continuationHash").getAsString())));
        if (obj.has("parentExecutionId")) h.setParentExecutionId(obj.get("parentExecutionId").getAsString());
        if (obj.has("childFunction")) {
            h.setChildFunction(obj.get("childFunction").getAsString())
                    .setChildOrdinal(Long.parseLong(obj.get("childOrdinal").getAsString()));
            for (var arg : obj.getAsJsonArray("childArguments")) {
                h.addChildArguments(StateValueCodec.toProto(StateValueCodec.fromJson(arg, null)));
            }
        }
        if (obj.has("canceledAt")) h.setCanceledAt(Long.parseLong(obj.get("canceledAt").getAsString()));
        if (obj.has("startEntry")) h.setStartEntry(obj.get("startEntry").getAsString());
        if (obj.has("startArguments")) h.setStartArguments(obj.get("startArguments").getAsString());
        if (obj.has("hostBlockers")) {
            for (var blocker : obj.getAsJsonArray("hostBlockers")) h.addHostBlockers(blocker.getAsString());
        }
        try {
            h.setIntegerProfile(profile(obj.getAsJsonObject("integerProfile")));
            if (obj.has("panic")) h.setPanic(panic(obj.getAsJsonObject("panic")));
        } catch (RuntimeException invalid) {
            throw new SnapshotException(null, "Missing or malformed integer profile or panic");
        }
        return h.build();
    }

    static JsonObject operation(Operation op) {
        var obj = new JsonObject();
        obj.addProperty("kind", op.kind().name());
        obj.addProperty("name", op.name());
        obj.addProperty("deadline", op.deadline());
        if (op.spawnProfile() != null) obj.add("spawnProfile", profile(op.spawnProfile()));
        if (op.timeoutMillis() != null) obj.addProperty("timeoutMillis", op.timeoutMillis());
        obj.addProperty("maxAttempts", op.maxAttempts());
        obj.addProperty("winner", op.winner());
        if (op.argument() != null) obj.add("argument", StateValueCodec.toJson(op.argument()));
        var ids = new JsonArray();
        op.children().forEach(ids::add);
        obj.add("children", ids);
        var attempts = new JsonArray();
        for (var attempt : op.attempts()) {
            var item = new JsonObject();
            item.addProperty("id", attempt.id());
            item.addProperty("startedAt", attempt.startedAt());
            item.addProperty("outcome", attempt.outcome().name());
            item.addProperty("evidence", attempt.evidence());
            attempts.add(item);
        }
        obj.add("attempts", attempts);
        return obj;
    }

    static Operation operation(JsonObject obj, AwaitableTable table) {
        var children = new ArrayList<String>();
        obj.getAsJsonArray("children").forEach(id -> children.add(id.getAsString()));
        var op = new Operation(Operation.Kind.valueOf(obj.get("kind").getAsString()),
                obj.get("name").getAsString(),
                obj.has("argument") ? StateValueCodec.fromJson(obj.get("argument"), table) : null,
                obj.get("deadline").getAsLong(), obj.get("maxAttempts").getAsInt(), children);
        op.winner(obj.get("winner").getAsString());
        if (obj.has("spawnProfile")) op.spawnProfile(profile(obj.getAsJsonObject("spawnProfile")));
        if (obj.has("timeoutMillis")) op.timeoutMillis(Long.parseLong(obj.get("timeoutMillis").getAsString()));
        for (var elem : obj.getAsJsonArray("attempts")) {
            var a = elem.getAsJsonObject();
            op.restoreAttempt(new Operation.Attempt(a.get("id").getAsString(), a.get("startedAt").getAsLong(),
                    Operation.Outcome.valueOf(a.get("outcome").getAsString()), a.get("evidence").getAsString()));
        }
        return op;
    }

    static OperationProto proto(Operation op) {
        var result = OperationProto.newBuilder().setKind(op.kind().name()).setName(op.name())
                .setDeadline(op.deadline()).setMaxAttempts(op.maxAttempts())
                .addAllChildren(op.children()).setWinner(op.winner());
        if (op.argument() != null) result.setArgument(StateValueCodec.toProto(op.argument()));
        if (op.spawnProfile() != null) result.setSpawnProfile(op.spawnProfile());
        if (op.timeoutMillis() != null) result.setTimeoutMillis(op.timeoutMillis());
        for (var a : op.attempts()) {
            result.addAttempts(AttemptProto.newBuilder().setId(a.id()).setStartedAt(a.startedAt())
                    .setOutcome(a.outcome().name()).setEvidence(a.evidence()));
        }
        return result.build();
    }

    static Operation operation(OperationProto obj, AwaitableTable table) {
        var op = new Operation(Operation.Kind.valueOf(obj.getKind()), obj.getName(),
                obj.hasArgument() ? StateValueCodec.fromProto(obj.getArgument(), table) : null,
                obj.getDeadline(), obj.getMaxAttempts(), obj.getChildrenList());
        op.winner(obj.getWinner());
        if (obj.hasSpawnProfile()) op.spawnProfile(obj.getSpawnProfile());
        if (obj.hasTimeoutMillis()) op.timeoutMillis(obj.getTimeoutMillis());
        for (var a : obj.getAttemptsList()) {
            op.restoreAttempt(new Operation.Attempt(a.getId(), a.getStartedAt(),
                    Operation.Outcome.valueOf(a.getOutcome()), a.getEvidence()));
        }
        return op;
    }
}
