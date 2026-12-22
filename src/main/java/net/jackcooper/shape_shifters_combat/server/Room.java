package net.jackcooper.shape_shifters_combat.server;

import net.jackcooper.shape_shifters_combat.Wire;
import net.jackcooper.shape_shifters_combat.Wire.GuestStatus;
import net.jackcooper.shape_shifters_combat.game.Catalog;
import net.jackcooper.shape_shifters_combat.master.MasterEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

final class Room {
    private record Notice(Text text, long expires) {}
    private record Query(int tab, int page, String name) {}
    private static final int PER_PAGE = 5;
    private static final Query EVERYONE = new Query(0, 0, "");

    static final int CAPACITY = 8;
    final UUID id = UUID.randomUUID();
    final UUID masterId;
    final Map<UUID, String> members = new LinkedHashMap<>();
    final Map<UUID, Long> invitations = new HashMap<>();
    private final MinecraftServer server;
    private final Map<UUID, Notice> notices = new HashMap<>();
    private final Map<UUID, Query> queries = new HashMap<>();
    private long startsAt = -1;
    private Match match;
    private final Map<UUID, Catalog> delivered = new HashMap<>();

    Room(MinecraftServer server, MasterEntity master) {
        this.server = server;
        this.masterId = master == null ? null : master.getUuid();
    }

    UUID host() {
        return members.keySet().iterator().next();
    }

    boolean waiting() {
        return match == null;
    }

    void join(ServerPlayerEntity player) {
        members.put(player.getUuid(), player.getGameProfile().getName());
        if (members.size() == 2) startsAt = now() + 30 * 20;
        if (members.size() == CAPACITY) start();
        else broadcast(player.getUuid());
    }

    void leave(UUID player) {
        boolean transfer = host().equals(player);
        members.remove(player);
        notices.remove(player);
        delivered.remove(player);
        queries.remove(player);
        if (members.isEmpty()) return;
        if (match != null) {
            match.takeOver(player);
        } else {
            if (members.size() == 1) startsAt = -1;
            if (transfer) {
                invitations.clear();
                notice(host(), Text.translatable("shape_shifters_combat.lobby.host"));
            }
        }
        broadcast(null);
    }

    void start() {
        List<ServerPlayerEntity> players = onlineMembers();
        if (!waiting() || players.size() != members.size()) return;
        invitations.clear();
        notices.clear();
        queries.clear();
        match = new Match(players, CombatData.forServer(server));
        for (ServerPlayerEntity player : players) send(player, true);
    }

    void play(ServerPlayerEntity player, Wire.Command command) {
        if (match != null && match.command(player.getUuid(), command)) send(player, false);
    }

    void manage(ServerPlayerEntity player, Wire.Command cmd) {
        if (!waiting()) return;
        UUID id = player.getUuid();
        if (cmd.action().equals("directory")) {
            if (cmd.a() < 0 || cmd.a() > 2 || cmd.b() < 0 || cmd.target().length() > 32) return;
            queries.put(id, new Query(cmd.a(), cmd.b(), cmd.target()));
        } else {
            UUID target;
            try {
                target = UUID.fromString(cmd.target());
            } catch (IllegalArgumentException invalid) {
                return;
            }
            notice(id, Friends.get(server).act(player, cmd.action(), target));
        }
        send(player, false);
    }

    boolean tick() {
        long now = now();
        if (waiting()) {
            if (startsAt >= 0 && now >= startsAt) start();
            else if (now % 20 == 0) {
                invitations.values().removeIf(expires -> expires <= now);
                broadcast(null);
            }
            return false;
        }
        boolean changed = match.tick();
        boolean finished = match.finished();
        if (changed || finished) broadcast(null);
        if (!match.promotions.isEmpty()) {
            for (ServerPlayerEntity player : onlineMembers()) {
                Wire.sendPromotions(player, id, match.seatOf(player.getUuid()), match.promotions);
            }
            match.promotions.clear();
        }
        return finished;
    }

    void notice(UUID player, Text text) {
        notices.put(player, new Notice(text, now() + 80));
    }

    void send(ServerPlayerEntity player, boolean open) {
        UUID viewer = player.getUuid();
        Catalog book = match == null ? CombatData.forServer(server) : match.catalog;
        Catalog initial = delivered.put(viewer, book) != book || open ? book : null;
        if (match != null) {
            Wire.send(player, id, open, null, match.view(viewer), initial);
            return;
        }
        long now = now();
        int seconds = startsAt < 0 ? -1 : (int) Math.max(0, (startsAt - now + 19) / 20);
        Notice note = notices.get(viewer);
        Text message = note != null && note.expires() > now ? note.text() : Text.empty();
        Wire.Lobby lobby = new Wire.Lobby(members.get(host()), List.copyOf(members.values()), directory(player, now),
                seconds, masterId != null, message);
        Wire.send(player, id, open, lobby, null, initial);
    }

    private Wire.Directory directory(ServerPlayerEntity viewer, long now) {
        UUID me = viewer.getUuid();
        Friends friends = Friends.get(server);
        Query q = queries.getOrDefault(me, EVERYONE);
        String search = q.name.strip().toLowerCase(Locale.ROOT);
        List<Wire.Guest> guests = new ArrayList<>();
        int friendCount = 0, requests = 0;
        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
            UUID candidate = player.getUuid();
            if (me.equals(candidate)) continue;
            String relation = friends.relation(me, candidate);
            boolean friend = relation.equals("friend");
            boolean incoming = relation.equals("incoming");
            if (friend) friendCount++;
            if (incoming) requests++;
            if (q.tab == 1 && !friend || q.tab == 2 && !incoming && !relation.equals("outgoing")) continue;
            String name = player.getGameProfile().getName();
            if (!name.toLowerCase(Locale.ROOT).contains(search)) continue;
            GuestStatus status = members.containsKey(candidate) ? GuestStatus.SEATED : !Duels.available(player) ? GuestStatus.BUSY
                    : invitations.getOrDefault(candidate, 0L) > now ? GuestStatus.INVITED : GuestStatus.AVAILABLE;
            guests.add(new Wire.Guest(name, status, relation, candidate));
        }
        List<Wire.Guest> offline = friends.offline(viewer);
        friendCount += offline.size();
        if (q.tab == 1) {
            for (Wire.Guest g : offline) if (g.name().toLowerCase(Locale.ROOT).contains(search)) guests.add(g);
        }
        guests.sort(Comparator.comparing((Wire.Guest g) -> g.status() == GuestStatus.OFFLINE)
                .thenComparing(g -> !g.relation().equals("friend"))
                .thenComparing(g -> !g.relation().equals("incoming"))
                .thenComparing(Wire.Guest::name, String.CASE_INSENSITIVE_ORDER));
        int pages = Math.max(1, (guests.size() + PER_PAGE - 1) / PER_PAGE);
        int page = Math.min(q.page, pages - 1);
        queries.put(me, new Query(q.tab, page, q.name));
        int first = page * PER_PAGE;
        return new Wire.Directory(q.tab, q.name, page, pages, friendCount, requests,
                guests.subList(first, Math.min(guests.size(), first + PER_PAGE)));
    }

    private void broadcast(UUID openFor) {
        for (ServerPlayerEntity player : onlineMembers()) send(player, player.getUuid().equals(openFor));
    }

    private List<ServerPlayerEntity> onlineMembers() {
        List<ServerPlayerEntity> players = new ArrayList<>(members.size());
        for (UUID member : members.keySet()) {
            ServerPlayerEntity player = server.getPlayerManager().getPlayer(member);
            if (player != null && !player.isDisconnected()) players.add(player);
        }
        return players;
    }

    private long now() {
        return server.getOverworld().getTime();
    }
}
