package net.jackcooper.shape_shifters_combat.server;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import net.jackcooper.shape_shifters_combat.PackWire;
import net.jackcooper.shape_shifters_combat.game.Catalog;
import net.jackcooper.shape_shifters_combat.game.PackFiles;
import net.minecraft.util.Identifier;

public final class PackDistributionCheck {
    private static final String RULES = "data/shape_shifters_combat/shape_shifters_combat/rules.json";
    private static final String FORM = "data/lantern/shape_shifters_combat/forms/lantern.json";

    private static void require(boolean pass, String message) {
        if (!pass) throw new AssertionError(message);
    }

    private static byte[] zip(Path pack) throws IOException {
        if (!Files.isDirectory(pack)) return PackFiles.read(pack, PackFiles.MAX_MIB * PackFiles.MIB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (var archive = new ZipOutputStream(out); var stream = Files.walk(pack)) {
            for (var f : stream.filter(Files::isRegularFile).sorted().toList()) {
                archive.putNextEntry(new ZipEntry(pack.relativize(f).toString().replace('\\', '/')));
                Files.copy(f, archive);
                archive.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private static byte[] file(String path, String text) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (var archive = new ZipOutputStream(out)) {
            archive.putNextEntry(new ZipEntry(path));
            archive.write(text.getBytes(StandardCharsets.UTF_8));
        }
        return out.toByteArray();
    }

    private static void reject(byte[] file, String expected) {
        try {
            new PackStack(PackStack.Policy.DEFAULT, List.of(), List.of(new PackStack.Layer("bad.zip", file)));
        } catch (IOException | IllegalArgumentException invalid) {
            require(invalid.toString().contains(expected), "diagnostic: " + invalid);
            return;
        }
        throw new AssertionError("Unexpectedly accepted " + expected);
    }

    public static void run(Path lantern) throws IOException {
        var lanternZip = zip(lantern);
        var first = new PackStack.Layer("01.zip", file(RULES, "{\"starting_gold\":31}"));
        var second = new PackStack.Layer("02.zip", lanternZip);
        var standard = new Catalog.Patch("server rules", new Identifier("shape_shifters_combat:shape_shifters_combat/rules.json"),
                "{\"life\":45}");
        var stack = new PackStack(new PackStack.Policy(true, 8), List.of(standard), List.of(first, second));
        var base = stack.server;
        require(base.catalog().forms.size() == 30 && base.catalog().rules.startingGold == 31
                && base.catalog().rules.life == 45, "server layers");
        var independent = stack.resolve("independent", Set.of(), "lantern", lanternZip);
        require(independent.catalog().rules.startingGold == 12 && independent.catalog().rules.life == 30,
                "own pack starts from built-ins");
        var subset = stack.resolve("overlay", Set.of(0, 1), "selection", null);
        require(subset.hash().equals(independent.hash()), "exclusion recomputes from the selected layers");
        var overlay = stack.resolve("overlay", Set.of(2), "replacement", lanternZip);
        require(overlay.hash().equals(base.hash()), "same final files have the same fingerprint");
        require(stack.resolve("overlay", Set.of(2), "", null).catalog().forms.size() == 29,
                "exclude without replacement");
        try {
            stack.resolve("overlay", Set.of(), "bad-reference.zip", file(FORM, "{\"enabled\":false}"));
            throw new AssertionError("removed form still referenced by the opening shop");
        } catch (IllegalArgumentException expected) {
            require(expected.getMessage().contains("lantern"), expected.toString());
        }
        require(base == stack.server && base.catalog().forms.containsKey("lantern:lantern"), "room isolation");
        var restored = PackFiles.decode(base.zip());
        require(restored.assets().size() == 4 && restored.catalog().encoded.equals(base.catalog().encoded)
                && PackFiles.digest(base.zip()).equals(base.hash()), "round trip");
        reject(file("../x.json", "{}"), "Unsafe");
        reject(file("mods/a.jar", "{}"), "Unsupported");
        reject(file(RULES, "{\"life\":2,\"life\":4}"), "duplicate key");
        reject(file(RULES, "{\"life\":" + "[".repeat(80) + "0" + "]".repeat(80) + "}"), "nesting");
        reject(file("assets/x/pieces/x.png", "a".repeat(2 * PackFiles.MIB + 1)), "limit");
        reject(file(RULES, "{\"not_a_rule\":3}"), "bad.zip");
        require(!PackStack.Policy.DEFAULT.allowRoomPacks(), "host upload off by default");
        require(PackWire.CHUNK + 128 < 32767, "packet limit");
        System.out.println("Board pack validation, isolation, overlay, exclusions and round trip passed.");
    }

    public static void main(String[] args) throws IOException {
        if (args.length == 0) throw new IllegalArgumentException("Pass -Ppack=<folder or ZIP>");
        var layers = new ArrayList<PackStack.Layer>();
        for (String name : args) {
            Path input = Path.of(name);
            layers.add(new PackStack.Layer(input.getFileName().toString(), zip(input)));
        }
        var selected = new PackStack(PackStack.Policy.DEFAULT, List.of(), layers).server;
        var data = PackFiles.decode(selected.zip());
        var book = data.catalog();
        System.out.printf("PASS %d forms, %d cards, %d bonds, %d art files, %d bytes, SHA-256 %s%n",
                book.forms.size(), book.cards.size(), book.bonds.size(), data.assets().size(), selected.zip().length, selected.hash());
    }
}
