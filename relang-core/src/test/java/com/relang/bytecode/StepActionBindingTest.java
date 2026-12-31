package com.relang.bytecode;

import com.relang.module.ModuleBundle;
import com.relang.nodes.PaymentBinding;
import com.relang.nodes.ReLangDuration;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.ReLangRecord;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.StepProtos.*;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class StepActionBindingTest {
    private static final String PAYMENTS = """
            type ChargeResult = Receipt | Declined
            type Receipt { id: String }
            type Declined { reason: String }
            type Order { id: String, total: Int }
            fn charge(order: Order): *ChargeResult = boundAction("payments.charge", order)
            fn chargeWithin(order: Order, deadline: Duration): *ChargeResult =
                boundAction("payments.charge", order, deadline)
            """;
    private static final String CHECKOUT = """
            import * as payments from payments
            import ChargeResult, Receipt, Declined, Order from payments
            fn process(order: Order): ChargeResult | Failure {
                let payment = await payments.charge(order)
                match payment {
                    r: Receipt -> r
                    d: Declined -> d
                    f: Failure -> f
                }
            }
            """;
    private static final ReLangRecord ORDER = new ReLangRecord("payments.Order", Map.of("id", "o1", "total", 5L));

    private static byte[] compile(String payments, String checkout) throws IOException {
        return StepProgram.compileModule(new ModuleBundle("checkout", Map.of(
                "payments", payments, "checkout", checkout)), "checkout.process");
    }

    private static StepRequest.Builder start(long time) {
        return StepRequest.newBuilder().setStart("run").setNowMillis(time).addArguments(StateValueCodec.toProto(ORDER));
    }

    private static StepResponse send(byte[] module, StepRequest.Builder request) throws IOException {
        return StepWire.response(StepProgram.load(module).step(StepWire.request(request.build())));
    }

    private static StepRequest.Builder complete(StepResponse first, Object result) {
        return StepRequest.newBuilder().setState(first.getState()).setNowMillis(3)
                .setCompletion(Completion.newBuilder().setOperationId(first.getCommands(0).getOperationId())
                        .setValue(StateValueCodec.toProto(result)));
    }

    @Test
    void businessOutcomesCrossTheLinkedBoundaryAndReplayWithoutDispatch() throws Exception {
        var module = compile(PAYMENTS, CHECKOUT);
        var first = send(module, start(1));
        assertEquals(1, first.getCommandsCount());
        var command = first.getCommands(0);
        assertEquals("payments.charge", command.getAction());
        assertEquals(StateValueCodec.toProto(ORDER), command.getArgument());
        for (var outcome : List.of(new ReLangRecord("payments.Receipt", Map.of("id", "r1")),
                new ReLangRecord("payments.Declined", Map.of("reason", "refused")))) {
            var done = send(module, complete(first, outcome));
            assertEquals(0, done.getCommandsCount());
            assertEquals(StateValueCodec.toProto(outcome), done.getState().getResult());
            assertEquals(done.getState(), send(module, complete(first, outcome).setState(done.getState())).getState());
        }
    }

    @Test
    void paymentBoundaryRejectsWrongFamilyMalformedDataAndDirectDispatch() throws Exception {
        var module = compile(PAYMENTS, CHECKOUT);
        var first = send(module, start(1));
        var command = first.getCommands(0);
        var id = command.getOperationId();
        var action = command.getAction();
        for (var value : List.of(ORDER, new ReLangRecord("payments.Receipt", Map.of("id", 1L)),
                new ReLangRecord("payments.Declined", Map.of()),
                new ReLangRecord("payments.Declined", Map.of("reason", "x", "extra", true)),
                ReLangFailure.dispatch("run", id, 3, action, "outage"),
                ReLangFailure.create("ActionTimedOut", "run", id, 3, Map.of(
                        "actionType", "payments", "actionName", action,
                        "timeout", new ReLangDuration(command.getTimeoutMillis()))),
                PaymentBinding.failure("run", id, 3, "payments.transfer", "outage"))) {
            assertEquals("INVALID_VALUE", send(module, complete(first, value).setValidateOnly(true)).getInvalidReply());
            assertEquals(StepException.Kind.INVALID_REQUEST,
                    assertThrows(StepException.class, () -> send(module, complete(first, value))).kind());
        }
        var outage = PaymentBinding.failure("run", id, 3, action, "outage");
        var done = send(module, complete(first, outage));
        assertEquals(StateValueCodec.toProto(outage), done.getState().getResult());
        StepProgram.load(module).validate(done.getState());
        var forged = command.toBuilder().setAction("echo").build();
        var foreign = complete(first, 1L).getCompletion();
        assertThrows(StepException.class, () -> StepProgram.load(module).validateReply(foreign, first.getState(), forged));
        var dynamic = StepProgram.compile("let name = \"payments.\" + \"charge\"; await dispatch(name, 1)");
        assertThrows(StepException.class, () -> send(dynamic, start(1).clearArguments()));
    }

    private static ActionTimeout.Builder policy(String name, long millis) {
        return ActionTimeout.newBuilder().setActionName(name).setTimeoutMillis(millis);
    }

    @Test
    void capturePolicyAtCreationAndRejectChangesToTheLinkedSignatureBeforeDelivery() throws Exception {
        var module = compile(PAYMENTS, CHECKOUT);
        var defaults = send(module, start(1)).getCommands(0);
        assertEquals(1, defaults.getMaxAttempts());
        assertEquals(0, defaults.getDelayMillis());
        assertEquals(PaymentBinding.VERSION, defaults.getBindingVersion());
        var family = policy("payments", 10).setMaxAttempts(2).setDelayMillis(5);
        var override = policy("payments.charge", 20).setMaxAttempts(3).setDelayMillis(2);
        var fallback = send(module, start(1).addActionTimeouts(family)).getCommands(0);
        assertEquals(2, fallback.getMaxAttempts());
        assertEquals(5, fallback.getDelayMillis());
        assertEquals(11, fallback.getDeadlineMillis());
        var first = send(module, start(1).addActionTimeouts(override).addActionTimeouts(family));
        var command = first.getCommands(0);
        assertEquals(3, command.getMaxAttempts());
        assertEquals(2, command.getDelayMillis());
        assertEquals(21, command.getDeadlineMillis());
        var replay = StepRequest.newBuilder().setState(first.getState()).setNowMillis(2)
                .setTick(Tick.newBuilder().setFiredAt(2)).addActionTimeouts(policy("payments", 1));
        assertEquals(first.getState(), send(module, replay).getState());
        var changed = compile(PAYMENTS.replace("chargeWithin(order:", "chargeWithin(purchase:")
                .replace("order, deadline)", "purchase, deadline)"), CHECKOUT);
        assertEquals(StepException.Kind.WRONG_MODULE, assertThrows(StepException.class, () -> send(changed, replay)).kind());
        for (var broken : List.of(command.toBuilder().setBindingVersion("payments-v2"),
                command.toBuilder().clearBindingVersion(), command.toBuilder().clearMaxAttempts(),
                command.toBuilder().setMaxAttempts(0), command.toBuilder().clearDelayMillis(),
                command.toBuilder().setDelayMillis(-1), command.toBuilder().setArgument(StateValueCodec.toProto(1L)))) {
            var bad = first.getState().toBuilder();
            bad.getOperationsBuilder(0).setCommand(broken);
            assertThrows(StepException.class, () -> StepProgram.load(module).validate(bad.build()));
        }
    }

    @Test
    void deploymentErrorsDiscardTransitionAndCanBeRepairedWithTheOriginalTimestamp() throws Exception {
        var module = compile(PAYMENTS, CHECKOUT);
        long now = Long.MAX_VALUE - 10;
        var deferred = send(module, start(now).setDeferStart(true)).getState();
        var resume = StepRequest.newBuilder().setState(deferred).setNowMillis(now).setResume(Continue.getDefaultInstance());
        for (var bad : List.of(policy("payments", 0), policy("payments", -1), policy("payments.charge", 11),
                policy("payments", 1).setMaxAttempts(0), policy("payments", 1).setDelayMillis(-1),
                policy("payments", 1).setMaxAttempts(Integer.MAX_VALUE).setDelayMillis(1))) {
            var refused = send(module, resume.clone().addActionTimeouts(bad));
            assertEquals("payments", refused.getInvalidPolicy().getFamily());
            assertEquals("payments.charge", refused.getInvalidPolicy().getOperation());
            assertFalse(refused.hasState());
            assertEquals(0, refused.getCommandsCount());
        }
        var repaired = send(module, resume.addActionTimeouts(policy("payments", 10)));
        assertEquals(1, repaired.getCommandsCount());
        assertEquals(Long.MAX_VALUE, repaired.getCommands(0).getDeadlineMillis());
        var done = send(module, StepRequest.newBuilder().setState(repaired.getState()).setNowMillis(Long.MAX_VALUE)
                .setTick(Tick.newBuilder().setFiredAt(Long.MAX_VALUE)));
        var timeout = (ReLangFailure) StateValueCodec.fromProto(done.getState().getResult(), null);
        assertEquals("ActionTimedOut", timeout.getMessage());
        assertEquals("payments", timeout.member("actionType"));
        StepProgram.load(module).validate(done.getState());
    }

    @Test
    void fencedPaymentRequiresTheActualFamilyError() throws Exception {
        var module = compile(PAYMENTS, CHECKOUT);
        var first = send(module, start(1));
        var command = first.getCommands(0);
        var id = command.getOperationId();
        var proof = NoEffect.newBuilder().setOperationId(id);
        var input = StepRequest.newBuilder().setState(first.getState()).setNowMillis(3);
        for (var bad : List.of(ReLangFailure.dispatch("run", id, 3, command.getAction(), "down"),
                PaymentBinding.failure("run", id, 4, command.getAction(), "down"))) {
            assertThrows(StepException.class, () -> send(module,
                    input.setNoEffect(proof.setFailure(StateValueCodec.toProto(bad)))));
        }
        for (var failure : List.of(PaymentBinding.failure("run", id, 3, command.getAction(), "processor unavailable"),
                PaymentBinding.invalid("run", id, 3, command.getAction()))) {
            var value = StateValueCodec.toProto(failure);
            var done = send(module, input.setNoEffect(proof.setFailure(value)));
            assertEquals(value, done.getState().getResult());
            StepProgram.load(module).validate(done.getState());
        }
    }

    @Test
    void callerDeadlineRejectsLocallyWithoutPublishingOrCreatingATimeout() throws Exception {
        var module = compile(PAYMENTS, CHECKOUT.replace("process(order: Order)", "process(order: Order, d: Duration)")
                .replace("payments.charge(order)", "payments.chargeWithin(order, d)"));
        long now = Long.MAX_VALUE - 10;
        for (long millis : new long[]{0, -1, 11}) {
            var done = send(module, start(now).addArguments(StateValueCodec.toProto(new ReLangDuration(millis)))
                    .addActionTimeouts(policy("payments", 10)));
            assertEquals(0, done.getCommandsCount());
            var state = done.getState();
            assertTrue(state.getOperations(0).getFailed());
            var expected = PaymentBinding.invalid("run", state.getOperations(0).getCommand().getOperationId(),
                    now, "payments.charge");
            assertEquals(StateValueCodec.toProto(expected), state.getResult());
            var late = send(module, StepRequest.newBuilder().setState(state).setNowMillis(Long.MAX_VALUE)
                    .setTick(Tick.newBuilder().setFiredAt(Long.MAX_VALUE)));
            assertEquals(0, late.getSettledActionsCount());
            assertEquals(state, late.getState());
        }
        var ok = send(module, start(now).addArguments(StateValueCodec.toProto(new ReLangDuration(5)))
                .addActionTimeouts(policy("payments", 10)));
        assertEquals(now + 5, ok.getCommands(0).getDeadlineMillis());
    }
}
