package com.relang.nodes;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.relang.RuntimeIdentity;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;

/** A read-only host projection. Keep provider data, guest values and nested causes out of both streams. */
public final class StateInspection {
    private StateInspection() {}

    public static String read(Path path, String format) throws IOException {
        // The store normalizes its path. Reject a symlink followed by .. if that would change the target.
        var leaf = path.getFileName();
        if (leaf == null || leaf.toString().isBlank() || leaf.toString().equals(".") || leaf.toString().equals("..")) {
            throw new IOException("Expected a checkpoint file");
        }
        var parent = path.toAbsolutePath().getParent();
        BasicFileAttributes attributes;
        try {
            attributes = Files.readAttributes(parent, BasicFileAttributes.class);
        } catch (NoSuchFileException missing) {
            throw new IOException("Checkpoint not found");
        } catch (IOException unavailable) {
            throw new IOException("Cannot read checkpoint directory");
        }
        if (!attributes.isDirectory()) throw new IOException("Checkpoint parent is not a directory");
        var normalized = parent.normalize();
        if (!parent.equals(normalized)) {
            boolean sameDirectory;
            try {
                sameDirectory = Files.isSameFile(parent, normalized);
            } catch (IOException unavailable) {
                // The supplied directory exists, but we cannot establish that normalization preserves it.
                sameDirectory = false;
            }
            if (!sameDirectory) throw new IOException("Ambiguous checkpoint directory");
        }
        var snapshot = new CheckpointStore(path, format).inspectSaved();
        var state = snapshot.loaded().state();
        var view = ExecutionDescription.from(state, state.header().getCodeVersion(),
                ManagedManifest.details(snapshot.blockers()), snapshot.verified());
        var result = new JsonObject();
        result.addProperty("executionId", ExecutionTrace.executionId(view.executionId()));
        // The private checkpoint version also depends on the named root's arguments.
        result.addProperty("build", RuntimeIdentity.VERSION);
        result.addProperty("revision", view.revision());
        result.addProperty("state", view.state());
        var blockers = new JsonArray();
        view.blockers().forEach(blockers::add);
        result.add("blockers", blockers);
        ExecutionTrace.policyError(result, snapshot.blockers());
        var waits = new JsonArray();
        view.waitIds().forEach(waits::add);
        result.add("waitIds", waits);
        result.add("outstanding", work(view.outstanding(), state.getAwaitableTable()));
        result.add("history", work(view.history(), state.getAwaitableTable()));
        if (state.terminalResult() instanceof ReLangFailure root) {
            var failure = new JsonObject();
            failure.addProperty("category", root.detail().getTypeName());
            failure.addProperty("id", root.id());
            result.add("failure", failure);
        }
        return result.toString();
    }

    private static JsonArray work(List<ExecutionDescription.Work> operations, AwaitableTable table) {
        var items = new JsonArray();
        for (var operation : operations) {
            var item = new JsonObject();
            item.addProperty("operationId", operation.id());
            item.addProperty("kind", operation.kind());
            item.addProperty("status", operation.outcome());
            if (operation.kind().equals("TIMER") || operation.kind().equals("REQUEST")
                    || operation.kind().equals("SPAWN") && table.get(operation.id()).operation().timeoutMillis() != null) {
                item.addProperty("deadline", operation.deadline());
            }
            if (operation.kind().equals("REQUEST")) {
                var action = table.get(operation.id()).operation().name();
                ExecutionTrace.actionPolicy(item, action, operation.maxAttempts());
            }
            item.addProperty("cancellationRequested", operation.cancellationRequested());
            var attempts = new JsonArray();
            for (var attempt : operation.attempts()) {
                var delivery = new JsonObject();
                delivery.addProperty("attemptId", attempt.id());
                delivery.addProperty("outcome", attempt.outcome());
                if (item.has("family")) delivery.addProperty("startedAt", attempt.startedAt());
                attempts.add(delivery);
            }
            item.add("attempts", attempts);
            items.add(item);
        }
        return items;
    }
}
