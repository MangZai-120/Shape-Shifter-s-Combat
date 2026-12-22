package net.jackcooper.shape_shifters_combat.mixin;

import net.jackcooper.shape_shifters_combat.client.TableMusic;
import net.jackcooper.shape_shifters_combat.client.TableMusic.Playback;
import net.minecraft.client.sound.MusicTracker;
import net.minecraft.client.sound.SoundInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MusicTracker.class)
abstract class MusicTrackerMixin {
    @Shadow private SoundInstance current;
    @Shadow private int timeUntilNextSong;

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void shape_shifters_combat$playTableMusic(CallbackInfo ci) {
        Playback playback = TableMusic.takeOver(current);
        if (playback == Playback.VANILLA) return;
        if (playback == Playback.LOST_SOURCE) {
            // Muting the music slider can destroy even a paused channel. Let vanilla
            // pick a new track once the table closes instead of waiting on a dead one.
            current = null;
            timeUntilNextSong = 0;
        }
        ci.cancel();
    }
}
