package net.jackcooper.shape_shifters_combat.server;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.text.Text;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Publish only complete editions, after vanilla has committed its resource reload. */
public final class CombatData {
    private static final Logger LOG = LoggerFactory.getLogger("shape_shifters_combat");
    private static final Map<MinecraftServer, PackStack> editions = new HashMap<>();

    private CombatData() {}

    public static void register() {
        ServerLifecycleEvents.SERVER_STARTED.register(CombatData::reload);
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, manager, success) -> {
            if (success) reload(server);
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(editions::remove);
    }

    static PackStack forServer(MinecraftServer server) {
        return editions.get(server);
    }

    static int check(ServerCommandSource source) {
        try {
            var candidate = PackStack.load(source.getServer());
            var book = candidate.server.catalog();
            source.sendFeedback(() -> Text.literal("Shape Shifter's Combat · " + book.forms.size() + " forms, "
                    + book.cards.size() + " cards, " + book.bonds.size() + " bonds · "
                    + candidate.server.zip().length + " B · " + candidate.names), false);
            return 1;
        } catch (IOException | RuntimeException invalid) {
            source.sendError(Text.literal("Shape Shifter's Combat — " + invalid.getMessage()));
            return 0;
        }
    }

    private static void reload(MinecraftServer server) {
        PackStack stack;
        try {
            stack = PackStack.load(server);
        } catch (IOException | RuntimeException error) {
            editions.computeIfAbsent(server, unused -> new PackStack(error.toString()));
            LOG.error("Rejected combat data, retaining the last valid edition: {}", error.getMessage(), error);
            for (var player : server.getPlayerManager().getPlayerList()) {
                if (player.hasPermissionLevel(2)) player.sendMessage(
                        Text.translatable("shape_shifters_combat.reload_error", error.getMessage()), false);
            }
            return;
        }
        var next = stack.server.catalog();
        editions.put(server, stack);
        LOG.info("Loaded combat definitions for new matches: {} forms, {} cards, {} bonds",
                next.forms.size(), next.cards.size(), next.bonds.size());
        Duels.reloadWaitingRooms(server);
    }
}
