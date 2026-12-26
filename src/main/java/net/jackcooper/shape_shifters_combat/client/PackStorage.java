package net.jackcooper.shape_shifters_combat.client;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import net.fabricmc.loader.api.FabricLoader;
import net.jackcooper.shape_shifters_combat.client.ClientPacks.Cached;
import net.jackcooper.shape_shifters_combat.client.ClientPacks.Offer;
import net.jackcooper.shape_shifters_combat.game.PackFiles;

/** The remote name is display metadata only. SHA-256 is the entire on-disk file stem. */
final class PackStorage {
    private static final Gson JSON = new Gson();
    private static final Path ROOT = FabricLoader.getInstance().getGameDir().resolve("shape_shifters_combat");

    private PackStorage() {}

    static Path folder(boolean sources) throws IOException {
        Path folder = ROOT.resolve(sources ? "room-packs" : "downloads");
        if (Files.isSymbolicLink(ROOT) || Files.isSymbolicLink(folder)) throw new IOException("Invalid pack folder");
        return Files.createDirectories(folder);
    }

    static List<String> sources() throws IOException {
        try (var stream = Files.list(folder(true))) {
            return stream.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                    .map(p -> p.getFileName().toString())
                    .filter(s -> s.toLowerCase(Locale.ROOT).endsWith(".zip") && s.length() <= 180)
                    .sorted().toList();
        }
    }

    private static Path file(String hash, String suffix) throws IOException {
        if (!hash.matches("[0-9a-f]{64}")) throw new IOException("Invalid pack fingerprint");
        return folder(false).resolve(hash + suffix);
    }

    static List<Cached> downloads() throws IOException {
        List<Cached> list = new ArrayList<>();
        try (var stream = Files.list(folder(false))) {
            for (Path path : stream.filter(f -> f.getFileName().toString().matches("[0-9a-f]{64}\\.zip")).toList()) {
                if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) continue;
                String hash = path.getFileName().toString().substring(0, 64);
                int size = (int) Math.min(Integer.MAX_VALUE, Files.size(path));
                Cached info = new Cached(hash.substring(0, 12), "—", hash, size);
                Path meta = file(hash, ".json");
                if (Files.isRegularFile(meta, LinkOption.NOFOLLOW_LINKS)) {
                    try {
                        var data = PackFiles.json(PackFiles.read(meta, 8192), meta.getFileName().toString());
                        info = new Cached(data.get("name").getAsString(), data.get("source").getAsString(), hash, size);
                    } catch (RuntimeException | IOException corrupt) {
                        // Keep orphaned entries visible so they can still be removed from the manager.
                    }
                }
                list.add(info);
            }
        }
        list.sort(Comparator.comparing(Cached::name).thenComparing(Cached::hash));
        return List.copyOf(list);
    }

    static byte[] readLocal(Offer offer) throws IOException {
        byte[] bytes = PackFiles.read(file(offer.hash(), ".zip"), PackFiles.MAX_MIB * PackFiles.MIB);
        if (bytes.length != offer.bytes() || !PackFiles.digest(bytes).equals(offer.hash())) {
            throw new IOException("Cached ZIP changed. Delete the downloaded copy and sync again.");
        }
        return bytes;
    }

    private static void write(Path destination, byte[] bytes) throws IOException {
        Path staged = Files.createTempFile(folder(false), "combat-", ".part");
        try {
            Files.write(staged, bytes);
            Files.move(staged, destination, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    static void save(Offer offer, byte[] bytes) throws IOException {
        if (bytes.length != offer.bytes() || !PackFiles.digest(bytes).equals(offer.hash())) {
            throw new IOException("Received ZIP does not match the approved fingerprint");
        }
        write(file(offer.hash(), ".zip"), bytes);
        write(file(offer.hash(), ".json"), JSON.toJson(offer).getBytes(StandardCharsets.UTF_8));
    }

    static void delete(String hash) throws IOException {
        Files.deleteIfExists(file(hash, ".zip"));
        Files.deleteIfExists(file(hash, ".json"));
    }
}
