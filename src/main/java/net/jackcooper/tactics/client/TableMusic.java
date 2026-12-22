package net.jackcooper.tactics.client;

import net.jackcooper.tactics.mixin.SoundManagerAccessor;
import net.jackcooper.tactics.mixin.SoundSystemAccessor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.sound.Channel;
import net.minecraft.client.sound.MovingSoundInstance;
import net.minecraft.client.sound.SoundInstance;
import net.minecraft.client.sound.SoundManager;
import net.minecraft.client.sound.Source;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.util.Identifier;

/** Owns only the two loops for one visible table and the vanilla track it interrupted. */
public final class TableMusic {
    public enum Playback { VANILLA, TABLE, LOST_SOURCE }
    private static final SoundEvent PLAN = SoundEvent.of(new Identifier("shifter_tactics", "music.wind_and_tiles.plan"));
    private static final SoundEvent FIGHT = SoundEvent.of(new Identifier("shifter_tactics", "music.wind_and_tiles.fight"));
    private Loop current, fading;
    private Channel.SourceManager paused;
    private int retry;

    public static Playback takeOver(SoundInstance vanilla) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!(client.currentScreen instanceof TableScreen table) || client.world == null) return Playback.VANILLA;
        return table.music.tick(client, vanilla, table.fighting() ? FIGHT : PLAN);
    }

    private Playback tick(MinecraftClient client, SoundInstance vanilla, SoundEvent wanted) {
        SoundManager sounds = client.getSoundManager();
        var set = sounds.get(wanted.getId());
        if (set == null || set.getWeight() == 0) {
            close();
            return Playback.VANILLA;
        }

        // The public tracker stop() discards the song and changes the next-song delay.
        // Pause the tracked source alone, including a stream that finishes loading mid-game.
        var system = ((SoundManagerAccessor) sounds).shifterTactics$getSoundSystem();
        var sources = ((SoundSystemAccessor) system).shifterTactics$getSources();
        Playback playback = Playback.TABLE;
        if (vanilla != null) {
            var channel = sources.get(vanilla);
            if (channel != null && !channel.isStopped()) {
                paused = channel;
                channel.run(Source::pause);
            } else if (paused != null) {
                paused = null;
                playback = Playback.LOST_SOURCE;
            }
        }

        // Minecraft applies both sliders to MUSIC. Only check for mute to avoid retrying
        // a silent stream every tick or multiplying the user's volume twice.
        if (client.options.getSoundVolume(SoundCategory.MUSIC) <= 0
                || client.options.getSoundVolume(SoundCategory.MASTER) <= 0) {
            stopLoops(sounds);
            return playback;
        }
        if (fading != null && fading.isDone()) fading = null;
        if (current != null && !current.getId().equals(wanted.getId())) {
            if (fading != null) sounds.stop(fading);
            fading = current;
            fading.fadeOut = true;
            current = null;
            retry = 0;
        }
        if (retry > 0) retry--;
        if (retry == 0 && (current == null || !sources.containsKey(current))) {
            current = new Loop(wanted);
            sounds.play(current);
            retry = 20;
        }
        return playback;
    }

    private void stopLoops(SoundManager sounds) {
        if (current != null) sounds.stop(current);
        if (fading != null) sounds.stop(fading);
        current = fading = null;
        retry = 0;
    }

    void close() {
        stopLoops(MinecraftClient.getInstance().getSoundManager());
        if (paused != null && !paused.isStopped()) paused.run(Source::resume);
        paused = null;
    }

    private static final class Loop extends MovingSoundInstance {
        private boolean fadeOut;

        Loop(SoundEvent event) {
            super(event, SoundCategory.MUSIC, SoundInstance.createRandom());
            relative = true;
            attenuationType = AttenuationType.NONE;
            repeat = true;
            volume = .125f;
        }

        @Override public void tick() {
            volume = Math.min(1, volume + (fadeOut ? -.125f : .125f));
            if (volume <= 0) setDone();
        }
    }
}
