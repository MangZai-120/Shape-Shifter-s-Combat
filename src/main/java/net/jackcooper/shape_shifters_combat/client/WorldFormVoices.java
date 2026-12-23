package net.jackcooper.shape_shifters_combat.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.sound.SoundInstance;
import net.minecraft.sound.SoundCategory;
import net.minecraft.util.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** SSC player forms and board pieces are independent rosters. */
public final class WorldFormVoices {
    private static final Logger LOG = LoggerFactory.getLogger("shape_shifters_combat");
    private static final Set<Identifier> calls = new HashSet<>();

    private WorldFormVoices() {}

    // Read the installed powers once. A player can use a new form before it has a chess piece.
    static void load() {
        for (String mod : new String[]{"shape-shifter-curse", "ssc_addon"}) {
            FabricLoader.getInstance().getModContainer(mod)
                    .flatMap(container -> container.findPath("data/" + mod + "/powers"))
                    .ifPresent(WorldFormVoices::readPowers);
        }
    }

    private static void readPowers(Path root) {
        try (var paths = Files.walk(root)) {
            paths.filter(path -> {
                String name = path.getFileName().toString();
                return name.endsWith("_sound.json") || name.endsWith("_sound_key.json")
                        || name.endsWith("_sound_hurt.json") || name.endsWith("_voice.json");
            }).forEach(path -> {
                try (var reader = Files.newBufferedReader(path)) {
                    collect(JsonParser.parseReader(reader));
                } catch (IOException | RuntimeException error) {
                    LOG.warn("Could not read form sounds from {}", path, error);
                }
            });
        } catch (IOException | UncheckedIOException error) {
            LOG.warn("Could not list form powers in {}", root, error);
        }
    }

    // Combined powers can nest play_sound actions inside conditions and alternative branches.
    private static void collect(JsonElement element) {
        if (element.isJsonArray()) {
            element.getAsJsonArray().forEach(WorldFormVoices::collect);
        } else if (element.isJsonObject()) {
            var object = element.getAsJsonObject();
            if (object.has("sound") && object.has("type") && object.get("type").getAsString().endsWith(":play_sound")) {
                Identifier id = Identifier.tryParse(object.get("sound").getAsString());
                if (id != null) calls.add(id);
            }
            object.entrySet().forEach(entry -> collect(entry.getValue()));
        }
    }

    private static boolean isPlayerCall(SoundInstance sound) {
        // BattleAudio uses listener-relative sounds, even for an identical event ID.
        return sound.getCategory() == SoundCategory.PLAYERS && !sound.isRelative() && calls.contains(sound.getId());
    }

    public static boolean suppress(SoundInstance sound) {
        return isPlayerCall(sound) && MinecraftClient.getInstance().currentScreen instanceof TableScreen table
                && table.showingPanels();
    }

    static void stopPlaying() {
        var manager = MinecraftClient.getInstance().getSoundManager();
        for (SoundInstance sound : manager.soundSystem.sources.keySet()) {
            if (isPlayerCall(sound)) manager.stop(sound);
        }
    }
}
