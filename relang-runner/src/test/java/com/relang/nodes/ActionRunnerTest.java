package com.relang.nodes;

import com.relang.nodes.ActionRunner.*;
import com.relang.proto.StepProtos.Dispatch;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ActionRunnerTest {
    private static final String URL = "https://example.test/ok";

    private static Dispatch command(String action, Object argument) {
        return Dispatch.newBuilder().setAction(action).setOperationId("op")
                .setBindingVersion(ActionBinding.version(action)).setMaxAttempts(2).setDelayMillis(10)
                .setTimeoutMillis(100).setDeadlineMillis(200).setArgument(StateValueCodec.toProto(argument)).build();
    }

    private static Request request(Dispatch command) {
        return new Request("execution", "key", "attempt", command);
    }

    private static Request payment() {
        return request(command("payments.charge", new ReLangRecord("payments.Order", Map.of("id", "o", "total", 5L))));
    }

    @Test
    void refusesInvalidRequestsAndEvidence() {
        var get = command("http.get", URL);
        assertThrows(IllegalArgumentException.class, () -> request(command("http.get", "not a URL")));
        assertThrows(IllegalArgumentException.class, () -> request(command("payments.charge", "o")));
        assertThrows(IllegalArgumentException.class, () -> request(get.toBuilder().setBindingVersion("v2").build()));
        assertThrows(IllegalArgumentException.class, () -> request(get.toBuilder().setIsSpawn(true).build()));
        assertThrows(IllegalArgumentException.class, () -> request(get.toBuilder().clearDeadlineMillis().build()));
        assertThrows(IllegalArgumentException.class, () -> request(get.toBuilder().setMaxAttempts(1).build()));
        assertThrows(IllegalArgumentException.class, () -> new Request("execution", "key", "", get));
        assertThrows(IllegalArgumentException.class, () -> new Fenced(" "));
        assertThrows(IllegalArgumentException.class, () -> new Confirmed(StateValueCodec.toProto(1L), "bad\0text"));
    }

    @Test
    void lostPaymentReplyCanOnlyBeLookedUpDuringReconciliation() throws Exception {
        var original = payment();
        var calls = new AtomicInteger();
        var receipt = new ReLangRecord("payments.Receipt", Map.of("id", "paid"));
        var provider = new Provider() {
            public Verdict send(Request request) throws IOException {
                calls.incrementAndGet();
                throw new IOException("lost reply");
            }
            public Verdict reconcile(Request request) {
                assertEquals(original, request);
                return new Confirmed(StateValueCodec.toProto(receipt), "payment receipt");
            }
        };
        assertThrows(IOException.class, () -> ActionRunner.run(provider, original, false));
        var found = assertInstanceOf(Confirmed.class, ActionRunner.run(provider, payment(), true));
        assertEquals(receipt, StateValueCodec.fromProto(found.value(), null));
        assertEquals(1, calls.get());
    }

    @Test
    void rejectsMisroutedRepliesBeforeAdmission() {
        var provider = new Provider() {
            public Verdict send(Request request) {
                return new Confirmed(StateValueCodec.toProto(5L), "wrong type");
            }
            public Verdict reconcile(Request request) {
                var failure = PaymentBinding.failure("other", "op", 101, "payments.charge", "offline");
                return new Confirmed(StateValueCodec.toProto(failure), "wrong owner");
            }
        };
        assertThrows(IllegalArgumentException.class, () -> ActionRunner.run(provider, payment(), false));
        assertThrows(IllegalArgumentException.class, () -> ActionRunner.run(provider, payment(), true));
    }

    @Test
    void httpResponsePreservesBytesAndReconciliationNeverRepeatsGet() throws Exception {
        var calls = new AtomicInteger();
        var get = request(command("http.get", URL));
        var provider = ActionRunner.http((input, uri) -> {
            assertEquals(URI.create(URL), uri);
            assertEquals(get, input);
            calls.incrementAndGet();
            return new HttpResponse(200, "OK", "{}", new byte[]{-1, 0}, 123, "received");
        });
        var verdict = assertInstanceOf(Confirmed.class, ActionRunner.run(provider, get, false));
        var result = assertInstanceOf(ReLangRecord.class, StateValueCodec.fromProto(verdict.value(), null));
        assertEquals("http.HttpResponse", result.getTypeName());
        assertEquals(200L, result.getField("status"));
        assertEquals(new ReLangBytes(new byte[]{-1, 0}), result.getField("body"));
        assertInstanceOf(Unknown.class, ActionRunner.run(provider, get, true));
        assertThrows(IllegalArgumentException.class, () -> ActionRunner.run(provider, payment(), false));
        assertEquals(1, calls.get());
    }

    @Test
    void distinguishesReceivedErrorsFromUnknownTransportOutcomes() throws Exception {
        assertEquals("HttpStatus", error(404, "{}"));
        assertEquals("InvalidResponse", error(503, "[]"));
        assertEquals("InvalidResponse", error(600, "{}"));
        var down = ActionRunner.http((request, uri) -> { throw new IOException("offline"); });
        assertThrows(IOException.class, () -> ActionRunner.run(down, request(command("http.get", URL)), false));
    }

    private static String error(int status, String headers) throws Exception {
        var provider = ActionRunner.http((request, uri) -> new HttpResponse(status, "", headers, null, 123, "reply"));
        var verdict = ActionRunner.run(provider, request(command("http.get", URL)), false);
        var value = assertInstanceOf(Confirmed.class, verdict).value();
        var failure = assertInstanceOf(ReLangFailure.class, StateValueCodec.fromProto(value, null));
        failure.requireOrigin("execution", "op");
        return assertInstanceOf(ReLangRecord.class, failure.member("actionError")).getTypeName();
    }
}
