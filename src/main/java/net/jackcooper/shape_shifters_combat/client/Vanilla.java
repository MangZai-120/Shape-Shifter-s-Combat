package net.jackcooper.shape_shifters_combat.client;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.jackcooper.shape_shifters_combat.game.Bond;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;

final class Vanilla {
    static final Identifier WINDOW = new Identifier("minecraft", "textures/gui/demo_background.png");
    private static final Identifier WIDGETS = new Identifier("minecraft", "textures/gui/widgets.png");
    private static final Identifier ICONS = new Identifier("minecraft", "textures/gui/icons.png");
    private static final Identifier WOOD = new Identifier("minecraft", "textures/block/spruce_planks.png");
    private static final Map<Item, ItemStack> ITEMS = new IdentityHashMap<>();
    private static final Map<Frame, Slice[]> FRAMES = new HashMap<>();

    private record Frame(Identifier texture, int width, int height, int edge, int sourceWidth, int sourceHeight, int v) {}
    private record Slice(int x0, int y0, int x1, int y1, float u0, float v0, float u1, float v1) {}

    // Let vanilla divide and crop each fixed table layout once. Keep only its rectangles.
    private static final class SliceCollector extends DrawContext {
        private final List<Slice> slices = new ArrayList<>();

        SliceCollector(DrawContext context, Frame f) {
            super(MinecraftClient.getInstance(), context.getVertexConsumers());
            drawNineSlicedTexture(f.texture, 0, 0, f.width, f.height, f.edge, f.sourceWidth, f.sourceHeight, 0, f.v);
        }

        @Override public void drawTexture(Identifier texture, int x, int y, int u, int v, int width, int height) {
            drawTexture(texture, x, y, (float) u, (float) v, width, height, 256, 256);
        }

        // Forge routes the tiled edges and centre here, while corners use the integer overload.
        @Override public void drawTexture(Identifier texture, int x, int y, float u, float v, int width, int height,
                                          int textureWidth, int textureHeight) {
            slices.add(new Slice(x, y, x + width, y + height, u / textureWidth, v / textureHeight,
                    (u + width) / textureWidth, (v + height) / textureHeight));
        }
    }

    private static void drawFrame(DrawContext context, Frame frame) {
        Slice[] slices = FRAMES.get(frame);
        if (slices == null) {
            slices = new SliceCollector(context, frame).slices.toArray(Slice[]::new);
            FRAMES.put(frame, slices);
        }
        RenderSystem.setShaderTexture(0, frame.texture);
        RenderSystem.setShader(GameRenderer::getPositionTexProgram);
        var matrix = context.getMatrices().peek().getPositionMatrix();
        var buffer = Tessellator.getInstance().getBuffer();
        buffer.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_TEXTURE);
        for (Slice s : slices) {
            buffer.vertex(matrix, s.x0, s.y0, 0).texture(s.u0, s.v0).next();
            buffer.vertex(matrix, s.x0, s.y1, 0).texture(s.u0, s.v1).next();
            buffer.vertex(matrix, s.x1, s.y1, 0).texture(s.u1, s.v1).next();
            buffer.vertex(matrix, s.x1, s.y0, 0).texture(s.u1, s.v0).next();
        }
        BufferRenderer.drawWithGlobalProgram(buffer.end());
    }

    static void frame(DrawContext c, int x, int y, int w, int h) {
        c.fill(x + 4, y + 5, x + w + 4, y + h + 5, 0x47000000);
        var m = c.getMatrices();
        m.push();
        m.translate(x, y, 0);
        m.scale(2, 2, 1);
        drawFrame(c, new Frame(WINDOW, w / 2, h / 2, 4, 248, 166, 0));
        m.pop();
    }

    static void button(DrawContext c, int x, int y, int w, int h, boolean hot, boolean active) {
        var m = c.getMatrices();
        m.push();
        m.translate(x, y, 0);
        m.scale(w / (float) (w / 2), h / (float) (h / 2), 1);
        drawFrame(c, new Frame(WIDGETS, w / 2, h / 2, 2, 200, 20, !active ? 46 : hot ? 86 : 66));
        m.pop();
        if (hot) c.drawBorder(x, y, w, h, 0xffffffff);
    }

    static void slot(DrawContext c, int x, int y, int w, int h, int fill) {
        c.fill(x, y, x + w, y + h, 0xfffefefe);
        c.fill(x, y, x + w - 2, y + h - 2, 0xff393939);
        c.fill(x + 2, y + 2, x + w - 2, y + h - 2, fill | 0xff000000);
    }

    static void groove(DrawContext c, int x, int y, int w) {
        c.fill(x, y, x + w, y + 2, 0xff777777);
        c.fill(x, y + 2, x + w, y + 4, 0xffffffff);
    }

    static void sign(DrawContext c, int x, int y, int w, int h) {
        slot(c, x, y, w, h, 0x362514);
        for (int px = 4; px < w - 4; px += 64) {
            int width = Math.min(64, w - 4 - px);
            c.drawTexture(WOOD, x + px, y + 4, width, h - 8, 0, 0, Math.max(1, width / 4), 16, 16, 16);
        }
        c.fill(x + 4, y + 4, x + w - 4, y + h - 4, 0x480d0703);
    }

    static void item(DrawContext c, Item item, int x, int y, int size) {
        var m = c.getMatrices();
        m.push();
        m.translate(x, y, 1);
        m.scale(size / 16f, size / 16f, .4f);
        c.drawItem(ITEMS.computeIfAbsent(item, ItemStack::new), 0, 0);
        m.pop();
    }

    static void avatar(DrawContext c, String name, int x, int y, int size) {
        var network = MinecraftClient.getInstance().getNetworkHandler();
        var entry = network == null ? null : network.getPlayerListEntry(name);
        if (entry == null) item(c, Items.PLAYER_HEAD, x, y, size);
        else PlayerSkinDrawer.draw(c, entry.getSkinTexture(), x, y, size);
    }

    static void heart(DrawContext c, int x, int y, int size) {
        for (int u : new int[]{16, 52}) c.drawTexture(ICONS, x, y, size, size, u, 0, 9, 9, 256, 256);
    }

    static void experience(DrawContext c, int x, int y, int width, float fraction) {
        c.drawTexture(ICONS, x, y, width, 10, 0, 64, 182, 5, 256, 256);
        int fill = (int) (width * fraction);
        if (fill > 0) c.drawTexture(ICONS, x, y, fill, 10, 0, 69, (int) (182 * fraction), 5, 256, 256);
    }

    static Item icon(Bond bond) {
        return Registries.ITEM.getOrEmpty(bond.icon).orElse(Items.BOOK);
    }

    private Vanilla() {}
}
