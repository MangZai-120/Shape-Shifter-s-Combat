package net.jackcooper.shape_shifters_combat.game;

import net.minecraft.util.Identifier;

/** Existing render paths are reusable independently of a piece's identity and ability. */
public record Style(Form.Look preset, Identifier model, Motion motion, Identifier texture,
                    Identifier voice, float pitch, Identifier idle, Identifier walk, Identifier attack, Identifier cast) {
    public enum Motion { AXOLOTL, FERAL, BAT, ALLAY, ADDON_ALLAY, SPIDER, DEER, BLOCKBENCH }

    static Style read(Definition d) {
        d.fields("preset","model","motion","texture","voice","pitch","idle","walk","attack","cast");
        Form.Look preset = d.choice("preset", Form.Look.class);
        boolean vanilla = preset == Form.Look.WOLF_PUP || preset == Form.Look.VEX;
        var value = d.json.get("pitch");
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
                || !(value.getAsFloat() >= .1f && value.getAsFloat() <= 2)) throw d.error("pitch must be 0.1..2");
        return new Style(preset, vanilla ? null : d.asset("model"), vanilla ? null : d.choice("motion", Motion.class),
                optional(d, "texture"), d.asset("voice"), value.getAsFloat(), optional(d, "idle"),
                optional(d, "walk"), optional(d, "attack"), optional(d, "cast"));
    }

    private static Identifier optional(Definition d, String key) {
        return d.has(key) ? d.asset(key) : null;
    }
}
