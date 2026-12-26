package net.jackcooper.shape_shifters_combat.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import net.minecraft.resource.ResourceManager;
import net.minecraft.util.Identifier;

/** All references point into one validated edition. Neither the client nor a running match reads a global registry. */
public final class Catalog {
    public static final int MAX_CHARS = 196608;
    private static final String MOD = "shape_shifters_combat";
    private static final String RULES = MOD + ":rules";
    public final Map<String, Form> forms;
    public final Map<String, Card> cards;
    public final Map<String, Bond> bonds;
    public final MatchRules rules;
    public final String encoded;
    private final List<List<Form>> pools;
    public final List<List<Form>> opening;

    private Catalog(JsonObject data) {
        encoded = data.toString();
        if (encoded.length() > MAX_CHARS) throw new IllegalArgumentException("combat data exceeds " + MAX_CHARS + " characters");
        rules = new MatchRules(new Definition(RULES, data.get(RULES)));
        var styles = read(data, "styles", (id, d) -> Style.read(d));
        var abilities = read(data, "skills", Ability::new);
        bonds = read(data, "bonds", Bond::new);
        cards = read(data, "cards", Card::new);
        forms = read(data, "forms", (id, d) -> new Form(id, d, rules, bonds, abilities, styles));
        for (var a : abilities.values()) {
            if (a.summon != null) checkSummon("skills/" + a.id, a.summon);
            validate("skills/" + a.id, a.effects, false);
        }
        for (var c : cards.values()) validate("cards/" + c.id, c.effects, true);
        for (var b : bonds.values()) for (var t : b.tiers) validate("bonds/" + b.id, t.effects(), false);
        pools = List.of(pool(1), pool(2), pool(3), pool(4));
        opening = rules.opening.stream().map(slot -> slot.stream().map(id -> {
            Form f = forms.get(id);
            if (f == null || f.summon()) throw new IllegalArgumentException(RULES + ".opening_shop invalid recruit " + id);
            return f;
        }).toList()).toList();
        int chosen = 0;
        for (int round : rules.draftRounds) {
            for (int level = rules.startingLevel; level <= Board.MAX_LEVEL; level++) {
                final int lv = level;
                if (cards.values().stream().filter(c -> c.eligible(lv, round)).count() < chosen + 3)
                    throw new IllegalArgumentException(RULES + ".draft_rounds insufficient cards at level " + level + " round " + round);
            }
            chosen++;
        }
    }

    private void checkSummon(String path, String id) {
        if (!forms.containsKey(id) || !forms.get(id).summon()) throw new IllegalArgumentException(path + " needs a price 0 summon: " + id);
    }

    private void validate(String path, List<Effect> effects, boolean card) {
        for (var e : effects) {
            if (!card && Effect.isEconomy(e.event)) throw new IllegalArgumentException(path + " cannot use " + e.event);
            if (e.form != null && !forms.containsKey(e.form)) throw new IllegalArgumentException(path + " unknown form " + e.form);
            if (e.bond != null && !bonds.containsKey(e.bond)) throw new IllegalArgumentException(path + " unknown bond " + e.bond);
            for (var a : e.actions) if (a.form() != null) checkSummon(path, a.form());
        }
    }

    private List<Form> pool(int tier) {
        List<Form> pool = forms.values().stream().filter(f -> f.price == tier).toList();
        if (pool.isEmpty()) for (int level = rules.startingLevel; level <= Board.MAX_LEVEL; level++) {
            if (rules.shopChance(level, tier) > 0) throw new IllegalArgumentException(RULES + ".shop_chances empty tier " + tier);
        }
        return pool;
    }

    public List<Form> recruits(int tier) { return pools.get(tier - 1); }

    // Both sides read this edition in the same JSON order. An ordinal leaves room for the
    // round and stars in the v2 target field even when the form ID fills all 128 characters.
    public String dragTarget(int round, Piece piece) {
        int index = 0;
        for (Form form : forms.values()) {
            if (form == piece.form()) return round + ":" + piece.stars() + ":" + index;
            index++;
        }
        throw new IllegalArgumentException("Unknown dragged form " + piece.form().id);
    }

    private static <T> Map<String, T> read(JsonObject data, String group, BiFunction<String, Definition, T> make) {
        Map<String, T> values = new LinkedHashMap<>();
        for (var entry : data.entrySet()) {
            Identifier key = new Identifier(entry.getKey());
            String path = key.getPath();
            if (!path.startsWith(group + "/")) continue;
            String id = key.getNamespace() + ":" + path.substring(group.length() + 1);
            String file = "data/" + key.getNamespace() + "/" + MOD + "/" + path + ".json";
            if (id.length() > 128 || id.endsWith(":")) throw new IllegalArgumentException(file + " invalid id");
            Definition def = new Definition(file, entry.getValue(), data);
            values.put(id, make.apply(id, def));
        }
        return Collections.unmodifiableMap(values);
    }

    private static final class Builtin {
        static final Catalog CONTENT = load();
        private static Catalog load() {
            JsonObject files = new JsonObject();
            try (BufferedReader index = resource("/" + MOD + ".defaults")) {
                for (String path : index.lines().toList()) {
                    try (BufferedReader reader = resource("/data/" + MOD + "/" + MOD + "/" + path + ".json")) {
                        files.add(MOD + ":" + path, JsonParser.parseReader(reader));
                    }
                }
            } catch (IOException e) { throw new IllegalStateException("Cannot read bundled combat data", e); }
            return new Catalog(files);
        }
        static BufferedReader resource(String path) {
            return new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                    Catalog.class.getResourceAsStream(path), path), StandardCharsets.UTF_8));
        }
    }

    public static Catalog bundled() { return Builtin.CONTENT; }

    public static Catalog decode(String json) {
        return new Catalog(JsonParser.parseString(json).getAsJsonObject());
    }

    /** Stage pack changes, then resolve all references before publishing any of them. */
    public static final class Builder {
        private final JsonObject data = JsonParser.parseString(bundled().encoded).getAsJsonObject();

        public void apply(Identifier id, String source) {
            String prefix = MOD + "/";
            if (!id.getPath().startsWith(prefix) || !id.getPath().endsWith(".json"))
                throw new IllegalArgumentException("Unknown combat file " + id);
            String path = id.getPath().substring(prefix.length(), id.getPath().length() - 5);
            String key = id.getNamespace() + ":" + path;
            if (!key.equals(RULES) && !path.matches("(forms|cards|skills|styles|bonds)/.+"))
                throw new IllegalArgumentException("Unknown combat file " + id);
            Definition patch = new Definition(id.toString(), JsonParser.parseString(source));
            if (!patch.flag("enabled", true)) {
                data.remove(key);
                return;
            }
            JsonObject out = data.has(key) ? data.getAsJsonObject(key) : new JsonObject();
            // Numeric skill parameters may be individually overridden. Action lists replace as a whole.
            if (out.has("params") && patch.has("params") && patch.json.get("params").isJsonObject()
                    && (!patch.has("kind") || patch.json.get("kind").equals(out.get("kind")))) {
                JsonObject params = out.getAsJsonObject("params").deepCopy();
                patch.json.getAsJsonObject("params").entrySet().forEach(pair -> params.add(pair.getKey(), pair.getValue()));
                patch.json.add("params", params);
            }
            for (var field : patch.json.entrySet()) {
                if (field.getKey().equals("enabled")) continue;
                if (field.getValue().isJsonNull()) out.remove(field.getKey());
                else out.add(field.getKey(), field.getValue());
            }
            data.add(key, out);
        }

        public Catalog build() { return new Catalog(data); }
    }

    public static Catalog load(ResourceManager resources) {
        Builder builder = new Builder();
        var entries = resources.findAllResources(MOD, id -> id.getPath().endsWith(".json"));
        for (Identifier id : entries.keySet().stream().sorted().toList()) {
            for (var r : entries.get(id)) {
                try (var reader = r.getReader()) {
                    StringBuilder source = new StringBuilder();
                    char[] block = new char[4096];
                    for (int n; (n = reader.read(block)) != -1;) {
                        if (source.length() + n > MAX_CHARS) throw new IllegalArgumentException("file too large");
                        source.append(block, 0, n);
                    }
                    builder.apply(id, source.toString());
                } catch (IOException | RuntimeException e) {
                    throw new IllegalArgumentException(id + " in " + r.getResourcePackName() + " — " + e.getMessage(), e);
                }
            }
        }
        return builder.build();
    }
}
