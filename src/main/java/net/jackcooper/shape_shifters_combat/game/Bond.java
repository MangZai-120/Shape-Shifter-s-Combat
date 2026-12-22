package net.jackcooper.shape_shifters_combat.game;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Map;

public enum Bond {
    TIDE(0x6bdbe8),
    GROVE(0xa5e16d),
    DUSK(0xc3a2fd),
    DAWN(0xffbc66),
    WARD(0x70bedf),
    HUNT(0xfd8878),
    ARC(0xd8aaff),
    SONG(0xf7db8e);

    public final String translationKey = "shape_shifters_combat.bond." + name().toLowerCase(Locale.ROOT);
    public final String descriptionKey = translationKey + ".description";
    public final int color;

    Bond(int color) {
        this.color = color;
    }

    public static Map<Bond, Integer> count(Piece[] pieces) {
        Map<Bond, Integer> counts = new EnumMap<>(Bond.class);
        EnumSet<Form> seen = EnumSet.noneOf(Form.class);
        for (int i = 0; i < Board.HOME; i++) {
            Piece p = pieces[i];
            if (p == null || !seen.add(p.form())) continue;
            counts.merge(p.form().clan, 1, Integer::sum);
            counts.merge(p.form().role, 1, Integer::sum);
        }
        return counts;
    }
}
