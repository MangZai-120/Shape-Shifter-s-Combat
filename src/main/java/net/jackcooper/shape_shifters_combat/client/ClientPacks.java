package net.jackcooper.shape_shifters_combat.client;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.jackcooper.shape_shifters_combat.PackWire;
import net.jackcooper.shape_shifters_combat.PackWire.Op;
import net.jackcooper.shape_shifters_combat.Wire;
import net.jackcooper.shape_shifters_combat.game.Catalog;
import net.jackcooper.shape_shifters_combat.game.PackFiles;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import org.slf4j.LoggerFactory;

/** Session-scoped consent. Files on disk never imply permission to activate them. */
final class ClientPacks {
    record Offer(String name, String source, String hash, int bytes, String mode) {}
    record Cached(String name, String source, String hash, int bytes) {}

    private static List<String> sources = List.of();
    private static List<Cached> downloads = List.of();
    private static ClientPlayNetworkHandler connection;
    private static UUID key, room;
    private static Offer offer;
    private static Catalog active;
    private static List<String> layers = List.of();
    private static Set<Integer> excluded = Set.of();
    private static boolean prompt, allowRooms, inGame, finished;
    private static boolean valid = true;
    private static int maxMiB, position, progress;
    private static String error = "";
    private static String damaged = "";
    private static byte[] outgoing, incoming;
    private static long deadline;
    private static int operation;

    private ClientPacks() {}

    static void register() {
        ClientPlayNetworking.registerGlobalReceiver(PackWire.CHANNEL, (client, handler, buf, reply) -> {
            PackWire.Packet packet;
            try {
                packet = PackWire.read(buf, false);
            } catch (RuntimeException malformed) {
                return;
            }
            client.execute(() -> {
                if (client.getNetworkHandler() == handler) receive(client, handler, packet);
            });
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            if (handler == connection) reset();
        }));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (busy() && Util.getMeasuringTimeMs() > deadline) fail(I18n.translate("shape_shifters_combat.sync.timeout"));
            if (finished && !(client.currentScreen instanceof TableScreen)) reset();
        });
    }

    static Offer offer() { return offer; }
    static boolean takePrompt() {
        boolean pending = prompt;
        prompt = false;
        return pending;
    }
    static boolean ready() { return valid && (offer == null || active != null); }
    static boolean busy() { return deadline > 0; }
    static int progress() { return progress; }
    static String error() { return error; }
    static boolean allowRooms() { return allowRooms; }
    static int maxMiB() { return maxMiB; }
    static List<String> serverLayers() { return layers; }
    static Set<Integer> excluded() { return excluded; }
    static List<String> sources() { return sources; }
    static List<Cached> downloads() { return downloads; }
    static boolean inUse(String hash) { return active != null && offer != null && offer.hash.equals(hash); }
    static boolean cached(String hash) {
        return !hash.equals(damaged) && downloads.stream().anyMatch(c -> c.hash.equals(hash));
    }
    static Catalog activeCatalog() { return active; }

    static void refreshFiles() {
        try {
            sources = PackStorage.sources();
            downloads = PackStorage.downloads();
        } catch (IOException e) {
            fail(e.getMessage());
        }
    }

    static void openFolder(boolean source) {
        try {
            Util.getOperatingSystem().open(PackStorage.folder(source).toFile());
        } catch (IOException e) {
            fail(e.getMessage());
        }
    }

    static void delete(String hash) {
        if (inUse(hash) || busy() || downloads.stream().noneMatch(c -> c.hash.equals(hash))) return;
        try {
            PackStorage.delete(hash);
            error = "";
            refreshFiles();
        } catch (IOException e) {
            fail(e.getMessage());
        }
    }

    static void upload(String name, boolean overlay, Set<Integer> omitted) {
        if (!allowRooms || busy() || key == null || !name.isEmpty() && !sources.contains(name)) return;
        start();
        if (name.isEmpty()) {
            send(PackWire.select(key, new PackWire.Selection("", overlay, 0, omitted)));
            return;
        }
        int attempt = operation;
        int limit = maxMiB * PackFiles.MIB;
        CompletableFuture.supplyAsync(() -> {
            try {
                Path file = PackStorage.folder(true).resolve(name);
                byte[] bytes = PackFiles.read(file, limit);
                // Catch an accidentally selected unrelated ZIP before it leaves this computer.
                // Overlay references are resolved against the selected layers on the server.
                PackFiles.checkUpload(bytes, name);
                return bytes;
            } catch (IOException | RuntimeException e) {
                throw new CompletionException(e);
            }
        }, Util.getMainWorkerExecutor()).whenCompleteAsync((bytes, failure) -> {
            if (attempt != operation) return;
            if (failure != null) {
                fail(failure.getCause() == null ? failure.toString() : failure.getCause().getMessage());
                return;
            }
            outgoing = bytes;
            send(PackWire.select(key, new PackWire.Selection(name, overlay, bytes.length, omitted)));
        }, MinecraftClient.getInstance());
    }

    static void useServer() {
        if (key == null || busy() || !allowRooms && (offer == null || offer.mode.equals("server"))) return;
        start();
        send(PackWire.start(key, Op.SERVER));
    }

    private static void send(PacketByteBuf packet) {
        if (connection != null && MinecraftClient.getInstance().getNetworkHandler() == connection) {
            ClientPlayNetworking.send(PackWire.CHANNEL, packet);
        }
    }

    static void accept() {
        if (offer == null || ready() || busy() || key == null) return;
        start();
        if (cached(offer.hash)) {
            load(null);
        } else {
            incoming = new byte[offer.bytes];
            send(PackWire.start(key, Op.GET).writeVarInt(0));
        }
    }

    static void decline() {
        if (busy() || key == null || ready()) return;
        prompt = false;
        send(PackWire.start(key, Op.REJECT));
    }

    private static void start() {
        operation++;
        error = "";
        progress = position = 0;
        deadline = Util.getMeasuringTimeMs() + 60000;
    }

    private static void stop() {
        operation++;
        outgoing = incoming = null;
        position = progress = 0;
        deadline = 0;
    }

    private static void reset() {
        stop();
        if (active != null) CombatModels.clear();
        connection = null;
        key = room = null;
        offer = null;
        active = null;
        prompt = inGame = finished = allowRooms = false;
        valid = true;
        error = "";
        layers = List.of();
        excluded = Set.of();
    }

    private static void fail(String reason) {
        stop();
        error = reason == null ? "Invalid pack" : reason;
        if (error.length() > 512) error = error.substring(0, 512);
        LoggerFactory.getLogger("shape_shifters_combat").warn("Battle pack error: {}", error);
    }

    private static void receive(MinecraftClient client, ClientPlayNetworkHandler handler, PackWire.Packet packet) {
        if (packet.op() == Op.OFFER) {
            var info = packet.offer();
            if (info.maxMiB() < 1 || info.maxMiB() > PackFiles.MAX_MIB || info.bytes() < 0
                    || info.bytes() > info.maxMiB() * PackFiles.MIB
                    || info.bytes() > 0 && !info.hash().matches("[0-9a-f]{64}")
                    || !Set.of("server", "independent", "overlay").contains(info.mode())) return;
            boolean carry = info.carry() && active != null && handler == connection && offer.hash.equals(info.hash())
                    && info.mode().equals("server") && offer.mode.equals("server");
            if (carry) stop();
            else reset();
            connection = handler;
            key = packet.key();
            room = info.room();
            layers = info.layers();
            excluded = info.excluded();
            maxMiB = info.maxMiB();
            allowRooms = info.allowRooms();
            valid = info.valid();
            if (!valid) {
                error = I18n.translate("shape_shifters_combat.sync.invalid");
                prompt = true;
                return;
            }
            if (info.bytes() > 0) {
                String source = info.host().isEmpty() ? I18n.translate("shape_shifters_combat.sync.server")
                        : I18n.translate("shape_shifters_combat.sync.host", info.host());
                var entry = client.getCurrentServerEntry();
                if (entry != null) source += " · " + entry.name;
                offer = new Offer(info.name(), source, info.hash(), info.bytes(), info.mode());
                prompt = !carry;
                if (prompt) refreshFiles();
                if (info.carry() && !carry) {
                    // A local reload can invalidate the old hall session during matchmaking.
                    // Reject under the new key as well so the server offers recovery on reopen.
                    inGame = true;
                    send(PackWire.start(key, Op.REJECT));
                    confirmReturn(client);
                }
            }
            return;
        }
        if (handler != connection || !packet.key().equals(key)) return;
        switch (packet.op()) {
            case CLEAR -> reset();
            case ERROR -> fail(packet.text());
            case REOPEN -> confirmReturn(client);
            case NEXT -> {
                if (!busy() || outgoing == null || packet.offset() != position || position >= outgoing.length) return;
                send(PackWire.chunk(key, Op.UPLOAD, position, outgoing));
                position = Math.min(position + PackWire.CHUNK, outgoing.length);
                advance(outgoing.length);
                if (position == outgoing.length) outgoing = null;
            }
            case DOWNLOAD -> {
                if (incoming == null || !busy() || packet.offset() != position
                        || packet.data().length != Math.min(PackWire.CHUNK, incoming.length - position)) return;
                System.arraycopy(packet.data(), 0, incoming, position, packet.data().length);
                position += packet.data().length;
                advance(incoming.length);
                if (position == incoming.length) {
                    byte[] bytes = incoming;
                    incoming = null;
                    load(bytes);
                } else send(PackWire.start(key, Op.GET).writeVarInt(position));
            }
            default -> { }
        }
    }

    private static void confirmReturn(MinecraftClient client) {
        if (offer == null || ready() || busy()) return;
        UUID shown = key;
        client.setScreen(new ConfirmScreen(yes -> {
            client.setScreen(null);
            if (shown.equals(key)) {
                if (yes) accept();
                else decline();
            }
        }, Text.translatable("shape_shifters_combat.packs.sync"),
                Text.literal(offer.name + " · " + offer.source + " · " + offer.bytes + " B\n"
                        + offer.hash + "\n" + I18n.translate(cached(offer.hash)
                        ? "shape_shifters_combat.packs.cached" : "shape_shifters_combat.packs.ask"))));
    }

    private static void advance(int total) {
        progress = position * 100 / total;
        deadline = Util.getMeasuringTimeMs() + 60000;
    }

    private static void load(byte[] download) {
        Offer accepted = offer;
        int attempt = operation;
        progress = 100;
        CompletableFuture.supplyAsync(() -> {
            try {
                byte[] bytes = download == null ? PackStorage.readLocal(accepted) : download;
                if (!PackFiles.digest(bytes).equals(accepted.hash)) throw new IOException("Pack SHA-256 mismatch");
                var prepared = PackFiles.prepare(bytes);
                if (download != null) PackStorage.save(accepted, bytes);
                return prepared;
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        }, Util.getMainWorkerExecutor()).whenCompleteAsync((prepared, failure) -> {
            if (operation != attempt || offer != accepted || connection != MinecraftClient.getInstance().getNetworkHandler()) return;
            if (failure != null) {
                if (download == null) damaged = accepted.hash;
                fail(failure.getCause() == null ? failure.toString() : failure.getCause().getMessage());
                if (inGame) notifyLost();
                return;
            }
            try {
                CombatModels.activate(prepared.files().catalog(), prepared.models());
                active = prepared.files().catalog();
                damaged = "";
                stop();
                refreshFiles();
                send(PackWire.start(key, Op.ACCEPT).writeString(accepted.hash, 64));
            } catch (RuntimeException error) {
                fail(error.getMessage());
                if (inGame) notifyLost();
            }
        }, MinecraftClient.getInstance());
    }

    static void reload() {
        if (active == null) {
            CombatModels.clear();
            return;
        }
        try {
            var reloaded = PackFiles.prepare(PackStorage.readLocal(offer));
            CombatModels.activate(active, reloaded.models());
        } catch (IOException | RuntimeException cause) {
            damaged = offer.hash;
            lost(cause.getMessage());
        }
    }

    static void lost(String reason) {
        active = null;
        CombatModels.clear();
        fail(reason);
        refreshFiles();
        send(PackWire.start(key, Op.REJECT));
        notifyLost();
        prompt = !inGame;
    }

    private static void notifyLost() {
        var client = MinecraftClient.getInstance();
        if (inGame && client.currentScreen instanceof TableScreen) client.setScreen(null);
        if (client.player != null) client.player.sendMessage(Text.translatable("shape_shifters_combat.sync.lost", error));
    }

    static boolean state(Wire.State state) {
        if (!state.room().equals(room)) return true;
        if (state.game() != null) {
            if (!ready()) return false;
            inGame = true;
            finished = state.game().phase() == Wire.Phase.END;
        }
        return true;
    }
}
