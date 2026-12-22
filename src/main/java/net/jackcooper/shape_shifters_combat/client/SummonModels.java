package net.jackcooper.shape_shifters_combat.client;

import net.jackcooper.shape_shifters_combat.game.Form;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.model.VexEntityModel;
import net.minecraft.client.render.entity.model.WolfEntityModel;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.passive.WolfEntity;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;

/** Private vanilla rigs, posed from battle time without creating mobs in the world. */
final class SummonModels {
    private static final Identifier WOLF_SKIN = new Identifier("minecraft", "textures/entity/wolf/wolf.png");
    private static final Identifier VEX_SKIN = new Identifier("minecraft", "textures/entity/illager/vex.png");
    private static final Identifier CHARGING = new Identifier("minecraft", "textures/entity/illager/vex_charging.png");
    private static final ModelPart WOLF_ROOT = WolfEntityModel.getTexturedModelData().createModel();
    private static final WolfEntityModel<WolfEntity> WOLF = new WolfEntityModel<>(WOLF_ROOT);
    private static final VexEntityModel VEX = new VexEntityModel(VexEntityModel.getTexturedModelData().createModel());

    static {
        WOLF.child = true;
    }

    private SummonModels() {}

    static void draw(MatrixStack m, VertexConsumerProvider buffers, Form form, float size, float yaw,
                     float time, float stride, float moving, float strike, boolean skill, float hurt, int light) {
        // Match the board's 205 ms damage contact, then let the head or arms recover.
        float elapsed = strike * (skill ? .82f : .68f);
        float windup = pulse(elapsed, 0, .09f, .18f);
        float hit = pulse(elapsed, .09f, .205f, .44f);
        int overlay = hurt > .3f ? OverlayTexture.getUv(0, true) : OverlayTexture.DEFAULT_UV;
        m.push();
        m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(yaw));
        // The model origin is 24 pixels above the floor and its snout faces -Z.
        float scale = size * (form.look == Form.Look.WOLF_PUP ? 1f : .83f);
        m.scale(scale, scale, scale);
        m.translate(0, 1.5, 0);
        m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(180));
        if (form.look == Form.Look.WOLF_PUP) {
            poseWolf(time, stride, moving, windup, hit, hurt);
            WOLF.render(m, buffers.getBuffer(WOLF.getLayer(WOLF_SKIN)), light, overlay, 1, 1, 1, 1);
        } else {
            poseVex(time, moving, windup, hit, hurt);
            Identifier skin = hit + windup > .1f ? CHARGING : VEX_SKIN;
            VEX.render(m, buffers.getBuffer(VEX.getLayer(skin)), light, overlay, 1, 1, 1, 1);
        }
        m.pop();
    }

    private static float pulse(float t, float start, float peak, float end) {
        if (t <= start || t >= end) return 0;
        float u = t < peak ? (t - start) / (peak - start) : (end - t) / (end - peak);
        return u * u * (3 - 2 * u);
    }

    private static void poseWolf(float time, float stride, float moving, float windup, float hit, float hurt) {
        float breath = MathHelper.sin(time * 3.6f);
        float gait = moving * MathHelper.cos(stride * 14) * .76f;
        WOLF_ROOT.getChild("right_front_leg").pitch = gait - .58f * hit;
        WOLF_ROOT.getChild("left_front_leg").pitch = -gait - .58f * hit;
        WOLF_ROOT.getChild("right_hind_leg").pitch = -gait + .34f * hit;
        WOLF_ROOT.getChild("left_hind_leg").pitch = gait + .34f * hit;

        ModelPart head = WOLF_ROOT.getChild("head");
        head.setPivot(-1, 13.5f + .15f * breath + .8f * windup - .6f * hit, -7 + .6f * windup - 1.2f * hit);
        head.setAngles(.05f * breath - .32f * windup + .23f * hit - .24f * hurt,
                .09f * MathHelper.sin(time * 1.7f) * (1 - moving), -.25f * hurt);
        WOLF_ROOT.getChild("upper_body").pivotY = 14 + .2f * breath + windup - .7f * hit;
        WOLF_ROOT.getChild("body").pitch = MathHelper.HALF_PI - .13f * windup + .12f * hit;
        WOLF_ROOT.getChild("tail").setAngles(1.18f + .24f * moving - .36f * hurt,
                MathHelper.sin(time * 7) * .36f + gait * .2f, 0);
    }

    private static void poseVex(float time, float moving, float windup, float hit, float hurt) {
        ModelPart root = VEX.getPart();
        ModelPart body = root.getChild("body");
        root.pivotY = -4.6f + .78f * MathHelper.cos(time * 4.5f) - windup + 1.1f * hit;
        root.getChild("head").setAngles(.1f * hit - .32f * hurt, .09f * MathHelper.sin(time * 2), 0);
        body.pitch = .157f + .31f * moving - .24f * windup + .48f * hit - .28f * hurt;
        // SSCA summons unarmed vexes. Both hands reach together as they charge.
        float lift = .7f * windup + hit;
        float spread = .24f + .08f * MathHelper.cos(time * 2) + .61f * windup + .23f * hit;
        body.getChild("right_arm").setAngles(-1.69f * lift, .26f * lift, -spread);
        body.getChild("left_arm").setAngles(-1.69f * lift, -.26f * lift, spread);
        float flap = 1.1f + .283f * MathHelper.cos(time * 16) + .24f * hit;
        body.getChild("right_wing").setAngles(.471f, -flap, .471f);
        body.getChild("left_wing").setAngles(.471f, flap, -.471f);
    }
}
