package net.jackcooper.shape_shifters_combat;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonSerializer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.jackcooper.shape_shifters_combat.game.Card;
import net.jackcooper.shape_shifters_combat.game.Form;
import net.jackcooper.shape_shifters_combat.game.Piece;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

public final class Wire {
    public static final Identifier ACTION = new Identifier(ShapeShiftersCombat.MOD_ID, "command_v1");
    public static final Identifier STATE = new Identifier(ShapeShiftersCombat.MOD_ID, "state_v1");
    public static final Identifier PROMOTIONS = new Identifier(ShapeShiftersCombat.MOD_ID, "promotions_v1");
    // Keep translatable components intact until each viewer resolves them in their own language.
    private static final Gson JSON = new GsonBuilder()
            .registerTypeAdapter(Text.class, (JsonSerializer<Text>) (text, type, context) -> Text.Serializer.toJsonTree(text))
            .registerTypeAdapter(Text.class, (JsonDeserializer<Text>) (json, type, context) -> Text.Serializer.fromJson(json))
            .create();

    public record Command(UUID room, String action, int a, int b, String target) {}
    public enum GuestStatus {
        SEATED, BUSY, INVITED, AVAILABLE, OFFLINE;

        public final String translationKey = "shape_shifters_combat.status." + name().toLowerCase(Locale.ROOT);
    }
    public record Guest(String name, GuestStatus status, String relation, UUID uuid) {}
    public record Directory(int tab, String search, int page, int pages, int friends, int requests, List<Guest> guests) {}
    public record Lobby(String host, List<String> members, Directory directory, int seconds, boolean master, Text notice) {}
    public record Seat(String name, boolean bot, int hp, int level, int rank, boolean ready) {}
    // Cast cells are captured at resolution time and mirrored for the other player.
    public record Unit(int id, boolean enemy, Piece piece, int cell, int hp, int max, int aim, boolean skill, int stun,
                       int ringTicks, int burnTicks, boolean healing, int charge, int goal, List<Integer> trajectory,
                       int recovered, int tauntTicks, int taunterId, int shield, int markedTicks, int bindLockTicks) {}
    public enum Phase { PLAN, FIGHT, RESULT, END }
    public record View(Phase phase, int round, int seconds, int me, int opponent, boolean echo, int coins,
                       int xp, boolean lock, Form[] shop, Piece[] slots, List<Seat> seats, List<Unit> units, Text notice,
                       List<Card> offers, List<Card> cards, int freeRolls, int[] shopHints, int saleBonus, int nextBoard) {}
    public record State(UUID room, boolean open, Lobby lobby, View game) {}
    public record Promotion(int seat, Piece piece, int slot) {}

    // A promotion is a one-shot event. Do not replay it on reconnect or resend it in each combat snapshot.
    public static void sendPromotions(ServerPlayerEntity player, UUID room, int viewer, List<Promotion> events) {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeUuid(room).writeVarInt(events.size());
        for (Promotion event : events) {
            buf.writeByte(event.seat);
            buf.writeEnumConstant(event.piece.form());
            buf.writeByte(event.piece.stars());
            // Other players see the promoted form, never its location in the hidden lineup.
            buf.writeByte(event.seat == viewer ? event.slot : -1);
        }
        ServerPlayNetworking.send(player, PROMOTIONS, buf);
    }

    public static List<Promotion> readPromotions(PacketByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > buf.readableBytes() / 4) throw new IllegalArgumentException("Invalid promotion count");
        List<Promotion> events = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int seat = buf.readUnsignedByte();
            Form form = buf.readEnumConstant(Form.class);
            int stars = buf.readUnsignedByte();
            int slot = buf.readByte();
            if (seat < 8 && !form.summon() && (stars == 2 || stars == 3))
                events.add(new Promotion(seat, new Piece(form, stars), slot));
        }
        return events;
    }

    public static Command read(PacketByteBuf buf) {
        Command cmd = new Command(buf.readUuid(), buf.readString(16), buf.readVarInt(), buf.readVarInt(), buf.readString(36));
        if (buf.isReadable()) throw new IllegalArgumentException("Trailing data in shape_shifters_combat command");
        return cmd;
    }

    public static PacketByteBuf write(Command cmd) {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeUuid(cmd.room).writeString(cmd.action).writeVarInt(cmd.a).writeVarInt(cmd.b).writeString(cmd.target);
        return buf;
    }

    public static State decode(PacketByteBuf buf) {
        return JSON.fromJson(buf.readString(131072), State.class);
    }

    public static void send(ServerPlayerEntity player, UUID room, boolean open, Lobby lobby, View game) {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(JSON.toJson(new State(room, open, lobby, game)), 131072);
        ServerPlayNetworking.send(player, STATE, buf);
    }

    private Wire() {}
}
