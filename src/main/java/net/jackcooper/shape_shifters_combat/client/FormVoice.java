package net.jackcooper.shape_shifters_combat.client;

import java.util.HashMap;
import java.util.Map;
import net.jackcooper.shape_shifters_combat.game.Form;
import net.minecraft.client.MinecraftClient;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Identifier;
import org.slf4j.LoggerFactory;

/** Check the sound manager, since resource-pack-only events need no Java registration. */
final class FormVoice {
    private static final Map<Identifier, SoundEvent> voices = new HashMap<>();

    private FormVoice() {}

    static void clear() { voices.clear(); }

    static SoundEvent call(Form form) {
        return voices.computeIfAbsent(form.style.voice(), id -> {
            if (MinecraftClient.getInstance().getSoundManager().get(id) != null) return SoundEvent.of(id);
            LoggerFactory.getLogger("shape_shifters_combat").warn("Missing form voice {}, using dolphin", id);
            return SoundEvents.ENTITY_DOLPHIN_PLAY;
        });
    }

    static float pitch(Form form) { return form.style.pitch(); }
}
