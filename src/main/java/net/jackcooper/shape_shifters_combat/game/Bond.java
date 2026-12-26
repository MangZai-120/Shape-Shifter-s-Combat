package net.jackcooper.shape_shifters_combat.game;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

public final class Bond {
    public record Tier(int count, List<Effect> effects) {}
    public final String id, thresholds;
    public final Text name, description;
    public final int color;
    public final Identifier icon;
    public final List<Tier> tiers;

    Bond(String id, Definition d) {
        d.fields("name","description","color","icon","tiers");
        this.id = id;
        name = d.text("name");
        description = d.text("description");
        icon = d.asset("icon");
        String rgb = d.string("color");
        if (!rgb.matches("#[a-fA-F0-9]{6}")) throw d.error("color", "expected color #RRGGBB");
        color = Integer.parseInt(rgb.substring(1), 16);
        List<Tier> entries = new ArrayList<>();
        int previous = 0;
        for (Definition tier : d.children("tiers", 1, Board.MAX_LEVEL)) {
            tier.fields("count","effects");
            previous = tier.integer("count", previous + 1, Board.MAX_LEVEL);
            var effects = Effect.read(tier);
            if (effects.isEmpty()) throw tier.error("missing effects");
            entries.add(new Tier(previous, effects));
        }
        tiers = List.copyOf(entries);
        thresholds = tiers.stream().map(t -> Integer.toString(t.count())).collect(Collectors.joining(" / "));
    }

    public int next(int n) {
        for (var tier : tiers) if (n < tier.count) return tier.count;
        return 0;
    }

    public boolean includes(Form form) {
        return !form.summon() && (form.clan == this || form.role == this);
    }

    public int level(int count) {
        for (int i = tiers.size() - 1; i >= 0; i--) if (count >= tiers.get(i).count) return i + 1;
        return 0;
    }

    public List<Effect> active(int n) {
        int level = level(n);
        return level == 0 ? List.of() : tiers.get(level - 1).effects;
    }

    public static Map<Bond, Integer> count(Piece[] pieces) {
        Map<Bond, Integer> counts = new LinkedHashMap<>();
        var seen = new HashSet<Form>();
        for (int i = 0; i < Board.HOME; i++) {
            Piece p = pieces[i];
            if (p == null || p.form().summon() || !seen.add(p.form())) continue;
            counts.merge(p.form().clan, 1, Integer::sum);
            counts.merge(p.form().role, 1, Integer::sum);
        }
        return counts;
    }
}
