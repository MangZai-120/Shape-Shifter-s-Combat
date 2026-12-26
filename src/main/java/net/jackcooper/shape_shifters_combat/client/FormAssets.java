package net.jackcooper.shape_shifters_combat.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.Reader;
import java.util.HashMap;
import java.util.Map;
import net.jackcooper.shape_shifters_combat.game.Form;
import net.jackcooper.shape_shifters_combat.game.Style;
import net.minecraft.resource.ResourceManager;
import net.minecraft.util.Identifier;
import net.minecraft.util.JsonHelper;

/** Resource-pack aware bindings for the live SSC form models and their animation controllers. */
record FormAssets(Identifier model, Identifier texture, Map<String, String> extraParts,
                  Identifier idle, Identifier walk, Identifier attack, Identifier cast,
                  Identifier glow, Identifier overlay, Identifier emissiveOverlay,
                  Identifier animations, JsonObject animationConfig) {
    private static final String SSC = "shape-shifter-curse";
    private static final String ADDON = "ssc_addon";

    static FormAssets custom(Style style, Map<Identifier, Identifier> textures) {
        return new FormAssets(style.model(), textures.get(style.texture()), Map.of(), null, null, null, null,
                style.glow() == null ? null : textures.get(style.glow()), null, null, style.animations(), new JsonObject());
    }

    static FormAssets load(ResourceManager resources, Form form) {
        Identifier config = form.style.model();
        try (Reader reader = resources.getResourceOrThrow(config).getReader()) {
            JsonObject file = JsonParser.parseReader(reader).getAsJsonObject();
            JsonObject rig = JsonHelper.getObject(file, "animation_system_config", new JsonObject());
            Map<String, String> extra = new HashMap<>();
            JsonHelper.getObject(rig, "extra_parts_map", new JsonObject()).entrySet()
                    .forEach(entry -> extra.put(entry.getKey(), entry.getValue().getAsString()));
            Motions motion = Motions.valueOf(form.style.motion().name());
            var style = form.style;
            return new FormAssets(new Identifier(JsonHelper.getString(file, "model")),
                    style.texture() != null ? style.texture() : new Identifier(JsonHelper.getString(file, "texture")), Map.copyOf(extra),
                    style.idle() != null ? style.idle() : motion.idle,
                    style.walk() != null ? style.walk() : motion.walk,
                    style.attack() != null ? style.attack() : motion.attack,
                    style.cast() != null ? style.cast() : motion.cast,
                    motion == Motions.BLOCKBENCH ? null : optional(file, "fullbright_texture"),
                    optional(file, "overlay"), optional(file, "emissive_overlay"),
                    motion == Motions.BLOCKBENCH ? new Identifier(JsonHelper.getString(file, "animations")) : null, rig);
        } catch (IOException | RuntimeException cause) {
            throw new IllegalStateException("Cannot read " + config + " for " + form.id, cause);
        }
    }

    private static Identifier optional(JsonObject file, String field) {
        return file.has(field) ? new Identifier(JsonHelper.getString(file, field)) : null;
    }

    // PlayerAnimationRegistry uses clip names. The Blockbench rigs have their own animation files.
    private enum Motions {
        AXOLOTL(SSC, "axolotl_3_idle", "axolotl_3_walk", null, null),
        FERAL(SSC, "form_feral_common_idle", "form_feral_common_walk", "form_feral_common_attack", "form_feral_common_attack"),
        BAT(SSC, "bat_3_idle", "bat_3_walk", "bat_3_attack", "bat_3_attack"),
        ALLAY(SSC, "allay_sp_idle", "allay_sp_moving", "allay_sp_attack", "allay_sp_attack"),
        ADDON_ALLAY(ADDON, "allay_sp_idle", "allay_sp_moving", "allay_sp_attack", "allay_sp_attack"),
        SPIDER(SSC, "spider_3_idle", "spider_3_walk", null, "spider_3_jump"),
        DEER(SSC, "sika_deer_3_idle", "sika_deer_3_walk", "sika_deer_3_attack", "sika_deer_3_attack"),
        BLOCKBENCH(ADDON, null, null, null, null);

        final Identifier idle, walk, attack, cast;

        Motions(String namespace, String idle, String walk, String attack, String cast) {
            this.idle = idle == null ? null : new Identifier(namespace, idle);
            this.walk = walk == null ? null : new Identifier(namespace, walk);
            this.attack = attack == null ? null : new Identifier(namespace, attack);
            this.cast = cast == null ? null : new Identifier(namespace, cast);
        }
    }
}
