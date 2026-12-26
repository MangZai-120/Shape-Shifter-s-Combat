package net.jackcooper.shape_shifters_combat.server;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.jackcooper.shape_shifters_combat.game.Bond;
import net.jackcooper.shape_shifters_combat.game.Effect;
import net.jackcooper.shape_shifters_combat.game.Effect.Event;
import net.jackcooper.shape_shifters_combat.game.Effect.Op;
import net.jackcooper.shape_shifters_combat.game.Form;

/** Resolve composition once on deployment. The damage loop only visits applicable damage effects. */
final class CombatEffects {
    private static final int STAT_COUNT = Op.values().length;
    private final Map<Event, List<Effect>> byEvent = new EnumMap<>(Event.class);
    private final int[] stats = new int[STAT_COUNT];
    private final Set<Effect> used = new HashSet<>();
    private final Set<Effect> executing = new HashSet<>();

    CombatEffects(Squad owner, Form form, Map<Bond, Integer> counts) {
        add(form, form.ability.effects);
        if (!form.summon()) {
            add(form, form.clan.active(counts.getOrDefault(form.clan, 0)));
            add(form, form.role.active(counts.getOrDefault(form.role, 0)));
        }
        for (var card : owner.cards) add(form, card.effects);
    }

    private void add(Form form, List<Effect> entries) {
        for (Effect e : entries) {
            if (Effect.isEconomy(e.event) || !e.applies(form)) continue;
            if (e.event == Event.PASSIVE) {
                for (var a : e.actions) stats[a.op().ordinal()] += a.amount();
            } else byEvent.computeIfAbsent(e.event, k -> new ArrayList<>()).add(e);
        }
    }

    int stat(Op op) { return Math.min(1000, stats[op.ordinal()]); }
    List<Effect> on(Event event) { return byEvent.getOrDefault(event, List.of()); }

    // A retaliation cannot recursively trigger itself. Different copies of the same card
    // belong to different fighters unless the author explicitly chose a player-wide limit.
    boolean begin(Effect e, Set<Effect> player) {
        if (executing.contains(e)) return false;
        if (e.once == Effect.Once.PIECE && !used.add(e)) return false;
        if (e.once == Effect.Once.PLAYER && !player.add(e)) return false;
        return executing.add(e);
    }

    void end(Effect e) { executing.remove(e); }
}
