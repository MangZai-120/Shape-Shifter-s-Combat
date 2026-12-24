package net.jackcooper.shape_shifters_combat.server;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/** Only explicit opt-ins enter the shared queue. Waiting alone never starts a bot match. */
final class MatchQueue {
    private static final int WAIT = 30 * 20;
    private final Set<UUID> waiting = new LinkedHashSet<>();
    private long deadline;

    boolean contains(UUID id) { return waiting.contains(id); }
    int size() { return waiting.size(); }
    void clear() { waiting.clear(); }
    void remove(UUID id) { waiting.remove(id); }
    void removeIf(Predicate<UUID> invalid) { waiting.removeIf(invalid); }

    void join(UUID id, long now) {
        if (waiting.isEmpty()) deadline = now + WAIT;
        waiting.add(id);
    }

    int seconds(UUID id, long now) {
        if (!contains(id)) return -1;
        return (int) Math.max(0, (deadline - now + 19) / 20);
    }

    List<UUID> poll(long now, Random random) {
        if (size() < 2 || size() < RoomRoster.CAPACITY && now < deadline) return List.of();
        List<UUID> candidates = new ArrayList<>(waiting);
        Collections.shuffle(candidates, random);
        List<UUID> group = List.copyOf(candidates.subList(0, Math.min(candidates.size(), RoomRoster.CAPACITY)));
        waiting.removeAll(group);
        if (!waiting.isEmpty()) deadline = now + WAIT;
        return group;
    }
}
