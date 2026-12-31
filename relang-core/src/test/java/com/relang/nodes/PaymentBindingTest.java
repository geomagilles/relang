package com.relang.nodes;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PaymentBindingTest {
    @Test
    void failureFamilyIsClosedAndSurvivesEncoding() {
        var failure = ReLangFailure.create("ActionFailed", "e", "o", 1, Map.of(
                "actionType", "payments", "actionName", "payments.charge",
                "actionError", new ReLangRecord("ProviderUnavailable", Map.of("reason", "offline"))));
        assertEquals(failure.detail(), ((ReLangFailure) StateValueCodec.fromProto(
                StateValueCodec.toProto(failure), null)).detail());
    }

    @Test
    void malformedFamilyMembersFailAtConstructionAndOnBothWires() {
        for (var error : java.util.List.of(new ReLangRecord("Unknown", Map.of("reason", "offline")),
                new ReLangRecord("DispatchError", Map.of("reason", "offline")),
                new ReLangRecord("ProviderUnavailable", Map.of("reason", 42L)),
                new ReLangRecord("InvalidRequest", Map.of()),
                new ReLangRecord("InvalidRequest", Map.of("reason", "bad", "amount", 1L)))) {
            var fields = new java.util.TreeMap<>(PaymentBinding.failure("e", "o", 1, "payments.charge", "offline")
                    .detail().getFields());
            fields.put("actionError", error);
            var forged = new ReLangRecord("ActionFailed", fields);
            assertThrows(IllegalArgumentException.class, () -> new ReLangFailure(forged));
            var wire = StateValueCodec.toProto(forged);
            var invalid = wire.toBuilder().setFailure(wire.getRecordValue()).build();
            assertThrows(IllegalArgumentException.class, () -> StateValueCodec.fromProto(invalid, null));
            var json = StateValueCodec.toJson(PaymentBinding.invalid("e", "o", 1, "payments.charge")).getAsJsonObject();
            json.add("value", StateValueCodec.toJson(forged));
            assertThrows(IllegalArgumentException.class, () -> StateValueCodec.fromJson(json, null));
        }
    }
}
