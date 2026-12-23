package net.jackcooper.shape_shifters_combat.mixin;

import net.jackcooper.shape_shifters_combat.client.WorldFormVoices;
import net.minecraft.client.sound.SoundInstance;
import net.minecraft.client.sound.SoundSystem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SoundSystem.class)
abstract class ArenaSoundMixin {
    @Inject(method = "play(Lnet/minecraft/client/sound/SoundInstance;)V", at = @At("HEAD"), cancellable = true)
    private void shape_shifters_combat$filterWorldCalls(SoundInstance sound, CallbackInfo ci) {
        if (WorldFormVoices.suppress(sound)) ci.cancel();
    }
}
