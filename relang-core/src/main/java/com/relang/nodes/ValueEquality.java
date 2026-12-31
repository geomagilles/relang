package com.relang.nodes;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.source.SourceSection;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Map;

/** Guest equality deliberately differs from Java collection equality for nested Float and Json values. */
public final class ValueEquality {
    private ValueEquality() {}

    public static boolean equal(Object left, Object right, SourceSection location) {
        // A restored handle can have a different Java identity and a later status.
        if (left instanceof AwaitableHandle handle) {
            return right instanceof AwaitableHandle other && handle.getId().equals(other.getId());
        }
        if (left.getClass() != right.getClass()) return false;
        if (left instanceof Double a) return a.doubleValue() == (double) right;
        if (left instanceof ReLangList || left instanceof ReLangMap || left instanceof ReLangProduct
                || left instanceof ReLangRecord || left instanceof ReLangFailure || left instanceof ReLangJson) {
            return structural(left, right, location);
        }
        return left.equals(right);
    }

    // Shared subtrees must be visited once, even when both references point to
    // the same value. A nested NaN can make that first comparison false.
    private record Pair(Object left, Object right) {
        @Override public boolean equals(Object other) {
            return other instanceof Pair pair && left == pair.left && right == pair.right;
        }

        @Override public int hashCode() {
            return 31 * System.identityHashCode(left) + System.identityHashCode(right);
        }
    }

    @TruffleBoundary
    private static boolean structural(Object left, Object right, SourceSection location) {
        var pending = new ArrayDeque<Pair>();
        var compared = new HashSet<Pair>();
        pending.push(new Pair(left, right));
        while (!pending.isEmpty()) {
            var pair = pending.pop();
            var a = pair.left();
            var b = pair.right();
            if (a.getClass() != b.getClass()) return false;
            if (!compared.add(pair)) continue;
            switch (a) {
                case ReLangProduct product -> {
                    var other = (ReLangProduct) b;
                    if (product.size() != other.size()) return false;
                    for (int i = 0; i < product.size(); i++) pending.push(new Pair(product.get(i), other.get(i)));
                }
                case ReLangList list -> {
                    var xs = list.elements();
                    var ys = ((ReLangList) b).elements();
                    if (xs.size() != ys.size()) return false;
                    for (int i = 0; i < xs.size(); i++) pending.push(new Pair(xs.get(i), ys.get(i)));
                }
                case ReLangMap map -> {
                    var other = (ReLangMap) b;
                    if (map.keyKind() != other.keyKind() || !entries(map.entries(), other.entries(), pending)) return false;
                }
                case ReLangRecord record -> {
                    var other = (ReLangRecord) b;
                    if (!record.getTypeName().equals(other.getTypeName())
                            || !entries(record.getFields(), other.getFields(), pending)) return false;
                }
                case ReLangFailure failure -> {
                    pending.push(new Pair(failure.detail(), ((ReLangFailure) b).detail()));
                }
                case ReLangJson json -> {
                    if (!JsonEquality.equal(json.getJsonText(), ((ReLangJson) b).getJsonText(), location)) return false;
                }
                default -> {
                    if (!equal(a, b, location)) return false;
                }
            }
        }
        return true;
    }

    private static boolean entries(Map<?, ?> left, Map<?, ?> right, ArrayDeque<Pair> pending) {
        if (left.size() != right.size()) return false;
        for (var entry : left.entrySet()) {
            var other = right.get(entry.getKey());
            if (other == null) return false; // Stored none has its own non-null representation.
            pending.push(new Pair(entry.getValue(), other));
        }
        return true;
    }
}
