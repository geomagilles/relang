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
import java.util.Stack;

/**
 * Represents the state of a single stack frame for resumable execution.
 * Contains local variables and the execution path (statement indices).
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

    private final HashMap<String, Object> locals;
    private final ArrayList<Integer> executionPath;

    /**
     * Creates a new FrameState from a map of locals and a path stack.
     *
     * @param locals local variable values
     * @param path   execution path as a stack of block indices
     * @throws IllegalArgumentException if locals contain unsupported types
     */
    public FrameState(Map<String, Object> locals, Stack<Integer> path) {
        this.locals = new HashMap<>();
        validateAndCopyLocals(locals);
        this.executionPath = new ArrayList<>(path);
    }

    /**
     * Creates a new FrameState from a map of locals and a path list.
     * Used for deserialization or direct construction.
     *
     * @param locals local variable values
     * @param path   execution path as a list of block indices
     * @throws IllegalArgumentException if locals contain unsupported types
     */
    public FrameState(Map<String, Object> locals, List<Integer> path) {
        this.locals = new HashMap<>();
        validateAndCopyLocals(locals);
        this.executionPath = new ArrayList<>(path);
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

    public void pushPathIndex(int index) {
        executionPath.add(index);
    }

    public int popPathIndex() {
        if (executionPath.isEmpty()) {
            return -1;
        }
        return executionPath.removeLast();
    }

    public boolean hasPath() {
        return !executionPath.isEmpty();
    }

    public List<Integer> getExecutionPath() {
        return new ArrayList<>(executionPath);
    }

    // ----- JSON Serialization -----

    JsonObject toJsonObject() {
        var obj = new JsonObject();

        var localsObj = new JsonObject();
        for (var entry : locals.entrySet()) {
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

        for (Integer idx : executionPath) {
            builder.addExecutionPath(idx);
        }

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

        List<Integer> path = new ArrayList<>(proto.getExecutionPathList());
        return new FrameState(locals, path);
    }
}
