package net.jackcooper.shape_shifters_combat.mixin;

import net.jackcooper.shape_shifters_combat.client.ArenaScene;
import net.minecraft.client.world.ClientWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientWorld.Properties.class)
abstract class ArenaClockMixin {
    // Both World.getTimeOfDay and WorldAccess.getLunarTime read this value. The
    // client's tickTime must keep reading the unmodified time between frames.
    @Inject(method = "getTimeOfDay", at = @At("RETURN"), cancellable = true)
    private void shape_shifters_combat$arenaSun(CallbackInfoReturnable<Long> cir) {
        if (!ArenaScene.rendering()) return;
        long time = cir.getReturnValueJ();
        long tick = Math.floorMod(time, 24000L);
        long phase = tick >= 13000 && tick < 23000 ? 18000L : 6000L;
        cir.setReturnValue(time - tick + phase);
    }
}
