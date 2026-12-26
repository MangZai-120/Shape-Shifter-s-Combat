package net.jackcooper.shape_shifters_combat.server;

import net.jackcooper.shape_shifters_combat.Wire;
import net.jackcooper.shape_shifters_combat.Wire.GuestStatus;
import net.jackcooper.shape_shifters_combat.Wire.Mode;
import net.jackcooper.shape_shifters_combat.game.Catalog;
import net.jackcooper.shape_shifters_combat.master.MasterEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Util;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

final class Room {
    private record Notice(Text text, long expires) {}
    private record Query(int tab, int page, String name) {}
    private record Delivery(ServerPlayNetworkHandler connection, Catalog catalog, Wire.Lobby lobby,
                            long directoryRevision) {}
    private static final int PER_PAGE = 5;
    private static final Query EVERYONE = new Query(0, 0, "");
    private static final Comparator<Wire.Guest> DIRECTORY_ORDER =
            Comparator.comparing((Wire.Guest g) -> g.status() == GuestStatus.OFFLINE)
                    .thenComparing(g -> !g.relation().equals("friend"))
                    .thenComparing(g -> !g.relation().equals("incoming"))
                    .thenComparing(Wire.Guest::name, String.CASE_INSENSITIVE_ORDER);

    final UUID id = UUID.randomUUID();
    final UUID masterId;
    final RoomRoster roster;
    final Map<UUID, Long> invitations = new HashMap<>();
    private final MinecraftServer server;
    private final Map<UUID, Notice> notices = new HashMap<>();
    private final Map<UUID, Query> queries = new HashMap<>();
    private Match match;
    private final Map<UUID, Delivery> delivered = new HashMap<>();

    Room(MinecraftServer server, Mode mode, MasterEntity master) {
        this.server = server;
        roster = new RoomRoster(mode);
        this.masterId = master == null ? null : master.getUuid();
    }

    UUID host() {
        return roster.host();
    }

    boolean waiting() {
        return match == null;
    }

    void join(ServerPlayerEntity player) {
        roster.join(player.getUuid(), player.getGameProfile().getName());
        if (roster.mode != Mode.PUBLIC) broadcast(player.getUuid());
    }

    void leave(UUID player) {
        if (roster.mode == Mode.HALL) Duels.QUEUE.remove(player);
        boolean transfer = host().equals(player);
        roster.leave(player);
        notices.remove(player);
        delivered.remove(player);
        queries.remove(player);
        if (roster.size() == 0) return;
        if (match != null) {
            match.takeOver(player);
        } else if (transfer) {
            invitations.clear();
            notice(host(), Text.translatable("shape_shifters_combat.lobby.host"));
        }
        broadcast(null);
    }

    boolean confirm(ServerPlayerEntity player, int revision) {
        if (!waiting() || !roster.confirm(player.getUuid(), revision, now())) return false;
        notices.clear();
        broadcast(null);
        return true;
    }

    void ready(UUID player, int revision) {
        if (!waiting() || !roster.readyGuest(player, revision)) return;
        notices.remove(player);
        broadcast(null);
    }

    boolean cancel(UUID player) {
        if (!waiting() || !roster.cancel(player)) return false;
        notices.remove(player);
        broadcast(null);
        return true;
    }

    void configure(UUID id, int option, int direction) {
        if (waiting() && roster.configure(id, option, direction)) {
            for (UUID member : roster.ids()) notice(member, Text.translatable("shape_shifters_combat.lobby.changed"));
            broadcast(null);
        }
    }

    void startPublic() {
        if (roster.mode != Mode.PUBLIC || roster.size() < 2 || !waiting()) throw new IllegalStateException("Not a matched group");
        start();
    }

    private void start() {
        List<ServerPlayerEntity> players = onlineMembers();
        if (players.size() != roster.size()) {
            roster.cancel(host());
            broadcast(null);
            return;
        }
        invitations.clear();
        notices.clear();
        queries.clear();
        match = new Match(players, CombatData.forServer(server), roster.settings(), roster.mode == Mode.MASTER);
        broadcastGame(players, true);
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
            if (now % 20 == 0) invitations.values().removeIf(expires -> expires <= now);
            if (roster.due(now)) start();
            return false;
        }
        boolean changed = match.tick();
        boolean finished = match.finished();
        if (changed || finished) broadcast(null);
        else if (!match.pendingViews.isEmpty()) {
            var standings = match.standings();
            for (ServerPlayerEntity player : onlineMembers()) {
                if (match.pendingViews.get(match.seatOf(player.getUuid()))) {
                    sendGame(player, false, match.view(player.getUuid(), standings));
                }
            }
        }
        if (!match.promotions.isEmpty()) {
            for (ServerPlayerEntity player : onlineMembers()) {
                var shown = match.promotionsFor(match.seatOf(player.getUuid()));
                if (!shown.isEmpty()) Wire.sendPromotions(player, id, shown);
            }
            match.promotions.clear();
        }
        return finished;
    }

    void notice(UUID player, Text text) {
        notices.put(player, new Notice(text, now() + 80));
    }

    void send(ServerPlayerEntity player, boolean open) {
        if (match == null) sendLobby(player, open, -1);
        else sendGame(player, open, match.view(player.getUuid()));
    }

    void refreshLobby(long directoryRevision) {
        for (ServerPlayerEntity player : onlineMembers()) sendLobby(player, false, directoryRevision);
    }

    private void broadcastGame(List<ServerPlayerEntity> players, boolean open) {
        var standings = match.standings();
        for (ServerPlayerEntity player : players) sendGame(player, open, match.view(player.getUuid(), standings));
    }

    // The decoder survives closing the screen. A new connection or edition needs the full catalog.
    private static Catalog initialCatalog(ServerPlayerEntity player, Catalog book, Delivery last) {
        return last == null || last.connection != player.networkHandler || last.catalog != book ? book : null;
    }

    private void sendGame(ServerPlayerEntity player, boolean open, Wire.View view) {
        UUID viewer = player.getUuid();
        Delivery last = delivered.get(viewer);
        Catalog initial = initialCatalog(player, match.catalog, last);
        Wire.send(player, id, open, null, view, initial);
        match.pendingViews.clear(view.me());
        if (initial != null || last.lobby != null) {
            delivered.put(viewer, new Delivery(player.networkHandler, match.catalog, null, -1L));
        }
    }

    private void sendLobby(ServerPlayerEntity player, boolean open, long directoryRevision) {
        UUID viewer = player.getUuid();
        Catalog book = CombatData.forServer(server);
        Delivery last = delivered.get(viewer);
        Catalog initial = initialCatalog(player, book, last);
        long now = now();
        Notice note = notices.get(viewer);
        Text message = note != null && note.expires() > now ? note.text() : Text.empty();
        // Explicit actions and room-local invitations always rebuild the viewer's page.
        // Only periodic refreshes can reuse a page. Counts and notices still advance.
        boolean periodic = directoryRevision >= 0;
        long revision = invitations.isEmpty() ? directoryRevision : -1;
        boolean reuse = initial == null && revision >= 0 && revision == last.directoryRevision;
        Wire.Directory page = reuse ? last.lobby.directory() : directory(player, now);
        Wire.Lobby lobby = roster.view(viewer, page, now, message, Duels.QUEUE);
        if (periodic && initial == null && lobby.equals(last.lobby)) {
            if (revision == last.directoryRevision) return;
        } else {
            Wire.send(player, id, open, lobby, null, initial);
        }
        delivered.put(viewer, new Delivery(player.networkHandler, book, lobby, revision));
    }

    private Wire.Directory directory(ServerPlayerEntity viewer, long now) {
        UUID me = viewer.getUuid();
        Friends friends = Friends.get(server);
        Query q = queries.getOrDefault(me, EVERYONE);
        String search = q.name.strip().toLowerCase(Locale.ROOT);
        List<Wire.Guest> guests = new ArrayList<>();
        int requests = 0;
        long nowMs = Util.getMeasuringTimeMs();
        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
            UUID candidate = player.getUuid();
            if (me.equals(candidate) || player.isDisconnected()) continue;
            String relation = friends.relation(me, candidate, nowMs);
            boolean friend = relation.equals("friend");
            boolean incoming = relation.equals("incoming");
            if (incoming) requests++;
            if (q.tab == 1 && !friend || q.tab == 2 && !incoming && !relation.equals("outgoing")) continue;
            String name = player.getGameProfile().getName();
            if (!search.isEmpty() && !name.toLowerCase(Locale.ROOT).contains(search)) continue;
            GuestStatus status = roster.ids().contains(candidate) ? GuestStatus.SEATED : !Duels.available(player) ? GuestStatus.BUSY
                    : invitations.getOrDefault(candidate, 0L) > now ? GuestStatus.INVITED : GuestStatus.AVAILABLE;
            guests.add(new Wire.Guest(name, status, relation, candidate));
        }
        if (q.tab == 1) {
            for (Wire.Guest g : friends.offline(viewer)) {
                if (search.isEmpty() || g.name().toLowerCase(Locale.ROOT).contains(search)) guests.add(g);
            }
        }
        guests.sort(DIRECTORY_ORDER);
        int pages = Math.max(1, (guests.size() + PER_PAGE - 1) / PER_PAGE);
        int page = Math.min(q.page, pages - 1);
        if (page != q.page) queries.put(me, new Query(q.tab, page, q.name));
        int first = page * PER_PAGE;
        // A cached page must not retain the entire server's directory.
        return new Wire.Directory(q.tab, q.name, page, pages, friends.count(me), requests,
                List.copyOf(guests.subList(first, Math.min(guests.size(), first + PER_PAGE))));
    }

    private void broadcast(UUID openFor) {
        if (match != null) {
            broadcastGame(onlineMembers(), false);
            return;
        }
        for (ServerPlayerEntity player : onlineMembers()) sendLobby(player, player.getUuid().equals(openFor), -1);
    }

    private List<ServerPlayerEntity> onlineMembers() {
        List<ServerPlayerEntity> players = new ArrayList<>(roster.size());
        for (UUID member : roster.ids()) {
            ServerPlayerEntity player = server.getPlayerManager().getPlayer(member);
            if (player != null && !player.isDisconnected()) players.add(player);
        }
        return players;
    }

    private long now() {
        return server.getOverworld().getTime();
    }
}
