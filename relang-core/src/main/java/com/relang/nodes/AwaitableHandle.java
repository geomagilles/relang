package com.relang.nodes;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.interop.TruffleObject;
import com.oracle.truffle.api.library.ExportLibrary;
import com.oracle.truffle.api.library.ExportMessage;

import java.io.Serial;
import java.io.Serializable;
import java.util.UUID;

/**
 * Runtime representation of an awaitable (*T).
 * Has a unique id, status, and optional result.
 * Registered in the AwaitableTable for tracking and persistence.
 */
@ExportLibrary(InteropLibrary.class)
public class AwaitableHandle implements TruffleObject, Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public enum Status { PENDING, RESOLVED, FAILED }

    private final String id;
    private final long createdAt;
    private Status status;
    private Object result;
    private long resolvedAt;
    private long sequence;
    private long observations;
    private long resolutionOrder;
    private boolean cancellationRequested;

    public long resolutionOrder() { return resolutionOrder; }
    public boolean cancellationRequested() { return cancellationRequested; }
    void requestCancellation() { cancellationRequested = true; }

    public long observations() { return observations; }
    void restoreObservations(long count) { observations = count; }

    /** Count workflow reads separately from host inspection and provider deliveries. */
    public Object observe() {
        if (isPending()) throw new IllegalStateException("Pending handle");
        observations = Math.incrementExact(observations);
        return result;
    }
    private AwaitableTable owner;
    private Operation operation = Operation.local();

    public long resolvedAt() { return resolvedAt; }
    public long sequence() { return sequence; }
    public Operation operation() { return operation; }
    public AwaitableTable owner() { return owner; }
    void attach(AwaitableTable table, long sequence, Operation operation) {
        this.owner = table;
        this.sequence = sequence;
        this.operation = operation;
    }

    @TruffleBoundary
    public Object member(String name) {
        return switch (name) {
            case "id" -> id;
            case "createdAt" -> new ReLangTimestamp(createdAt);
            case "isResolved" -> !isPending();
            case "hasSucceeded" -> isResolved();
            case "hasFailed" -> isFailed();
            case "resolvedAt" -> isPending() ? ReLangNone.SINGLETON : new ReLangTimestamp(resolvedAt);
            case "value" -> isResolved() ? result : ReLangNone.SINGLETON;
            case "failure" -> isFailed() ? result : ReLangNone.SINGLETON;
            case "awaitables" -> ReLangProduct.fold(operation.children().stream().map(owner::get).toList());
            default -> throw new IllegalArgumentException("Unknown awaitable member " + name);
        };
    }

    public AwaitableHandle() {
        this.id = UUID.randomUUID().toString();
        this.createdAt = System.currentTimeMillis();
        this.status = Status.PENDING;
    }

    public AwaitableHandle(String id, long createdAt, Status status, Object result) {
        this.id = id;
        this.createdAt = createdAt;
        this.status = status;
        this.result = result;
    }

    public String getId() { return id; }
    public long getCreatedAt() { return createdAt; }
    public Status getStatus() { return status; }
    public Object getResult() { return result; }

    public boolean isResolved() { return status == Status.RESOLVED; }
    public boolean isPending() { return status == Status.PENDING; }
    public boolean isFailed() { return status == Status.FAILED; }

    public void resolve(Object value) {
        if (value instanceof ReLangFailure failure) fail(failure);
        else complete(Status.RESOLVED, value);
    }

    public void fail(Object failure) {
        if (!(failure instanceof ReLangFailure value)) throw new IllegalArgumentException("Expected Failure");
        if (owner != null) checkFailure(value);
        complete(Status.FAILED, failure);
    }

    void checkFailure(ReLangFailure failure) {
        switch (operation.kind()) {
            case REQUEST -> {
                var family = operation.argument() == null ? "dispatch" : "host";
                TransitionEngine.checkAction(failure, owner.executionId(), id, family, operation.name(), operation.timeoutMillis());
            }
            case RECEIVE -> {
                TransitionEngine.checkAction(failure, owner.executionId(), id, "receive", operation.name());
                // Worker checkpoint bytes omit the host cancellation fence.
                if (!failure.getMessage().equals("ActionCanceled")
                        || !"sibling".equals(((ReLangRecord) failure.member("reason")).getField("code"))) {
                    throw new IllegalArgumentException("Invalid receive failure");
                }
            }
            case TIMER -> throw new IllegalArgumentException("A timer cannot fail");
            case AND, OR -> {
                failure.requireOrigin(owner.executionId(), id);
                if (!owner.validAggregate(this, failure)) throw new IllegalArgumentException("Invalid aggregate failure");
            }
            case LOCAL -> failure.requireOrigin(owner.executionId(), id);
        }
    }

    private void complete(Status terminal, Object value) {
        if (!isPending() || operation.uncertain()) throw new IllegalStateException("Handle cannot transition");
        if (value == null || StateValueCodec.findUnsupported(value, owner) != null) throw new IllegalArgumentException("Invalid resolution");
        status = terminal;
        result = value;
        resolvedAt = owner == null ? System.currentTimeMillis() : owner.now();
        if (owner != null) {
            resolutionOrder = owner.nextResolutionOrder(terminal == Status.FAILED);
            owner.transitioned(this);
        }
    }

    void restoreResult(Object result, long time, long order) {
        resolutionOrder = order;
        if (owner != null) owner.restoreResolutionOrder(order);
        this.result = result;
        this.resolvedAt = time;
    }

    @ExportMessage
    boolean hasMembers() { return true; }

    @ExportMessage
    Object getMembers(@SuppressWarnings("unused") boolean includeInternal) {
        return new String[]{"id", "createdAt", "status"};
    }

    @ExportMessage
    boolean isMemberReadable(String member) {
        return "id".equals(member) || "createdAt".equals(member) || "status".equals(member);
    }

    @ExportMessage
    Object readMember(String member) {
        return switch (member) {
            case "id" -> id;
            case "createdAt" -> createdAt;
            case "status" -> status.name();
            default -> throw new UnsupportedOperationException("Unknown member: " + member);
        };
    }

    @ExportMessage
    boolean hasMetaObject() {
        return true;
    }

    @ExportMessage
    Object getMetaObject() {
        return new ReLangMetaType("Awaitable");
    }

    @ExportMessage
    @SuppressWarnings("unused")
    String toDisplayString(boolean allowSideEffects) {
        return "*Awaitable(" + id.substring(0, 8) + "... " + status + ")";
    }
}
