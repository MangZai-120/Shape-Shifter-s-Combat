package net.jackcooper.shape_shifters_combat.client;

import net.fabricmc.fabric.api.client.model.loading.v1.FabricBakedModelManager;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.model.json.ModelTransformationMode;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import software.bernie.geckolib.cache.object.GeoBone;

/** The archer carries a left-hand bow and draws its string with the right arm. */
final class FallenBow {
    private static final ItemStack BOW = new ItemStack(Items.BOW);
    private static final Identifier[] PULL = {
            new Identifier("minecraft", "item/bow_pulling_0"),
            new Identifier("minecraft", "item/bow_pulling_1"),
            new Identifier("minecraft", "item/bow_pulling_2")
    };
    // SkillEffects launches both arrows at the same real time despite the different clip lengths.
    private static final float RELEASE = .12f;
    private static final float ATTACK_LENGTH = .68f, SKILL_LENGTH = .82f, SUMMON_START = .15f;

    static void register() {
        ModelLoadingPlugin.register(context -> context.addModels(PULL));
    }

    static float summonPhase(float strike) {
        return (strike * SKILL_LENGTH - SUMMON_START) / (SKILL_LENGTH - SUMMON_START);
    }

    static void aim(GeoBone head, GeoBone torso, GeoBone left, GeoBone right, float strike,
                    boolean skill, float summonWeight) {
        float elapsed = strike * (skill ? SKILL_LENGTH : ATTACK_LENGTH);
        float draw = MathHelper.clamp(elapsed / RELEASE, 0, 1);
        // In a summoning volley the archer switches to the Allay cast as the arrow approaches the target.
        float recover = skill ? (elapsed - SUMMON_START) / .105f : (elapsed - .21f) / .36f;
        recover = MathHelper.clamp(recover, 0, 1);
        float hold = draw * draw * (3 - 2 * draw) * (1 - recover * recover * (3 - 2 * recover));
        float release = MathHelper.sin(MathHelper.clamp((elapsed - RELEASE) / (skill ? .105f : .22f), 0, 1) * MathHelper.PI);
        // Match the vanilla BOW_AND_ARROW angles in the model's inverted yaw/roll convention.
        left.updateRotation(MathHelper.lerp(hold, left.getRotX() - .36f * (1 - summonWeight), -MathHelper.HALF_PI + head.getRotX()),
                MathHelper.lerp(hold, left.getRotY(), -.1f + head.getRotY()), left.getRotZ() * (1 - hold));
        right.updateRotation(MathHelper.lerp(hold, right.getRotX(), -MathHelper.HALF_PI + head.getRotX()) - .24f * release,
                MathHelper.lerp(hold, right.getRotY(), .5f + head.getRotY()) - .47f * release,
                right.getRotZ() * (1 - hold));
        left.setPosZ(left.getPosZ() + 1.2f * hold);
        right.setPosZ(right.getPosZ() - 2.2f * draw * hold - 1.4f * release);
        torso.setRotY(torso.getRotY() - .23f * hold);
    }

    static void draw(MatrixStack m, VertexConsumerProvider buffers, ModelPart arm, float strike, boolean skill, int light) {
        var client = MinecraftClient.getInstance();
        var renderer = client.getItemRenderer();
        var model = renderer.getModels().getModel(BOW);
        float elapsed = strike * (skill ? SKILL_LENGTH : ATTACK_LENGTH);
        if (elapsed >= 0 && elapsed < RELEASE) {
            var manager = client.getBakedModelManager();
            int stage = Math.min(2, (int) (elapsed / RELEASE * 3));
            var pulling = ((FabricBakedModelManager) manager).getModel(PULL[stage]);
            if (pulling != null && pulling != manager.getMissingModel()) model = pulling;
        }
        m.push();
        // Use the same player transform as the skin layer, then vanilla HeldItemFeatureRenderer's grip.
        m.translate(0, 1.5, 0);
        m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(180));
        arm.rotate(m);
        m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-90));
        m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180));
        m.translate(-1 / 16f, .125f, -.625f);
        renderer.renderItem(BOW, ModelTransformationMode.THIRD_PERSON_LEFT_HAND, true, m, buffers, light,
                OverlayTexture.DEFAULT_UV, model);
        m.pop();
    }

    private FallenBow() {}
}
