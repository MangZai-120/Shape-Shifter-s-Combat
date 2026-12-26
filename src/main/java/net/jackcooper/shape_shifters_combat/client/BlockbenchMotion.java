package net.jackcooper.shape_shifters_combat.client;

import com.eliotlash.mclib.math.IValue;
import com.eliotlash.mclib.math.MathBuilder;
import com.eliotlash.mclib.math.Variable;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.jackcooper.shape_shifters_combat.game.Form;
import net.jackcooper.shape_shifters_combat.game.Style;
import net.minecraft.resource.ResourceManager;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.core.molang.functions.CosDegrees;
import software.bernie.geckolib.loading.FileLoader;

/** Samples each board rig's Blockbench tracks with a private clock and pose buffer. */
final class BlockbenchMotion {
    private static final int STRIDE = 9;
    private static final float SLASH_CONTACT = .1875f;
    private final GeoBone[] joints;
    private final Clip idle, walk, strike, cast;
    private final boolean orcafis, custom;
    private final float[] pose, sample, neutral;

    BlockbenchMotion(Form form, ResourceManager resources, Identifier animations, Map<String, GeoBone> bones) {
        this(form, FileLoader.loadFile(animations, resources).getAsJsonObject("animations"), animations, bones);
    }

    BlockbenchMotion(Form form, JsonObject clips, Identifier animations, Map<String, GeoBone> bones) {
        Map<String, Integer> offsets = new LinkedHashMap<>();
        orcafis = form.look == Form.Look.ORCAFIS;
        custom = form.style.custom();
        if (custom) {
            Map<String, Clip> selected = new HashMap<>();
            idle = action(form.style, "idle", clips, selected, offsets);
            walk = action(form.style, "walk", clips, selected, offsets);
            strike = action(form.style, "attack", clips, selected, offsets);
            Clip skill = action(form.style, "cast", clips, selected, offsets);
            cast = skill == null ? strike : skill;
        } else {
            idle = new Clip(clips, orcafis ? "idle" : "idle_ctrl", offsets);
            walk = new Clip(clips, orcafis ? "walk" : "walk_ctrl", offsets);
            strike = new Clip(clips, orcafis ? "attack" : "tail_attack_1", offsets);
            cast = new Clip(clips, orcafis ? "tail_spin_360" : "tail_hammer_slam", offsets);
        }
        joints = new GeoBone[offsets.size()];
        offsets.forEach((name, offset) -> {
            GeoBone joint = bones.get(name);
            if (joint == null) throw new IllegalArgumentException(animations + " requires bone " + name);
            joints[offset / STRIDE] = joint;
        });
        pose = new float[joints.length * STRIDE];
        sample = new float[pose.length];
        neutral = new float[pose.length];
        for (int i = 0; i < neutral.length; i += STRIDE) Arrays.fill(neutral, i + 6, i + STRIDE, 1);
    }

    private Clip action(Style style, String action, JsonObject clips, Map<String, Clip> selected, Map<String, Integer> offsets) {
        String name = style.clips().getOrDefault(action, action);
        return clips.has(name) ? selected.computeIfAbsent(name, key -> new Clip(clips, key, offsets)) : null;
    }

    void apply(float seconds, float stride, float moving, float attack, boolean skill) {
        if (idle == null) System.arraycopy(neutral, 0, pose, 0, pose.length);
        else idle.sample(seconds, pose);
        if (moving > 0 && walk != null) {
            walk.sample(stride * 1.2f, sample);
            blend(moving);
        }
        Clip clip = skill ? cast : strike;
        if (attack >= 0 && attack <= 1 && clip != null) {
            if (custom) {
                clip.sample(attack * clip.length, sample);
            } else if (orcafis) {
                // The jaw shuts halfway through the bite. The tail faces the target at 0.55 s
                // of a 1.16667 s spin. Both must land with the board's 0.205 s impact cue.
                float contact = .205f / (skill ? .82f : .68f);
                float hit = skill ? .55f / 1.16667f : .5f;
                float rate = contact * (1 - hit) / (hit * (1 - contact));
                float phase = attack / (attack + rate * (1 - attack));
                clip.sample(phase * clip.length, sample);
            } else if (skill) {
                cast.sample(attack * cast.length, sample);
            } else {
                // Match the beast form's doubled slash windup and normal recovery.
                float elapsed = attack * (strike.length - SLASH_CONTACT);
                strike.sample(elapsed + Math.min(elapsed, SLASH_CONTACT), sample);
            }
            float weight = Math.min(1, Math.min(attack * 10, (1 - attack) * 6));
            blend(weight * weight * (3 - 2 * weight));
        }
        for (int i = 0; i < joints.length; i++) {
            GeoBone bone = joints[i];
            var rest = bone.getInitialSnapshot();
            int j = i * STRIDE;
            bone.updateRotation(rest.getRotX() - pose[j] * MathHelper.RADIANS_PER_DEGREE,
                    rest.getRotY() - pose[j + 1] * MathHelper.RADIANS_PER_DEGREE,
                    rest.getRotZ() + pose[j + 2] * MathHelper.RADIANS_PER_DEGREE);
            bone.updatePosition(pose[j + 3], pose[j + 4], pose[j + 5]);
            if (custom) {
                // Cubic interpolation can overshoot the validated keyframe range.
                for (int a = 6; a < STRIDE; a++) pose[j + a] = MathHelper.clamp(pose[j + a], 0, 8);
            }
            bone.updateScale(pose[j + 6], pose[j + 7], pose[j + 8]);
        }
    }

    private void blend(float weight) {
        // Preserve the whole rotation of tail_spin_360. Only blend across the shortest
        // arc during the transitions into and out of the action.
        if (weight >= 1) {
            System.arraycopy(sample, 0, pose, 0, pose.length);
            return;
        }
        for (int i = 0; i < pose.length; i++) {
            float delta = sample[i] - pose[i];
            pose[i] += weight * (i % STRIDE < 3 ? MathHelper.wrapDegrees(delta) : delta);
        }
    }

    private final class Clip {
        // Never modify GeckoLib's global animation clock while rendering the board.
        private final Variable clock = new Variable("query.anim_time", 0);
        private final List<Track> tracks = new ArrayList<>();
        private final float length;
        private final boolean loop;

        Clip(JsonObject clips, String name, Map<String, Integer> offsets) {
            JsonObject clip = clips.getAsJsonObject(name);
            if (clip == null) throw new IllegalArgumentException("Missing Blockbench animation " + name);
            length = clip.get("animation_length").getAsFloat();
            loop = clip.has("loop") && clip.get("loop").getAsBoolean();
            MathBuilder parser = null;
            if (!custom) {
                parser = new MathBuilder();
                parser.register(clock);
                parser.functions.put("math.cos", CosDegrees.class);
            }
            for (var entry : clip.getAsJsonObject("bones").entrySet()) {
                int offset = offsets.computeIfAbsent(entry.getKey(), key -> offsets.size() * STRIDE);
                for (var channel : entry.getValue().getAsJsonObject().entrySet()) {
                    int index = switch (channel.getKey()) {
                        case "rotation" -> 0;
                        case "position" -> 3;
                        case "scale" -> 6;
                        default -> throw new IllegalArgumentException("Unknown Blockbench channel " + channel.getKey());
                    };
                    tracks.add(new Track(offset + index, channel.getValue(), parser));
                }
            }
        }

        void sample(float seconds, float[] output) {
            float time = loop ? Math.max(0, seconds) % length : MathHelper.clamp(seconds, 0, length);
            clock.set(time);
            // A partial custom walk/attack replaces only its animated channels.
            System.arraycopy(custom && output != pose ? pose : neutral, 0, output, 0, output.length);
            for (int i = 0; i < tracks.size(); i++) tracks.get(i).sample(time, loop, output);
        }
    }

    private static final class Track {
        private final int offset;
        private final float[] time, values;
        private float[] incoming;
        private final boolean[] smooth;
        private final IValue[] expressions;

        Track(int offset, JsonElement channel, MathBuilder parser) {
            this.offset = offset;
            if (channel.isJsonArray()) {
                time = new float[1];
                values = new float[3];
                smooth = null;
                expressions = new IValue[3];
                for (int axis = 0; axis < 3; axis++) {
                    var value = channel.getAsJsonArray().get(axis).getAsJsonPrimitive();
                    if (value.isNumber()) values[axis] = value.getAsFloat();
                    else {
                        if (parser == null) throw new IllegalArgumentException("Custom tracks require numeric keys");
                        try {
                            expressions[axis] = parser.parse(value.getAsString());
                        } catch (Exception e) {
                            throw new IllegalArgumentException("Invalid Blockbench animation expression " + value, e);
                        }
                    }
                }
                return;
            }
            expressions = null;
            var keys = channel.getAsJsonObject().entrySet().stream()
                    .sorted(Comparator.comparingDouble(key -> Double.parseDouble(key.getKey()))).toList();
            time = new float[keys.size()];
            smooth = new boolean[keys.size()];
            values = new float[3 * keys.size()];
            for (int i = 0; i < keys.size(); i++) {
                time[i] = Float.parseFloat(keys.get(i).getKey());
                JsonElement frame = keys.get(i).getValue(), pre = null;
                if (frame.isJsonObject()) {
                    JsonObject key = frame.getAsJsonObject();
                    smooth[i] = key.has("lerp_mode") && "catmullrom".equals(key.get("lerp_mode").getAsString());
                    if (parser == null) pre = key.get("pre");
                    frame = key.get("post");
                }
                for (int a = 0; a < 3; a++) values[i * 3 + a] = frame.getAsJsonArray().get(a).getAsFloat();
                if (pre != null) {
                    if (incoming == null) incoming = values.clone();
                    for (int a = 0; a < 3; a++) incoming[i * 3 + a] = pre.getAsJsonArray().get(a).getAsFloat();
                } else if (incoming != null) {
                    System.arraycopy(values, i * 3, incoming, i * 3, 3);
                }
            }
        }

        void sample(float t, boolean loop, float[] output) {
            if (expressions != null) {
                for (int a = 0; a < 3; a++) output[offset + a] =
                        expressions[a] == null ? values[a] : (float) expressions[a].get();
                return;
            }
            int index = Arrays.binarySearch(time, t);
            int right = index < 0 ? -index - 1 : index;
            if (index >= 0 || right == 0 || right == time.length) {
                float[] exact = index < 0 && right == 0 && incoming != null ? incoming : values;
                System.arraycopy(exact, Math.min(right, time.length - 1) * 3, output, offset, 3);
                return;
            }
            int left = right - 1;
            float u = (t - time[left]) / (time[right] - time[left]);
            // The loop duplicates its end key, so the outer control points sit one key in.
            boolean wrap = loop && time.length > 2;
            int before = left > 0 ? left - 1 : wrap ? time.length - 2 : left;
            int after = right + 1 < time.length ? right + 1 : wrap ? 1 : right;
            for (int a = 0; a < 3; a++) {
                float start = values[left * 3 + a], end = (incoming == null ? values : incoming)[right * 3 + a];
                output[offset + a] = smooth[left] || smooth[right]
                        ? MathHelper.catmullRom(u, values[before * 3 + a], start, end, values[after * 3 + a])
                        : MathHelper.lerp(u, start, end);
            }
        }
    }
}
