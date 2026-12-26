package net.jackcooper.shape_shifters_combat.client;

import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Map;
import net.jackcooper.shape_shifters_combat.ShapeShiftersCombat;
import net.jackcooper.shape_shifters_combat.game.CustomModels;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;

/** Private, bounded texture slots prevent pack paths from replacing vanilla or other mod textures.
 * Slots are reused on reload so Minecraft's cached RenderLayers cannot grow with each new board. */
final class BoardTextures {
    private static final Map<Identifier, NativeImageBackedTexture> ACTIVE = new HashMap<>();

    private BoardTextures() {}

    static Map<Identifier, Identifier> aliases(CustomModels models) {
        Map<Identifier, Identifier> slots = new HashMap<>();
        for (Identifier id : models.textures().keySet()) {
            slots.put(id, new Identifier(ShapeShiftersCombat.MOD_ID, "private/board/" + slots.size()));
        }
        return slots;
    }

    static void install(CustomModels models, Map<Identifier, Identifier> slots) {
        if (slots.isEmpty()) {
            clear();
            return;
        }
        var manager = MinecraftClient.getInstance().getTextureManager();
        Map<Identifier, NativeImageBackedTexture> staged = new HashMap<>();
        try {
            for (var entry : models.textures().entrySet()) {
                Identifier id = entry.getKey();
                Identifier alias = slots.get(id);
                var previous = manager.getOrDefault(alias, null);
                if (previous != null && previous != ACTIVE.get(alias))
                    throw new IllegalStateException("Texture slot " + alias + " already occupied for " + id);
                try {
                    staged.put(alias, upload(entry.getValue()));
                } catch (RuntimeException e) {
                    throw new IllegalStateException("Cannot upload " + id, e);
                }
            }
        } catch (RuntimeException e) {
            staged.values().forEach(NativeImageBackedTexture::close);
            throw e;
        }
        clear();
        try {
            staged.forEach(manager::registerTexture);
            ACTIVE.putAll(staged);
        } catch (RuntimeException failure) {
            staged.forEach((id, texture) -> {
                if (manager.getOrDefault(id, null) == texture) manager.destroyTexture(id);
                else texture.close();
            });
            throw failure;
        }
    }

    static void clear() {
        if (ACTIVE.isEmpty()) return;
        var manager = MinecraftClient.getInstance().getTextureManager();
        ACTIVE.forEach((alias, texture) -> {
            if (manager.getOrDefault(alias, null) == texture) manager.destroyTexture(alias);
        });
        ACTIVE.clear();
    }

    private static NativeImageBackedTexture upload(BufferedImage source) {
        int width = source.getWidth(), height = source.getHeight();
        var texture = new NativeImageBackedTexture(width, height, false);
        try {
            var image = texture.getImage();
            int[] row = new int[width];
            for (int y = 0; y < height; y++) {
                source.getRGB(0, y, width, 1, row, 0, width);
                for (int x = 0; x < width; x++) {
                    // BufferedImage returns ARGB, NativeImage expects ABGR.
                    int pixel = row[x];
                    image.setColor(x, y, (pixel & 0xff00ff00) | ((pixel & 255) << 16) | ((pixel >>> 16) & 255));
                }
            }
            texture.upload();
            return texture;
        } catch (RuntimeException e) {
            texture.close();
            throw e;
        }
    }
}
