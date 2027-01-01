package com.relang.nodes;

import com.relang.bytecode.StepProgram;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.Dispatch;

import java.io.IOException;
import java.net.URI;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** Performs a single authorized provider call. The worker owns admission, retries and durable evidence. */
public final class ActionRunner {
    private ActionRunner() {}

    public record Request(String executionId, String commandKey, String attemptId, Dispatch command) {
        public Request {
            requireText(executionId);
            requireText(commandKey);
            requireText(attemptId);
            requireText(command.getOperationId());
            var action = command.getAction();
            if (command.getIsSpawn() || command.hasSpawnProfile() || !command.getUnknownFields().asMap().isEmpty()
                    || !ActionBinding.supports(action) || !ActionBinding.version(action).equals(command.getBindingVersion())
                    || !command.hasDeadlineMillis() || command.getTimeoutMillis() <= 0
                    || command.getMaxAttempts() <= 0 || !command.hasDelayMillis()
                    || !StepProgram.validDelay(command.getMaxAttempts(), command.getDelayMillis())) {
                throw new IllegalArgumentException("Expected a linked action with captured policy");
            }
            var argument = decode(command, command.getArgument());
            ActionBinding.checkArgument(action, argument);
            if (ActionBinding.invalidUrl(action, argument)) throw new IllegalArgumentException("Invalid GET URL");
        }
    }

    public sealed interface Verdict permits Confirmed, Fenced, Unknown {}

    public record Confirmed(LocalValue value, String evidence) implements Verdict {
        public Confirmed {
            Objects.requireNonNull(value);
            requireText(evidence);
        }
    }

    /** Provider attestation that no prior attempt took effect and none can still apply, including delayed sends. */
    public record Fenced(String evidence) implements Verdict {
        public Fenced { requireText(evidence); }
    }

    public record Unknown() implements Verdict {}

    public interface Provider {
        Verdict send(Request request) throws IOException;

        /** Look up the original operation. A missing receipt alone can only establish Unknown. */
        Verdict reconcile(Request request) throws IOException;
    }

    /** I/O failures leave the original attempt uncertain. Never send on a reconciliation path. */
    public static Verdict run(Provider provider, Request request, boolean reconcile) throws IOException {
        Objects.requireNonNull(request);
        var verdict = reconcile ? provider.reconcile(request) : provider.send(request);
        if (verdict instanceof Confirmed confirmed) {
            var command = request.command();
            var action = command.getAction();
            var value = decode(command, confirmed.value());
            TransitionEngine.checkProviderVerdict(value);
            TransitionEngine.checkAction(value, request.executionId(), command.getOperationId(),
                    ActionBinding.family(action, "dispatch"), action);
            ActionBinding.checkReply(action, StateValueCodec.fromProto(command.getArgument(), null), value);
        }
        return Objects.requireNonNull(verdict, "Missing provider verdict");
    }

    private static Object decode(Dispatch command, LocalValue value) {
        StepProgram.validateCompletion(Completion.newBuilder().setOperationId(command.getOperationId())
                .setValue(value).build());
        return StateValueCodec.fromProto(value, null);
    }

    private static void requireText(String text) {
        if (text == null || text.isBlank() || text.indexOf(0) >= 0) {
            throw new IllegalArgumentException("Expected a nonempty identifier or evidence");
        }
    }

    public record HttpResponse(int status, String statusText, String headersJson, byte[] body,
                               long observedAt, String evidence) {
        public HttpResponse { body = body == null ? null : body.clone(); }
        @Override public byte[] body() { return body == null ? null : body.clone(); }
    }

    @FunctionalInterface
    public interface HttpGet {
        HttpResponse send(Request request, URI uri) throws IOException;
        default Verdict reconcile(Request request) throws IOException { return new Unknown(); }
    }

    /** The caller supplies transport and network policy. A received non-2xx response is a typed outcome. */
    public static Provider http(HttpGet transport) {
        Objects.requireNonNull(transport);
        return new Provider() {
            private void checkGet(Request request) {
                if (!HttpBinding.supports(request.command().getAction())) {
                    throw new IllegalArgumentException("Expected http.get");
                }
            }

            @Override
            public Verdict send(Request request) throws IOException {
                checkGet(request);
                var response = transport.send(request, URI.create(request.command().getArgument().getStringValue()));
                return new Confirmed(StateValueCodec.toProto(outcome(request, response)), response.evidence());
            }

            @Override
            public Verdict reconcile(Request request) throws IOException {
                checkGet(request);
                return transport.reconcile(request);
            }
        };
    }

    private static Object outcome(Request request, HttpResponse response) {
        var execution = request.executionId();
        var operation = request.command().getOperationId();
        var time = response.observedAt();
        if (response.statusText() != null && response.headersJson() != null) {
            var fields = new TreeMap<String, Object>();
            fields.put("status", (long) response.status());
            fields.put("statusText", response.statusText());
            fields.put("headers", new ReLangJson(response.headersJson()));
            fields.put("body", response.body == null ? ReLangNone.SINGLETON : new ReLangBytes(response.body));
            if (response.status() >= 200 && response.status() < 300) {
                var value = new ReLangRecord("http.HttpResponse", fields);
                try {
                    HttpBinding.checkReply(value);
                    return value;
                } catch (IllegalArgumentException invalid) {
                    return HttpBinding.failure(execution, operation, time, "Invalid response");
                }
            }
            var error = new ReLangRecord("HttpStatus", fields);
            if (HttpBinding.validError(error)) {
                return ReLangFailure.create("ActionFailed", execution, operation, time, Map.of(
                        "actionType", "http", "actionName", "http.get", "actionError", error));
            }
        }
        return HttpBinding.failure(execution, operation, time, "Invalid response");
    }
}
