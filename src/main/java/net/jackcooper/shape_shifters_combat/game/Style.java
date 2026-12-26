package net.jackcooper.shape_shifters_combat.game;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import net.minecraft.util.Identifier;

/** Existing render paths are reusable independently of a piece's identity and ability. */
public record Style(Form.Look preset, Identifier model, Motion motion, Identifier texture,
                    Identifier voice, float pitch, Identifier idle, Identifier walk, Identifier attack, Identifier cast,
                    Identifier animations, Identifier glow, Map<String, String> clips) {
    public enum Motion { AXOLOTL, FERAL, BAT, ALLAY, ADDON_ALLAY, SPIDER, DEER, BLOCKBENCH }
    static final List<String> ACTIONS = List.of("idle", "walk", "attack", "cast");

    public boolean custom() { return preset == Form.Look.CUSTOM; }

    public Collection<Identifier> assetIds() {
        if (!custom()) return List.of();
        var files = new LinkedHashSet<Identifier>();
        files.add(model);
        files.add(texture);
        if (animations != null) files.add(animations);
        if (glow != null) files.add(glow);
        return files;
    }

    static Style read(Definition d) {
        Form.Look preset = d.choice("preset", Form.Look.class);
        if (preset == Form.Look.CUSTOM) {
            d.fields("preset", "model", "texture", "animations", "clips", "glow", "voice", "pitch");
            Map<String, String> clips = new HashMap<>();
            if (d.has("clips")) {
                if (!d.has("animations")) throw d.error("clips", "clips requires animations");
                var mapping = d.child("clips");
                mapping.fields(ACTIONS.toArray(String[]::new));
                for (String action : mapping.json.keySet()) clips.put(action, mapping.string(action));
            }
            return new Style(preset, file(d, "model", ".geo.json"), Motion.BLOCKBENCH, file(d, "texture", ".png"),
                    d.has("voice") ? d.asset("voice") : new Identifier("minecraft", "block.amethyst_block.chime"),
                    d.has("pitch") ? pitch(d) : 1, null, null, null, null,
                    d.has("animations") ? file(d, "animations", ".animation.json") : null,
                    d.has("glow") ? file(d, "glow", ".png") : null, Map.copyOf(clips));
        }
        d.fields("preset","model","motion","texture","voice","pitch","idle","walk","attack","cast");
        boolean vanilla = preset == Form.Look.WOLF_PUP || preset == Form.Look.VEX;
        return new Style(preset, vanilla ? null : d.asset("model"), vanilla ? null : d.choice("motion", Motion.class),
                optional(d, "texture"), d.asset("voice"), pitch(d), optional(d, "idle"),
                optional(d, "walk"), optional(d, "attack"), optional(d, "cast"), null, null, Map.of());
    }

    private static float pitch(Definition d) {
        var value = d.json.get("pitch");
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
                || !(value.getAsFloat() >= .1f && value.getAsFloat() <= 2)) throw d.error("pitch", "pitch must be 0.1..2");
        return value.getAsFloat();
    }

    private static Identifier file(Definition d, String key, String suffix) {
        Identifier id = d.asset(key);
        String path = id.getPath();
        if (!id.toString().equals(d.string(key)) || !path.startsWith("pieces/") || !path.endsWith(suffix)
                || path.contains("//") || path.contains("/.") || id.toString().length() > 256)
            throw d.error(key, key + " must use namespace:pieces/name" + suffix);
        return id;
    }

    private static Identifier optional(Definition d, String key) {
        return d.has(key) ? d.asset(key) : null;
    }
}
