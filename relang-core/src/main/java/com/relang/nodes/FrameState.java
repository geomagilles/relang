package com.relang.nodes;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.relang.proto.ResumableStateProtos.FrameStateProto;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Represents the state of a single stack frame for resumable execution.
 * Stores named locals, a layout marker and a resume site.
 * <p>
 * Supports multiple serialization formats:
 * <ul>
 *   <li>Java serialization (Serializable)</li>
 *   <li>JSON (toJsonObject/fromJsonObject)</li>
 *   <li>Protocol Buffers (toProto/fromProto)</li>
 * </ul>
 * <p>
 * {@link StateValueCodec} defines the supported local variable types.
 */
public final class FrameState implements Serializable {

    @Serial
    private static final long serialVersionUID = 2L;

    public static final String POSITIONS = "$positions";
    public static final String POSITION = "$position";

    private final HashMap<String, Object> locals;
    private final List<Integer> executionPath;

    public FrameState(Map<String, Object> locals, List<Integer> path) {
        this.locals = new HashMap<>();
        validateAndCopyLocals(locals);
        this.executionPath = List.copyOf(path);
    }

    public void validatePositions(String awaited) {
        if (!locals.containsKey(POSITIONS) && !locals.containsKey(POSITION)) return;
        if (!(locals.get(POSITIONS) instanceof ReLangList list)
                || !(locals.get(POSITION) instanceof Long cursor)
                || cursor < 0 || cursor >= list.elements().size()) {
            throw new IllegalArgumentException("Invalid list collection position");
        }
        var counts = new HashMap<String, Long>();
        for (int i = 0; i < list.elements().size(); i++) {
            if (!(list.elements().get(i) instanceof AwaitableHandle handle)
                    || i == cursor && !handle.getId().equals(awaited)
                    || i < cursor && (handle.isPending()
                            || handle.observations() < counts.merge(handle.getId(), 1L, Long::sum))) {
                throw new IllegalArgumentException("Invalid list collection handle");
            }
        }
    }

    private void validateAndCopyLocals(Map<String, Object> source) {
        for (var entry : source.entrySet()) {
            var unsupported = StateValueCodec.findUnsupported(entry.getValue());
            if (unsupported != null) {
                throw new IllegalArgumentException(
                        "Local variable '" + entry.getKey() + "' has non-serializable type: "
                                + unsupported.getClass().getName());
            }
            this.locals.put(entry.getKey(), entry.getValue());
        }
    }

    public Map<String, Object> getLocals() {
        return locals;
    }

    public List<Integer> getExecutionPath() {
        return executionPath;
    }

    // ----- JSON Serialization -----

    JsonObject toJsonObject() {
        var obj = new JsonObject();

        var localsObj = new JsonObject();
        for (var entry : new java.util.TreeMap<>(locals).entrySet()) {
            localsObj.add(entry.getKey(), StateValueCodec.toJson(entry.getValue()));
        }
        obj.add("locals", localsObj);

        var pathArray = new JsonArray();
        for (Integer idx : executionPath) {
            pathArray.add(idx);
        }
        obj.add("executionPath", pathArray);

        return obj;
    }

    /**
     * Deserialize from JSON without awaitable table (backward compatible).
     */
    static FrameState fromJsonObject(JsonObject obj) {
        return fromJsonObject(obj, null);
    }

    /**
     * Deserialize from JSON with optional awaitable table for resolving handle references.
     */
    static FrameState fromJsonObject(JsonObject obj, AwaitableTable awaitableTable) {
        Map<String, Object> locals = new HashMap<>();
        var localsObj = obj.getAsJsonObject("locals");

        for (var key : localsObj.keySet()) {
            locals.put(key, StateValueCodec.fromJson(localsObj.get(key), awaitableTable));
        }

        List<Integer> path = new ArrayList<>();
        var pathArray = obj.getAsJsonArray("executionPath");
        for (var elem : pathArray) {
            path.add(elem.getAsInt());
        }

        return new FrameState(locals, path);
    }

    // ----- Protocol Buffer Serialization -----

    FrameStateProto toProto() {
        var builder = FrameStateProto.newBuilder();

        for (var entry : locals.entrySet()) {
            builder.putLocals(entry.getKey(), StateValueCodec.toProto(entry.getValue()));
        }

        builder.addAllExecutionPath(executionPath);

        return builder.build();
    }

    /**
     * Deserialize from protobuf without awaitable table (backward compatible).
     */
    static FrameState fromProto(FrameStateProto proto) {
        return fromProto(proto, null);
    }

    /**
     * Deserialize from protobuf with optional awaitable table for resolving handle references.
     */
    static FrameState fromProto(FrameStateProto proto, AwaitableTable awaitableTable) {
        Map<String, Object> locals = new HashMap<>();

        for (var entry : proto.getLocalsMap().entrySet()) {
            locals.put(entry.getKey(), StateValueCodec.fromProto(entry.getValue(), awaitableTable));
        }

        return new FrameState(locals, proto.getExecutionPathList());
    }
}
