package net.jackcooper.shape_shifters_combat.game;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.text.Text;

public final class Ability {
    public final String id, summon;
    public final Text name, description;
    public final Form.Skill kind, visual;
    public final int charge;
    public final List<Effect> effects;
    private final Map<String, Integer> params;

    Ability(String id, Definition d) {
        d.fields("name","description","kind","visual","charge","params","summon","effects");
        this.id = id;
        name = d.text("name");
        description = d.text("description");
        kind = d.choice("kind", Form.Skill.class);
        visual = d.has("visual") ? d.choice("visual", Form.Skill.class) : kind;
        boolean passive = kind == Form.Skill.PACK_BITE || kind == Form.Skill.VEX_STRIKE || kind == Form.Skill.EXCHANGE;
        charge = d.integer("charge", passive ? 0 : 2, passive ? 0 : 32);
        effects = Effect.read(d);
        if (kind == Form.Skill.CUSTOM && effects.isEmpty()) throw d.error("effects", "custom skill needs effects");
        boolean calls = kind == Form.Skill.PACK || kind == Form.Skill.CALL_VEX;
        if (calls != d.has("summon")) throw d.error("summon", "only pack and call_vex require a summon ID");
        summon = calls ? d.id("summon") : null;
        Map<String, Integer> values = new HashMap<>();
        if (!kind.fields.isEmpty() || d.has("params")) {
            Definition p = d.child("params");
            String[] fields = kind.fields.isEmpty() ? new String[0] : kind.fields.split(" ");
            p.fields(fields);
            for (String key : fields) {
                int max = switch (key) {
                    case "count" -> kind == Form.Skill.MOONWEB ? 2 : 4;
                    case "radius" -> 12;
                    case "drain", "cap", "charge" -> 32;
                    default -> key.endsWith("_ticks") ? 6000 : 1000;
                };
                values.put(key, p.integer(key, key.endsWith("_ticks") || key.equals("count") ? 1 : 0, max));
            }
        }
        params = Map.copyOf(values);
        if (kind == Form.Skill.RING && get("duration_ticks") > get("max_ticks"))
            throw d.error("params.duration_ticks", "ring duration exceeds max_ticks");
    }

    public int get(String key) { return params.get(key); }
}
