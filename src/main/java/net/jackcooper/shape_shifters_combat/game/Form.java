package net.jackcooper.shape_shifters_combat.game;

import java.util.Locale;

import static net.jackcooper.shape_shifters_combat.game.Bond.ARC;
import static net.jackcooper.shape_shifters_combat.game.Bond.DAWN;
import static net.jackcooper.shape_shifters_combat.game.Bond.DUSK;
import static net.jackcooper.shape_shifters_combat.game.Bond.GROVE;
import static net.jackcooper.shape_shifters_combat.game.Bond.HUNT;
import static net.jackcooper.shape_shifters_combat.game.Bond.SONG;
import static net.jackcooper.shape_shifters_combat.game.Bond.TIDE;
import static net.jackcooper.shape_shifters_combat.game.Bond.WARD;
import static net.jackcooper.shape_shifters_combat.game.Form.Reach.MELEE;
import static net.jackcooper.shape_shifters_combat.game.Form.Reach.RANGED;
import static net.jackcooper.shape_shifters_combat.game.Form.Reach.LONG;

public enum Form {
    AXOLOTL("axolotl_3", TIDE, WARD, 1, 208, 17, MELEE, Skill.BUBBLE),
    OCELOT("ocelot_3", GROVE, HUNT, 1, 152, 26, MELEE, Skill.POUNCE),
    BAT("bat_3", DUSK, HUNT, 1, 148, 24, MELEE, Skill.SONAR),
    FOX("familiar_fox_3", DAWN, ARC, 1, 116, 22, LONG, Skill.FLARE),
    ALLAY("allay_sp", GROVE, SONG, 1, 123, 17, RANGED, Skill.MEND),
    SPIDER("spider_3", DUSK, ARC, 1, 165, 23, MELEE, Skill.SILK),
    SNOW("snow_fox_3", TIDE, ARC, 2, 144, 27, LONG, Skill.SNOWBALL),
    WOLF("anubis_wolf_3", DAWN, WARD, 2, 240, 21, MELEE, Skill.PACK),
    BOUGH("bough", GROVE, WARD, 2, 274, 18, MELEE, Skill.ROOTS),
    BAT_LORD("bat_desmodus", DUSK, SONG, 2, 188, 28, MELEE, Skill.TRANSFUSE),
    ALING("axolotl_aling", TIDE, SONG, 2, 149, 21, RANGED, Skill.RIPPLE),
    JUMPER("spider_salticidae", DAWN, HUNT, 2, 174, 32, MELEE, Skill.LEAP),
    WEAVER("spider_moon_weaver", GROVE, ARC, 3, 206, 32, MELEE, Skill.MOONWEB),
    NOVA("ocelot_nova", DUSK, WARD, 3, 277, 27, MELEE, Skill.ECLIPSE),
    FROST("snow_fox_frostspine", TIDE, HUNT, 3, 161, 30, LONG, Skill.ICICLES),
    CRYSTAL("allay_crystal_sound", DAWN, SONG, 3, 181, 25, RANGED, Skill.CHIME),
    ABYSS("axolotl_abyssal_overlord", TIDE, WARD, 4, 340, 31, MELEE, Skill.PRESSURE),
    SAND("anubis_wolf_golden_sandstorm", DAWN, HUNT, 4, 241, 43, MELEE, Skill.SANDSTORM),
    DREAM("wild_cat_nightmare", DUSK, ARC, 4, 222, 41, MELEE, Skill.NIGHTMARE),
    SPIRIT("familiar_fox_mancianima", GROVE, HUNT, 4, 244, 34, MELEE, Skill.BLINK),

    SP_FOX("familiar_fox_spirit_realm_lord", DUSK, WARD, 3, 265, 26, MELEE, Skill.RING),
    RED("familiar_fox_red", DAWN, ARC, 4, 192, 31, RANGED, Skill.FIREBALL),
    FALLEN("allay_spirit_of_the_fallen", DUSK, HUNT, 3, 175, 24, RANGED, Skill.CALL_VEX),
    ORCAFIS("orcafis_baby", TIDE, WARD, 2, 320, 14, MELEE, Skill.TAUNT),

    // Zero-cost units only exist inside a battle. They never enter a shop or reserve slot.
    WOLF_PUP("wolf_pup", DAWN, HUNT, 0, 58, 9, MELEE, Skill.PACK_BITE),
    VEX("vex", DUSK, HUNT, 0, 60, 15, MELEE, Skill.VEX_STRIKE);

    public enum Reach {
        MELEE(1), RANGED(3), LONG(4);

        public final String translationKey = "shape_shifters_combat.reach." + name().toLowerCase(Locale.ROOT);
        public final int cells;
        Reach(int cells) { this.cells = cells; }
    }

    public enum Skill {
        BUBBLE,
        POUNCE,
        SONAR,
        FLARE,
        MEND,
        SILK,
        SNOWBALL,
        PACK,
        ROOTS,
        TRANSFUSE,
        RIPPLE,
        LEAP,
        MOONWEB,
        ECLIPSE,
        ICICLES,
        CHIME,
        PRESSURE,
        SANDSTORM,
        NIGHTMARE,
        BLINK,
        RING,
        FIREBALL,
        CALL_VEX,
        TAUNT,
        PACK_BITE,
        VEX_STRIKE;

        public final String translationKey = "shape_shifters_combat.skill." + name().toLowerCase(Locale.ROOT);
        public final String descriptionKey = translationKey + ".description";
    }

    public final String path;
    public final String translationKey = "shape_shifters_combat.form." + name().toLowerCase(Locale.ROOT);
    public final Bond clan, role;
    public final int price, hp, power, range;
    public final Reach reach;
    public boolean summon() { return price == 0; }
    public int charge() {
        return switch (skill) {
            case PACK_BITE, VEX_STRIKE -> 0;
            case SONAR, LEAP -> 2;
            case MEND, PACK, TRANSFUSE, RIPPLE, MOONWEB, CHIME, CALL_VEX, RING, BLINK -> 3;
            default -> 4;
        };
    }
    public final Skill skill;

    Form(String path, Bond clan, Bond role, int price, int hp, int power, Reach reach, Skill skill) {
        this.path = path;
        this.clan = clan;
        this.role = role;
        this.price = price;
        this.hp = hp;
        this.power = power;
        this.reach = reach;
        this.range = reach.cells;
        this.skill = skill;
    }
}
