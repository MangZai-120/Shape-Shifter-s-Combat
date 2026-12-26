package net.jackcooper.shape_shifters_combat.game;

import java.util.List;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

public final class Card {
    public final String id;
    public final Text name, description, type;
    public final Identifier icon;
    public final List<Effect> effects;
    public final int weight;
    private final int minLevel, maxLevel, minRound, maxRound;

    Card(String id, Definition d) {
        d.fields("name","description","type","icon","weight","min_level","max_level","min_round","max_round","effects");
        this.id = id;
        name = d.text("name");
        description = d.text("description");
        icon = d.asset("icon");
        if (d.has("type") && d.json.get("type").isJsonPrimitive()) {
            String category = d.string("type");
            type = switch (category) {
                case "economy", "defense", "offense", "healing", "summoning" ->
                        Text.translatable("shape_shifters_combat.category." + category);
                default -> Text.literal(category);
            };
        } else type = d.text("type");
        weight = d.number("weight", 1, 1, 10000);
        minLevel = d.number("min_level", 1, 1, Board.MAX_LEVEL);
        maxLevel = d.number("max_level", Board.MAX_LEVEL, minLevel, Board.MAX_LEVEL);
        minRound = d.number("min_round", 1, 1, 999);
        maxRound = d.number("max_round", 999, minRound, 999);
        effects = Effect.read(d);
        if (effects.isEmpty()) throw d.error("effects", "card requires effects");
    }

    public boolean eligible(int level, int round) {
        return level >= minLevel && level <= maxLevel && round >= minRound && round <= maxRound;
    }

    @Override public String toString() { return id; }
}
