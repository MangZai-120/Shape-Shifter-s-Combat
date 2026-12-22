package net.jackcooper.shape_shifters_combat.mixin;

import net.jackcooper.shape_shifters_combat.client.ArenaScene;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(InGameHud.class)
abstract class ArenaHudMixin {
    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void shape_shifters_combat$hideHud(DrawContext context, float delta, CallbackInfo ci) {
        if (ArenaScene.active()) ci.cancel();
    }
}
