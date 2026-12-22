package net.jackcooper.tactics.mixin;

import net.jackcooper.tactics.client.ArenaScene;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(InGameHud.class)
abstract class ArenaHudMixin {
    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void shifterTactics$hideHud(DrawContext context, float delta, CallbackInfo ci) {
        if (ArenaScene.active()) ci.cancel();
    }
}
