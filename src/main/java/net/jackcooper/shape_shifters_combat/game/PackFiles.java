package net.jackcooper.shape_shifters_combat.game;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import net.minecraft.util.Identifier;

/** Only board data and referenced art are distributed. No entry is extracted to the game directory. */
public record PackFiles(Catalog catalog, Map<Identifier, byte[]> assets) {
    public record Prepared(PackFiles files, CustomModels models) {}
    public static final int MIB = 1024 * 1024;
    public static final int MAX_MIB = 16;
    private static final int MAX_EXPANDED = 32 * MIB;
    private static final int FILE_LIMIT = 2 * MIB;
    private static final int ENTRY_LIMIT = 512;
    private static final String CATALOG = "catalog.json";

    public static String digest(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    public static byte[] read(Path path, int limit) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > limit) {
            throw new IOException(path.getFileName() + " — expected a regular file up to " + limit + " bytes");
        }
        try (var stream = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] data = stream.readNBytes(limit + 1);
            if (data.length == 0 || data.length > limit) throw new IOException("Invalid size of " + path.getFileName());
            return data;
        }
    }

    public static JsonObject json(byte[] data, String path) {
        try (var reader = new JsonReader(new StringReader(utf8(data)))) {
            JsonElement object = value(reader, 0, new int[]{200000});
            if (!object.isJsonObject() || reader.peek() != JsonToken.END_DOCUMENT) {
                throw new IllegalArgumentException("expected one JSON object");
            }
            return object.getAsJsonObject();
        } catch (IOException | RuntimeException error) {
            throw new IllegalArgumentException(path + " — " + error.getMessage(), error);
        }
    }

    private static String utf8(byte[] data) throws CharacterCodingException {
        String s = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
        return s.startsWith("\uFEFF") ? s.substring(1) : s;
    }

    private static JsonElement value(JsonReader reader, int depth, int[] budget) throws IOException {
        if (depth > 64) throw new IllegalArgumentException("JSON nesting exceeds 64");
        if (--budget[0] < 0) throw new IllegalArgumentException("Too many JSON values");
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                reader.beginObject();
                JsonObject obj = new JsonObject();
                while (reader.hasNext()) {
                    String key = reader.nextName();
                    if (key.length() > 512) throw new IllegalArgumentException("JSON key exceeds 512 characters");
                    if (obj.has(key)) throw new IllegalArgumentException("duplicate key " + reader.getPath());
                    obj.add(key, value(reader, depth + 1, budget));
                }
                reader.endObject();
                yield obj;
            }
            case BEGIN_ARRAY -> {
                reader.beginArray();
                JsonArray list = new JsonArray();
                while (reader.hasNext()) list.add(value(reader, depth + 1, budget));
                reader.endArray();
                yield list;
            }
            case STRING -> new JsonPrimitive(reader.nextString());
            case BOOLEAN -> new JsonPrimitive(reader.nextBoolean());
            case NUMBER -> {
                String raw = reader.nextString();
                if (raw.length() > 64) throw new IllegalArgumentException("number too long at " + reader.getPath());
                BigDecimal n = new BigDecimal(raw);
                if (!Float.isFinite(n.floatValue()) || n.scale() > 256) {
                    throw new IllegalArgumentException("number out of range at " + reader.getPath());
                }
                yield new JsonPrimitive(n);
            }
            case NULL -> { reader.nextNull(); yield JsonNull.INSTANCE; }
            default -> throw new IllegalArgumentException("unexpected value at " + reader.getPath());
        };
    }

    private static Map<String, byte[]> unzip(byte[] data) throws IOException {
        if (data.length > MAX_MIB * MIB) throw new IOException("ZIP exceeds the transfer limit");
        Map<String, byte[]> files = new TreeMap<>();
        int count = 0, remaining = MAX_EXPANDED;
        try (var stream = new ZipInputStream(new ByteArrayInputStream(data), StandardCharsets.UTF_8)) {
            for (ZipEntry entry; (entry = stream.getNextEntry()) != null;) {
                String name = entry.getName();
                if (++count > ENTRY_LIMIT || name.length() > 256 || name.startsWith("/") || name.contains("..")
                        || name.contains("\\") || name.contains("//") || name.contains(":")) {
                    throw new IOException("Unsafe or excessive ZIP entry " + name);
                }
                int max = Math.min(remaining, entry.isDirectory() ? 0 : FILE_LIMIT);
                byte[] bytes = stream.readNBytes(max + 1);
                if (bytes.length > max) throw new IOException("Expanded ZIP limit exceeded at " + name);
                remaining -= bytes.length;
                if (!entry.isDirectory() && files.put(name, bytes) != null) throw new IOException("Duplicate entry " + name);
            }
        }
        if (files.isEmpty()) throw new IOException("No files in ZIP");
        return files;
    }

    private static Identifier art(String name) throws IOException {
        if (!name.matches("assets/[a-z0-9_.-]+/pieces/[a-z0-9_./-]+\\.(geo\\.json|animation\\.json|png)")) {
            throw new IOException("Unsupported board pack file " + name);
        }
        return new Identifier(name.substring("assets/".length()).replaceFirst("/", ":"));
    }

    /** Resolve references only after all enabled layers have been applied. */
    public static void apply(byte[] data, String source, Catalog.Builder builder,
                             Map<Identifier, byte[]> images, Map<String, byte[]> notices) throws IOException {
        apply(data, source, builder, images, notices, true);
    }

    public static void checkUpload(byte[] data, String source) throws IOException {
        apply(data, source, new Catalog.Builder(), new HashMap<>(), new HashMap<>(), false);
    }

    private static void apply(byte[] data, String source, Catalog.Builder builder, Map<Identifier, byte[]> images,
                              Map<String, byte[]> notices, boolean checkStyle) throws IOException {
        boolean content = false;
        for (var entry : unzip(data).entrySet()) {
            String path = entry.getKey();
            if (path.equals("pack.mcmeta")) {
                json(entry.getValue(), path);
                continue;
            }
            if (path.equals("pack.png")) continue;
            if (path.matches("(LICENSE|NOTICE)(\\.txt)?")) {
                byte[] notice = entry.getValue();
                checkNotice(notice);
                notices.put("notices/" + digest(notice) + ".txt", notice);
                continue;
            }
            if (path.matches("data/[a-z0-9_.-]+/shape_shifters_combat/[a-z0-9_./-]+\\.json")) {
                Identifier id = new Identifier(path.substring(5).replaceFirst("/", ":"));
                JsonObject patch = json(entry.getValue(), path);
                builder.apply(id, patch.toString(), source);
                if (checkStyle && id.getPath().startsWith("shape_shifters_combat/styles/") && !builder.customStyle(id)) {
                    throw new IOException(path + " — reference a built-in style from the form or use preset custom");
                }
            } else {
                Identifier asset = art(path);
                images.put(asset, entry.getValue());
            }
            content = true;
        }
        if (!content) throw new IOException("Missing data/ or assets/ at the root of " + source);
        long combined = images.values().stream().mapToLong(a -> a.length).sum();
        if (combined > MAX_EXPANDED) throw new IOException("Combined board art exceeds 32 MiB");
    }

    public static PackFiles checked(Catalog book, Map<Identifier, byte[]> images) {
        return validate(book, images).files();
    }

    private static Prepared validate(Catalog book, Map<Identifier, byte[]> images) {
        Map<Identifier, byte[]> used = new HashMap<>();
        for (Form form : book.forms.values()) {
            for (Identifier id : form.style.assetIds()) {
                byte[] bytes = images.get(id);
                if (bytes == null) throw new IllegalArgumentException(form.id + " — missing assets/"
                        + id.getNamespace() + "/" + id.getPath());
                used.put(id, bytes);
            }
        }
        return new Prepared(new PackFiles(book, Map.copyOf(used)), CustomModels.validate(book, used));
    }

    /** The transfer archive contains the resolved rules, including removals, instead of executable pack contents. */
    private static void checkNotice(byte[] notice) throws IOException {
        if (notice.length > 65536 || utf8(notice).indexOf(0) >= 0) throw new IOException("Invalid license text");
    }

    public byte[] encode(int limit, Map<String, byte[]> notices) throws IOException {
        var entries = new TreeMap<String, byte[]>();
        try (var license = PackFiles.class.getResourceAsStream("/META-INF/shape_shifters_combat/LICENSE")) {
            if (license == null) throw new IOException("Missing board license");
            byte[] content = license.readAllBytes();
            entries.putAll(notices);
            entries.remove("notices/" + digest(content) + ".txt");
            entries.put("LICENSE", content);
        }
        entries.put(CATALOG, catalog.encoded.getBytes(StandardCharsets.UTF_8));
        assets.forEach((id, bytes) -> entries.put("assets/" + id.getNamespace() + "/" + id.getPath(), bytes));
        if (entries.size() > ENTRY_LIMIT) throw new IOException("Too many resolved pack files");
        int remaining = MAX_EXPANDED;
        var bytes = new ByteArrayOutputStream();
        try (var out = new ZipOutputStream(bytes)) {
            for (var e : entries.entrySet()) {
                remaining -= e.getValue().length;
                if (remaining < 0 || e.getKey().length() > 256) throw new IOException("Resolved pack too large at " + e.getKey());
                var file = new ZipEntry(e.getKey());
                file.setTime(0);
                out.putNextEntry(file);
                out.write(e.getValue());
                out.closeEntry();
            }
        }
        if (bytes.size() > limit) throw new IOException("Resolved pack exceeds " + limit + " bytes");
        return bytes.toByteArray();
    }

    public static PackFiles decode(byte[] data) throws IOException {
        return prepare(data).files();
    }

    public static Prepared prepare(byte[] data) throws IOException {
        var files = unzip(data);
        byte[] definition = files.remove(CATALOG);
        if (definition == null) throw new IOException("Missing " + CATALOG);
        json(definition, CATALOG);
        var images = new HashMap<Identifier, byte[]>();
        for (var e : files.entrySet()) {
            if (e.getKey().equals("LICENSE") || e.getKey().matches("notices/[0-9a-f]{64}\\.txt")) checkNotice(e.getValue());
            else images.put(art(e.getKey()), e.getValue());
        }
        return validate(Catalog.decode(utf8(definition)), images);
    }
}
