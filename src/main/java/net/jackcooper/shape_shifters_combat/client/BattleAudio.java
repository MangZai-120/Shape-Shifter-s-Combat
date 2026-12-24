package net.jackcooper.shape_shifters_combat.client;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.jackcooper.shape_shifters_combat.Wire.Unit;
import net.jackcooper.shape_shifters_combat.game.Board;
import net.jackcooper.shape_shifters_combat.game.Form;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.sound.SoundInstance;
import net.minecraft.registry.Registries;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.random.Random;

/** Play once per server action. Neither redraws nor shader shadow passes produce audio. */
final class BattleAudio {
    private static final Identifier SPROUT = new Identifier("ssc_addon", "bough.sprout");
    private static final Identifier FIN = new Identifier("ssc_addon", "orcafis_baby.push");
    private static final Identifier SURF = new Identifier("ssc_addon", "orcafis.splash");
    private record Cue(long at, SoundInstance sound) {}
    private final List<Cue> pending = new ArrayList<>();
    private final List<SoundInstance> active = new ArrayList<>();
    private final Set<Identifier> accents = new HashSet<>();
    private final Random random = Random.create();
    private long start;
    private int stepMillis;
    private float gain;

    static void countdown(int seconds) {
        float pitch = seconds == 1 ? 1.6f : .85f + (5 - seconds) * .12f;
        var tone = new PositionedSoundInstance(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value().getId(),
                SoundCategory.PLAYERS, seconds == 1 ? .5f : .35f, pitch, SoundInstance.createRandom(), false, 0,
                SoundInstance.AttenuationType.NONE, 0, 0, 0, true);
        MinecraftClient.getInstance().getSoundManager().play(tone);
    }

    void onStep(List<Unit> units, long now, int stepTicks) {
        stepMillis = stepTicks * 50;
        accents.clear();
        start = now;
        int voices = 0, attacks = 0;
        for (Unit u : units) {
            if (u.skill()) voices++;
            if (u.aim() >= 0) attacks++;
        }
        gain = 1f / (float) Math.sqrt(Math.max(1, attacks * .6f + voices));
        float mix = 1f / (float) Math.sqrt(Math.max(1, voices));
        for (Unit u : units) {
            if (u.aim() < 0) continue;
            Form f = u.piece().form();
            if (u.skill()) {
                cue(FormVoice.call(f), SoundCategory.NEUTRAL, u.cell(), FormVoice.pitch(f), volume(f) * mix, 0);
                skill(f, u.cell(), u.aim());
            }
            if (u.healing()) {
                accent(SoundEvents.ENTITY_ALLAY_ITEM_THROWN, u.cell(), 1.5f, .21f, 0);
            } else if (f.range > 1) {
                ranged(f, u);
            } else if (f.look == Form.Look.ORCAFIS) {
                if (!u.skill()) accent(SoundEvents.ENTITY_DOLPHIN_ATTACK, u.aim(), 1.17f, .22f, .68f);
            } else {
                accent(f.look == Form.Look.BOUGH ? SoundEvents.BLOCK_WOOD_HIT : SoundEvents.ENTITY_PLAYER_ATTACK_STRONG,
                        u.aim(), 1.08f + .035f * (u.id() % 5), .21f, .68f);
            }
        }
        for (Unit u : units) {
            if (u.recovered() > 0) accent(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, u.cell(), 1.65f, .21f, .68f);
        }
        tick();
    }

    private static float volume(Form form) {
        return switch (form.look) {
            case ALLAY, FALLEN, CRYSTAL -> .83f;
            case SP_FOX, RED -> .52f;
            case WOLF -> .18f;
            default -> .34f;
        };
    }

    private void ranged(Form f, Unit u) {
        switch (f.look) {
            case SNOW, FROST -> {
                accent(SoundEvents.ENTITY_SNOWBALL_THROW, u.cell(), f.look == Form.Look.SNOW ? .88f : .69f, .32f, 0);
                accent(u.skill() ? SoundEvents.BLOCK_GLASS_BREAK : SoundEvents.BLOCK_SNOW_HIT,
                        u.aim(), 1.48f, .23f, .68f);
            }
            case RED, FOX -> {
                accent(u.skill() ? SoundEvents.ITEM_FIRECHARGE_USE : SoundEvents.ENTITY_BLAZE_SHOOT,
                        u.cell(), u.skill() ? 1 : 1.43f, .19f, 0);
                if (u.skill()) accent(SoundEvents.ENTITY_GENERIC_EXPLODE, u.aim(), 1.46f, .14f, .68f);
                else if (f.look == Form.Look.RED) accent(SoundEvents.BLOCK_FIRE_EXTINGUISH, u.aim(), 1.75f, .085f, .68f);
            }
            case FALLEN -> {
                accent(SoundEvents.ENTITY_ARROW_SHOOT, u.cell(), 1.3f, .28f, .40f);
                accent(SoundEvents.ENTITY_ARROW_HIT, u.aim(), 1.22f, .19f, .83f);
            }
            case ALING -> accent(SoundEvents.ENTITY_AXOLOTL_SPLASH, u.cell(), 1.55f, .24f, 0);
            case DEER -> accent(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, u.cell(), 1.45f, .22f, 0);
            default -> accent(SoundEvents.BLOCK_AMETHYST_BLOCK_HIT, u.cell(), 1.36f, .32f, 0);
        }
    }

    private void skill(Form f, int from, int target) {
        switch (f.ability.visual) {
            case EXCHANGE -> accent(SoundEvents.ENTITY_ENDERMAN_TELEPORT, target, 1.4f, .38f, .68f);
            case PACK -> accent(SoundEvents.ENTITY_EVOKER_PREPARE_SUMMON, from, 1.57f, .14f, .16f);
            case CALL_VEX -> accent(SoundEvents.ENTITY_EVOKER_CAST_SPELL, from, 1.25f, .25f, .50f);
            case RING -> accent(SoundEvents.ITEM_FIRECHARGE_USE, from, .78f, .33f, .14f);
            case FIREBALL -> accent(SoundEvents.ENTITY_BLAZE_HURT, target, 1.6f, .19f, .68f);
            case BLINK -> {
                accent(SoundEvents.ENTITY_ENDERMAN_TELEPORT, from, 1.48f, .28f, 0);
                accent(SoundEvents.ENTITY_PLAYER_ATTACK_SWEEP, target, 1.38f, .28f, .68f);
            }
            case MEND -> accent(SoundEvents.BLOCK_ENCHANTMENT_TABLE_USE, from, 1.52f, .34f, .18f);
            case RIPPLE -> accent(SoundEvents.ENTITY_PLAYER_SPLASH, from, 1.66f, .21f, .33f);
            case CHIME -> accent(SoundEvents.BLOCK_AMETHYST_BLOCK_RESONATE, from, 1.24f, .37f, .17f);
            case POUNCE -> accent(SoundEvents.ENTITY_PLAYER_ATTACK_CRIT, target, .9f, .31f, .67f);
            case LEAP -> accent(SoundEvents.ENTITY_PLAYER_ATTACK_SWEEP, target, 1.75f, .31f, .67f);
            case SILK -> accent(SoundEvents.BLOCK_CHAIN_HIT, target, 1.13f, .29f, .68f);
            case MOONWEB -> accent(SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, target, .82f, .34f, .52f);
            case SNOWBALL -> accent(SoundEvents.BLOCK_GLASS_PLACE, target, 1.55f, .29f, .68f);
            case ICICLES -> accent(SoundEvents.BLOCK_AMETHYST_BLOCK_BREAK, target, 1.36f, .27f, .68f);
            case FLARE -> accent(SoundEvents.ENTITY_FIREWORK_ROCKET_BLAST, target, 1.36f, .27f, .68f);
            case SONAR -> accent(SoundEvents.ENTITY_BAT_TAKEOFF, from, 1.5f, .24f, .24f);
            case TRANSFUSE -> accent(SoundEvents.ENTITY_EVOKER_CAST_SPELL, from, 1.3f, .21f, .36f);
            case ECLIPSE -> accent(SoundEvents.ITEM_SHIELD_BLOCK, from, 1.4f, .24f, .51f);
            case NIGHTMARE -> accent(SoundEvents.ENTITY_ILLUSIONER_CAST_SPELL, from, 1.1f, .22f, .42f);
            case BUBBLE -> accent(SoundEvents.BLOCK_BUBBLE_COLUMN_BUBBLE_POP, from, .85f, .37f, .2f);
            case PRESSURE -> accent(SoundEvents.ENTITY_GENERIC_SPLASH, target, .65f, .3f, .61f);
            case SANDSTORM -> accent(SoundEvents.BLOCK_SAND_BREAK, target, .75f, .45f, .46f);
            case ROOTS -> accent(Registries.SOUND_EVENT.getOrEmpty(SPROUT)
                    .orElse(SoundEvents.BLOCK_GRASS_BREAK), from, .98f, .37f, .2f);
            case TAUNT -> {
                accent(Registries.SOUND_EVENT.getOrEmpty(FIN).orElse(SoundEvents.ENTITY_PLAYER_ATTACK_SWEEP),
                        from, 1.12f, .30f, .18f);
                accent(Registries.SOUND_EVENT.getOrEmpty(SURF).orElse(SoundEvents.ENTITY_GENERIC_SPLASH),
                        target, 1.25f, .38f, .68f);
            }
            case PACK_BITE, VEX_STRIKE -> { }
        }
    }

    private void accent(SoundEvent event, int cell, float pitch, float level, float offset) {
        // Stack different sounds, but avoid a wall of identical hits when an entire front line swings.
        if (accents.add(event.getId())) cue(event, SoundCategory.PLAYERS, cell, pitch, level * gain, offset);
    }

    private void cue(SoundEvent event, SoundCategory category, int cell, float pitch, float volume, float offset) {
        var sound = new PositionedSoundInstance(event.getId(), category, volume, pitch, random, false, 0,
                SoundInstance.AttenuationType.NONE, Board.x(cell) * .16, 0, -1, true);
        pending.add(new Cue(start + Math.round(stepMillis * offset), sound));
    }

    void tick() {
        if (pending.isEmpty() && active.isEmpty()) return;
        var sounds = MinecraftClient.getInstance().getSoundManager();
        active.removeIf(sound -> !sounds.isPlaying(sound));
        long now = Util.getMeasuringTimeMs();
        pending.removeIf(cue -> {
            if (cue.at > now) return false;
            sounds.play(cue.sound);
            active.add(cue.sound);
            return true;
        });
    }

    void clear() {
        var sounds = MinecraftClient.getInstance().getSoundManager();
        active.forEach(sounds::stop);
        active.clear();
        pending.clear();
    }
}
