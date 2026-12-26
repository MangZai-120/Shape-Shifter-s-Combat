package net.jackcooper.shape_shifters_combat.game;

import com.google.gson.JsonElement;
import java.util.ArrayList;
import java.util.List;

/** Numerical rules are pinned to the same match as the roster. Board owns geometry only. */
public final class MatchRules {
    public final int life, startingGold, startingLevel, firstPlanTicks, planTicks, battleSeconds, resultTicks;
    public final int roundGold, winGold, lossRerolls, roundXp, xpCost, xpPerBuy, rerollCost;
    public final int interestPer, interestAmount, interestCap;
    public final int lossDamage, drawDamage, damageInterval, shieldTicks, rootImmunityTicks, exposedPercent, burnPercent;
    public final List<Integer> draftRounds;
    final List<List<String>> opening;
    private final List<Integer> xp, stars, copies;
    private final List<List<Integer>> chances;

    MatchRules(Definition d) {
        d.fields("life","starting_gold","starting_level","first_plan_seconds","plan_seconds","battle_seconds",
                "result_ticks","round_gold","win_gold","loss_rerolls","round_xp","xp_cost","xp_per_buy",
                "interest_per","interest_amount","interest_cap",
                "reroll_cost","xp_to_level","star_percent","sale_copies","draft_rounds","loss_damage","draw_damage",
                "damage_interval","shop_chances","opening_shop","shield_ticks","root_immunity_ticks","exposed_percent","burn_percent");
        life = d.integer("life", 1, 999);
        startingGold = d.integer("starting_gold", 0, 999);
        startingLevel = d.integer("starting_level", 1, Board.MAX_LEVEL);
        firstPlanTicks = d.integer("first_plan_seconds", 1, 600) * 20;
        planTicks = d.integer("plan_seconds", 1, 600) * 20;
        battleSeconds = d.integer("battle_seconds", 1, 300);
        resultTicks = d.integer("result_ticks", 1, 1200);
        roundGold = d.integer("round_gold", 0, 999);
        interestPer = d.integer("interest_per", 1, 999);
        interestAmount = d.integer("interest_amount", 1, 999);
        interestCap = d.integer("interest_cap", 0, 999);
        winGold = d.integer("win_gold", 0, 99);
        lossRerolls = d.integer("loss_rerolls", 0, 10);
        roundXp = d.integer("round_xp", 0, 100);
        xpCost = d.integer("xp_cost", 1, 99);
        xpPerBuy = d.integer("xp_per_buy", 1, 100);
        rerollCost = d.integer("reroll_cost", 1, 99);
        xp = numbers(d, "xp_to_level", 5, 5, 1, 999);
        stars = numbers(d, "star_percent", 3, 3, 1, 1000);
        copies = numbers(d, "sale_copies", 3, 3, 1, 99);
        draftRounds = numbers(d, "draft_rounds", 0, 3, 1, 999);
        if (!draftRounds.equals(draftRounds.stream().sorted().distinct().toList()))
            throw d.error("draft_rounds", "rounds must increase");
        lossDamage = d.integer("loss_damage", 1, 99);
        drawDamage = d.integer("draw_damage", 1, 99);
        damageInterval = d.integer("damage_interval", 1, 100);
        shieldTicks = d.integer("shield_ticks", 1, 6000);
        rootImmunityTicks = d.integer("root_immunity_ticks", 1, 6000);
        exposedPercent = d.integer("exposed_percent", 0, 500);
        burnPercent = d.integer("burn_percent", 0, 500);
        List<List<Integer>> weights = new ArrayList<>();
        for (JsonElement row : d.list("shop_chances", Board.MAX_LEVEL, Board.MAX_LEVEL)) {
            if (!row.isJsonArray() || row.getAsJsonArray().size() != 4)
                throw d.error("shop_chances", "expected four costs per level");
            List<Integer> values = new ArrayList<>();
            for (var v : row.getAsJsonArray()) values.add(d.integer("shop_chances", v, 0, 100));
            if (values.stream().mapToInt(Integer::intValue).sum() != 100)
                throw d.error("shop_chances", "level " + (weights.size() + 1) + " must total 100");
            weights.add(List.copyOf(values));
        }
        chances = List.copyOf(weights);
        List<List<String>> slots = new ArrayList<>();
        for (var row : d.list("opening_shop", 0, Board.SHOP_SIZE)) {
            if (!row.isJsonArray() || row.getAsJsonArray().size() == 0) throw d.error("opening_shop", "empty pool");
            List<String> ids = new ArrayList<>();
            for (var v : row.getAsJsonArray()) ids.add(d.string("opening_shop", v));
            slots.add(List.copyOf(ids));
        }
        opening = List.copyOf(slots);
    }

    private static List<Integer> numbers(Definition d, String k, int lo, int hi, int min, int max) {
        return d.list(k, lo, hi).stream().map(v -> d.integer(k, v, min, max)).toList();
    }

    // The HUD and server use the same closing balance, before any new-round rewards.
    public int interest(int balance, int payoutRound, List<Card> cards) {
        int total = Math.min(interestCap, balance / interestPer * interestAmount);
        for (Card card : cards) {
            for (Effect effect : card.effects) {
                if (!effect.triggers(Effect.Event.ROUND, payoutRound)) continue;
                for (Effect.Action action : effect.actions) {
                    if (action.op() == Effect.Op.INTEREST)
                        total += Math.min(action.cap(), balance / action.per() * action.amount());
                }
            }
        }
        return total;
    }

    public int xpNeeded(int level) { return level == Board.MAX_LEVEL ? 0 : xp.get(level - 1); }
    public int shopChance(int level, int tier) { return chances.get(level - 1).get(tier - 1); }
    public int shopTier(int level, int roll) {
        for (int i = 1; i <= 4; i++) if ((roll -= shopChance(level, i)) < 0) return i;
        throw new IllegalArgumentException("Invalid roll");
    }

    int copies(int rank) { return copies.get(rank - 1); }
    int scale(int value, int rank) { return Math.max(1, (value * stars.get(rank - 1) + 50) / 100); }
}
