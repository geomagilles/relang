package com.relang.nodes;

import java.io.Serializable;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Membership survives settlement. Only a pending admitted request owns a slot. */
public final class DispatchLimits implements Serializable {
    public record Group(Object limit, List<String> members, List<String> occupied) implements Serializable {
        public Group {
            if (!WideInt.isInt(limit) || WideInt.exact(limit).signum() <= 0 || members.isEmpty()) {
                throw new IllegalArgumentException("Invalid dispatch limit or empty membership");
            }
            members = List.copyOf(members);
            occupied = List.copyOf(occupied);
        }

        public Group(Object limit, List<String> members) {
            this(limit, members, List.of());
        }

        int capacity() {
            return WideInt.exact(limit).min(BigInteger.valueOf(members.size())).intValueExact();
        }
    }

    private final AwaitableTable table;
    private final List<Group> groups = new ArrayList<>();
    private final Set<String> members = new HashSet<>();
    private final Set<String> reservations = new HashSet<>();

    DispatchLimits(AwaitableTable table) {
        this.table = table;
    }

    public List<Group> groups() { return List.copyOf(groups); }

    boolean contains(String id) { return members.contains(id); }

    public boolean admitted(String id) {
        return !members.contains(id) || reservations.contains(id);
    }

    public void restore(Group group) {
        groups.add(group);
        members.addAll(group.members());
        reservations.addAll(group.occupied());
    }

    /** Validate the entire configuration before returning even the first command. */
    public static Set<String> admit(List<Group> groups, List<String> queuedInOrdinalOrder, Set<String> reserved) {
        var membership = new HashMap<String, Integer>();
        var remaining = new int[groups.size()];
        for (int i = 0; i < groups.size(); i++) {
            var group = groups.get(i);
            remaining[i] = group.capacity();
            for (var id : group.members()) {
                if (membership.put(id, i) != null) throw new IllegalArgumentException("Overlapping dispatch limits");
                if (reserved.contains(id) && --remaining[i] < 0) {
                    throw new IllegalArgumentException("Dispatch limit exceeded");
                }
            }
        }
        var result = new LinkedHashSet<String>();
        for (var id : queuedInOrdinalOrder) {
            if (reserved.contains(id)) throw new IllegalArgumentException("Queued action already admitted");
            var index = membership.get(id);
            if (index != null && remaining[index] == 0) continue;
            if (index != null) remaining[index]--;
            result.add(id);
        }
        return result;
    }

    private List<String> queue() {
        return members.stream().map(table::get).filter(h -> h.isPending() && !h.cancellationRequested()
                        && !reservations.contains(h.getId()))
                .sorted(Comparator.comparingLong(AwaitableHandle::sequence)).map(AwaitableHandle::getId).toList();
    }

    /** Release before evaluating the continuation. Refill only after its withdrawals are known. */
    public void settle(boolean refill) {
        if (groups.isEmpty()) return;
        reservations.removeIf(id -> !table.get(id).isPending());
        if (refill) reservations.addAll(admit(groups, queue(), reservations));
        groups.replaceAll(g -> new Group(g.limit(), g.members(),
                g.members().stream().filter(reservations::contains).toList()));
    }

    public void validate(boolean refill) {
        if (groups.isEmpty()) return;
        for (var group : groups) {
            long previous = 0;
            boolean queued = false;
            for (var id : group.members()) {
                var h = table.get(id);
                if (h == null || h.operation().kind() != Operation.Kind.REQUEST || h.sequence() <= previous) {
                    throw new IllegalArgumentException("Invalid dispatch membership");
                }
                previous = h.sequence();
                if (reservations.contains(id)) {
                    if (queued || !h.isPending()) throw new IllegalArgumentException("Invalid dispatch reservation");
                } else if (h.isPending()) {
                    queued = true;
                    if (!h.operation().attempts().isEmpty()) throw new IllegalArgumentException("Attempt on queued action");
                }
            }
            if (!group.occupied().equals(group.members().stream().filter(reservations::contains).toList())) {
                throw new IllegalArgumentException("Invalid dispatch occupancy");
            }
        }
        if (!admit(groups, queue(), reservations).isEmpty() && refill) {
            throw new IllegalArgumentException("Missing dispatch admission");
        }
    }
}
