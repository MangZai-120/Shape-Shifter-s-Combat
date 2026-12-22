package net.jackcooper.tactics.game;

import java.util.Locale;

/** Each draft adds one permanent, non-stacking perk to the player's current match. */
public enum Card {
    MINE,
    MARKET,
    BARK,
    FANG,
    SPARK,
    SPRING,
    ROOT,
    BANISH,
    FINISH;

    public final String translationKey = "shifter_tactics.card." + name().toLowerCase(Locale.ROOT);
    public final String descriptionKey = translationKey + ".description";

    public static boolean draftRound(int round) {
        return round == 1 || round == 4 || round == 8;
    }
}
