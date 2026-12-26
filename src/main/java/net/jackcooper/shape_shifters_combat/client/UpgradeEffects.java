package net.jackcooper.shape_shifters_combat.client;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.jackcooper.shape_shifters_combat.Wire.Phase;
import net.jackcooper.shape_shifters_combat.Wire.Promotion;
import net.jackcooper.shape_shifters_combat.Wire.View;
import net.jackcooper.shape_shifters_combat.game.Board;
import net.jackcooper.shape_shifters_combat.game.Piece;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

/** Short-lived promotion notices and slot effects for the current perspective. */
final class UpgradeEffects {
    private static final int SHOW_MS = 1650;
    private static final int POP_MS = 850;
    private record Notice(Piece piece, long start) {}
    private final List<ArrayDeque<Notice>> queues = new ArrayList<>(8);
    private final int[] rows = new int[8];
    private final Notice[] pops = new Notice[Board.SLOTS];

    UpgradeEffects() {
        for (int i = 0; i < rows.length; i++) queues.add(new ArrayDeque<>());
    }

    void row(int seat, int y) { rows[seat] = y; }

    void clear() {
        for (var queue : queues) queue.clear();
        Arrays.fill(pops, null);
    }

    void add(Promotion event, View game) {
        // Legacy servers also announce bench promotions with an undisclosed slot (-1).
        if (game.spectating() && (game.phase() != Phase.PLAN || event.seat() != game.watching()
                || event.slot() < 0 || event.slot() >= Board.HOME
                || !event.piece().equals(game.slots()[event.slot()]))) return;
        long now = Util.getMeasuringTimeMs();
        var queue = queues.get(event.seat());
        while (!queue.isEmpty() && now - queue.getFirst().start >= SHOW_MS) queue.removeFirst();
        long start = queue.isEmpty() ? now : Math.max(now, queue.getLast().start + SHOW_MS);
        queue.addLast(new Notice(event.piece(), start));
        if (event.seat() == game.perspective() && event.slot() >= 0 && event.slot() < pops.length)
            pops[event.slot()] = new Notice(event.piece(), now);
    }

    float progress(int slot, Piece piece, long now) {
        if (slot < 0 || slot >= pops.length) return -1;
        Notice pop = pops[slot];
        if (pop == null) return -1;
        if (now - pop.start >= POP_MS || !pop.piece.equals(piece)) {
            pops[slot] = null;
            return -1;
        }
        return (now - pop.start) / (float) POP_MS;
    }

    static float bounce(float progress) {
        return progress < 0 ? 0 : MathHelper.sin(Math.min(1, progress * 1.6f) * MathHelper.PI);
    }

    static void glints(DrawContext c, int x, int y, float p, int stars) {
        if (p < 0) return;
        int color = ((int) ((1 - p * p) * 255) << 24) | (stars == 3 ? 0xffd54a : 0x80f4ff);
        for (int i = 0; i < 8; i++) {
            float a = i * MathHelper.PI / 4 + p * .5f;
            int px = x + Math.round(MathHelper.cos(a) * (12 + p * 26));
            int py = y + Math.round(MathHelper.sin(a) * (8 + p * 18) - p * 14);
            int r = i % 2 == 0 ? 4 : 2;
            c.fill(px - r, py - 1, px + r, py + 1, color);
            c.fill(px - 1, py - r, px + 1, py + r, color);
        }
    }

    // The panel is cached, but each notification follows its owner's sorted row in real time.
    void draw(DrawContext c, long now, float time) {
        for (int seat = 0; seat < rows.length; seat++) {
            var queue = queues.get(seat);
            while (!queue.isEmpty() && now - queue.getFirst().start >= SHOW_MS) queue.removeFirst();
            if (queue.isEmpty() || rows[seat] == 0) continue;
            Notice n = queue.getFirst();
            Piece p = n.piece;
            long age = now - n.start;
            float slide = MathHelper.clamp(Math.min(age / 145f, (SHOW_MS - age) / 185f), 0, 1);
            int x = 780 + Math.round(14 * (1 - slide));
            int y = rows[seat];
            int trim = p.stars() == 3 ? 0xffffcc4c : 0xff66e6ff;
            c.fill(x, y, x + 84, y + 32, 0xfa181624);
            c.drawBorder(x, y, 84, 32, trim);
            c.fill(x + 84, y + 12, x + 87, y + 20, trim);
            c.fill(x + 87, y + 14, x + 89, y + 18, trim);
            float pop = bounce(age / (float) POP_MS);
            CombatModels.preview(c, p.form(), x + 17, y + 28 - pop * 2, 24 + pop * 2, -27, time);
            int mid = x + 57;
            for (int i = 0; i < p.stars(); i++) {
                int sx = mid - (p.stars() - 1) * 6 + i * 12;
                c.fill(sx - 4, y + 8, sx + 5, y + 11, 0xffffc437);
                c.fill(sx - 1, y + 5, sx + 2, y + 14, 0xffffec77);
                c.fill(sx - 2, y + 7, sx + 3, y + 12, 0xffffdf50);
            }
            TableScreen.pieceName(c, p, mid, y + 18, 49, 1.24f);
        }
    }
}
