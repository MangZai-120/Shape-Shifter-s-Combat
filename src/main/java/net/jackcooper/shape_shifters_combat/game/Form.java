package net.jackcooper.shape_shifters_combat.game;

import java.util.Locale;
import java.util.Map;
import net.minecraft.text.Text;

/** One canonical form per ID in a match. An appearance can be shared by unrelated forms. */
public final class Form {
    public enum Look {
        AXOLOTL, OCELOT, BAT, FOX, ALLAY, SPIDER, SNOW, WOLF, BOUGH, BAT_LORD, ALING, JUMPER, WEAVER, NOVA, FROST, CRYSTAL, ABYSS, SAND, DREAM, SPIRIT, SP_FOX, RED, FALLEN, ORCAFIS, WOLF_PUP, VEX, DEER, CUSTOM
    }

    public enum Reach {
        MELEE(1), RANGED(3), LONG(4);

        public final String translationKey = "shape_shifters_combat.reach." + name().toLowerCase(Locale.ROOT);
        public final int cells;
        Reach(int cells) { this.cells = cells; }
    }

    public enum Skill {
        BUBBLE("shield ally_shield radius"),
        POUNCE("damage isolated"),
        SONAR("damage expose_ticks"),
        FLARE("damage splash radius burn_ticks"),
        MEND("heal normal shield_limit"),
        SILK("damage root_ticks drain"),
        SNOWBALL("damage bounce root_ticks radius"),
        PACK("count expose_ticks"),
        ROOTS("damage root_ticks heal per_enemy cap"),
        TRANSFUSE("damage transfer"),
        RIPPLE("heal secondary radius"),
        LEAP("damage rooted radius"),
        MOONWEB("damage root_ticks count radius secondary spread_ticks"),
        ECLIPSE("damage missing_hp"),
        ICICLES("damage rooted"),
        CHIME("heal charge"),
        PRESSURE("damage max_hp limit radius"),
        SANDSTORM("damage splash"),
        NIGHTMARE("damage per_charge drain lifesteal"),
        BLINK("damage radius"),
        RING("duration_ticks max_ticks extend_ticks pulse_ticks damage burn_ticks shield cap"),
        FIREBALL("damage splash path_splash burn_ticks normal_burn_ticks"),
        CALL_VEX("count"),
        TAUNT("damage taunt_ticks radius"),
        PACK_BITE(""),
        VEX_STRIKE("first_damage"),
        EXCHANGE(""),
        CUSTOM("");

        final String fields;
        Skill(String fields) { this.fields = fields; }
    }

    public final String id, grade;
    public final Text name, shortName;
    public final Bond clan, role;
    public final int price, hp, power, range, attackIntervalSteps, shopWeight;
    public final Reach reach;
    public final Skill skill;
    public final Ability ability;
    public final Style style;
    public final Look look;
    final MatchRules rules;

    Form(String id, Definition d, MatchRules rules, Map<String, Bond> bonds, Map<String, Ability> skills, Map<String, Style> styles) {
        d.fields("name","short_name","grade","price","health","attack","reach","range","attack_interval_steps",
                "shop_weight","clan","role","skill","style");
        this.id = id;
        this.rules = rules;
        name = d.text("name");
        shortName = d.has("short_name") ? d.text("short_name") : name;
        grade = d.has("grade") ? d.string("grade") : "";
        if (grade.length() > 3) throw d.error("grade", "grade must be a short label");
        price = d.integer("price", 0, 4);
        hp = d.integer("health", 1, 5000);
        power = d.integer("attack", 1, 2000);
        if (d.has("range")) {
            range = d.integer("range", 1, 8);
            reach = range == 1 ? Reach.MELEE : range <= 3 ? Reach.RANGED : Reach.LONG;
            if (d.has("reach") && d.choice("reach", Reach.class) != reach)
                throw d.error("range", "range " + range + " requires reach " + reach.name().toLowerCase(Locale.ROOT));
        } else {
            reach = d.choice("reach", Reach.class);
            range = reach.cells;
        }
        attackIntervalSteps = d.number("attack_interval_steps", 3, 1, 20);
        shopWeight = d.number("shop_weight", 1, 1, 10000);
        clan = d.ref("clan", bonds);
        role = d.ref("role", bonds);
        if (clan == role) throw d.error("role", "clan and role must differ");
        ability = d.ref("skill", skills);
        skill = ability.kind;
        if (summon() != (skill == Skill.PACK_BITE || skill == Skill.VEX_STRIKE))
            throw d.error("skill", "only price 0 summons use summon skills");
        style = d.ref("style", styles);
        look = style.preset();
    }

    public boolean summon() { return price == 0; }
    public int charge() { return ability.charge; }
    @Override public String toString() { return id; }
}
