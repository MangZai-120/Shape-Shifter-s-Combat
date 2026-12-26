package net.jackcooper.shape_shifters_combat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.Identifier;

/** One request authorizes at most one bounded chunk. No file bytes are included in an offer. */
public final class PackWire {
    public static final Identifier CHANNEL = new Identifier(ShapeShiftersCombat.MOD_ID, "packs_v1");
    public static final int CHUNK = 24 * 1024;

    private PackWire() {}

    public enum Op { OFFER, CLEAR, ERROR, REOPEN, DOWNLOAD, NEXT, GET, ACCEPT, REJECT, SERVER, SELECT, UPLOAD }

    public record Offer(UUID room, String name, String host, String hash, int bytes, String mode,
                        boolean carry, boolean valid, boolean allowRooms, int maxMiB, List<String> layers, Set<Integer> excluded) {}
    public record Selection(String name, boolean overlay, int bytes, Set<Integer> excluded) {}
    public record Packet(UUID key, Op op, Offer offer, Selection selection, int offset, byte[] data, String text) {}

    public static PacketByteBuf start(UUID key, Op op) {
        var out = PacketByteBufs.create();
        out.writeUuid(key).writeEnumConstant(op);
        return out;
    }

    public static PacketByteBuf offer(UUID key, Offer info) {
        var out = start(key, Op.OFFER);
        out.writeUuid(info.room).writeString(info.name, 180).writeString(info.host, 64).writeString(info.hash, 64);
        out.writeVarInt(info.bytes).writeString(info.mode, 16).writeBoolean(info.carry)
                .writeBoolean(info.valid).writeBoolean(info.allowRooms);
        out.writeVarInt(info.maxMiB).writeVarInt(info.layers.size());
        for (String layer : info.layers) out.writeString(layer, 180);
        indices(out, info.excluded);
        return out;
    }

    public static PacketByteBuf select(UUID key, Selection choice) {
        var out = start(key, Op.SELECT);
        out.writeString(choice.name, 180).writeBoolean(choice.overlay);
        out.writeVarInt(choice.bytes);
        indices(out, choice.excluded);
        return out;
    }

    public static PacketByteBuf chunk(UUID key, Op op, int offset, byte[] bytes) {
        var out = start(key, op);
        int size = Math.min(bytes.length - offset, CHUNK);
        out.writeVarInt(offset).writeVarInt(size).writeBytes(bytes, offset, size);
        return out;
    }

    private static void indices(PacketByteBuf out, Set<Integer> ids) {
        out.writeVarInt(ids.size());
        for (int id : ids) out.writeVarInt(id);
    }

    private static int count(PacketByteBuf buf) {
        int n = buf.readVarInt();
        if (n < 0 || n > 128) throw new IllegalArgumentException("Invalid pack count");
        return n;
    }

    private static Set<Integer> indices(PacketByteBuf in) {
        int n = count(in);
        Set<Integer> result = new HashSet<>();
        for (int i = 0; i < n; i++) {
            int index = in.readVarInt();
            if (index < 0 || index >= 128 || !result.add(index)) throw new IllegalArgumentException("Invalid layer");
        }
        return Set.copyOf(result);
    }

    public static Packet read(PacketByteBuf in, boolean fromClient) {
        UUID key = in.readUuid();
        Op op = in.readEnumConstant(Op.class);
        boolean inbound = switch (op) {
            case GET, ACCEPT, REJECT, SERVER, SELECT, UPLOAD -> true;
            default -> false;
        };
        if (fromClient != inbound) throw new IllegalArgumentException("Wrong pack direction");
        int offset = 0;
        Offer info = null;
        Selection selection = null;
        byte[] bytes = null;
        String text = null;
        switch (op) {
            case OFFER -> {
                UUID room = in.readUuid();
                String name = in.readString(180), host = in.readString(64), hash = in.readString(64);
                int size = in.readVarInt();
                String mode = in.readString(16);
                boolean carry = in.readBoolean(), valid = in.readBoolean(), allowRooms = in.readBoolean();
                int limit = in.readVarInt();
                int n = count(in);
                var layers = new ArrayList<String>(n);
                for (int i = 0; i < n; i++) layers.add(in.readString(180));
                info = new Offer(room, name, host, hash, size, mode, carry, valid, allowRooms, limit, List.copyOf(layers), indices(in));
            }
            case SELECT -> selection = new Selection(in.readString(180), in.readBoolean(), in.readVarInt(), indices(in));
            case GET, NEXT -> offset = in.readVarInt();
            case UPLOAD, DOWNLOAD -> {
                offset = in.readVarInt();
                int size = in.readVarInt();
                if (size < 1 || size > CHUNK || size != in.readableBytes()) throw new IllegalArgumentException("Bad pack chunk");
                bytes = new byte[size];
                in.readBytes(bytes);
            }
            case ACCEPT -> text = in.readString(64);
            case ERROR -> text = in.readString(512);
            case REJECT, CLEAR, SERVER, REOPEN -> { }
        }
        if (offset < 0 || in.isReadable()) throw new IllegalArgumentException("Invalid pack data");
        return new Packet(key, op, info, selection, offset, bytes, text);
    }
}
