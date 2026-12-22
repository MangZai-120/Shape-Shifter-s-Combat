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

    Definition(String path, JsonElement value) {
        this(path, value, null);
    }

    Definition(String path, JsonElement value, JsonObject book) {
        this.path = path;
        this.book = book;
        if (value == null || !value.isJsonObject()) throw error("expected an object");
        json = value.getAsJsonObject();
    }

    IllegalArgumentException error(String message) {
        return new IllegalArgumentException(path + " — " + message);
    }

    void fields(String... names) {
        Set<String> keys = Set.of(names);
        for (String k : json.keySet()) if (!keys.contains(k)) throw error("unknown field " + k);
    }

    boolean has(String k) { return json.has(k); }
    Definition child(String key) { return new Definition(path + "." + key, json.get(key)); }

    List<JsonElement> list(String key, int min, int max) {
        JsonElement value = json.get(key);
        if (value == null || !value.isJsonArray()) throw error("expected array " + key);
        var result = new ArrayList<JsonElement>();
        value.getAsJsonArray().forEach(result::add);
        if (result.size() < min || result.size() > max) throw error(key + " length must be " + min + ".." + max);
        return result;
    }

    List<Definition> children(String key, int min, int max) {
        List<Definition> out = new ArrayList<>();
        for (JsonElement element : list(key, min, max)) out.add(new Definition(path + "." + key + "[" + out.size() + "]", element));
        return out;
    }

    String string(String key) { return string(key, json.get(key)); }

    String string(String key, JsonElement v) {
        if (v == null || !v.isJsonPrimitive() || !v.getAsJsonPrimitive().isString()
                || v.getAsString().isBlank() || v.getAsString().length() > 512)
            throw error("invalid or missing string " + key);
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
        throw error(key + " must be an integer " + min + ".." + max);
    }

    int number(String key, int fallback, int min, int max) {
        return has(key) ? integer(key, min, max) : fallback;
    }

    boolean flag(String k, boolean fallback) {
        if (!has(k)) return fallback;
        if (!json.get(k).isJsonPrimitive() || !json.getAsJsonPrimitive(k).isBoolean()) throw error("invalid boolean " + k);
        return json.get(k).getAsBoolean();
    }

    <E extends Enum<E>> E choice(String key, Class<E> type) {
        String value = string(key);
        try { return Enum.valueOf(type, value.toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException e) { throw error("unknown " + key + " = " + value); }
    }

    Identifier asset(String key) {
        String id = string(key);
        Identifier parsed = Identifier.tryParse(id);
        if (parsed == null || parsed.getPath().isBlank() || id.contains("..") || parsed.getPath().startsWith("/"))
            throw error("bad " + key + " = " + id);
        return parsed;
    }

    String id(String key) {
        String id = string(key);
        if (id.length() > 128 || !id.equals(asset(key).toString())) throw error(key + " must use namespace:path");
        return id;
    }

    <T> T ref(String key, Map<String, T> index) {
        String id = id(key);
        T value = index.get(id);
        if (value == null) throw error("unknown " + key + " = " + id);
        return value;
    }

    Text text(String key) {
        if (has(key) && json.get(key).isJsonPrimitive()) return Text.literal(string(key));
        Definition label = child(key);
        if (label.has("key")) {
            label.fields("key", "args");
            if (!label.has("args")) return Text.translatable(label.string("key"));
            List<Object> args = new ArrayList<>();
            for (var element : label.list("args", 1, 24)) args.add(argument(label.string("args", element)));
            return Text.translatable(label.string("key"), args.toArray());
        }
        label.fields("zh_cn", "en_us");
        return Text.translatable("shape_shifters_combat.content", label.string("zh_cn"), label.string("en_us"));
    }

    // Only numeric fields are accessible. Templates cannot evaluate expressions or call Java.
    private String argument(String source) {
        boolean seconds = source.endsWith("_ticks") || source.endsWith(".ticks") || source.endsWith(":seconds");
        String[] parts = source.replace(":seconds", "").split("\\.");
        JsonElement value = json;
        int index = 0;
        if (parts[0].equals("rules")) {
            value = book.get("shape_shifters_combat:rules");
            index++;
        }
        try {
            for (; index < parts.length; index++) {
                String part = parts[index];
                if (value.isJsonArray()) value = value.getAsJsonArray().get(Integer.parseInt(part));
                else value = value.getAsJsonObject().get(part);
            }
            int n = integer(source, value, 0, 1000000);
            if (seconds) return BigDecimal.valueOf(n * 5L, 2).stripTrailingZeros().toPlainString();
            return Integer.toString(n);
        } catch (RuntimeException ex) {
            throw error("invalid text argument " + source + ", check the description and effects");
        }
    }
}
