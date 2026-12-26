package net.jackcooper.shape_shifters_combat.server;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import net.jackcooper.shape_shifters_combat.game.Catalog;
import net.jackcooper.shape_shifters_combat.game.PackFiles;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;

/** A reload captures all inputs. A room never edits the server's data pack manager. */
final class PackStack {
    record Policy(boolean allowRoomPacks, int maxMiB) {
        static final Policy DEFAULT = new Policy(false, 8);

        int limit() { return maxMiB * PackFiles.MIB; }

        static Policy load() throws IOException {
            Path path = FabricLoader.getInstance().getConfigDir().resolve("shape_shifters_combat.json");
            if (Files.notExists(path)) {
                Files.writeString(path, "{\n  \"allow_room_packs\": false,\n  \"max_pack_mib\": 8\n}\n");
                return DEFAULT;
            }
            JsonObject json = PackFiles.json(PackFiles.read(path, 4096), path.toString());
            var allowed = json.get("allow_room_packs");
            var size = json.get("max_pack_mib");
            if (allowed == null || !allowed.isJsonPrimitive() || !allowed.getAsJsonPrimitive().isBoolean()
                    || size == null || !size.isJsonPrimitive() || !size.getAsJsonPrimitive().isNumber()) {
                throw new IOException(path + " — allow_room_packs (boolean), max_pack_mib (1..16) required");
            }
            int n = size.getAsBigDecimal().intValueExact();
            if (n < 1 || n > PackFiles.MAX_MIB) throw new IOException(path + " — max_pack_mib must be 1..16");
            return new Policy(allowed.getAsBoolean(), n);
        }
    }

    record Selection(Catalog catalog, String name, String mode, Set<Integer> excluded, byte[] zip, String hash) {
        boolean bundledTransfer() { return zip.length != 0; }
        boolean requiresClient() { return bundledTransfer() || catalog.requiresPackClient(); }
    }
    record Layer(String name, byte[] bytes) {}

    final Policy policy;
    final List<String> names;
    final Selection server;
    final String error;
    private final List<Catalog.Patch> patches;
    private final List<Layer> layers;

    PackStack(Policy policy, List<Catalog.Patch> patches, List<Layer> layers) throws IOException {
        error = "";
        this.policy = policy;
        this.patches = List.copyOf(patches);
        this.layers = List.copyOf(layers);
        List<String> names = new ArrayList<>();
        for (var patch : patches) if (!names.contains(patch.source())) names.add(patch.source());
        for (Layer layer : layers) names.add(layer.name);
        if (names.size() > 128) throw new IOException("Too many board packs (128 maximum)");
        for (String name : names) if (name.length() > 180) throw new IOException("Pack name exceeds 180 characters");
        this.names = List.copyOf(names);
        server = resolve("server", Set.of(), label(Set.of()), null);
    }

    String label(Set<Integer> excluded) {
        StringBuilder label = new StringBuilder();
        for (int i = 0; i < names.size(); i++) {
            if (excluded.contains(i)) continue;
            String name = names.get(i);
            if (label.isEmpty()) label.append(name);
            else if (label.length() + name.length() + 3 <= 176) label.append(" + ").append(name);
            else {
                if (label.length() <= 178) label.append(" …");
                break;
            }
        }
        return label.isEmpty() ? "Built-in" : label.toString();
    }

    PackStack(String failure) {
        error = failure;
        policy = Policy.DEFAULT;
        patches = List.of();
        layers = List.of();
        names = List.of();
        server = new Selection(Catalog.bundled(), "Server", "server", Set.of(), new byte[0], "");
    }

    static PackStack load(MinecraftServer server) throws IOException {
        var policy = Policy.load();
        var defaults = JsonParser.parseString(Catalog.bundled().encoded).getAsJsonObject();
        var patches = Catalog.patches(server.getResourceManager()).stream().filter(p -> {
            // Connector reports our mapped JAR as the resource source. Keep any actual overrides.
            String source = p.source();
            boolean mapped = source.startsWith("shape-shifters-combat-") && source.contains("_mapped_srg_")
                    && source.endsWith(".jar");
            if (!mapped && !source.equals("fabric") && !source.equals("shape_shifters_combat")
                    && !source.equals("Shape Shifter's Combat")) return true;
            String path = p.id().getPath();
            String key = p.id().getNamespace() + ":" + path.substring("shape_shifters_combat/".length(), path.length() - 5);
            return !defaults.has(key) || !defaults.get(key).equals(JsonParser.parseString(p.json()));
        }).toList();
        Path folder = server.getSavePath(WorldSavePath.ROOT).resolve("shape_shifters_combat/packs");
        Files.createDirectories(folder);
        List<Layer> layers = new ArrayList<>();
        int remaining = 32 * PackFiles.MIB;
        try (var files = Files.list(folder)) {
            for (Path path : files.filter(f -> f.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip"))
                    .sorted().toList()) {
                String name = path.getFileName().toString();
                byte[] data = PackFiles.read(path, Math.min(remaining, policy.limit()));
                remaining -= data.length;
                layers.add(new Layer(name, data));
            }
        }
        return new PackStack(policy, patches, layers);
    }

    Selection resolve(String mode, Set<Integer> excluded, String name, byte[] patch) throws IOException {
        boolean independent = mode.equals("independent");
        if (independent && (!excluded.isEmpty() || patch == null)) throw new IOException("Independent mode needs a pack");
        if (excluded.stream().anyMatch(i -> i < 0 || i >= names.size())) throw new IOException("Unknown layer");
        Catalog.Builder builder = new Catalog.Builder();
        Map<Identifier, byte[]> art = new HashMap<>();
        Map<String, byte[]> notices = new HashMap<>();
        boolean transfer = !mode.equals("server") || !layers.isEmpty();
        if (!independent) {
            for (Catalog.Patch entry : patches) {
                if (!excluded.contains(names.indexOf(entry.source()))) builder.apply(entry.id(), entry.json(), entry.source());
            }
            for (int i = 0; i < layers.size(); i++) {
                if (excluded.contains(names.size() - layers.size() + i)) continue;
                Layer layer = layers.get(i);
                apply(layer.bytes, layer.name, builder, art, notices);
            }
        }
        if (patch != null) apply(patch, name, builder, art, notices);
        PackFiles files = PackFiles.checked(builder.build(), art);
        byte[] zip = transfer ? files.encode(policy.limit(), notices) : new byte[0];
        return new Selection(files.catalog(), name, mode, Set.copyOf(excluded), zip,
                transfer ? PackFiles.digest(zip) : "");
    }

    private static void apply(byte[] data, String source, Catalog.Builder builder, Map<Identifier, byte[]> art,
                              Map<String, byte[]> notices)
            throws IOException {
        try {
            PackFiles.apply(data, source, builder, art, notices);
        } catch (IOException | RuntimeException e) {
            throw new IOException(source + " — " + e.getMessage(), e);
        }
    }
}
