package com.relang.nodes;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.relang.execution.ReplayRandom;
import com.oracle.truffle.api.source.SourceSection;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.LongSupplier;

import static com.relang.nodes.Operation.Kind.*;

/** Execution-local handles, buffered signals and ordered coordination. */
public class AwaitableTable implements Serializable {
    public record Signal(String id, String type, Object value, String consumedBy) implements Serializable {}
    private final Map<String, AwaitableHandle> handles = new LinkedHashMap<>();
    private final Map<String, Signal> signals = new LinkedHashMap<>();
    private final Map<String, List<AwaitableHandle>> parents = new LinkedHashMap<>();
    // Local script defaults are lazy. Restoring a table or starting a durable event
    // must not consult ambient entropy or time before installing the host inputs.
    private String executionId;
    private String parentId;
    private Long createdAt;
    private transient LongSupplier clock;
    private transient boolean managed;
    private long nextOperation = -1;
    private transient Set<String> withdrawable;
    private final DispatchLimits dispatchLimits = new DispatchLimits(this);
    private transient long committedThrough;
    private transient String standaloneWait;
    private transient boolean standaloneCompleted;
    private long sequence;
    private long resolutionSequence;
    private long randomCounter;
    private transient TreeSet<AwaitableHandle> settling;

    private transient long triggeringOrder;

    long nextResolutionOrder(boolean failed) {
        // Successes propagated from one input tie. Failures retain their own decisive order.
        if (settling != null && !failed) return triggeringOrder;
        return resolutionSequence = Math.incrementExact(resolutionSequence);
    }

    void restoreResolutionOrder(long order) { resolutionSequence = Math.max(resolutionSequence, order); }

    public String parentId() { return parentId; }
    public void parentId(String id) { parentId = id; }
    public String executionId() {
        if (executionId == null) executionId = UUID.randomUUID().toString();
        return executionId;
    }
    public void executionId(String id) { executionId = Objects.requireNonNull(id); }
    public long createdAt() { return createdAt == null ? now() : createdAt; }
    public void createdAt(long millis) { createdAt = millis; }
    public long now() {
        var time = clock == null ? System.currentTimeMillis() : clock.getAsLong();
        if (createdAt == null) createdAt = time;
        return time;
    }

    /** Supply one immutable emission timestamp for this event, including its awakened guest code. */
    public void beginManaged(String id, long timestamp) {
        beginManaged(id, timestamp, 0);
    }

    public void beginManaged(String id, long timestamp, long priorVersion) {
        if (nextOperation >= 0) throw new IllegalStateException("Cannot manage a compiled step");
        if (id.isBlank() || priorVersion < 0 || executionId != null && !id.equals(executionId)) {
            throw new IllegalArgumentException("Invalid managed execution identity or revision");
        }
        executionId = id;
        if (createdAt == null) createdAt = timestamp;
        clock = () -> timestamp;
        committedThrough = sequence;
        managed = true;
    }

    public void manage(LongSupplier clock) { this.clock = Objects.requireNonNull(clock); managed = true; }
    public boolean managed() { return managed; }

    /** The external step host commits a batch of actions at the next wait and supplies its clock. */
    public void beginStep(String id, long nowMillis) {
        beginStep(id, nowMillis, 0);
    }

    public void beginStep(String id, long nowMillis, long nextOperation) {
        if (managed) throw new IllegalStateException("Cannot step a managed session");
        executionId = Objects.requireNonNull(id);
        if (createdAt == null) createdAt = nowMillis;
        clock = () -> nowMillis;
        this.nextOperation = nextOperation;
        committedThrough = sequence;
        withdrawable = new HashSet<>();
    }

    /** Dispatch IDs certified unsent by the step host for this transaction only. */
    public void withdrawableDispatches(Set<String> ids) {
        withdrawable.addAll(ids);
    }

    public long randomCounter() { return randomCounter; }

    public void restoreRandomCounter(long position) {
        if (position < 0) throw new IllegalArgumentException("Invalid random counter");
        randomCounter = position;
    }

    public double draw() {
        if (randomCounter == Long.MAX_VALUE) throw new IllegalStateException("Random counter exhausted");
        double value = ReplayRandom.draw(executionId(), randomCounter);
        randomCounter++;
        return value;
    }

    public long resolutionCount() { return resolutionSequence; }

    public long nextOperation() { return nextOperation; }

    public void restoreStepCounters(long nextOperation, long resolutionCount) {
        sequence = Math.max(sequence, nextOperation);
        resolutionSequence = Math.max(resolutionSequence, resolutionCount);
    }

    public static String stepOperationId(String executionId, long ordinal) {
        var key = executionId + "/" + ordinal;
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
    }

    // Operation ordinals determine both the handle identity and any failure originating there.
    String newId() {
        if (nextOperation < 0) return UUID.randomUUID().toString();
        var id = stepOperationId(executionId, nextOperation);
        nextOperation = Math.incrementExact(nextOperation);
        return id;
    }

    public List<Signal> signals() { return List.copyOf(signals.values()); }
    void restoreSignal(Signal signal) {
        if (signals.putIfAbsent(signal.id(), signal) != null) throw new IllegalArgumentException("Duplicate signal");
    }

    private AwaitableHandle create(Operation operation) {
        return create(operation, now());
    }

    private AwaitableHandle create(Operation operation, long createdAt) {
        return create(operation, createdAt, managed ? stepOperationId(executionId(), sequence) : newId());
    }

    private AwaitableHandle create(Operation operation, long createdAt, String id) {
        var handle = new AwaitableHandle(id, createdAt, AwaitableHandle.Status.PENDING, null);
        register(handle);
        attach(handle, nextOperation < 0 ? Math.incrementExact(sequence) : nextOperation, operation);
        return handle;
    }

    void attach(AwaitableHandle handle, long order, Operation operation) {
        sequence = Math.max(sequence, order);
        handle.attach(this, order, operation);
        for (var child : operation.children()) {
            parents.computeIfAbsent(child, ignored -> new ArrayList<>()).add(handle);
        }
    }

    public AwaitableHandle spawn(String function, ReLangList args) {
        return spawn(function, args, null);
    }

    public AwaitableHandle spawn(String function, ReLangList args, Long timeoutMillis) {
        if (function.isBlank() || args == null) {
            throw new IllegalArgumentException("Invalid spawn arguments");
        }
        var createdAt = now();
        if (timeoutMillis != null && (timeoutMillis <= 0 || createdAt > Long.MAX_VALUE - timeoutMillis)) {
            throw new PaymentBinding.InvalidPolicy("spawn:" + function);
        }
        var deadline = timeoutMillis == null ? 0 : createdAt + timeoutMillis;
        var operation = new Operation(SPAWN, function, args, deadline, 0, List.of());
        operation.timeoutMillis(timeoutMillis);
        operation.spawnProfile(IntegerLimits.current());
        var encoded = StateValueCodec.toProto(args);
        IntegerLimits.checkValue(encoded, operation.spawnProfile(), "spawn", "suspend");
        // A child has no access to the parent handle table, even inside a nested value.
        ManagedTransition.decode(encoded);
        return nextOperation < 0 ? create(operation, createdAt, stepOperationId(executionId(), sequence))
                : create(operation, createdAt);
    }

    public AwaitableHandle pending() { return create(Operation.local()); }

    public AwaitableHandle request(String name, Object argument, long attempts, ReLangDuration timeout) {
        return request(name, argument, attempts, timeout, null);
    }

    public AwaitableHandle request(String name, Object argument, Object attempts, ReLangDuration timeout,
                                   SourceSection location) {
        // A non-compact Int cannot fit the positive int32 domain. Never narrow it to inspect the low bits.
        if (ActionBinding.supports(name) || name.isBlank() || !(attempts instanceof Long count) || count <= 0 || count > Integer.MAX_VALUE
                || timeout.toMillis() <= 0) {
            if (location != null) throw GuestPanic.at(location, GuestPanic.Code.INVALID_REQUEST);
            throw new IllegalArgumentException("Invalid request policy");
        }
        var createdAt = now();
        var operation = new Operation(REQUEST, name, argument, deadline(createdAt, timeout, location),
                Math.toIntExact(count), List.of());
        operation.timeoutMillis(timeout.toMillis());
        return create(operation, createdAt);
    }

    AwaitableHandle boundAction(String name, Object argument, long createdAt, long timeout, int attempts) {
        var operation = new Operation(REQUEST, name, argument, Math.addExact(createdAt, timeout), attempts, List.of());
        operation.timeoutMillis(timeout);
        return create(operation, createdAt);
    }

    /** Compiled dispatch arguments and attempts live in the step ledger, separate from the live handle. */
    public AwaitableHandle dispatch(String name, Long timeoutMillis) {
        if (nextOperation < 0) throw new IllegalStateException("Expected a compiled step");
        var createdAt = now();
        long deadline = timeoutMillis == null ? 0 : Math.addExact(createdAt, timeoutMillis);
        var operation = new Operation(REQUEST, name, null, deadline, 0, List.of());
        operation.timeoutMillis(timeoutMillis);
        var handle = create(operation, createdAt);
        withdrawable.add(handle.getId());
        return handle;
    }

    private static long deadline(long createdAt, ReLangDuration delay, SourceSection location) {
        try {
            return ExactTime.add(createdAt, delay.toMillis());
        } catch (ArithmeticException overflow) {
            if (location != null) throw GuestPanic.at(location, GuestPanic.Code.TIME_OVERFLOW);
            throw overflow;
        }
    }

    public AwaitableHandle timer(Object value) {
        return timer(value, null);
    }

    public AwaitableHandle timer(Object value, SourceSection location) {
        var createdAt = now();
        long deadline = switch (value) {
            case ReLangDuration delay -> deadline(createdAt, delay, location);
            case ReLangTimestamp at -> at.toEpochMillis();
            default -> throw new IllegalArgumentException("Expected a duration or timestamp");
        };
        return create(new Operation(TIMER, "", value, deadline, 0, List.of()), createdAt);
    }

    /** A clock reading makes deadlines eligible. Each call delivers at most one firing. */
    public boolean fireDue() {
        var time = now();
        for (var handle : handles.values()) {
            if (fireDue(handle, time)) return true;
        }
        return false;
    }

    /** Resolve at the recorded firing instant, then resume guest code at event emission time. */
    public boolean fireTimerAt(String id, long firedAt) {
        var handle = get(id);
        return handle != null && handle.operation().kind() == TIMER && fireDue(handle, firedAt);
    }

    boolean fireDue(AwaitableHandle handle, long time) {
        var op = handle.operation();
        if (!handle.isPending() || op.uncertain() || op.deadline() > time) return false;
        var emissionClock = clock;
        try {
            clock = () -> time;
            if (op.kind() == TIMER) {
                handle.resolve(new ReLangTimestamp(time));
            } else if (op.kind() == SPAWN && op.timeoutMillis() != null) {
                handle.requestCancellation("requested");
                handle.fail(SpawnSupport.timeoutFailure(executionId(), parentId, handle.getId(), op.name(),
                        time, op.timeoutMillis()));
            } else if (op.kind() == REQUEST && op.timeoutMillis() != null) {
                handle.fail(ReLangFailure.create("ActionTimedOut", executionId(), parentId, handle.getId(), time, Map.of(
                        "actionType", ActionBinding.family(op.name(), nextOperation < 0 ? "host" : "dispatch"), "actionName", op.name(),
                        "timeout", new ReLangDuration(op.timeoutMillis()))));
            } else return false;
        } finally {
            clock = emissionClock;
        }
        return true;
    }

    public AwaitableHandle receive(String type) {
        return create(new Operation(RECEIVE, type, null, 0, 0, List.of()));
    }

    boolean signal(String id, String type, Object value) {
        if (id.isBlank() || type.isBlank() || value == null) throw new IllegalArgumentException("Invalid signal");
        var prior = signals.get(id);
        if (prior != null) {
            if (!prior.type().equals(type) || !Objects.equals(prior.value(), value)) {
                throw new IllegalArgumentException("Signal ID reused with different payload");
            }
            return false;
        }
        signals.put(id, new Signal(id, type, value, ""));
        return true;
    }

    /** Registration and ingress are already committed before a match is selected. */
    boolean matchSignal() {
        for (var signal : signals.values()) {
            if (!signal.consumedBy().isEmpty()) continue;
            for (var handle : handles.values()) {
                var op = handle.operation();
                if (handle.isPending() && !handle.cancellationRequested() && op.kind() == RECEIVE
                        && op.name().equals(signal.type())) {
                    signals.put(signal.id(), new Signal(signal.id(), signal.type(), signal.value(), handle.getId()));
                    handle.resolve(signal.value());
                    return true;
                }
            }
        }
        return false;
    }

    public AwaitableHandle combine(boolean all, AwaitableHandle left, AwaitableHandle right) {
        return combine(all, List.of(left, right));
    }

    /** Operands are direct edges, including each repeated reference. */
    @TruffleBoundary
    public AwaitableHandle combine(boolean all, List<AwaitableHandle> children) {
        if (children.size() < 2) throw new IllegalArgumentException("Expected at least two operands");
        var kind = all ? AND : OR;
        var ids = new ArrayList<String>(children.size());
        for (var child : children) {
            if (get(child.getId()) != child) throw new IllegalArgumentException("Foreign handle");
            ids.add(child.getId());
        }
        var handle = create(new Operation(kind, "", null, 0, 0, ids));
        settle(handle);
        return handle;
    }

    /** A terminal receipt can be recorded without materializing unused join results. */
    void detachComposites() {
        parents.clear();
    }

    void transitioned(AwaitableHandle child) {
        propagate(child);
        // Direct hosts can serialize immediately after resolving a sibling.
        // Decide only after its parent graph has reached a stable outcome.
        if (!managed && nextOperation < 0 && dispatchLimits.contains(child.getId())) {
            dispatchLimits.settle(standaloneCompleted || standaloneWait != null && get(standaloneWait).isPending());
        }
    }

    private void propagate(AwaitableHandle child) {
        var dependents = parents.get(child.getId());
        if (dependents == null) return;
        if (settling != null) {
            settling.addAll(dependents);
            return;
        }
        // Children precede their parents in creation order. Propagate a single event
        // through all its branches before deciding their race.
        triggeringOrder = child.resolutionOrder();
        settling = new TreeSet<>(Comparator.comparingLong(AwaitableHandle::sequence));
        try {
            settling.addAll(dependents);
            while (!settling.isEmpty()) settle(settling.pollFirst());
        } finally {
            settling = null;
        }
    }

    private void settle(AwaitableHandle composite) {
        if (!composite.isPending()) return;
        var op = composite.operation();
        var children = op.children().stream().map(this::get).toList();
        if (op.kind() == OR) {
            var winner = firstSuccess(children);
            if (winner != null) {
                op.winner(winner.getId());
                composite.resolve(winner.getResult());
                return;
            }
            if (children.stream().allMatch(AwaitableHandle::isFailed)) {
                composite.fail(ReLangFailure.create("OrFailed", executionId(), parentId, composite.getId(), now(),
                        Map.of("causes", causes(children))));
            }
            return;
        }
        var decisive = decisiveFailure(children);
        if (decisive != null) {
            op.winner(decisive.getId());
            composite.fail(ReLangFailure.create("AndFailed", executionId(), parentId, composite.getId(), now(),
                    Map.of("cause", decisive.getResult())));
        } else if (children.stream().allMatch(AwaitableHandle::isResolved)) {
            composite.resolve(ReLangProduct.fold(children.stream().map(AwaitableHandle::getResult).toList()));
        }
    }

    /** A strict comparison retains source order when a shared transition settles multiple branches. */
    static AwaitableHandle firstSuccess(List<AwaitableHandle> children) {
        AwaitableHandle winner = null;
        for (var child : children) {
            if (child.isResolved() && (winner == null || child.resolutionOrder() < winner.resolutionOrder())) {
                winner = child;
            }
        }
        return winner;
    }

    private static ReLangList causes(List<AwaitableHandle> children) {
        return new ReLangList(children.stream().map(AwaitableHandle::getResult).toList());
    }

    private static AwaitableHandle decisiveFailure(List<AwaitableHandle> children) {
        return children.stream().filter(AwaitableHandle::isFailed)
                .min(Comparator.comparingLong(AwaitableHandle::resolutionOrder)).orElse(null);
    }

    boolean validAggregate(AwaitableHandle handle, ReLangFailure failure) {
        var op = handle.operation();
        var children = op.children().stream().map(this::get).toList();
        // A live decision has not yet been assigned its own order.
        long latest = handle.isPending() ? resolutionSequence : handle.resolutionOrder() - 1;
        if (op.kind() == OR) {
            return failure.getMessage().equals("OrFailed")
                    && children.stream().allMatch(child -> child.isFailed() && child.resolutionOrder() <= latest)
                    && causes(children).equals(failure.member("causes"));
        }
        var decisive = decisiveFailure(children);
        return failure.getMessage().equals("AndFailed") && decisive != null
                && decisive.resolutionOrder() <= latest && decisive.getId().equals(op.winner())
                && decisive.getResult().equals(failure.member("cause"));
    }

    void markCommitted(String awaitedId) {
        committedThrough = sequence;
        standaloneWait = awaitedId;
        standaloneCompleted = false;
    }

    public void commitDispatchLimits(String awaitedId) {
        markCommitted(awaitedId);
        standaloneCompleted = awaitedId == null;
        dispatchLimits.settle(true);
    }

    public DispatchLimits dispatchLimits() { return dispatchLimits; }

    /** Step groups from older transactions live in the host ledger. */
    public List<DispatchLimits.Group> newDispatchLimits() { return dispatchLimits.groups(); }

    @TruffleBoundary
    public Object concurrency(Object targets, Object limit, SourceSection location) {
        if (!WideInt.isInt(limit) || WideInt.exact(limit).signum() <= 0) {
            throw GuestPanic.at(location, GuestPanic.Code.INVALID_CONCURRENCY);
        }
        var ids = pendingLeaves(targets).stream()
                .filter(h -> h.operation().kind() == REQUEST && h.sequence() > committedThrough)
                .sorted(Comparator.comparingLong(AwaitableHandle::sequence))
                .map(AwaitableHandle::getId).toList();
        if (!ids.isEmpty()) {
            if (ids.stream().anyMatch(dispatchLimits::contains)) {
                throw GuestPanic.at(location, GuestPanic.Code.OVERLAPPING_LIMITS);
            }
            dispatchLimits.restore(new DispatchLimits.Group(limit, ids));
        }
        return targets;
    }

    /** Include losing branches of settled graphs and deduplicate by operation identity. */
    @TruffleBoundary
    private List<AwaitableHandle> pendingLeaves(Object targets) {
        var stack = new ArrayDeque<Object>();
        if (targets instanceof ReLangList list) stack.addAll(list.elements());
        else stack.add(targets);
        var seen = new HashSet<String>();
        var pending = new ArrayList<AwaitableHandle>();
        while (!stack.isEmpty()) {
            if (!(stack.pop() instanceof AwaitableHandle handle) || get(handle.getId()) != handle) {
                throw new IllegalArgumentException("Expected a handle in this execution");
            }
            if (!seen.add(handle.getId())) continue;
            var children = handle.operation().children();
            if (children.isEmpty() && handle.isPending()) pending.add(handle);
            for (var id : children.reversed()) stack.push(get(id));
        }
        return pending;
    }

    @TruffleBoundary
    public void cancel(Object targets) {
        var pending = pendingLeaves(targets);
        if (pending.isEmpty()) return;
        var canceledAt = now();
        var priorClock = clock;
        try {
            clock = () -> canceledAt;
            // Fence the whole set before the first withdrawal propagates to sibling branches.
            for (var handle : pending) handle.requestCancellation("requested");
            for (var handle : pending) {
                var op = handle.operation();
                boolean effective = switch (op.kind()) {
                    case TIMER, RECEIVE -> true;
                    case REQUEST -> op.argument() == null ? withdrawable.contains(handle.getId()) : !op.uncertain();
                    default -> false;
                };
                if (effective) handle.fail(handle.canceledFailure(canceledAt));
            }
        } finally {
            clock = priorClock;
        }
    }

    void close(boolean cancelExternal) {
        close(cancelExternal, "owner");
    }

    void close(boolean cancelExternal, String reason) {
        for (var handle : handles.values()) {
            if (!handle.isPending()) continue;
            var kind = handle.operation().kind();
            if (kind == TIMER || kind == RECEIVE || cancelExternal && (kind == REQUEST || kind == SPAWN)) {
                handle.requestCancellation(reason);
            }
        }
    }

    public boolean blocked() {
        return handles.values().stream().anyMatch(handle -> handle.operation().uncertain());
    }

    public void register(AwaitableHandle handle) {
        if (handles.putIfAbsent(handle.getId(), handle) != null) throw new IllegalArgumentException("Duplicate handle");
    }
    public AwaitableHandle get(String id) { return handles.get(id); }
    public Map<String, AwaitableHandle> getAll() { return java.util.Collections.unmodifiableMap(handles); }
    public boolean canPersist(Object value) {
        return value != null && StateValueCodec.findUnsupported(value, this) == null;
    }

    public boolean isEmpty() { return handles.isEmpty() && signals.isEmpty(); }
}
