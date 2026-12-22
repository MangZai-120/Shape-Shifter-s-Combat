package net.jackcooper.shape_shifters_combat.server;

import java.util.HashMap;
import java.util.Map;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.jackcooper.shape_shifters_combat.game.Catalog;
import net.minecraft.server.MinecraftServer;
import net.minecraft.text.Text;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Publish only complete editions, after vanilla has committed its resource reload. */
public final class CombatData {
    private static final Logger LOG = LoggerFactory.getLogger("shape_shifters_combat");
    private static final Map<MinecraftServer, Catalog> editions = new HashMap<>();

    private CombatData() {}

    public static void register() {
        ServerLifecycleEvents.SERVER_STARTED.register(CombatData::reload);
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, manager, success) -> {
            if (success) reload(server);
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(editions::remove);
    }

    static Catalog forServer(MinecraftServer server) {
        return editions.getOrDefault(server, Catalog.bundled());
    }

    private static void reload(MinecraftServer server) {
        try {
            Catalog next = Catalog.load(server.getResourceManager());
            editions.put(server, next);
            LOG.info("Loaded combat definitions for new matches: {} forms, {} cards, {} bonds",
                    next.forms.size(), next.cards.size(), next.bonds.size());
        } catch (RuntimeException error) {
            LOG.error("Rejected combat data, retaining the last valid edition: {}", error.getMessage(), error);
            for (var player : server.getPlayerManager().getPlayerList()) {
                if (player.hasPermissionLevel(2)) player.sendMessage(
                        Text.translatable("shape_shifters_combat.reload_error", error.getMessage()), false);
            }
        }
    }
}
