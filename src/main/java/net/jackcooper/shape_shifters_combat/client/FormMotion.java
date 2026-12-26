package net.jackcooper.shape_shifters_combat.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.kosmx.playerAnim.api.layered.KeyframeAnimationPlayer;
import dev.kosmx.playerAnim.core.data.KeyframeAnimation;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationRegistry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.jackcooper.shape_shifters_combat.game.Form;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import software.bernie.geckolib.cache.object.GeoBone;

/** Applies SSC's PlayerAnimator tracks to a private form skeleton, independent of the real player. */
final class FormMotion {
    private static final Map<Identifier, Track> TRACKS = new HashMap<>();
    private final Track idle, walk, strike, cast;
    private final List<Joint> joints = new ArrayList<>();
    private final List<Chain> chains = new ArrayList<>();
    private final List<GeoBone> eyes = new ArrayList<>();
    private final boolean feral, archer;
    private final GeoBone head, torso, right, left;
    private final float[] pose = new float[6];

    static void clear() { TRACKS.clear(); }

    // A player stores a whole-tick cursor. Share those cursors across units and only set the
    // fractional part while sampling; never copy or resample the animation's keyframes.
    private static final class Track {
        final KeyframeAnimation clip;
        final Map<Integer, KeyframeAnimationPlayer> frames = new HashMap<>();

        Track(Identifier id) {
            clip = PlayerAnimationRegistry.getAnimationOptional(id).orElseThrow(
                    () -> new IllegalStateException("Missing SSC PlayerAnimator track " + id));
        }

        KeyframeAnimationPlayer at(float tick) {
            float length = Math.max(1, clip.endTick);
            float t = clip.isInfinite ? tick % length : Math.min(tick, length);
            int i = (int) t;
            var player = frames.computeIfAbsent(i, n -> new KeyframeAnimationPlayer(clip, n));
            player.setupAnim(t - i);
            return player;
        }

        static Track of(Identifier id) { return id == null ? null : TRACKS.computeIfAbsent(id, Track::new); }
    }

    private record Joint(String part, GeoBone bone, float pivotX, float pivotY) {}
    private record Chain(GeoBone bone, String type, int offset) {}

    FormMotion(Form form, FormAssets assets, Map<String, GeoBone> bones) {
        archer = form.look == Form.Look.FALLEN;
        idle = Track.of(assets.idle());
        walk = Track.of(assets.walk());
        strike = Track.of(assets.attack());
        cast = Track.of(assets.cast());
        feral = assets.idle().getPath().startsWith("form_feral_");
        head = bones.get("bipedHead");
        torso = bones.get("bipedBody");
        left = bones.get("bipedLeftArm");
        right = bones.get("bipedRightArm");
        joints.add(new Joint("body", null, 0, 0));
        bind("head", head, 0, 0);
        bind("torso", torso, 0, 0);
        bind("rightArm", right, -5, 2);
        bind("leftArm", left, 5, 2);
        bind("rightLeg", bones.get("bipedRightLeg"), -2, 12);
        bind("leftLeg", bones.get("bipedLeftLeg"), 2, 12);
        assets.extraParts().forEach((part, name) -> bind(part, bones.get(name), 0, 0));
        JsonObject config = assets.animationConfig();
        for (String type : List.of("tail", "head_tail", "wing_l", "wing_r")) {
            if (!config.has(type)) continue;
            JsonObject data = config.getAsJsonObject(type).getAsJsonObject("chain");
            if (data == null) continue;
            data.entrySet().forEach(e -> {
                if (!e.getValue().isJsonArray()) return;
                int n = 0;
                for (JsonElement suffix : e.getValue().getAsJsonArray()) {
                    GeoBone bone = bones.get(e.getKey() + "_" + suffix.getAsString());
                    if (bone != null) chains.add(new Chain(bone, type, n++));
                }
            });
        }
        if (config.has("eye_blink")) {
            var ids = config.getAsJsonObject("eye_blink").get("eye");
            if (ids != null && ids.isJsonArray()) ids.getAsJsonArray().forEach(id -> addEye(bones, id));
            else if (ids != null) addEye(bones, ids);
        }
    }

    private void addEye(Map<String, GeoBone> bones, JsonElement id) {
        GeoBone eye = bones.get(id.getAsString());
        if (eye != null) eyes.add(eye);
    }

    private void bind(String part, GeoBone bone, float x, float y) {
        if (bone != null) joints.add(new Joint(part, bone, x, y));
    }

    void apply(MatrixStack m, float time, float stride, float moving, float attack, boolean skill, float hurt) {
        var rest = idle.at(time * 20);
        var gait = moving > 0 ? walk.at(stride * 20) : null;
        Track action = skill ? cast : archer ? null : strike;
        float phase = archer && skill ? FallenBow.summonPhase(attack) : attack;
        var hit = phase < 0 || action == null ? null : action.at(phase * action.clip.endTick);
        float weight = hit == null ? 0 : Math.min(1, Math.min(phase * 12, (1 - phase) * 7));
        float breath = MathHelper.sin(time * 3.15f) * (1 - moving);
        for (Joint j : joints) {
            sample(rest, j, 1);
            if (gait != null) sample(gait, j, moving);
            if (hit != null) sample(hit, j, weight);
            GeoBone b = j.bone;
            if (b == null) {
                // PlayerAnimator's body is measured in blocks about the waist; torso is a separate bone.
                m.translate(pose[0], pose[1] + .75f + .011f * breath, -pose[2]);
                m.multiply(RotationAxis.POSITIVE_Z.rotation(pose[5]));
                m.multiply(RotationAxis.POSITIVE_Y.rotation(pose[4]));
                m.multiply(RotationAxis.POSITIVE_X.rotation(-pose[3]));
                m.translate(0, -.75f, 0);
            } else {
                b.updatePosition(j.pivotX - pose[0], j.pivotY - pose[1], 0f - pose[2]);
                b.updateRotation(pose[3], -pose[4], b == torso ? pose[5] : -pose[5]);
            }
        }
        for (Chain chain : chains) {
            GeoBone b = chain.bone;
            int n = chain.offset;
            float sway = MathHelper.cos(time * 3.33f - n * .7854f) * .055f;
            if (chain.type.equals("tail") && n == 0) sway = MathHelper.lerp(moving, sway, MathHelper.cos(stride * 9) * .28f);
            if (chain.type.startsWith("wing")) {
                if (n == 0) b.setRotY((chain.type.equals("wing_l") ? -1 : 1) * (.7854f - .47f * MathHelper.cos(time * 7)));
            } else if (feral && chain.type.equals("tail")) b.setRotZ(b.getRotZ() + sway);
            else b.setRotY(b.getRotY() - sway);
        }
        float blink = MathHelper.clamp(Math.abs(time % 3.7f - 3.55f) * 12, .02f, 1);
        for (GeoBone eye : eyes) eye.setScaleY(blink);
        if (head != null) {
            head.setRotX(head.getRotX() + .035f * breath - .23f * hurt);
            head.setRotY(head.getRotY() + MathHelper.sin(time * 1.67f) * .075f * (1 - moving));
        }
        if (!feral && torso != null) torso.setRotX(torso.getRotX() + .021f * breath - .18f * hurt);
        if (archer) {
            FallenBow.aim(head, torso, left, right, attack, skill, weight);
        } else if (attack >= 0 && hit == null && right != null && left != null && torso != null) {
            // Upright forms without a dedicated attack use a shoulder wind-up, strike and follow-through.
            float pull = MathHelper.sin(MathHelper.clamp(attack / .32f, 0, 1) * MathHelper.PI);
            float reach = MathHelper.sin(MathHelper.clamp((attack - .16f) / .84f, 0, 1) * MathHelper.PI);
            float turn = .42f * pull - .46f * reach;
            right.setRotX(right.getRotX() + .72f * pull - 1.65f * reach);
            right.setRotZ(right.getRotZ() + .48f * pull + .23f * reach);
            left.setRotX(left.getRotX() - (skill ? 1.6f : -.45f) * reach - .42f * pull);
            left.setRotZ(left.getRotZ() - .24f * reach);
            right.setPosZ(right.getPosZ() + turn * 5);
            left.setPosZ(left.getPosZ() - turn * 5);
            torso.setRotY(torso.getRotY() + turn);
            torso.setRotX(torso.getRotX() + .16f * reach);
            if (head != null) head.setRotX(head.getRotX() + .12f * reach);
        }
    }

    private static float angle(float weight, float from, float to) {
        return from + MathHelper.wrapDegrees((to - from) * MathHelper.DEGREES_PER_RADIAN) * MathHelper.RADIANS_PER_DEGREE * weight;
    }

    private void sample(KeyframeAnimationPlayer player, Joint j, float weight) {
        // Use PlayerAnimator's own axis interpolation without boxing six floats into vectors.
        var part = player.bodyParts.get(j.part);
        float x = j.pivotX, y = j.pivotY, z = 0;
        float pitch = 0, yaw = 0, roll = 0;
        if (part != null && part.part != null) {
            x = part.x.getValueAtCurrentTick(x);
            y = part.y.getValueAtCurrentTick(y);
            z = part.z.getValueAtCurrentTick(z);
            pitch = part.pitch.getValueAtCurrentTick(pitch);
            yaw = part.yaw.getValueAtCurrentTick(yaw);
            roll = part.roll.getValueAtCurrentTick(roll);
        }
        if (weight == 1) {
            pose[0] = x; pose[1] = y; pose[2] = z;
            pose[3] = pitch; pose[4] = yaw; pose[5] = roll;
        } else {
            pose[0] = MathHelper.lerp(weight, pose[0], x);
            pose[1] = MathHelper.lerp(weight, pose[1], y);
            pose[2] = MathHelper.lerp(weight, pose[2], z);
            pose[3] = angle(weight, pose[3], pitch);
            pose[4] = angle(weight, pose[4], yaw);
            pose[5] = angle(weight, pose[5], roll);
        }
    }
}
