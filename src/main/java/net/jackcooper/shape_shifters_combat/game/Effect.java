package net.jackcooper.shape_shifters_combat.game;

import com.google.gson.JsonObject;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** One entry has its own identity. Two equal-looking effects never share a once counter. */
public final class Effect {
    public enum Event { PICK, ROUND, SELL, PROMOTE, PASSIVE, DAMAGE, START, ATTACK, CAST, HURT, KILL }
    public enum Once { NONE, PLAYER, PIECE }
    public enum Target { SELF, ENEMY, LOWEST_ALLY, ALL_ALLIES, NEARBY_ALLIES, NEARBY_ENEMIES, ALL_ENEMIES }
    public enum Kind { UNIT, SUMMON, ANY }
    public enum Reach { ANY, MELEE, RANGED, LONG, RANGED_OR_LONG }
    public enum Op {
        GOLD, XP, REROLLS, INTEREST,
        HP_PERCENT, ATTACK_PERCENT, HEALING_PERCENT, ARMOR_PERCENT, CHARGE_REDUCTION, ROOT_REDUCTION_TICKS,
        REGEN_PERCENT, LIFESTEAL_PERCENT, SKILL_DAMAGE_PERCENT, SONG_PERCENT, CHARGE,
        DAMAGE_PERCENT, HEAL_PERCENT, HEAL_ATTACK, SHIELD_PERCENT, DAMAGE, ROOT, EXPOSE, BURN, SUMMON
    }

    public record Action(Op op, int amount, Target target, int ticks, int radius, String form, int per, int cap) {
        static Action read(Definition d, Event event) {
            Op op = d.choice("op", Op.class);
            boolean economy = isEconomy(event);
            boolean allowed = switch (op) {
                case GOLD, XP, REROLLS -> event != Event.PASSIVE && event != Event.DAMAGE;
                case INTEREST -> event == Event.ROUND;
                case DAMAGE_PERCENT -> event == Event.DAMAGE;
                case CHARGE -> !economy && event != Event.DAMAGE;
                case HP_PERCENT, ATTACK_PERCENT, HEALING_PERCENT, ARMOR_PERCENT, CHARGE_REDUCTION,
                        ROOT_REDUCTION_TICKS, REGEN_PERCENT, LIFESTEAL_PERCENT, SKILL_DAMAGE_PERCENT, SONG_PERCENT -> event == Event.PASSIVE;
                case SUMMON -> event == Event.CAST || event == Event.ATTACK || event == Event.START || event == Event.KILL;
                default -> !economy && event != Event.DAMAGE && event != Event.PASSIVE;
            };
            if (!allowed) throw d.error(op + " cannot run on " + event);
            boolean resource = op == Op.GOLD || op == Op.XP || op == Op.REROLLS;
            if (op == Op.INTEREST) d.fields("op","amount","per","cap");
            else if (event == Event.PASSIVE || event == Event.DAMAGE || resource) d.fields("op","amount");
            else if (op == Op.SUMMON) d.fields("op","amount","target","form");
            else if (op == Op.SHIELD_PERCENT) d.fields("op","amount","target","ticks","radius");
            else d.fields("op","amount","target","radius");
            Target target = d.has("target") ? d.choice("target", Target.class) : switch (op) {
                case DAMAGE, ROOT, EXPOSE, BURN -> Target.ENEMY;
                default -> Target.SELF;
            };
            if (d.has("radius") && target != Target.NEARBY_ENEMIES && target != Target.NEARBY_ALLIES)
                throw d.error("radius requires nearby_enemies or nearby_allies");
            if (op == Op.SUMMON && target != Target.SELF && target != Target.ENEMY)
                throw d.error("summon target must be self or enemy");
            if (event == Event.START && (target == Target.ENEMY || target == Target.NEARBY_ENEMIES))
                throw d.error("no enemy target at start");
            int max = switch (op) {
                case SUMMON -> 4;
                case ARMOR_PERCENT -> 90;
                case REROLLS, CHARGE, CHARGE_REDUCTION -> 16;
                case HP_PERCENT, ATTACK_PERCENT, HEALING_PERCENT -> 300;
                case ROOT, EXPOSE, BURN, ROOT_REDUCTION_TICKS -> 6000;
                default -> 1000;
            };
            return new Action(op, d.integer("amount", 1, max), target, d.number("ticks", 0, 1, 6000),
                    d.number("radius", 1, 0, 12), op == Op.SUMMON ? d.id("form") : null,
                    op == Op.INTEREST ? d.integer("per", 1, 999) : 1, op == Op.INTEREST ? d.integer("cap", 1, 999) : 0);
        }
    }

    public final Event event;
    public final Once once;
    public final List<Action> actions;
    public final Kind actor, enemy;
    public final Reach reach;
    public final int minDistance, afterTicks, hpAtMost, enemyHpBelow, everyRound;
    public final boolean exposedOrRooted;
    public final String form, bond;
    private static final Set<Event> ECONOMY = EnumSet.of(Event.PICK, Event.ROUND, Event.SELL, Event.PROMOTE);

    public static boolean isEconomy(Event e) { return ECONOMY.contains(e); }

    private Effect(Definition d) {
        d.fields("on","actions","once","when");
        event = d.choice("on", Event.class);
        once = d.has("once") ? d.choice("once", Once.class) : Once.NONE;
        if (once != Once.NONE && (event == Event.PASSIVE || event == Event.DAMAGE
                || isEconomy(event) && once == Once.PIECE))
            throw d.error("unsupported once for " + event);
        Definition w = d.has("when") ? d.child("when") : new Definition(d.path, new JsonObject());
        if (isEconomy(event)) w.fields("every_round");
        else if (event == Event.PASSIVE || event == Event.START) w.fields("actor","reach","form","bond");
        else w.fields("actor","reach","form","bond","enemy","min_distance","after_ticks","hp_at_most","enemy_hp_below","exposed_or_rooted");
        actor = w.has("actor") ? w.choice("actor", Kind.class) : Kind.UNIT;
        enemy = w.has("enemy") ? w.choice("enemy", Kind.class) : Kind.ANY;
        reach = w.has("reach") ? w.choice("reach", Reach.class) : Reach.ANY;
        form = w.has("form") ? w.id("form") : null;
        bond = w.has("bond") ? w.id("bond") : null;
        minDistance = w.number("min_distance", 0, 0, 12);
        afterTicks = w.number("after_ticks", 0, 0, 6000);
        hpAtMost = w.number("hp_at_most", 100, 1, 100);
        enemyHpBelow = w.number("enemy_hp_below", 101, 1, 100);
        everyRound = w.number("every_round", 1, 1, 999);
        exposedOrRooted = w.flag("exposed_or_rooted", false);
        actions = d.children("actions", 1, 12).stream().map(a -> Action.read(a, event)).toList();
    }

    static List<Effect> read(Definition d) {
        return d.has("effects") ? d.children("effects", 1, 16).stream().map(Effect::new).toList() : List.of();
    }

    public boolean triggers(Event at, int round) {
        return event == at && round % everyRound == 0;
    }

    public boolean applies(Form f) {
        if (actor != Kind.ANY && (actor == Kind.SUMMON) != f.summon()) return false;
        if (form != null && !form.equals(f.id)) return false;
        if (bond != null && !bond.equals(f.clan.id) && !bond.equals(f.role.id)) return false;
        return switch (reach) {
            case ANY -> true;
            case MELEE -> f.reach == Form.Reach.MELEE;
            case RANGED -> f.reach == Form.Reach.RANGED;
            case LONG -> f.reach == Form.Reach.LONG;
            case RANGED_OR_LONG -> f.range > 1;
        };
    }
}
