package net.jackcooper.shape_shifters_combat.client;

import com.google.gson.Gson;
import java.util.List;
import java.util.UUID;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener;
import net.jackcooper.shape_shifters_combat.ShapeShiftersCombat;
import net.jackcooper.shape_shifters_combat.Wire;
import net.jackcooper.shape_shifters_combat.Wire.Phase;
import net.jackcooper.shape_shifters_combat.Wire.Seat;
import net.jackcooper.shape_shifters_combat.Wire.View;
import net.jackcooper.shape_shifters_combat.game.Catalog;
import net.jackcooper.shape_shifters_combat.master.MasterRenderer;
import net.minecraft.client.MinecraftClient;
import net.minecraft.resource.ResourceManager;
import net.minecraft.resource.ResourceType;
import net.minecraft.util.Identifier;

public final class ShapeShiftersCombatClient implements ClientModInitializer {
    private Catalog catalog;
    private Gson decoder;
    private UUID countdownRoom;
    private int countdownRound, lastSecond;

    // Room updates also arrive on purchases and when reopening the board. Remind an
    // unready player only once per second, even if the table is temporarily hidden.
    private void countdown(Wire.State state) {
        View view = state.game();
        if (view == null || view.phase() != Phase.PLAN || view.seconds() < 1 || view.seconds() > 5) return;
        Seat self = view.seats().get(view.me());
        if (self.rank() != 0 || self.ready()) return;
        if (state.room().equals(countdownRoom) && view.round() == countdownRound && view.seconds() >= lastSecond) return;
        countdownRoom = state.room();
        countdownRound = view.round();
        lastSecond = view.seconds();
        BattleAudio.countdown(lastSecond);
    }

    @Override
    public void onInitializeClient() {
        ClientPacks.register();
        MasterRenderer.register();
        CombatModels.register();
        WorldFormVoices.load();
        ResourceManagerHelper.get(ResourceType.CLIENT_RESOURCES).registerReloadListener(new SimpleSynchronousResourceReloadListener() {
            @Override public Identifier getFabricId() { return new Identifier(ShapeShiftersCombat.MOD_ID, "form_models"); }
            @Override public void reload(ResourceManager manager) {
                ClientPacks.reload();
                Garden.clear();
                if (MinecraftClient.getInstance().currentScreen instanceof TableScreen table) table.reloadPanels();
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(Wire.STATE, (client, handler, buf, reply) -> {
            String initial = buf.readBoolean() ? buf.readString(Catalog.MAX_CHARS) : null;
            String json = buf.readString(131072);
            client.execute(() -> {
                if (client.getNetworkHandler() != handler || client.player == null) return;
                // Decode in packet order on the game thread, including on an integrated server.
                Catalog active = ClientPacks.activeCatalog();
                if (active != null && initial != null && !active.encoded.equals(initial)) {
                    ClientPacks.lost("Catalog differs from the approved battle pack");
                    return;
                }
                if (active != null && active != catalog) {
                    catalog = active;
                    decoder = Wire.decoder(active);
                } else if (initial != null && (catalog == null || !catalog.encoded.equals(initial))) {
                    catalog = Catalog.decode(initial);
                    decoder = Wire.decoder(catalog);
                    CombatModels.clear();
                }
                if (decoder == null) return;
                Wire.State state = decoder.fromJson(json, Wire.State.class);
                if (!ClientPacks.state(state)) return;
                if (client.currentScreen instanceof TableScreen table && table.room.equals(state.room())) {
                    if (state.game() == null && state.lobby() == null) table.close();
                    else table.update(state, catalog);
                } else if (state.open() && (state.lobby() != null || state.game() != null)) {
                    client.setScreen(new TableScreen(state, catalog));
                }
                countdown(state);
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(Wire.PROMOTIONS, (client, handler, buf, reply) -> {
            UUID room = buf.readUuid();
            String json = buf.readString(131072);
            client.execute(() -> {
                if (client.getNetworkHandler() == handler && ClientPacks.ready() && client.currentScreen instanceof TableScreen table
                        && table.room.equals(room)) table.promote(List.of(decoder.fromJson(json, Wire.Promotion[].class)));
            });
        });
    }
}
