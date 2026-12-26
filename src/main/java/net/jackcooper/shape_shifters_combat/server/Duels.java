package net.jackcooper.shape_shifters_combat.server;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.jackcooper.shape_shifters_combat.ShapeShiftersCombat;
import net.jackcooper.shape_shifters_combat.Wire;
import net.jackcooper.shape_shifters_combat.Wire.Mode;
import net.jackcooper.shape_shifters_combat.master.MasterEntity;
import net.minecraft.command.argument.UuidArgumentType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

public final class Duels {
    private record Invite(UUID sender, UUID recipient) {}

    // Only the server thread mutates room membership. A delayed packet must still match the active room.
    private static final Map<UUID, Room> ROOMS = new HashMap<>();
    private static final Map<UUID, Room> SEATED = new HashMap<>();
    private static final Map<UUID, Long> NEXT_INVITE = new HashMap<>();
    private static final Map<Invite, Long> RETRY_AFTER = new HashMap<>();
    private static final Map<UUID, Integer> ACTIONS = new HashMap<>();
    static final MatchQueue QUEUE = new MatchQueue();
    private static final Random MATCH_RANDOM = new Random();

    private Duels() {}

    public static void register() {
        Friends.register();
        PackSessions.register();
        registerCommands();
        UseEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            if (hand != Hand.MAIN_HAND || !player.getMainHandStack().isOf(ShapeShiftersCombat.BOARD)
                    || !(entity instanceof PlayerEntity) || entity == player || player.isSpectator()) {
                return ActionResult.PASS;
            }
            if (player instanceof ServerPlayerEntity host && entity instanceof ServerPlayerEntity target && host.isAlive()) {
                Friends friends = Friends.get(host.getServer());
                if (!friends.linked(host.getUuid(), target.getUuid())) {
                    host.sendMessage(friends.act(host, "addfriend", target.getUuid()));
                } else {
                    Room room = SEATED.get(host.getUuid());
                    if (room == null || room.roster.mode == Mode.HALL && !QUEUE.contains(host.getUuid())) {
                        room = create(host, Mode.PRIVATE, null);
                    } else if (room.roster.privateRoom()) room.send(host, true);
                    invite(host, room, target);
                }
            }
            return ActionResult.success(world.isClient);
        });
        ServerPlayNetworking.registerGlobalReceiver(Wire.ACTION, (server, player, handler, buf, reply) -> {
            Wire.Command command;
            try {
                command = Wire.read(buf);
                if (buf.isReadable()) return;
            } catch (RuntimeException malformed) {
                return;
            }
            server.execute(() -> {
                if (server.getPlayerManager().getPlayer(player.getUuid()) == player && handler.isConnectionOpen()) {
                    act(player, command);
                }
            });
        });
        ServerTickEvents.END_SERVER_TICK.register(Duels::tick);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            UUID id = handler.player.getUuid();
            PackSessions.remove(id, false);
            leave(handler.player, false);
            cancelInvites(id);
            NEXT_INVITE.remove(id);
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            ROOMS.clear();
            SEATED.clear();
            ACTIONS.clear();
            NEXT_INVITE.clear();
            RETRY_AFTER.clear();
            QUEUE.clear();
            PackSessions.clear();
        });
    }

    static void reloadWaitingRooms(MinecraftServer server) {
        for (Room room : ROOMS.values()) {
            if (room.waiting() && server.getPlayerManager().getPlayer(room.host()) != null) room.choose(null, "");
        }
    }

    public static boolean isPlaying(MasterEntity master) {
        for (Room room : ROOMS.values()) {
            if (master.getUuid().equals(room.masterId)) return true;
        }
        return false;
    }

    public static void open(ServerPlayerEntity player, MasterEntity master) {
        if (!player.isAlive() || player.isSpectator()) return;
        Room room = SEATED.get(player.getUuid());
        if (room != null && !(master != null && room.roster.mode == Mode.HALL)) {
            room.send(player, true);
            return;
        }
        create(player, master == null ? Mode.HALL : Mode.MASTER, master);
    }

    private static Room create(ServerPlayerEntity player, Mode mode, MasterEntity master) {
        if (SEATED.containsKey(player.getUuid())) leave(player, false);
        Room room = new Room(player.getServer(), mode, master);
        ROOMS.put(room.id, room);
        join(player, room);
        return room;
    }

    static boolean available(ServerPlayerEntity player) {
        Room room = SEATED.get(player.getUuid());
        return player.isAlive() && !player.isSpectator() && !player.isDisconnected() && !QUEUE.contains(player.getUuid())
                && (room == null || room.waiting() && room.roster.size() == 1);
    }

    private static void join(ServerPlayerEntity player, Room room) {
        UUID id = player.getUuid();
        if (room.roster.mode != Mode.HALL) cancelInvites(id);
        SEATED.put(id, room);
        room.join(player);
    }

    private static void cancelInvites(UUID player) {
        for (Room room : ROOMS.values()) room.invitations.remove(player);
    }

    private static void act(ServerPlayerEntity player, Wire.Command command) {
        UUID id = player.getUuid();
        Room room = SEATED.get(id);
        if (ACTIONS.merge(id, 1, Integer::sum) > 12) return;
        // Finished matches release their seats before the player dismisses the results.
        if (command.action().equals("hall") && (room == null || room.id.equals(command.room()))) {
            create(player, Mode.HALL, null);
            return;
        }
        if (room == null || !room.id.equals(command.room())) return;
        switch (command.action()) {
            case "room" -> {
                if (room.roster.mode == Mode.HALL && !QUEUE.contains(id)) create(player, Mode.PRIVATE, null);
            }
            case "queue", "unqueue" -> {
                if (room.roster.mode != Mode.HALL) return;
                if (command.action().equals("queue")) {
                    if (!available(player) || !room.admitted(player)) return;
                    QUEUE.join(id, player.getServer().getOverworld().getTime());
                } else QUEUE.remove(id);
                room.send(player, false);
            }
            case "setting" -> room.configure(id, command.a(), command.b());
            case "leave" -> leave(player, true);
            case "refresh" -> room.send(player, false);
            case "directory", "addfriend", "acceptfriend", "declinefriend", "unfriend", "cancelfriend" ->
                    room.manage(player, command);
            case "invite" -> invite(player, room, player.getServer().getPlayerManager().getPlayer(command.target()));
            case "lobby_ready" -> room.ready(id, command.a());
            case "lobby_cancel" -> room.cancel(id);
            case "start" -> start(player, command.a());
            default -> room.play(player, command);
        }
    }

    private static void invite(ServerPlayerEntity sender, Room room, ServerPlayerEntity target) {
        if (room == null || !room.waiting() || !room.roster.privateRoom()) return;
        UUID host = sender.getUuid();
        long now = sender.getServer().getOverworld().getTime();
        Text notice;
        if (!room.host().equals(host)) notice = Text.translatable("shape_shifters_combat.invite.host");
        else if (target == null || target == sender || !available(target) || room.roster.size() >= room.roster.capacity())
            notice = Text.translatable("shape_shifters_combat.invite.busy");
        else if (!Friends.get(sender.getServer()).linked(host, target.getUuid()))
            notice = Text.translatable("shape_shifters_combat.invite.friends_only");
        else if (room.invitations.getOrDefault(target.getUuid(), 0L) > now) notice = Text.translatable("shape_shifters_combat.invite.pending");
        else if (NEXT_INVITE.getOrDefault(host, 0L) > now) notice = Text.translatable("shape_shifters_combat.invite.cooldown");
        else {
            UUID recipient = target.getUuid();
            Invite pair = new Invite(host, recipient);
            if (RETRY_AFTER.getOrDefault(pair, 0L) > now) {
                notice = Text.translatable("shape_shifters_combat.invite.retry");
            } else {
                NEXT_INVITE.put(host, now + 20);
                RETRY_AFTER.put(pair, now + 20 * 15);
                room.invitations.put(recipient, now + 20 * 60);
                target.sendMessage(Text.translatable("shape_shifters_combat.invite.received", sender.getGameProfile().getName())
                        .append(Text.translatable("shape_shifters_combat.chat.accept").formatted(Formatting.GREEN).styled(style -> style.withClickEvent(
                                new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/combat accept " + room.id))))
                        .append(Text.translatable("shape_shifters_combat.chat.decline").formatted(Formatting.RED).styled(style -> style.withClickEvent(
                                new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/combat decline " + room.id)))));
                notice = Text.translatable("shape_shifters_combat.invite.sent", target.getGameProfile().getName());
            }
        }
        room.notice(host, notice);
        room.send(sender, false);
    }

    private static int answer(ServerPlayerEntity player, UUID roomId, boolean accept) {
        Room room = ROOMS.get(roomId);
        UUID id = player.getUuid();
        long now = player.getServer().getOverworld().getTime();
        if (room == null || !room.waiting() || !room.roster.privateRoom() || room.roster.size() >= room.roster.capacity()
                || room.invitations.getOrDefault(id, 0L) <= now || !Friends.get(player.getServer()).linked(room.host(), id)) {
            player.sendMessage(Text.translatable("shape_shifters_combat.invite.expired"));
            return 0;
        }
        if (!accept) {
            room.invitations.remove(id);
            room.notice(room.host(), Text.translatable("shape_shifters_combat.invite.declined_by", player.getGameProfile().getName()));
            player.sendMessage(Text.translatable("shape_shifters_combat.invite.declined"));
            return 1;
        }
        if (!available(player)) {
            player.sendMessage(Text.translatable("shape_shifters_combat.invite.cannot_join"));
            return 0;
        }
        // A solo host can accept a friend's invitation without first closing the directory.
        if (SEATED.containsKey(id)) leave(player, false);
        join(player, room);
        return 1;
    }

    private static int start(ServerPlayerEntity player, Integer revision) {
        Room room = SEATED.get(player.getUuid());
        if (room == null || !room.waiting() || !room.roster.privateRoom() || !room.host().equals(player.getUuid())) {
            player.sendMessage(Text.translatable("shape_shifters_combat.invite.cannot_start"));
            return 0;
        }
        if (!room.confirm(player, revision == null ? room.roster.revision() : revision)) {
            player.sendMessage(Text.translatable("shape_shifters_combat.lobby.check_ready"));
            room.send(player, false);
            return 0;
        }
        return 1;
    }

    private static int leave(ServerPlayerEntity player, boolean close) {
        UUID id = player.getUuid();
        Room room = SEATED.remove(id);
        if (room == null) {
            if (close) player.sendMessage(Text.translatable("shape_shifters_combat.invite.no_lobby"));
            return 0;
        }
        room.leave(id);
        if (room.roster.size() == 0) ROOMS.remove(room.id);
        if (close) {
            PackSessions.remove(id, true);
            Wire.send(player, room.id, false, null, null, null);
        }
        return 1;
    }

    private static int cancel(ServerPlayerEntity player) {
        Room room = SEATED.get(player.getUuid());
        if (room != null && QUEUE.contains(player.getUuid())) {
            QUEUE.remove(player.getUuid());
            room.send(player, false);
            player.sendMessage(Text.translatable("shape_shifters_combat.queue.cancelled"));
            return 1;
        }
        boolean changed = room != null && room.cancel(player.getUuid());
        player.sendMessage(Text.translatable(changed ? "shape_shifters_combat.lobby.cancelled"
                : "shape_shifters_combat.lobby.no_ready"));
        return changed ? 1 : 0;
    }

    private static void tick(MinecraftServer server) {
        ACTIONS.clear();
        long now = server.getOverworld().getTime();
        if (QUEUE.size() > 0) {
            QUEUE.removeIf(id -> {
                ServerPlayerEntity player = server.getPlayerManager().getPlayer(id);
                Room room = SEATED.get(id);
                return player == null || player.isDisconnected() || !player.isAlive() || player.isSpectator()
                        || room == null || room.roster.mode != Mode.HALL || !room.admitted(player);
            });
            List<UUID> group = QUEUE.poll(now, MATCH_RANDOM);
            if (!group.isEmpty()) {
                Room match = new Room(server, Mode.PUBLIC, null);
                ROOMS.put(match.id, match);
                for (UUID id : group) {
                    ServerPlayerEntity player = server.getPlayerManager().getPlayer(id);
                    leave(player, false);
                    join(player, match);
                    PackSessions.offer(player, match);
                }
                match.startPublic();
            }
        }
        if (now % 20 == 0) {
            PackSessions.tick();
            NEXT_INVITE.values().removeIf(until -> until <= now);
            RETRY_AFTER.values().removeIf(until -> until <= now);
        }
        ROOMS.values().removeIf(room -> {
            if (!room.tick()) return false;
            // Keep the final standings visible. A new match gets a different room UUID.
            room.roster.ids().forEach(SEATED::remove);
            room.roster.ids().forEach(id -> {
                ServerPlayerEntity player = server.getPlayerManager().getPlayer(id);
                PackSessions.remove(id, player != null && !room.admitted(player));
            });
            return true;
        });
        long directoryRevision = -1;
        for (Room room : ROOMS.values()) {
            if (!room.waiting() || !room.roster.refreshDue(now)) continue;
            if (directoryRevision < 0) directoryRevision = Friends.get(server).refreshDirectory(server);
            room.refreshLobby(directoryRevision);
        }
    }

    private static void registerCommands() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> dispatcher.register(
                CommandManager.literal("combat")
                        .then(CommandManager.literal("check").requires(source -> source.hasPermissionLevel(2))
                                .executes(context -> CombatData.check(context.getSource())))
                        .then(CommandManager.literal("room").executes(context -> {
                            open(context.getSource().getPlayerOrThrow(), null);
                            return 1;
                        }))
                        .then(CommandManager.literal("start").executes(context -> start(context.getSource().getPlayerOrThrow(), null)))
                        .then(CommandManager.literal("cancel").executes(context -> cancel(context.getSource().getPlayerOrThrow())))
                        .then(CommandManager.literal("leave").executes(context -> leave(context.getSource().getPlayerOrThrow(), true)))
                        .then(CommandManager.literal("accept").then(CommandManager.argument("room", UuidArgumentType.uuid())
                                .executes(context -> answer(context.getSource().getPlayerOrThrow(),
                                        UuidArgumentType.getUuid(context, "room"), true))))
                        .then(CommandManager.literal("decline").then(CommandManager.argument("room", UuidArgumentType.uuid())
                                .executes(context -> answer(context.getSource().getPlayerOrThrow(),
                                        UuidArgumentType.getUuid(context, "room"), false))))
        ));
    }
}
