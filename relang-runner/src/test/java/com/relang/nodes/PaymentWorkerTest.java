package com.relang.nodes;

import com.google.gson.JsonParser;
import com.relang.module.ModuleBundle;
import com.relang.module.ModuleLaunch;
import com.relang.nodes.PaymentBinding.Policy;
import com.relang.proto.ResumableStateProtos.LocalValue;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static com.relang.nodes.PaymentBinding.withPolicies;
import static com.relang.nodes.ResumableState.DEFAULT_BINDINGS;
import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static org.junit.jupiter.api.Assertions.*;

class PaymentWorkerTest {
    private static final String ENTRY = "checkout.process";
    private static final String ORDER = """
            [{"$type":"payments.Order","id":"private-order","total":5}]""";
    private static final String CHARGE = "payments.charge";
    private static final Path EXAMPLES = Path.of("../examples/bindings").toAbsolutePath().normalize();

    @TempDir Path temp;

    private static ModuleBundle checkout() throws IOException {
        return ModuleBundle.load(EXAMPLES, EXAMPLES.resolve("checkout.relang"), Map.of());
    }

    private static ReLangRecord receipt(String id) {
        return new ReLangRecord("payments.Receipt", Map.of("id", id));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void callerDeadlineRejectsLocallyAcrossAnIndependentWait(String format) throws Exception {
        var source = """
                import * as payments from payments
                import ChargeResult, Order from payments
                fn process(order: Order, deadline: Duration): ChargeResult | Failure {
                    let charge = payments.chargeWithin(order, deadline)
                    await timer(1ms)
                    await charge
                }
                """;
        var bundle = new ModuleBundle("checkout", Map.of("checkout", source,
                "payments", checkout().sources().get("payments")));
        long now = Long.MAX_VALUE - 10;
        for (long millis : new long[]{0, -1, 11}) {
            var path = temp.resolve("state-" + millis);
            var store = new CheckpointStore(path, format);
            var arguments = ORDER.replace("]", ",{\"$type\":\"$duration\",\"value\":" + millis + "}]");
            var id = DurableWorker.start(store, bundle, ENTRY, arguments, DEFAULT_BINDINGS, () -> now);
            var trace = new ArrayList<String>();
            var worker = DurableWorker.open(store, bundle, DEFAULT_BINDINGS, () -> now).withTrace(trace::add);
            var waiting = withPolicies(Map.of(CHARGE, new Policy(1, 10)), () -> worker.resume(id));
            var table = waiting.state().getAwaitableTable();
            var charge = table.getAll().values().stream()
                    .filter(handle -> CHARGE.equals(handle.operation().name())).findFirst().orElseThrow();
            var expected = PaymentBinding.invalid(id, charge.getId(), now, CHARGE);
            assertEquals(expected, charge.getResult());
            assertTrue(charge.operation().attempts().isEmpty());
            assertTrue(trace.toString().contains("RegisterTimer"));
            assertFalse(trace.toString().contains("Dispatch"));
            assertTrue(store.inspect(initialBuild(store), ignored -> {}).dispatchKeys().isEmpty());
            var reopened = DurableWorker.open(new CheckpointStore(path, format), bundle, DEFAULT_BINDINGS,
                    () -> Long.MAX_VALUE);
            assertThrows(IllegalStateException.class, () -> reopened.dispatch(charge.getId(), request -> fail()));
            assertEquals(waiting.revision(), reopened.fireTimer(charge.getId()).revision());
            var done = reopened.fireTimers();
            assertEquals(expected, done.state().terminalResult());
            assertTrue(done.state().getAwaitableTable().get(charge.getId()).operation().attempts().isEmpty());
            assertEquals(done.revision(), reopened.fireTimers().revision());
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void repairsDeploymentPolicyBeforeCreatingAnyWork(String format) throws Exception {
        var path = temp.resolve("state");
        var store = new CheckpointStore(path, format);
        var bundle = checkout();
        var now = Long.MAX_VALUE - 10;
        var id = DurableWorker.start(store, bundle, ENTRY, ORDER, DEFAULT_BINDINGS, () -> now);
        var trace = new ArrayList<String>();
        var worker = DurableWorker.open(store, bundle, DEFAULT_BINDINGS, () -> now).withTrace(trace::add);
        var initial = worker.load().revision();
        for (long timeout : List.of(0L, -1L, 11L)) {
            var policy = Map.of(CHARGE, new Policy(2, timeout));
            assertThrows(PaymentBinding.InvalidPolicy.class, () -> withPolicies(policy, () -> worker.resume(id)));
            assertEquals(initial, worker.load().revision());
            var reopened = DurableWorker.open(store, bundle);
            var view = reopened.describe(id);
            assertEquals(List.of("InvalidPolicy"), view.blockers());
            assertTrue(view.outstanding().isEmpty());
            assertTrue(store.inspect(initialBuild(store), ignored -> {}).dispatchKeys().isEmpty());
            var inspection = StateInspection.read(path, format);
            assertFalse(inspection.contains("private-order"));
            var diagnostic = JsonParser.parseString(inspection).getAsJsonObject().getAsJsonObject("policyError");
            assertEquals(CHARGE, diagnostic.get("operation").getAsString());
        }

        // Retry keeps the admitted timestamp. The replacement clock would overflow.
        var repaired = DurableWorker.open(store, bundle, DEFAULT_BINDINGS, () -> Long.MAX_VALUE).withTrace(trace::add);
        var policy = Map.of("payments", new Policy(3, 5), CHARGE, new Policy(2, 10));
        var state = withPolicies(policy, () -> repaired.resume(id));
        var op = state.state().getAwaitedHandleId();
        var captured = state.state().getAwaitableTable().get(op).operation();
        assertEquals(2, captured.maxAttempts());
        assertEquals(Long.MAX_VALUE, captured.deadline());
        assertFalse(trace.toString().contains("private-order"));
        var command = JsonParser.parseString(trace.getLast()).getAsJsonObject()
                .getAsJsonArray("commands").get(0).getAsJsonObject();
        assertEquals(op, command.get("operationId").getAsString());
        assertEquals(PaymentBinding.VERSION, command.get("binding").getAsString());
        assertEquals(2, command.get("maxAttempts").getAsInt());
        assertEquals(0, command.get("delayMillis").getAsLong());
        assertEquals("fencedNoEffect", command.get("repeat").getAsString());
        var descriptor = store.manifest().getAsJsonArray("actions").get(0).getAsJsonObject();
        assertEquals("payments", descriptor.get("actionType").getAsString());
        assertEquals(PaymentBinding.VERSION + "/" + CHARGE, descriptor.get("bindingId").getAsString());

        var sender = DurableWorker.open(store, bundle, DEFAULT_BINDINGS, () -> now + 1);
        assertThrows(IOException.class, () -> sender.dispatch(op, request -> { throw new IOException("lost"); }));
        var first = sender.describe(id).outstanding().getFirst().attempts().getFirst();
        sender.invalidate(op, new DurableWorker.Invalidation(first.id(), "fenced", true, true));
        var restarted = DurableWorker.open(store, bundle, DEFAULT_BINDINGS, () -> now + 2);
        var done = withPolicies(Map.of("payments", new Policy(1, 1)), () -> restarted.dispatch(op, request -> {
            assertEquals(Long.MAX_VALUE, request.deadline());
            return receipt("paid");
        }));
        assertEquals(receipt("paid"), done.state().terminalResult());
        var history = JsonParser.parseString(StateInspection.read(path, format)).getAsJsonObject()
                .getAsJsonArray("history").get(0).getAsJsonObject();
        assertEquals(2, history.get("maxAttempts").getAsInt());
        assertEquals("payments", history.get("family").getAsString());
        assertEquals(CHARGE, history.get("action").getAsString());
        assertEquals(op, history.get("operationId").getAsString());
        var attempts = history.getAsJsonArray("attempts");
        assertEquals(2, attempts.size());
        assertEquals("INVALIDATED", attempts.get(0).getAsJsonObject().get("outcome").getAsString());
        assertEquals("CONFIRMED", attempts.get(1).getAsJsonObject().get("outcome").getAsString());
        assertEquals(now + 2, attempts.get(1).getAsJsonObject().get("startedAt").getAsLong());
    }

    private static String initialBuild(CheckpointStore store) throws IOException {
        return store.read().state().header().getCodeVersion();
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void signatureAndPayloadMustMatchBeforeEffectOrAdmission(String format) throws Exception {
        var store = new CheckpointStore(temp.resolve("state"), format);
        var bundle = checkout();
        var id = DurableWorker.start(store, bundle, ENTRY, ORDER, DEFAULT_BINDINGS, () -> 1000);
        var worker = DurableWorker.open(store, bundle, DEFAULT_BINDINGS, () -> 1000);
        var state = worker.resume(id);
        var op = state.state().getAwaitedHandleId();
        assertEquals(1, state.state().getAwaitableTable().get(op).operation().maxAttempts());
        var changed = new ModuleBundle("checkout", Map.of("checkout", bundle.sources().get("checkout"),
                "payments", bundle.sources().get("payments").replace("recipient: AccountId", "recipient: PaymentId")));
        assertNotEquals(bundle, changed);
        assertThrows(StateCodeMismatchException.class, () -> DurableWorker.open(store, changed));
        assertThrows(SnapshotException.class, () -> DurableWorker.open(store, bundle, "other", () -> 1000));
        assertEquals(state.revision(), worker.load().revision());
        var sent = worker.beginPoll(state, op);
        var attempt = sent.state().getAwaitableTable().get(op).operation().attempts().getFirst().id();
        for (var value : List.of(new ReLangRecord("payments.Declined", Map.of("reason", 42L)),
                new ReLangRecord("payments.Declined", Map.of()),
                new ReLangRecord("payments.Declined", Map.of("reason", "refused", "other", true)),
                new ReLangRecord("payments.Unknown", Map.of("reason", "refused")),
                ReLangFailure.create("ActionTimedOut", id, op, 1000, Map.of(
                        "actionType", "payments", "actionName", CHARGE,
                        "timeout", new ReLangDuration(PaymentBinding.DEFAULT.timeoutMillis()))))) {
            assertThrows(IllegalArgumentException.class, () -> worker.confirm(op, attempt, value, "wrong"));
            assertNull(store.pending(sent.revision(), initialBuild(store)));
        }
        var declined = new ReLangRecord("payments.Declined", Map.of("reason", "refused"));
        var result = worker.confirm(op, attempt, declined, "verified");
        assertEquals(declined, result.state().terminalResult());
        assertEquals("COMPLETED", result.state().header().getLifecycle());
        assertEquals(result.revision(), worker.confirm(op, attempt, declined, "verified").revision());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void policyHoldOnImmediateStartSurvivesReopen(String format) throws Exception {
        var path = temp.resolve("state");
        var store = new CheckpointStore(path, format);
        var source = ModuleLaunch.prepare(checkout(), ENTRY, ORDER);
        var worker = new DurableWorker(store, source, DEFAULT_BINDINGS, () -> 1000, ignored -> {});
        var policy = Map.of("payments", new Policy(0, 1000));
        assertThrows(PaymentBinding.InvalidPolicy.class, () -> withPolicies(policy, () -> worker.run(null)));
        assertFalse(Files.exists(path));
        var claim = ManagedInbox.decode(Files.readAllBytes(temp.resolve("state.inbox")));
        assertEquals(CHARGE, claim.getPrevious().getInvalidPolicyAction());
        var corrupt = claim.toBuilder();
        corrupt.getPreviousBuilder().setInvalidPolicyAction("other.charge");
        assertThrows(SnapshotException.class, () -> ManagedInbox.encode(corrupt.build()));
        corrupt.getPreviousBuilder().setInvalidPolicyAction(CHARGE).clearPending();
        assertThrows(SnapshotException.class, () -> ManagedInbox.encode(corrupt.build()));
        var id = store.manifest().get("executionId").getAsString();
        var reopened = new DurableWorker(new CheckpointStore(path, format), source);
        assertEquals(List.of("InvalidPolicy"), reopened.describe(id).blockers());
        var admitted = withPolicies(Map.of("payments", new Policy(3, 500)), () -> reopened.resume(id));
        var work = reopened.describe(id).outstanding().getFirst();
        assertEquals(1, admitted.revision().version());
        assertEquals(3, work.maxAttempts());
        assertEquals(1500, work.deadline());
        assertEquals(List.of("Wait"), reopened.describe(id).blockers());
        assertFalse(ManagedInbox.decode(Files.readAllBytes(temp.resolve("state.inbox"))).getPrevious().hasInvalidPolicyAction());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void policyRepairReplacesTheDiagnosticWhenSnapshotBudgetIsTooSmall(String format) throws Exception {
        var path = temp.resolve("state");
        var tiny = IntegerLimits.defaults().toBuilder().setSnapshotBytes(16).build();
        var store = new CheckpointStore(path, format, ignored -> {}, tiny);
        var source = ModuleLaunch.prepare(checkout(), ENTRY, ORDER);
        var worker = new DurableWorker(store, source, DEFAULT_BINDINGS, () -> 1000, ignored -> {});
        var policy = Map.of(CHARGE, new Policy(1, -1));
        assertThrows(PaymentBinding.InvalidPolicy.class, () -> withPolicies(policy, () -> worker.run(null)));
        var id = store.manifest().get("executionId").getAsString();
        assertThrows(IntegerLimits.Breach.class, () -> worker.resume(id));
        assertEquals(List.of("ResourceLimit"), worker.describe(id).blockers());
        store.migrateProfile(id, store.manifest().get("generation").getAsLong(), IntegerLimits.defaults());
        var reopened = new DurableWorker(new CheckpointStore(path, format), source);
        var admitted = reopened.run(null);
        assertEquals(id, admitted.revision().executionId());
        assertEquals(1, admitted.revision().version());
        assertEquals(List.of("Wait"), reopened.describe(id).blockers());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void providerFailureAndLateEvidenceAreDistinctFromBusinessOutcomes(String format) throws Exception {
        var store = new CheckpointStore(temp.resolve("state"), format);
        var bundle = checkout();
        var execution = DurableWorker.start(store, bundle, ENTRY, ORDER, DEFAULT_BINDINGS, () -> 1000);
        var worker = DurableWorker.open(store, bundle, DEFAULT_BINDINGS, () -> 1000);
        var root = worker.resume(execution);
        var op = root.state().getAwaitedHandleId();
        var sent = worker.beginPoll(root, op);
        var attempt = sent.state().getAwaitableTable().get(op).operation().attempts().getFirst().id();
        var foreign = ReLangFailure.host(execution, op, 1000, CHARGE, "offline");
        assertThrows(IllegalArgumentException.class, () -> worker.confirm(op, attempt, foreign, "untrusted"));
        worker.cancel(execution);
        var reopened = DurableWorker.open(store, bundle, DEFAULT_BINDINGS, () -> 1001);
        var failure = PaymentBinding.failure(execution, op, 1001, CHARGE, "offline");
        var late = reopened.confirm(op, attempt, failure, "verified");
        assertEquals("CANCELED", late.state().header().getLifecycle());
        assertEquals(failure.id(), ((ReLangFailure) late.state().getAwaitableTable().get(op).getResult()).id());
        assertEquals(late.revision(), reopened.confirm(op, attempt, failure, "verified").revision());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void exhaustedPaymentWaitsForVerifiedErrorEvidence(String format) throws Exception {
        var store = new CheckpointStore(temp.resolve("state"), format);
        var bundle = checkout();
        var execution = DurableWorker.start(store, bundle, ENTRY, ORDER, DEFAULT_BINDINGS, () -> 1000);
        var worker = DurableWorker.open(store, bundle, DEFAULT_BINDINGS, () -> 1000);
        var root = worker.resume(execution);
        var op = root.state().getAwaitedHandleId();
        var sent = worker.beginPoll(root, op);
        var attempt = sent.state().getAwaitableTable().get(op).operation().attempts().getFirst().id();
        assertThrows(IllegalArgumentException.class, () ->
                worker.invalidate(op, new DurableWorker.Invalidation(attempt, "fenced", true, true)));
        var reopened = DurableWorker.open(store, bundle, DEFAULT_BINDINGS, () -> 1001);
        assertEquals(sent.revision(), reopened.load().revision());
        assertTrue(reopened.describe(execution).blockers().contains("OutcomeUnknown"));
        var failure = PaymentBinding.failure(execution, op, 1001, CHARGE, "service unavailable");
        var result = reopened.confirm(op, attempt, failure, "fenced with error");
        assertEquals(failure, result.state().terminalResult());
        assertEquals(result.revision(), reopened.confirm(op, attempt, failure, "fenced with error").revision());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void oversizedReceiptIsRetainedUntilMigration(String format) throws Exception {
        var path = temp.resolve("state");
        var small = IntegerLimits.defaults().toBuilder().setSnapshotBytes(32_768).build();
        var store = new CheckpointStore(path, format, ignored -> {}, small);
        var bundle = checkout();
        var id = DurableWorker.start(store, bundle, ENTRY, ORDER, DEFAULT_BINDINGS, () -> 1000);
        var worker = DurableWorker.open(store, bundle, DEFAULT_BINDINGS, () -> 1000);
        var op = worker.resume(id).state().getAwaitedHandleId();
        var large = receipt("x".repeat(48_000));
        var effects = new AtomicInteger();
        var acknowledgments = new AtomicInteger();
        var provider = new DurableWorker.Provider() {
            @Override public Object send(DurableWorker.Request request) {
                effects.incrementAndGet();
                return large;
            }
            @Override public void acknowledge(String operationId) {
                acknowledgments.incrementAndGet();
            }
        };
        assertThrows(IntegerLimits.Breach.class, () -> worker.dispatch(op, provider));
        var description = worker.describe(id);
        assertTrue(description.blockers().contains("ResourceLimit"));
        var work = description.outstanding().getFirst();
        assertEquals("Retained", work.outcome());
        var held = worker.load().revision();
        assertEquals(held, worker.confirm(op, work.attempts().getFirst().id(), large, "provider response").revision());
        assertEquals(0, acknowledgments.get());
        var successor = IntegerLimits.defaults();
        store.migrateProfile(id, store.manifest().get("generation").getAsLong(), successor);
        var repaired = DurableWorker.open(new CheckpointStore(path, format), bundle, DEFAULT_BINDINGS, () -> 1100);
        var done = repaired.run(repaired.load());
        assertEquals(large, done.state().terminalResult());
        repaired.acknowledge(op, provider);
        assertEquals(1, effects.get());
        assertEquals(1, acknowledgments.get());
    }

    @ParameterizedTest @CsvSource({"json,true", "json,false", "protobuf,true", "protobuf,false"})
    void queuedDeadlineCannotOvertakeAnUncertainPayment(String format, boolean paid) throws Exception {
        var path = temp.resolve("state");
        var small = IntegerLimits.defaults().toBuilder().setSnapshotBytes(32_768).build();
        var store = new CheckpointStore(path, format, ignored -> {}, small);
        var bundle = new ModuleBundle("checkout", Map.of("payments", checkout().sources().get("payments"),
                "checkout", """
                        import * as payments from payments
                        import Order, ChargeResult from payments
                        fn process(order: Order): ChargeResult | Failure {
                            let a = payments.charge(order)
                            let b = payments.charge(Order("other", 2))
                            await a
                            await b
                        }
                        """));
        var execution = DurableWorker.start(store, bundle, ENTRY, ORDER, DEFAULT_BINDINGS, () -> 1000);
        var worker = DurableWorker.open(store, bundle, DEFAULT_BINDINGS, () -> 1000);
        var root = worker.resume(execution);
        var ids = List.copyOf(root.state().getAwaitableTable().getAll().keySet());
        var id = ids.getLast();
        var sent = worker.beginPoll(root, id);
        var attempt = sent.state().getAwaitableTable().get(id).operation().attempts().getFirst().id();
        var large = receipt("x".repeat(48_000));
        assertThrows(IntegerLimits.Breach.class, () -> worker.dispatch(ids.getFirst(), ignored -> large));
        var afterDeadline = DurableWorker.open(store, bundle, DEFAULT_BINDINGS, () -> 62_000);
        afterDeadline.fireTimer(id);
        var queued = store.manifest().getAsJsonArray("inputs").asList().getLast().getAsJsonObject();
        assertEquals("tick", queued.get("kind").getAsString());
        assertEquals(id, queued.get("operationId").getAsString());
        assertEquals(62_000, queued.get("acceptedAt").getAsLong());
        var through = queued.get("ledgerThrough");
        var before = store.manifest();
        assertThrows(IllegalArgumentException.class, () -> afterDeadline.confirm(id, attempt, 7L, "invalid result"));
        assertEquals(before, store.manifest());
        var restarted = DurableWorker.open(new CheckpointStore(path, format, ignored -> {}, small),
                bundle, DEFAULT_BINDINGS, () -> 63_000);
        assertTrue(restarted.load().state().getAwaitableTable().get(id).operation().uncertain());
        Object expected;
        if (paid) {
            expected = receipt("verified");
            restarted.confirm(id, attempt, expected, "proof");
        } else {
            expected = ReLangFailure.create("ActionTimedOut", execution, id, 63_000, Map.of(
                    "actionType", "payments", "actionName", CHARGE,
                    "timeout", new ReLangDuration(PaymentBinding.DEFAULT.timeoutMillis())));
            restarted.invalidate(id, new DurableWorker.Invalidation(attempt, "fenced", true, true));
        }
        store.migrateProfile(execution, store.manifest().get("generation").getAsLong(), IntegerLimits.defaults());
        var migrated = new CheckpointStore(path, format);
        var recovered = DurableWorker.open(migrated, bundle, DEFAULT_BINDINGS, () -> 99_000);
        var settled = recovered.run(recovered.load());
        assertEquals(expected, settled.state().terminalResult());
        var inputs = migrated.manifest().getAsJsonArray("inputs").asList();
        var tick = inputs.stream().map(item -> item.getAsJsonObject())
                .filter(item -> item.get("kind").getAsString().equals("tick")).findFirst().orElseThrow();
        assertEquals(through, tick.get("ledgerThrough"));
        assertEquals("superseded", tick.get("rejection").getAsString());
        assertEquals(1, migrated.manifest().getAsJsonArray("ledger").asList().stream()
                .map(item -> item.getAsJsonObject()).filter(entry -> entry.get("kind").getAsString().equals("terminal")
                        && entry.get("operationId").getAsString().equals(id)).count());
        assertThrows(IllegalStateException.class, () -> recovered.confirm(id, attempt, receipt("different"), "proof"));
        assertEquals(settled.revision(), recovered.fireTimer(id).revision());
        assertThrows(IllegalStateException.class, () -> recovered.dispatch(id, ignored -> fail("resent")));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void independentEffectsSurviveDeathBeforeReceiptDelivery(String format) throws Exception {
        GoldenRecoveryTest.run(Sender.class, temp, format, "A", 86);
        GoldenRecoveryTest.run(Sender.class, temp, format, "B", 86);
        GoldenRecoveryTest.run(Sender.class, temp, format, "recover", 0);
    }

    /** The fixture's external ledger represents both the effect and the retrievable receipt. */
    static class Sender {
        public static void main(String[] args) throws Exception {
            var dir = Path.of(args[0]);
            var phase = args[2];
            var store = new CheckpointStore(dir.resolve("state"), args[1]);
            var bundle = new ModuleBundle("checkout", Map.of("payments", checkout().sources().get("payments"),
                    "checkout", """
                            import * as payments from payments
                            import Order, ChargeResult from payments
                            fn process(order: Order): ChargeResult | Failure {
                                let a = payments.charge(order)
                                let b = payments.charge(Order("other", 2))
                                await a
                                await b
                            }
                            """));
            var source = ModuleLaunch.prepare(bundle, ENTRY, ORDER);
            var worker = new DurableWorker(store, source, DEFAULT_BINDINGS, () -> 1000, boundary -> {
                if (boundary == DurableWorker.Boundary.AFTER_DISPATCH) Runtime.getRuntime().halt(86);
            });
            var state = phase.equals("A") ? worker.run(null) : worker.load();
            var ids = List.copyOf(state.state().getAwaitableTable().getAll().keySet());
            assertEquals(2, ids.size());
            var a = ids.getFirst();
            var b = ids.getLast();
            if (!phase.equals("A")) {
                var prior = phase.equals("B") ? a : b;
                var attempt = state.state().getAwaitableTable().get(prior).operation().attempts().getFirst();
                var key = store.commandKey(state.revision(), prior);
                var value = LocalValue.parseFrom(Files.readAllBytes(dir.resolve(key)));
                var confirmed = worker.confirm(prior, attempt.id(), StateValueCodec.fromProto(value, null), "verified");
                if (phase.equals("recover")) {
                    assertEquals(receipt("B"), confirmed.state().terminalResult());
                    for (var id : ids) {
                        var op = confirmed.state().getAwaitableTable().get(id).operation();
                        assertEquals(1, op.attempts().size());
                        assertEquals(Operation.Outcome.CONFIRMED, op.attempts().getFirst().outcome());
                    }
                    return;
                }
            }
            worker.dispatch(phase.equals("A") ? a : b, request -> {
                var committed = store.read().state().getAwaitableTable().get(request.operationId()).operation();
                assertEquals(request.attemptId(), committed.attempts().getFirst().id());
                var reply = receipt(phase);
                Files.write(dir.resolve(request.commandKey()), StateValueCodec.toProto(reply).toByteArray(), CREATE_NEW);
                return reply;
            });
            fail("Expected interruption after provider effect");
        }
    }
}
