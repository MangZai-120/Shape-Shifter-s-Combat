package net.jackcooper.shape_shifters_combat.server;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.jackcooper.shape_shifters_combat.Wire;
import net.jackcooper.shape_shifters_combat.Wire.Mode;
import net.jackcooper.shape_shifters_combat.game.RoomSettings;
import net.minecraft.text.Text;

/** A host confirms one particular set of ready players. NPC seats never need a vote. */
final class RoomRoster {
    static final int CAPACITY = 8;
    static final int COUNTDOWN_TICKS = 5 * 20;
    private final Map<UUID, String> names = new LinkedHashMap<>();
    private final Set<UUID> ids = Collections.unmodifiableSet(names.keySet());
    private final Set<UUID> ready = new HashSet<>();
    final Mode mode;
    private RoomSettings settings = RoomSettings.DEFAULT;
    private long startsAt = -1;
    private int revision, settingsRevision;

    RoomRoster(Mode mode) { this.mode = mode; }
    boolean privateRoom() { return mode == Mode.PRIVATE || mode == Mode.MASTER; }
    RoomSettings settings() { return settings; }
    int capacity() { return mode == Mode.MASTER ? CAPACITY - 1 : mode == Mode.HALL ? 1 : CAPACITY; }
    UUID host() { return names.keySet().iterator().next(); }
    Set<UUID> ids() { return ids; }
    int size() { return names.size(); }
    int revision() { return revision; }
    boolean counting() { return startsAt >= 0; }

    void join(UUID player, String name) {
        if (names.size() >= capacity() || names.putIfAbsent(player, name) != null)
            throw new IllegalStateException("Seat unavailable");
        invalidateStart();
    }

    void leave(UUID player) {
        names.remove(player);
        ready.remove(player);
        invalidateStart();
    }

    private void invalidateStart() {
        startsAt = -1;
        // In particular, a promoted guest must confirm again as the new host.
        if (!names.isEmpty()) ready.remove(host());
        revision++;
    }

    boolean readyGuest(UUID player, int seenRevision) {
        // Concurrent votes are valid, but a click on superseded room settings is not.
        if (seenRevision < settingsRevision || seenRevision > revision) return false;
        if (!privateRoom() || !names.containsKey(player) || host().equals(player) || !ready.add(player)) return false;
        revision++;
        return true;
    }

    boolean confirm(UUID player, int expectedRevision, long now) {
        if (!privateRoom() || counting() || expectedRevision != revision || !names.containsKey(player)
                || !host().equals(player) || ready.size() != names.size() - 1) return false;
        ready.add(player);
        startsAt = now + COUNTDOWN_TICKS;
        revision++;
        return true;
    }

    boolean cancel(UUID player) {
        if (!ready.remove(player)) return false;
        invalidateStart();
        return true;
    }

    boolean configure(UUID player, int option, int direction) {
        if (!privateRoom() || counting() || !host().equals(player)) return false;
        RoomSettings next = settings.change(option, direction);
        if (next.equals(settings)) return false;
        settings = next;
        resetReady();
        return true;
    }

    void resetReady() {
        ready.clear();
        invalidateStart();
        settingsRevision = revision;
    }

    boolean due(long now) {
        return counting() && now >= startsAt && ready.size() == names.size();
    }

    int seconds(long now) {
        return counting() ? (int) Math.max(0, (startsAt - now + 19) / 20) : -1;
    }

    boolean refreshDue(long now) {
        if (!counting()) return now % 20 == 0;
        long remaining = startsAt - now;
        return remaining > 0 && remaining < COUNTDOWN_TICKS && remaining % 20 == 0;
    }

    Wire.Lobby view(UUID viewer, Wire.Directory directory, long now, Text notice, MatchQueue queue) {
        int index = 0, me = -1, mask = 0;
        for (UUID id : names.keySet()) {
            if (id.equals(viewer)) me = index;
            if (ready.contains(id)) mask |= 1 << index;
            index++;
        }
        return new Wire.Lobby(names.get(host()), List.copyOf(names.values()), directory, seconds(now),
                mode, notice, me, mask, revision, queue.size(), queue.seconds(viewer, now), settings);
    }
}
