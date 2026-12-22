package net.jackcooper.shape_shifters_combat.mixin;

import net.jackcooper.shape_shifters_combat.client.ArenaScene;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.util.math.MatrixStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(GameRenderer.class)
abstract class ArenaGameRendererMixin {
    @Shadow public abstract Camera getCamera();

    @Inject(method = "renderWorld", at = @At("HEAD"))
    private void shape_shifters_combat$beginFrame(float delta, long limit, MatrixStack matrices, CallbackInfo ci) {
        ArenaScene.begin();
    }

    // Camera.update can return early under Leawind or be wrapped by an SSCA form.
    // Take over the main camera only once those handlers have returned.
    @Inject(method = "renderWorld", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/render/Camera;update(Lnet/minecraft/world/BlockView;Lnet/minecraft/entity/Entity;ZZF)V",
            shift = At.Shift.AFTER))
    private void shape_shifters_combat$positionCamera(float delta, long limit, MatrixStack matrices, CallbackInfo ci) {
        if (!ArenaScene.rendering()) return;
        Camera camera = getCamera();
        // Iris checks this flag before its separate solid and translucent hand passes.
        camera.thirdPerson = true;
        camera.setRotation(180f, ArenaScene.PITCH);
        camera.setPos(ArenaScene.cameraPosition());
    }

    @Inject(method = "renderWorld", at = @At("RETURN"))
    private void shape_shifters_combat$endFrame(float delta, long limit, MatrixStack matrices, CallbackInfo ci) {
        ArenaScene.end();
    }

    @Inject(method = "getFov", at = @At("HEAD"), cancellable = true)
    private void shape_shifters_combat$arenaFov(Camera camera, float delta, boolean changingFov,
                                         CallbackInfoReturnable<Double> cir) {
        if (ArenaScene.rendering()) cir.setReturnValue(ArenaScene.fov());
    }

    @Inject(method = {"bobView", "tiltViewWhenHurt"}, at = @At("HEAD"), cancellable = true)
    private void shape_shifters_combat$steadyView(MatrixStack matrices, float delta, CallbackInfo ci) {
        if (ArenaScene.rendering()) ci.cancel();
    }

    @Inject(method = "renderHand", at = @At("HEAD"), cancellable = true)
    private void shape_shifters_combat$hideHand(MatrixStack matrices, Camera camera, float delta, CallbackInfo ci) {
        if (ArenaScene.rendering()) ci.cancel();
    }
}
