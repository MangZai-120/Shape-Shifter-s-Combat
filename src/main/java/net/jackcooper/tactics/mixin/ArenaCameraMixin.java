package net.jackcooper.tactics.mixin;

import net.minecraft.client.render.Camera;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Camera.class)
public interface ArenaCameraMixin {
    @Accessor("thirdPerson")
    void shifterTactics$setThirdPerson(boolean thirdPerson);

    @Invoker("setPos")
    void shifterTactics$setPos(Vec3d pos);

    @Invoker("setRotation")
    void shifterTactics$setRotation(float yaw, float pitch);
}
