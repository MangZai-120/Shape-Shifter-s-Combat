package net.jackcooper.shape_shifters_combat.client;

import net.jackcooper.shape_shifters_combat.game.Form;
import net.minecraft.registry.Registries;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Identifier;

/** Use the form's own voice when available, with vanilla animal calls as a fallback. */
final class FormVoice {
    private static final Identifier ORCAFIS_ROAR = new Identifier("ssc_addon", "orcafis.roar");
    private FormVoice() {}

    static SoundEvent call(Form form) {
        return switch (form) {
            case AXOLOTL, ALING, ABYSS -> SoundEvents.ENTITY_AXOLOTL_IDLE_AIR;
            case BAT, BAT_LORD -> SoundEvents.ENTITY_BAT_AMBIENT;
            case OCELOT, DREAM -> SoundEvents.ENTITY_CAT_HISS;
            case NOVA -> SoundEvents.ENTITY_CAT_AMBIENT;
            case FOX, SNOW, FROST, SPIRIT -> SoundEvents.ENTITY_FOX_AMBIENT;
            case RED, SP_FOX -> SoundEvents.ENTITY_FOX_SCREECH;
            case WOLF -> SoundEvents.ENTITY_WOLF_HOWL;
            case SAND -> SoundEvents.ENTITY_WOLF_GROWL;
            case ALLAY, CRYSTAL, FALLEN -> SoundEvents.ENTITY_ALLAY_AMBIENT_WITHOUT_ITEM;
            case SPIDER, JUMPER, WEAVER -> SoundEvents.ENTITY_SPIDER_AMBIENT;
            // Bough has no voice power. Use a short low call underneath its root effect.
            case BOUGH -> SoundEvents.ENTITY_POLAR_BEAR_WARNING;
            case ORCAFIS -> Registries.SOUND_EVENT.getOrEmpty(ORCAFIS_ROAR).orElse(SoundEvents.ENTITY_DOLPHIN_PLAY);
            case WOLF_PUP -> SoundEvents.ENTITY_WOLF_AMBIENT;
            case VEX -> SoundEvents.ENTITY_VEX_CHARGE;
        };
    }

    static float pitch(Form form) {
        return switch (form) {
            case AXOLOTL, OCELOT, FOX, SPIDER, ALLAY, RED, VEX -> 1f;
            case BAT -> .65f;
            case BAT_LORD -> .5f;
            case SP_FOX, DREAM -> .85f;
            case FROST -> .94f;
            case SNOW -> 1.2f;
            case NOVA -> .76f;
            case SPIRIT -> .78f;
            case ALING, CRYSTAL -> 1.18f;
            case ABYSS, WEAVER, FALLEN -> .8f;
            case WOLF -> .96f;
            case SAND -> .83f;
            case JUMPER, WOLF_PUP -> 1.3f;
            case BOUGH -> .9f;
            case ORCAFIS -> 1.45f;
        };
    }
}
