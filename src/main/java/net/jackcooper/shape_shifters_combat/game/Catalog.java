package net.jackcooper.shape_shifters_combat.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.function.BiFunction;
import net.minecraft.resource.ResourceManager;
import net.minecraft.util.Identifier;

/** All references point into one validated edition. Neither the client nor a running match reads a global registry. */
public final class Catalog {
    public static final int MAX_CHARS = 196608;
    private static final String MOD = "shape_shifters_combat";
    private static final String RULES = MOD + ":rules";
    private static final String RULES_FILE = file("", RULES);
    public final Map<String, Form> forms;
    public final Map<String, Card> cards;
    public final Map<String, Bond> bonds;
    public final MatchRules rules;
    public final String encoded;
    private final List<Pool> pools;
    public final List<List<Form>> opening;
    private final boolean requiresPackClient;
    // Diagnostics stay on the server. Each file's field map is immutable and can be shared by room overlays.
    private final Map<String, Map<String, String>> origins;

    private Catalog(JsonObject data, Map<String, Map<String, String>> origins) {
        this.origins = Map.copyOf(origins);
        encoded = data.toString();
        if (encoded.length() > MAX_CHARS) throw new IllegalArgumentException("combat data exceeds " + MAX_CHARS + " characters");
        rules = new MatchRules(new Definition(RULES_FILE, data.get(RULES), data, origins.getOrDefault(RULES_FILE, Map.of())));
        var styles = read(data, "styles", (id, d) -> Style.read(d));
        var abilities = read(data, "skills", Ability::new);
        bonds = read(data, "bonds", Bond::new);
        cards = read(data, "cards", Card::new);
        forms = read(data, "forms", (id, d) -> new Form(id, d, rules, bonds, abilities, styles));
        // Older clients validate the whole catalog, including unused styles and explicit default values.
        requiresPackClient = styles.values().stream().anyMatch(Style::custom)
                || data.entrySet().stream().anyMatch(e -> e.getKey().contains(":forms/")
                && needsNewFields(e.getValue().getAsJsonObject()));
        for (var a : abilities.values()) {
            String file = file("skills", a.id);
            if (a.summon != null) checkSummon(file, "summon", a.summon);
            validate(file, "effects", a.effects, false);
        }
        for (var c : cards.values()) validate(file("cards", c.id), "effects", c.effects, true);
        for (var b : bonds.values()) for (int i = 0; i < b.tiers.size(); i++)
            validate(file("bonds", b.id), "tiers[" + i + "].effects", b.tiers.get(i).effects(), false);
        pools = List.of(pool(1), pool(2), pool(3), pool(4));
        opening = rules.opening.stream().map(slot -> slot.stream().map(id -> {
            Form f = forms.get(id);
            if (f == null || f.summon()) throw invalid(RULES_FILE, "opening_shop", "invalid recruit " + id);
            return f;
        }).toList()).toList();
        int chosen = 0;
        for (int round : rules.draftRounds) {
            for (int level = rules.startingLevel; level <= Board.MAX_LEVEL; level++) {
                final int lv = level;
                if (cards.values().stream().filter(c -> c.eligible(lv, round)).count() < chosen + 3)
                    throw invalid(RULES_FILE, "draft_rounds", "insufficient cards at level " + level + " round " + round);
            }
            chosen++;
        }
    }

    public boolean requiresPackClient() { return requiresPackClient; }

    private static boolean needsNewFields(JsonObject form) {
        return form.has("range") || form.has("attack_interval_steps") || form.has("shop_weight");
    }

    private static String file(String group, String id) {
        String prefix = group.isEmpty() ? "" : group + "/";
        return "data/" + id.replace(":", "/" + MOD + "/" + prefix) + ".json";
    }

    private IllegalArgumentException invalid(String file, String field, String message) {
        return Definition.errorAt(file, field, origins.getOrDefault(file, Map.of()), message);
    }

    private void checkSummon(String file, String field, String id) {
        if (!forms.containsKey(id) || !forms.get(id).summon())
            throw invalid(file, field, "needs a price 0 summon: " + id);
    }

    private void validate(String file, String field, List<Effect> effects, boolean card) {
        for (int i = 0; i < effects.size(); i++) {
            var e = effects.get(i);
            String path = field + "[" + i + "]";
            if (!card && Effect.isEconomy(e.event)) throw invalid(file, path + ".on", "cannot use " + e.event);
            if (e.form != null && !forms.containsKey(e.form)) throw invalid(file, path + ".when.form", "unknown form " + e.form);
            if (e.bond != null && !bonds.containsKey(e.bond)) throw invalid(file, path + ".when.bond", "unknown bond " + e.bond);
            for (int j = 0; j < e.actions.size(); j++) {
                String summon = e.actions.get(j).form();
                if (summon != null) checkSummon(file, path + ".actions[" + j + "].form", summon);
            }
        }
    }

    private record Pool(List<Form> forms, int totalWeight) {}

    private Pool pool(int tier) {
        List<Form> pool = forms.values().stream().filter(f -> f.price == tier).toList();
        if (pool.isEmpty()) for (int level = rules.startingLevel; level <= Board.MAX_LEVEL; level++) {
            if (rules.shopChance(level, tier) > 0) throw invalid(RULES_FILE, "shop_chances", "empty tier " + tier);
        }
        return new Pool(pool, pool.stream().mapToInt(f -> f.shopWeight).sum());
    }

    public List<Form> recruits(int tier) { return pools.get(tier - 1).forms; }

    public Form rollRecruit(int tier, Random random) {
        Pool pool = pools.get(tier - 1);
        int roll = random.nextInt(pool.totalWeight);
        if (pool.totalWeight == pool.forms.size()) return pool.forms.get(roll);
        for (Form form : pool.forms) if ((roll -= form.shopWeight) < 0) return form;
        throw new IllegalStateException("Invalid shop weight total for tier " + tier);
    }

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

    private <T> Map<String, T> read(JsonObject data, String group, BiFunction<String, Definition, T> make) {
        Map<String, T> values = new LinkedHashMap<>();
        for (var entry : data.entrySet()) {
            Identifier key = new Identifier(entry.getKey());
            String path = key.getPath();
            if (!path.startsWith(group + "/")) continue;
            String id = key.getNamespace() + ":" + path.substring(group.length() + 1);
            String file = file(group, id);
            if (id.length() > 128 || id.endsWith(":")) throw invalid(file, "", "invalid id");
            Definition def = new Definition(file, entry.getValue(), data, origins.getOrDefault(file, Map.of()));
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
            return new Catalog(files, Map.of());
        }
        static BufferedReader resource(String path) {
            return new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                    Catalog.class.getResourceAsStream(path), path), StandardCharsets.UTF_8));
        }
    }

    public static Catalog bundled() { return Builtin.CONTENT; }

    public static Catalog decode(String json) {
        return new Catalog(JsonParser.parseString(json).getAsJsonObject(), Map.of());
    }

    /** Stage pack changes, then resolve all references before publishing any of them. */
    public static final class Builder {
        private final JsonObject data;
        private final Map<String, Map<String, String>> origins;

        public Builder() { this(bundled()); }

        public Builder(Catalog base) {
            data = JsonParser.parseString(base.encoded).getAsJsonObject();
            origins = new HashMap<>(base.origins);
        }

        public void apply(Identifier id, String source) {
            apply(id, source, "");
        }

        public void apply(Identifier id, String source, String origin) {
            String location = origin.isEmpty() ? id.toString() : id + " in " + origin;
            String prefix = MOD + "/";
            if (!id.getPath().startsWith(prefix) || !id.getPath().endsWith(".json"))
                throw new IllegalArgumentException("Unknown combat file " + location);
            String path = id.getPath().substring(prefix.length(), id.getPath().length() - 5);
            String key = id.getNamespace() + ":" + path;
            if (!key.equals(RULES) && !path.matches("(forms|cards|skills|styles|bonds)/.+"))
                throw new IllegalArgumentException("Unknown combat file " + location);
            if (source.length() > MAX_CHARS) throw new IllegalArgumentException(location + " — file too large");
            Definition patch;
            try {
                patch = new Definition(location, JsonParser.parseString(source));
            } catch (JsonParseException e) {
                throw new IllegalArgumentException(location + " — " + e.getMessage(), e);
            }
            String file = file("", key);
            if (!patch.flag("enabled", true)) {
                data.remove(key);
                origins.put(file, Map.of("", origin));
                return;
            }
            JsonObject out = data.has(key) ? data.getAsJsonObject(key) : new JsonObject();
            var fields = new HashMap<>(origins.getOrDefault(file, Map.of()));
            if (path.startsWith("styles/") && patch.has("preset") && out.has("preset")
                    && "custom".equals(patch.string("preset")) && !patch.json.get("preset").equals(out.get("preset"))) {
                // The SSC model descriptor and PlayerAnimator IDs do not describe a standalone rig.
                out = new JsonObject();
                fields.clear();
                fields.put("", origin);
            }
            if (!data.has(key)) fields.put("", origin);
            // Either notation replaces the previous range. Only two values set together must agree.
            if (path.startsWith("forms/")) {
                if (patch.has("range") && !patch.json.get("range").isJsonNull() && !patch.has("reach")) out.remove("reach");
                if (patch.has("reach") && !patch.json.get("reach").isJsonNull() && !patch.has("range")) out.remove("range");
            }
            // Record only the incoming parameter names before merging, so an invalid lower pack
            // value still points to its author when another pack modifies the same skill.
            if (patch.has("params")) {
                boolean merge = out.has("params") && out.get("params").isJsonObject()
                        && patch.json.get("params").isJsonObject()
                        && (!patch.has("kind") || patch.json.get("kind").equals(out.get("kind")));
                if (!merge) fields.keySet().removeIf(k -> k.startsWith("params."));
                if (patch.json.get("params").isJsonObject()) {
                    JsonObject params = patch.json.getAsJsonObject("params");
                    for (String name : params.keySet()) fields.put("params." + name, origin);
                    if (merge) {
                        JsonObject merged = out.getAsJsonObject("params");
                        params.entrySet().forEach(pair -> merged.add(pair.getKey(), pair.getValue()));
                        patch.json.add("params", merged);
                    }
                }
            }
            for (var field : patch.json.entrySet()) {
                if (field.getKey().equals("enabled")) continue;
                fields.put(field.getKey(), origin);
                if (field.getValue().isJsonNull()) out.remove(field.getKey());
                else out.add(field.getKey(), field.getValue());
            }
            origins.put(file, Map.copyOf(fields));
            data.add(key, out);
        }

        boolean customStyle(Identifier file) {
            String path = file.getPath();
            String key = file.getNamespace() + ":" + path.substring(MOD.length() + 1, path.length() - 5);
            JsonObject style = data.getAsJsonObject(key);
            return style == null || style.has("preset") && "custom".equals(style.get("preset").getAsString());
        }

        public Catalog build() { return new Catalog(data, origins); }
    }

    public record Patch(String source, Identifier id, String json) {}

    /** Each file's layers are in resource-manager priority order, lowest first. */
    public static List<Patch> patches(ResourceManager resources) {
        List<Patch> patches = new ArrayList<>();
        var entries = resources.findAllResources(MOD, id -> id.getPath().endsWith(".json"));
        for (Identifier id : entries.keySet().stream().sorted().toList()) {
            for (var r : entries.get(id)) {
                try (var reader = r.getReader()) {
                    StringBuilder source = new StringBuilder();
                    char[] block = new char[4096];
                    for (int n; (n = reader.read(block)) != -1;) {
                        if (source.length() + n > MAX_CHARS)
                            throw new IllegalArgumentException(id + " in " + r.getResourcePackName() + " — file too large");
                        source.append(block, 0, n);
                    }
                    patches.add(new Patch(r.getResourcePackName(), id, source.toString()));
                } catch (IOException e) {
                    throw new IllegalArgumentException(id + " in " + r.getResourcePackName() + " — " + e.getMessage(), e);
                }
            }
        }
        return List.copyOf(patches);
    }

    public static Catalog load(ResourceManager resources) {
        Builder builder = new Builder();
        for (Patch patch : patches(resources)) builder.apply(patch.id(), patch.json(), patch.source());
        return builder.build();
    }
}
