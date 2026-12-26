package net.jackcooper.shape_shifters_combat.game;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/** The board samples numeric Blockbench keys only. Validate even unused clips before
 * resolving the four actions, so a different style cannot expose an unchecked track. */
final class CustomAnimations {
    private static final Pattern TIME = Pattern.compile("[0-9]+(?:\\.[0-9]+)?");

    private CustomAnimations() {}

    static int check(Definition clips, Style style, Set<String> names) {
        if (clips.json.size() < 1 || clips.json.size() > 64) throw clips.error("expected 1..64 animation clips");
        boolean found = false;
        for (String action : Style.ACTIONS) {
            String name = style.clips().getOrDefault(action, action);
            if (clips.has(name)) found = true;
            else if (style.clips().containsKey(action)) throw clips.error("missing clips." + action + " = " + name);
        }
        if (!found) throw clips.error("no matching animations, map at least one name in clips");
        int count = 0;
        for (String name : clips.json.keySet()) {
            if (name.isBlank() || name.length() > 512) throw clips.error("invalid animation name");
            var clip = clips.child(name);
            clip.fields("loop", "animation_length", "bones");
            JsonElement loop = clip.json.get("loop");
            if (loop != null && loop.isJsonPrimitive() && loop.getAsJsonPrimitive().isString()) {
                if (!loop.getAsString().equals("hold_on_last_frame")) throw clip.error("loop", "invalid loop mode");
                clip.json.addProperty("loop", false);
            } else clip.flag("loop", false);
            float length = CustomModels.number(clip, "animation_length", clip.json.get("animation_length"));
            if (!(length > 0 && length <= 3600)) throw clip.error("animation_length", "must be in (0, 3600]");
            var bones = clip.child("bones");
            if (bones.json.size() == 0) throw bones.error("expected at least one animated bone");
            for (String bone : bones.json.keySet()) {
                if (!names.contains(bone)) throw bones.error(bone, "unknown bone " + bone + " in " + style.model());
                var tracks = bones.child(bone);
                tracks.fields("rotation", "position", "scale");
                if (tracks.json.size() == 0) throw tracks.error("expected rotation, position or scale");
                for (String channel : tracks.json.keySet()) {
                    count += track(tracks, channel, length);
                    if (count > 65536) throw tracks.error(channel, "too many keyframes");
                }
            }
        }
        return count;
    }

    private static int track(Definition tracks, String channel, float length) {
        JsonElement value = tracks.json.get(channel);
        boolean scale = channel.equals("scale");
        if (!value.isJsonObject()) {
            tracks.json.add(channel, vector(tracks, channel, value, scale));
            return 1;
        }
        var keys = tracks.child(channel);
        if (keys.json.size() == 0 || keys.json.size() > 1024) throw keys.error("expected 1..1024 keyframes");
        Set<Float> times = new HashSet<>();
        for (String key : keys.json.keySet()) {
            if (key.length() > 32 || !TIME.matcher(key).matches()) throw keys.error(key, "invalid keyframe time");
            float time = Float.parseFloat(key);
            if (time > length || !times.add(time)) throw keys.error(key, "duplicate or out-of-range keyframe time");
            JsonElement frame = keys.json.get(key);
            if (frame.isJsonObject()) {
                var data = keys.child(key);
                data.fields("post", "pre", "lerp_mode", "vector", "easing");
                if (data.has("post") == data.has("vector")) throw data.error("expected post or vector");
                if (data.has("lerp_mode") && data.has("easing")) throw data.error("ambiguous interpolation");
                String mode = data.has("easing") ? data.string("easing") :
                        data.has("lerp_mode") ? data.string("lerp_mode") : "linear";
                if (!mode.equals("linear") && !mode.equals("catmullrom"))
                    throw data.error("unsupported interpolation " + mode);
                // Normalize the GeckoLib vector form to the same numeric keys used by the board.
                if (data.has("easing")) data.json.add("lerp_mode", data.json.remove("easing"));
                if (data.has("vector")) data.json.add("post", data.json.remove("vector"));
                data.json.add("post", vector(data, "post", data.json.get("post"), scale));
                if (data.has("pre")) data.json.add("pre", vector(data, "pre", data.json.get("pre"), scale));
            } else {
                keys.json.add(key, vector(keys, key, frame, scale));
            }
        }
        return times.size();
    }

    private static JsonArray vector(Definition d, String key, JsonElement value, boolean scale) {
        if (scale && value.isJsonPrimitive()) {
            var uniform = new JsonArray();
            for (int i = 0; i < 3; i++) uniform.add(value);
            value = uniform;
        }
        if (!value.isJsonArray() || value.getAsJsonArray().size() != 3)
            throw d.error(key, "expected three numeric components");
        for (JsonElement axis : value.getAsJsonArray()) {
            float n = CustomModels.number(d, key, axis);
            if (scale && (n < 0 || n > 8)) throw d.error(key, "scale must be 0..8");
        }
        return value.getAsJsonArray();
    }
}
