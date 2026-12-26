package net.jackcooper.shape_shifters_combat.game;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

/** A path is carried through every nested field so pack authors can fix a failed reload. */
final class Definition {
    final String path;
    final JsonObject json;
    private final JsonObject book;
    private final String node;
    private final Map<String, String> origins;

    Definition(String path, JsonElement value) {
        this(path, value, null, Map.of());
    }

    Definition(String path, JsonElement value, JsonObject book, Map<String, String> origins) {
        this(path, value, book, origins, "");
    }

    private Definition(String path, JsonElement value, JsonObject book, Map<String, String> origins, String node) {
        this.path = path;
        this.node = node;
        this.origins = origins;
        this.book = book;
        if (value == null || !value.isJsonObject()) throw error("expected an object");
        json = value.getAsJsonObject();
    }

    IllegalArgumentException error(String message) {
        return errorAt(path, node, origins, message);
    }

    IllegalArgumentException error(String key, String message) {
        return errorAt(path, field(key), origins, message);
    }

    private String field(String key) { return node.isEmpty() ? key : node + "." + key; }

    // Lists are replaced as a whole. Only skill params can have different sources within one field.
    static IllegalArgumentException errorAt(String file, String field, Map<String, String> origins, String message) {
        String key = field;
        while (!key.isEmpty() && !origins.containsKey(key)) {
            int end = Math.max(key.lastIndexOf('.'), key.lastIndexOf('['));
            key = end < 0 ? "" : key.substring(0, end);
        }
        String source = origins.getOrDefault(key, "");
        return new IllegalArgumentException(file + (field.isEmpty() ? "" : "." + field)
                + (source.isEmpty() ? "" : " in " + source) + " — " + message);
    }

    void fields(String... names) {
        Set<String> keys = Set.of(names);
        for (String k : json.keySet()) if (!keys.contains(k)) throw error(k, "unknown field " + k);
    }

    boolean has(String k) { return json.has(k); }
    Definition child(String key) { return new Definition(path, json.get(key), book, origins, field(key)); }

    List<JsonElement> list(String key, int min, int max) {
        JsonElement value = json.get(key);
        if (value == null || !value.isJsonArray()) throw error(key, "expected array " + key);
        var result = new ArrayList<JsonElement>();
        value.getAsJsonArray().forEach(result::add);
        if (result.size() < min || result.size() > max) throw error(key, "length must be " + min + ".." + max);
        return result;
    }

    List<Definition> children(String key, int min, int max) {
        List<Definition> out = new ArrayList<>();
        for (JsonElement element : list(key, min, max))
            out.add(new Definition(path, element, book, origins, field(key) + "[" + out.size() + "]"));
        return out;
    }

    String string(String key) { return string(key, json.get(key)); }

    String string(String key, JsonElement v) {
        if (v == null || !v.isJsonPrimitive() || !v.getAsJsonPrimitive().isString()
                || v.getAsString().isBlank() || v.getAsString().length() > 512)
            throw error(key, "invalid or missing string " + key);
        return v.getAsString();
    }

    int integer(String key, int min, int max) { return integer(key, json.get(key), min, max); }

    int integer(String key, JsonElement value, int min, int max) {
        if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
            try {
                int n = value.getAsBigDecimal().intValueExact();
                if (n >= min && n <= max) return n;
            } catch (ArithmeticException | NumberFormatException ignored) { }
        }
        throw error(key, "must be an integer " + min + ".." + max);
    }

    int number(String key, int fallback, int min, int max) {
        return has(key) ? integer(key, min, max) : fallback;
    }

    boolean flag(String k, boolean fallback) {
        if (!has(k)) return fallback;
        if (!json.get(k).isJsonPrimitive() || !json.getAsJsonPrimitive(k).isBoolean()) throw error(k, "invalid boolean " + k);
        return json.get(k).getAsBoolean();
    }

    <E extends Enum<E>> E choice(String key, Class<E> type) {
        String value = string(key);
        try { return Enum.valueOf(type, value.toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException e) { throw error(key, "unknown " + key + " = " + value); }
    }

    Identifier asset(String key) {
        String id = string(key);
        Identifier parsed = Identifier.tryParse(id);
        if (parsed == null || parsed.getPath().isBlank() || id.contains("..") || parsed.getPath().startsWith("/"))
            throw error(key, "bad " + key + " = " + id);
        return parsed;
    }

    String id(String key) {
        String id = string(key);
        if (id.length() > 128 || !id.equals(asset(key).toString())) throw error(key, "must use namespace:path");
        return id;
    }

    <T> T ref(String key, Map<String, T> index) {
        String id = id(key);
        T value = index.get(id);
        if (value == null) throw error(key, "unknown " + key + " = " + id);
        return value;
    }

    Text text(String key) {
        if (has(key) && json.get(key).isJsonPrimitive()) return Text.literal(string(key));
        Definition label = child(key);
        if (label.has("key")) {
            label.fields("key", "args");
            if (!label.has("args")) return Text.translatable(label.string("key"));
            List<Object> args = new ArrayList<>();
            for (var element : label.list("args", 1, 24))
                args.add(argument(key + ".args[" + args.size() + "]", label.string("args", element)));
            return Text.translatable(label.string("key"), args.toArray());
        }
        label.fields("zh_cn", "en_us");
        return Text.translatable("shape_shifters_combat.content", label.string("zh_cn"), label.string("en_us"));
    }

    // Only numeric fields are accessible. Templates cannot evaluate expressions or call Java.
    private String argument(String field, String source) {
        boolean seconds = source.endsWith("_ticks") || source.endsWith(".ticks") || source.endsWith(":seconds");
        String[] parts = source.replace(":seconds", "").split("\\.");
        JsonElement value = json;
        int index = 0;
        try {
            if (parts[0].equals("rules")) {
                value = book.get("shape_shifters_combat:rules");
                index++;
            }
            for (; index < parts.length; index++) {
                String part = parts[index];
                if (value.isJsonArray()) value = value.getAsJsonArray().get(Integer.parseInt(part));
                else value = value.getAsJsonObject().get(part);
            }
            int n = integer(source, value, 0, 1000000);
            if (seconds) return BigDecimal.valueOf(n * 5L, 2).stripTrailingZeros().toPlainString();
            return Integer.toString(n);
        } catch (RuntimeException ex) {
            throw error(field, "invalid text argument " + source + ", check the description and effects");
        }
    }
}
