package net.jackcooper.shape_shifters_combat.game;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import net.minecraft.util.Identifier;

/** Checks the exact assets referenced by the match before either side accepts the pack.
 * No Minecraft client classes, resource packs or GeckoLib registries are needed here. */
public final class CustomModels {
    private final Map<Identifier, JsonObject> json = new HashMap<>();
    private final Map<Identifier, BufferedImage> textures = new LinkedHashMap<>();
    private int pixels, bones, cubes, frames;

    private CustomModels() {}

    public JsonObject model(Style style) { return json.get(style.model()); }
    public JsonObject animations(Style style) { return json.get(style.animations()).getAsJsonObject("animations"); }
    public Map<Identifier, BufferedImage> textures() { return textures; }

    public static CustomModels validate(Catalog catalog, Map<Identifier, byte[]> files) {
        var assets = new CustomModels();
        Set<Style> checked = new HashSet<>();
        for (Form form : catalog.forms.values()) {
            Style style = form.style;
            if (!style.custom() || !checked.add(style)) continue;
            try {
                for (Identifier id : style.assetIds()) {
                    byte[] data = files.get(id);
                    if (data == null) throw new IllegalArgumentException("Missing " + id);
                    if (id.getPath().endsWith(".png")) {
                        assets.textures.computeIfAbsent(id, key -> assets.texture(key, data));
                    } else {
                        assets.json.computeIfAbsent(id, key -> {
                            var root = PackFiles.json(data, key.toString());
                            // Keep only the data the board consumes. Extra editor metadata may
                            // otherwise be much larger than the rendered model itself.
                            root.keySet().retainAll(Set.of(key.equals(style.model()) ? "minecraft:geometry" : "animations"));
                            return root;
                        });
                    }
                }
                // Count geometry and tracks per baked rig, even when different styles share a file.
                Set<String> names = assets.geometry(new Definition(style.model().toString(), assets.model(style)));
                if (style.animations() != null) {
                    var clips = new Definition(style.animations().toString(), assets.json.get(style.animations())).child("animations");
                    assets.frames += CustomAnimations.check(clips, style, names);
                    if (assets.frames > 65536) throw clips.error("combined models exceed 65536 keyframes");
                }
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("Form " + form.id + " — " + e.getMessage(), e);
            }
        }
        return assets;
    }

    private BufferedImage texture(Identifier id, byte[] data) {
        try {
            ByteBuffer png = ByteBuffer.wrap(data);
            if (data.length < 45 || png.getLong() != 0x89504E470D0A1A0AL
                    || png.getInt(8) != 13 || png.getInt(12) != 0x49484452)
                throw new IOException("expected PNG signature and IHDR");
            int width = png.getInt(16), height = png.getInt(20);
            if (width < 1 || height < 1 || width > 1024 || height > 1024)
                throw new IOException("PNG dimensions must be 1..1024 per side");
            pixels += width * height;
            if (pixels > 8388608) throw new IOException("combined textures exceed 8388608 pixels");
            // Check chunk bounds before passing untrusted sizes to the PNG decoder.
            CRC32 crc = new CRC32();
            int chunk;
            do {
                if (png.remaining() < 12) throw new IOException("missing PNG end chunk");
                int size = png.getInt();
                if (size < 0 || size > png.remaining() - 8) throw new IOException("invalid PNG chunk size");
                crc.reset();
                crc.update(data, png.position(), size + 4);
                chunk = png.getInt();
                png.position(png.position() + size);
                if (png.getInt() != (int) crc.getValue()) throw new IOException("invalid PNG CRC");
            } while (chunk != 0x49454E44);
            if (png.hasRemaining()) throw new IOException("trailing data after PNG end");
            // Decode in memory on both sides and ignore embedded metadata. Reuse these
            // decoded pixels on the client without feeding network bytes to native code.
            var reader = ImageIO.getImageReadersByFormatName("png").next();
            try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
                reader.setInput(input, true, true);
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            throw new IllegalArgumentException(id + " — cannot read PNG: " + e.getMessage(), e);
        }
    }

    private Set<String> geometry(Definition root) {
        var geo = root.children("minecraft:geometry", 1, 1).get(0);
        geo.json.keySet().retainAll(Set.of("description", "bones"));
        var description = geo.child("description");
        description.json.keySet().retainAll(Set.of("texture_width", "texture_height"));
        description.integer("texture_width", 1, 4096);
        description.integer("texture_height", 1, 4096);
        var parts = geo.children("bones", 1, 256);
        bones += parts.size();
        if (bones > 4096) throw geo.error("combined models exceed 4096 bones");
        Map<String, String> parents = new LinkedHashMap<>();
        int count = 0;
        for (var part : parts) {
            String name = part.string("name");
            if (parents.containsKey(name)) throw part.error("duplicate bone " + name);
            parents.put(name, part.has("parent") ? part.string("parent") : null);
            transform(part);
            if (part.has("poly_mesh") || part.has("texture_meshes")) throw part.error("expected cube geometry");
            part.json.keySet().retainAll(Set.of("name", "parent", "pivot", "rotation", "inflate", "mirror", "cubes"));
            // GeckoLib 4.8.4 otherwise constructs a zero-length pivot array.
            if (!part.has("pivot")) {
                var origin = new JsonArray();
                for (int axis = 0; axis < 3; axis++) origin.add(0);
                part.json.add("pivot", origin);
            }
            if (!part.has("cubes")) continue;
            for (var cube : part.children("cubes", 0, 512)) {
                if (++count > 512) throw part.error("model exceeds 512 cubes");
                cube.json.keySet().retainAll(Set.of("origin", "size", "uv", "pivot", "rotation", "inflate", "mirror"));
                transform(cube);
                vector(cube, "origin", 3);
                vector(cube, "size", 3);
                int axes = 0;
                for (JsonElement value : cube.json.getAsJsonArray("size")) {
                    if (value.getAsFloat() < 0) throw cube.error("negative size");
                    if (value.getAsFloat() > 0) axes++;
                }
                if (axes < 2) throw cube.error("cube needs two nonzero dimensions");
                if (cube.has("uv") && cube.json.get("uv").isJsonArray()) {
                    vector(cube, "uv", 2);
                } else {
                    var uv = cube.child("uv");
                    uv.fields("north", "south", "east", "west", "up", "down");
                    if (uv.json.size() == 0) throw uv.error("missing face UVs");
                    for (String key : uv.json.keySet()) {
                        var face = uv.child(key);
                        face.json.keySet().retainAll(Set.of("uv", "uv_size", "uv_rotation"));
                        vector(face, "uv", 2);
                        vector(face, "uv_size", 2);
                        if (face.number("uv_rotation", 0, 0, 270) % 90 != 0)
                            throw face.error("uv_rotation must be 0, 90, 180 or 270");
                    }
                }
            }
        }
        if (count == 0) throw geo.error("expected at least one cube");
        cubes += count;
        if (cubes > 8192) throw geo.error("combined models exceed 8192 cubes");
        for (String name : parents.keySet()) {
            Set<String> path = new HashSet<>();
            for (String n = name; n != null; n = parents.get(n)) {
                if (!parents.containsKey(n)) throw geo.error("bone " + name + " references missing parent " + n);
                if (!path.add(n)) throw geo.error("bone parent cycle at " + n);
                if (path.size() > 32) throw geo.error("bone " + name + " exceeds 32 levels");
            }
        }
        return parents.keySet();
    }

    private static void transform(Definition d) {
        if (d.has("pivot")) vector(d, "pivot", 3);
        if (d.has("rotation")) vector(d, "rotation", 3);
        if (d.has("inflate")) number(d, "inflate", d.json.get("inflate"));
        d.flag("mirror", false);
    }

    private static void vector(Definition d, String field, int size) {
        for (JsonElement value : d.list(field, size, size)) number(d, field, value);
    }

    static float number(Definition d, String field, JsonElement value) {
        if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
            float n = value.getAsFloat();
            if (Float.isFinite(n) && Math.abs(n) <= 65536) return n;
        }
        throw d.error(field, "expected a finite number in -65536..65536");
    }
}
