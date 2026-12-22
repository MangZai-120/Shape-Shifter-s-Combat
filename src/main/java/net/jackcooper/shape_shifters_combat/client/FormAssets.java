package net.jackcooper.shape_shifters_combat.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.Reader;
import java.util.HashMap;
import java.util.Map;
import net.jackcooper.shape_shifters_combat.game.Form;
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

    static FormAssets load(ResourceManager resources, Form form) {
        Identifier config = configId(form);
        try (Reader reader = resources.getResourceOrThrow(config).getReader()) {
            JsonObject file = JsonParser.parseReader(reader).getAsJsonObject();
            JsonObject rig = JsonHelper.getObject(file, "animation_system_config", new JsonObject());
            Map<String, String> extra = new HashMap<>();
            JsonHelper.getObject(rig, "extra_parts_map", new JsonObject()).entrySet()
                    .forEach(entry -> extra.put(entry.getKey(), entry.getValue().getAsString()));
            Motions motion = switch (form) {
                case AXOLOTL, ALING, ABYSS -> Motions.AXOLOTL;
                case OCELOT, FOX, SNOW, WOLF, NOVA, FROST, SAND, DREAM, SPIRIT, SP_FOX, RED -> Motions.FERAL;
                case BAT, BAT_LORD -> Motions.BAT;
                case ALLAY -> Motions.ALLAY;
                case CRYSTAL, FALLEN -> Motions.ADDON_ALLAY;
                case SPIDER, JUMPER, WEAVER -> Motions.SPIDER;
                case BOUGH, ORCAFIS -> Motions.BLOCKBENCH;
                case WOLF_PUP, VEX -> throw new IllegalArgumentException("Vanilla summon has no SSC form: " + form);
            };
            return new FormAssets(new Identifier(JsonHelper.getString(file, "model")),
                    new Identifier(JsonHelper.getString(file, "texture")), Map.copyOf(extra),
                    motion.idle, motion.walk, motion.attack, motion.cast,
                    motion == Motions.BLOCKBENCH ? null : optional(file, "fullbright_texture"),
                    optional(file, "overlay"), optional(file, "emissive_overlay"),
                    motion == Motions.BLOCKBENCH ? new Identifier(JsonHelper.getString(file, "animations")) : null, rig);
        } catch (IOException | RuntimeException cause) {
            throw new IllegalStateException("Cannot read " + config + " for " + form.path, cause);
        }
    }

    private static Identifier configId(Form form) {
        String namespace = switch (form) {
            case AXOLOTL, OCELOT, BAT, FOX, ALLAY, SPIDER, SNOW, WOLF -> SSC;
            default -> ADDON;
        };
        // SSCA kept the old Origin paths when it renamed the playable forms.
        String path = switch (form) {
            case CRYSTAL -> "allay_sp";
            case FALLEN -> "fallen_allay_sp";
            case SP_FOX -> "familiar_fox_sp";
            case ABYSS -> "axolotl_sp";
            case SAND -> "golden_sandstorm_sp";
            default -> form.path;
        };
        return new Identifier(namespace, "ssc_form_model/origins.origin." + namespace + ".form_" + path + ".json");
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
