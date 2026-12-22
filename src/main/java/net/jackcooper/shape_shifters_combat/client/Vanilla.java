package net.jackcooper.shape_shifters_combat.client;

import java.util.IdentityHashMap;
import java.util.Map;
import net.jackcooper.shape_shifters_combat.game.Bond;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Identifier;

final class Vanilla {
    static final Identifier WINDOW = new Identifier("minecraft", "textures/gui/demo_background.png");
    private static final Identifier WIDGETS = new Identifier("minecraft", "textures/gui/widgets.png");
    private static final Identifier ICONS = new Identifier("minecraft", "textures/gui/icons.png");
    private static final Identifier WOOD = new Identifier("minecraft", "textures/block/spruce_planks.png");
    private static final Map<Item, ItemStack> ITEMS = new IdentityHashMap<>();

    static void frame(DrawContext c, int x, int y, int w, int h) {
        c.fill(x + 4, y + 5, x + w + 4, y + h + 5, 0x47000000);
        var m = c.getMatrices();
        m.push();
        m.translate(x, y, 0);
        m.scale(2, 2, 1);
        c.drawNineSlicedTexture(WINDOW, 0, 0, w / 2, h / 2, 4, 248, 166, 0, 0);
        m.pop();
    }

    static void button(DrawContext c, int x, int y, int w, int h, boolean hot, boolean active) {
        var m = c.getMatrices();
        m.push();
        m.translate(x, y, 0);
        m.scale(w / (float) (w / 2), h / (float) (h / 2), 1);
        c.drawNineSlicedTexture(WIDGETS, 0, 0, w / 2, h / 2, 2, 200, 20, 0, !active ? 46 : hot ? 86 : 66);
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
        return switch (bond) {
            case TIDE -> Items.HEART_OF_THE_SEA;
            case GROVE -> Items.OAK_SAPLING;
            case DUSK -> Items.ENDER_EYE;
            case DAWN -> Items.BLAZE_POWDER;
            case WARD -> Items.IRON_CHESTPLATE;
            case HUNT -> Items.BOW;
            case ARC -> Items.ENCHANTED_BOOK;
            case SONG -> Items.AMETHYST_SHARD;
        };
    }

    private Vanilla() {}
}
