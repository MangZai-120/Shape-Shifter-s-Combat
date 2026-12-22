package net.jackcooper.tactics.mixin;

import net.jackcooper.tactics.client.ArenaScene;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.util.math.MatrixStack;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = WorldRenderer.class, priority = 900)
abstract class ArenaWorldRendererMixin {
    // Sodium retains this method. Iris also calls it with its own shadow matrices.
    @Inject(method = "renderLayer", at = @At("RETURN"))
    private void shifterTactics$drawArena(RenderLayer layer, MatrixStack matrices,
                                          double cameraX, double cameraY, double cameraZ,
                                          Matrix4f projection, CallbackInfo ci) {
        if (layer == RenderLayer.getSolid() && ArenaScene.rendering()) {
            ArenaScene.draw(matrices, cameraX, cameraY, cameraZ);
        }
    }
}
