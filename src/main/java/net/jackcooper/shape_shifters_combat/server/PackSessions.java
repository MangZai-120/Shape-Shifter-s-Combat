package net.jackcooper.shape_shifters_combat.server;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.jackcooper.shape_shifters_combat.PackWire;
import net.jackcooper.shape_shifters_combat.PackWire.Op;
import net.jackcooper.shape_shifters_combat.Wire.Mode;
import net.jackcooper.shape_shifters_combat.game.PackFiles;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Util;

/** Admission is per live connection, room and immutable edition. A delivery is not an acknowledgement. */
final class PackSessions {
    private static final Map<UUID, PackSessions> sessions = new HashMap<>();
    private static final int MAX_IN_FLIGHT = 32 * PackFiles.MIB;
    private final ServerPlayNetworkHandler handler;
    private final Room room;
    private final PackStack.Selection pack;
    private final UUID key = UUID.randomUUID();
    private boolean ready, validating;
    private int sent, received;
    private byte[] upload;
    private PackWire.Selection choice;
    private long deadline, nextChange;

    private PackSessions(ServerPlayerEntity player, Room room) {
        handler = player.networkHandler;
        this.room = room;
        pack = room.content();
        ready = !pack.bundledTransfer();
    }

    static void register() {
        ServerPlayNetworking.registerGlobalReceiver(PackWire.CHANNEL, (server, player, handler, buf, response) -> {
            PackWire.Packet packet;
            try {
                packet = PackWire.read(buf, true);
            } catch (RuntimeException malformed) {
                return;
            }
            server.execute(() -> {
                PackSessions session = sessions.get(player.getUuid());
                if (session != null && session.handler == handler && session.key.equals(packet.key())
                        && handler.isConnectionOpen() && server.getPlayerManager().getPlayer(player.getUuid()) == player
                        && session.pack == session.room.content()) session.receive(player, packet);
            });
        });
    }

    static void clear() { sessions.clear(); }

    static void remove(UUID id, boolean notify) {
        PackSessions session = sessions.remove(id);
        if (notify && session != null && session.handler.isConnectionOpen()) session.send(PackWire.start(session.key, Op.CLEAR));
    }

    static void tick() {
        long now = Util.getMeasuringTimeMs();
        for (var session : sessions.values()) {
            if (session.upload != null && !session.validating && now > session.deadline) {
                session.resetUpload();
                session.error("Upload timed out");
            }
        }
    }

    static void offer(ServerPlayerEntity player, Room room) {
        UUID id = player.getUuid();
        var old = sessions.get(id);
        if (old != null && old.handler == player.networkHandler && old.room == room && old.pack == room.content()) return;
        if (!ServerPlayNetworking.canSend(player, PackWire.CHANNEL)) {
            sessions.remove(id);
            return;
        }
        var session = new PackSessions(player, room);
        sessions.put(id, session);
        var pack = session.pack;
        // Public matchmaking moves an already admitted player from the hall into a new room in one tick.
        boolean carry = old != null && old.handler == session.handler && old.ready && old.pack == pack
                && old.room.roster.mode == Mode.HALL && room.roster.mode == Mode.PUBLIC;
        if (carry) session.ready = true;
        PackStack stack = CombatData.forServer(player.getServer());
        boolean configurable = stack.policy.allowRoomPacks() && room.roster.privateRoom();
        String source = pack.mode().equals("server") ? "" : room.packOwner();
        session.send(PackWire.offer(session.key, new PackWire.Offer(room.id, pack.name(), source, pack.hash(),
                pack.zip().length, pack.mode(), carry, stack.error.isEmpty(), configurable, stack.policy.maxMiB(),
                stack.names, pack.excluded())));
    }

    static boolean ready(ServerPlayerEntity player, Room room) {
        var pack = room.content();
        if (!pack.requiresClient()) return true;
        var session = sessions.get(player.getUuid());
        return session != null && session.handler == player.networkHandler && session.room == room
                && session.pack == pack && session.ready;
    }

    static boolean changing(UUID owner) {
        var session = sessions.get(owner);
        return session != null && session.choice != null;
    }

    static void reopen(ServerPlayerEntity player) {
        var session = sessions.get(player.getUuid());
        if (session != null) session.send(PackWire.start(session.key, Op.REOPEN));
        else player.sendMessage(Text.literal("Shape Shifter's Combat — update the mod to use this pack."));
    }

    static Text issue(ServerPlayerEntity player) {
        return !ServerPlayNetworking.canSend(player, PackWire.CHANNEL)
                ? Text.literal("请更新幻形者大战 / Update Shape Shifter's Combat")
                : Text.translatable("shape_shifters_combat.sync.required");
    }

    private void send(PacketByteBuf buf) {
        ServerPlayNetworking.send(handler.player, PackWire.CHANNEL, buf);
    }

    private void error(String message) {
        String text = message == null ? "Invalid pack" : message;
        send(PackWire.start(key, Op.ERROR).writeString(text.substring(0, Math.min(text.length(), 500)), 512));
    }

    private void receive(ServerPlayerEntity player, PackWire.Packet packet) {
        switch (packet.op()) {
            case GET -> {
                if (!pack.bundledTransfer() || packet.offset() != sent && packet.offset() != 0
                        || packet.offset() >= pack.zip().length) return;
                sent = Math.min(packet.offset() + PackWire.CHUNK, pack.zip().length);
                send(PackWire.chunk(key, Op.DOWNLOAD, packet.offset(), pack.zip()));
            }
            case ACCEPT -> {
                if (!pack.bundledTransfer() || ready || !pack.hash().equals(packet.text())) return;
                ready = true;
                room.send(player, !room.waiting());
            }
            case REJECT -> {
                if (!pack.bundledTransfer()) return;
                sent = 0;
                boolean changed = ready;
                ready = false;
                Duels.QUEUE.remove(player.getUuid());
                if (changed && room.waiting() && !room.cancel(player.getUuid())) room.send(player, false);
            }
            case SERVER, SELECT -> change(player, packet);
            case UPLOAD -> {
                if (upload == null || validating || !room.canChoose(player) || packet.offset() != received
                        || packet.data().length != Math.min(PackWire.CHUNK, upload.length - received)) return;
                System.arraycopy(packet.data(), 0, upload, received, packet.data().length);
                received += packet.data().length;
                if (received < upload.length) next();
                else resolve(player);
            }
            default -> { }
        }
    }

    private void change(ServerPlayerEntity player, PackWire.Packet packet) {
        var policy = CombatData.forServer(player.getServer()).policy;
        long now = Util.getMeasuringTimeMs();
        if (!room.canChoose(player) || (!policy.allowRoomPacks() && packet.op() != Op.SERVER) || validating || now < nextChange) {
            error("Pack selection unavailable");
            return;
        }
        nextChange = now + 750;
        resetUpload();
        if (packet.op() == Op.SERVER) {
            room.choose(null, "");
            return;
        }
        var requested = packet.selection();
        int size = requested.bytes();
        if (size < 0 || size > policy.limit() || !requested.overlay() && (size == 0 || !requested.excluded().isEmpty())
                || size > 0 && (requested.name().isBlank() || requested.name().codePoints().anyMatch(Character::isISOControl))) {
            error("Invalid board pack or size");
            return;
        }
        long total = size;
        int transfers = 0;
        for (var current : sessions.values()) {
            if (current.choice != null) transfers++;
            if (current.upload != null) total += current.upload.length;
        }
        if (transfers >= 4 || total > MAX_IN_FLIGHT) {
            error("Server is processing other board packs");
            return;
        }
        choice = requested;
        if (size == 0) resolve(player);
        else {
            upload = new byte[size];
            next();
        }
    }

    private void next() {
        deadline = Util.getMeasuringTimeMs() + 30000;
        send(PackWire.start(key, Op.NEXT).writeVarInt(received));
    }

    private void resolve(ServerPlayerEntity player) {
        var server = player.getServer();
        PackStack stack = CombatData.forServer(server);
        byte[] bytes = upload;
        var request = choice;
        validating = true;
        String name = bytes == null ? stack.label(request.excluded()) : request.name();
        CompletableFuture.supplyAsync(() -> {
            try {
                return stack.resolve(request.overlay() ? "overlay" : "independent", request.excluded(), name, bytes);
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        }, Util.getMainWorkerExecutor()).whenCompleteAsync((selection, failure) -> {
            resetUpload();
            if (sessions.get(player.getUuid()) != this || !handler.isConnectionOpen()) return;
            if (!room.canChoose(player) || CombatData.forServer(server) != stack) {
                error("Room or server packs changed");
            } else if (failure != null) {
                error(failure.getCause() == null ? failure.getMessage() : failure.getCause().getMessage());
            } else {
                room.choose(selection, player.getGameProfile().getName());
            }
        }, server);
    }

    private void resetUpload() {
        validating = false;
        received = 0;
        upload = null;
        choice = null;
    }
}
