package net.jackcooper.shape_shifters_combat.server;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.jackcooper.shape_shifters_combat.ShapeShiftersCombat;
import net.jackcooper.shape_shifters_combat.Wire;
import net.minecraft.command.argument.UuidArgumentType;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Util;
import net.minecraft.world.PersistentState;

final class Friends extends PersistentState {
    private static final String SAVE_ID = ShapeShiftersCombat.MOD_ID + "_friends";
    private static final int LIMIT = 100;
    private final Map<UUID, Set<UUID>> contacts = new HashMap<>();
    private final Map<UUID, String> names = new HashMap<>();

    // Requests and cooldowns belong only to this server session.
    private record Request(UUID from, UUID to) {}
    private record Pending(String fromName, long expires) {}
    private final Map<Request, Pending> requests = new HashMap<>();
    private final Map<UUID, Long> nextSend = new HashMap<>();
    private final Map<Request, Long> nextRetry = new HashMap<>();
    private long nextCleanup;
    private record Presence(UUID id, String name, boolean available) {}
    private List<Presence> online = List.of();
    private long directoryRevision;

    static Friends get(MinecraftServer server) {
        return server.getOverworld().getPersistentStateManager().getOrCreate(Friends::read, Friends::new, SAVE_ID);
    }

    static void register() {
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            Friends friends = get(server);
            UUID id = handler.player.getUuid();
            String name = handler.player.getGameProfile().getName();
            if (friends.contacts.containsKey(id) && !name.equals(friends.names.get(id))) {
                friends.names.put(id, name);
                friends.directoryRevision++;
                friends.markDirty();
            }
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> dispatcher.register(
                CommandManager.literal("combat")
                        .then(CommandManager.literal("friendaccept").then(CommandManager.argument("sender", UuidArgumentType.uuid())
                                .executes(ctx -> reply(ctx.getSource().getPlayerOrThrow(), "acceptfriend",
                                        UuidArgumentType.getUuid(ctx, "sender")))))
                        .then(CommandManager.literal("frienddecline").then(CommandManager.argument("sender", UuidArgumentType.uuid())
                                .executes(ctx -> reply(ctx.getSource().getPlayerOrThrow(), "declinefriend",
                                        UuidArgumentType.getUuid(ctx, "sender")))))
        ));
    }

    private static int reply(ServerPlayerEntity player, String action, UUID from) {
        player.sendMessage(get(player.getServer()).act(player, action, from));
        return 1;
    }

    private Set<UUID> list(UUID player) {
        return contacts.getOrDefault(player, Set.of());
    }

    boolean linked(UUID a, UUID b) {
        return list(a).contains(b) && list(b).contains(a);
    }

    int count(UUID viewer) {
        return list(viewer).size();
    }

    // Called once for all waiting rooms due this tick, after matchmaking and seat changes.
    // Never retain player entities or connections in the saved friends state.
    long refreshDirectory(MinecraftServer server) {
        long now = Util.getMeasuringTimeMs();
        if (requests.values().removeIf(request -> request.expires <= now)) directoryRevision++;
        var players = server.getPlayerManager().getPlayerList();
        List<Presence> current = new ArrayList<>(players.size());
        for (ServerPlayerEntity player : players) {
            if (!player.isDisconnected()) {
                current.add(new Presence(player.getUuid(), player.getGameProfile().getName(), Duels.available(player)));
            }
        }
        if (!current.equals(online)) {
            online = current;
            directoryRevision++;
        }
        return directoryRevision;
    }

    String relation(UUID viewer, UUID other, long now) {
        if (list(viewer).contains(other)) return "friend";
        if (requests.isEmpty()) return "none";
        if (pending(other, viewer, now)) return "incoming";
        if (pending(viewer, other, now)) return "outgoing";
        return "none";
    }

    private boolean pending(UUID from, UUID to, long now) {
        Pending request = requests.get(new Request(from, to));
        return request != null && request.expires > now;
    }

    List<Wire.Guest> offline(ServerPlayerEntity viewer) {
        var players = viewer.getServer().getPlayerManager();
        List<Wire.Guest> result = new ArrayList<>();
        for (UUID id : list(viewer.getUuid())) {
            ServerPlayerEntity other = players.getPlayer(id);
            if (other == null || other.isDisconnected()) {
                result.add(new Wire.Guest(names.get(id), Wire.GuestStatus.OFFLINE, "friend", id));
            }
        }
        return result;
    }

    Text act(ServerPlayerEntity sender, String action, UUID target) {
        UUID id = sender.getUuid();
        if (target == null || target.equals(id)) return Text.translatable("shape_shifters_combat.friends.other");
        var players = sender.getServer().getPlayerManager();
        if (players.getPlayer(id) != sender || sender.isDisconnected()) return Text.translatable("shape_shifters_combat.friends.connection");
        ServerPlayerEntity other = players.getPlayer(target);
        if (other != null && other.isDisconnected()) other = null;
        // A relationship action can change either player's page, including pending requests.
        directoryRevision++;
        long now = Util.getMeasuringTimeMs();
        if (now >= nextCleanup) {
            requests.values().removeIf(p -> p.expires <= now);
            nextSend.values().removeIf(t -> t <= now);
            nextRetry.values().removeIf(t -> t <= now);
            nextCleanup = now + 1000;
        }
        return switch (action) {
            case "addfriend" -> request(sender, other, now);
            case "acceptfriend", "declinefriend" ->
                    answer(sender, target, other, action.equals("acceptfriend"), now);
            case "cancelfriend" -> {
                if (!pending(id, target, now)) yield Text.translatable("shape_shifters_combat.friends.expired");
                requests.remove(new Request(id, target));
                if (other != null) other.sendMessage(Text.translatable("shape_shifters_combat.friends.withdraw", sender.getGameProfile().getName()));
                yield Text.translatable("shape_shifters_combat.friends.withdrawn");
            }
            case "unfriend" -> {
                if (!list(id).contains(target)) yield Text.translatable("shape_shifters_combat.friends.missing");
                String name = names.get(target);
                remove(id, target);
                remove(target, id);
                markDirty();
                if (other != null) other.sendMessage(Text.translatable("shape_shifters_combat.friends.removed_by", sender.getGameProfile().getName()));
                yield Text.translatable("shape_shifters_combat.friends.removed", name);
            }
            default -> Text.translatable("shape_shifters_combat.friends.invalid");
        };
    }

    private Text request(ServerPlayerEntity sender, ServerPlayerEntity other, long now) {
        if (other == null) return Text.translatable("shape_shifters_combat.friends.offline");
        UUID from = sender.getUuid(), to = other.getUuid();
        Request key = new Request(from, to);
        if (list(from).contains(to)) return Text.translatable("shape_shifters_combat.friends.already");
        if (pending(from, to, now)) return Text.translatable("shape_shifters_combat.friends.pending");
        if (pending(to, from, now)) return Text.translatable("shape_shifters_combat.friends.incoming");
        if (list(from).size() >= LIMIT) return Text.translatable("shape_shifters_combat.friends.limit", LIMIT);
        if (list(to).size() >= LIMIT) return Text.translatable("shape_shifters_combat.friends.full");
        if (nextSend.getOrDefault(from, 0L) > now) return Text.translatable("shape_shifters_combat.friends.cooldown");
        if (nextRetry.getOrDefault(key, 0L) > now) return Text.translatable("shape_shifters_combat.friends.retry");
        String name = sender.getGameProfile().getName();
        requests.put(key, new Pending(name, now + 60_000));
        nextSend.put(from, now + 1000);
        nextRetry.put(key, now + 15_000);
        other.sendMessage(Text.translatable("shape_shifters_combat.friends.request", name)
                .append(Text.translatable("shape_shifters_combat.chat.accept").formatted(Formatting.GREEN).styled(style -> style.withClickEvent(
                        new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/combat friendaccept " + from))))
                .append(Text.translatable("shape_shifters_combat.chat.decline").formatted(Formatting.RED).styled(style -> style.withClickEvent(
                        new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/combat frienddecline " + from)))));
        return Text.translatable("shape_shifters_combat.friends.sent", other.getGameProfile().getName());
    }

    private Text answer(ServerPlayerEntity receiver, UUID from, ServerPlayerEntity other, boolean accept, long now) {
        UUID to = receiver.getUuid();
        // The command supplies only the requester. Always derive the recipient from the live connection.
        Request key = new Request(from, to);
        Pending pending = requests.get(key);
        if (pending == null || pending.expires <= now) return Text.translatable("shape_shifters_combat.friends.unavailable");
        String self = receiver.getGameProfile().getName();
        String name = other == null ? pending.fromName : other.getGameProfile().getName();
        if (!accept) {
            requests.remove(key);
            if (other != null) other.sendMessage(Text.translatable("shape_shifters_combat.friends.declined_by", self));
            return Text.translatable("shape_shifters_combat.friends.declined", name);
        }
        if (list(to).size() >= LIMIT) return Text.translatable("shape_shifters_combat.friends.limit", LIMIT);
        if (list(from).size() >= LIMIT) return Text.translatable("shape_shifters_combat.friends.full");
        requests.remove(key);
        names.put(from, name);
        names.put(to, self);
        link(from, to);
        markDirty();
        if (other != null) other.sendMessage(Text.translatable("shape_shifters_combat.friends.accepted_by", self).formatted(Formatting.GREEN));
        return Text.translatable("shape_shifters_combat.friends.added", name);
    }

    private void link(UUID a, UUID b) {
        contacts.computeIfAbsent(a, ignored -> new HashSet<>()).add(b);
        contacts.computeIfAbsent(b, ignored -> new HashSet<>()).add(a);
    }

    private void remove(UUID owner, UUID friend) {
        Set<UUID> ids = contacts.get(owner);
        ids.remove(friend);
        if (ids.isEmpty()) {
            contacts.remove(owner);
            names.remove(owner);
        }
    }

    // Each friendship is saved once, so a reload cannot restore a one-sided friendship.
    @Override public NbtCompound writeNbt(NbtCompound tag) {
        NbtCompound users = new NbtCompound();
        NbtList pairs = new NbtList();
        contacts.forEach((id, friends) -> {
            users.putString(id.toString(), names.get(id));
            for (UUID friend : friends) {
                if (id.compareTo(friend) >= 0) continue;
                NbtCompound pair = new NbtCompound();
                pair.putUuid("A", id);
                pair.putUuid("B", friend);
                pairs.add(pair);
            }
        });
        tag.put("Names", users);
        tag.put("Pairs", pairs);
        return tag;
    }

    private static Friends read(NbtCompound tag) {
        Friends state = new Friends();
        NbtCompound users = tag.getCompound("Names");
        NbtList pairs = tag.getList("Pairs", NbtElement.COMPOUND_TYPE);
        for (int i = 0; i < pairs.size(); i++) {
            NbtCompound pair = pairs.getCompound(i);
            if (!pair.containsUuid("A") || !pair.containsUuid("B")) continue;
            UUID a = pair.getUuid("A"), b = pair.getUuid("B");
            if (a.equals(b)) continue;
            state.link(a, b);
        }
        for (UUID id : state.contacts.keySet()) {
            String name = users.getString(id.toString());
            state.names.put(id, name.isBlank() ? id.toString() : name);
        }
        return state;
    }
}
