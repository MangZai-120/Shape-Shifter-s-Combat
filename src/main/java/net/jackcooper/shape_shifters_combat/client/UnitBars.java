package net.jackcooper.shape_shifters_combat.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.jackcooper.shape_shifters_combat.ShapeShiftersCombat;
import net.jackcooper.shape_shifters_combat.Wire.Phase;
import net.jackcooper.shape_shifters_combat.Wire.Unit;
import net.minecraft.client.gl.VertexBuffer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import org.joml.Matrix4f;

/** All unit bars share a single texture and a single batch, drawn before the floating text. */
final class UnitBars {
    private static final Identifier ATLAS = new Identifier(ShapeShiftersCombat.MOD_ID, "textures/gui/unit_bars.png");
    private static final int HP = 90, ENEMY_HP = 92, BLUE = 94, AZURE = 96, CYAN = 98, DIVIDER = 100;
    private BufferBuilder buffer;
    private final Matrix4f transform = new Matrix4f();
    private VertexBuffer mesh;
    private boolean visible;

    void begin() {
        buffer = Tessellator.getInstance().getBuffer();
        buffer.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_TEXTURE);
    }

    void upload() {
        var batch = buffer.endNullable();
        buffer = null;
        visible = batch != null;
        if (!visible) return;
        if (mesh == null) mesh = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        mesh.bind();
        try {
            mesh.upload(batch);
        } finally {
            VertexBuffer.unbind();
        }
    }

    void draw(DrawContext context) {
        if (!visible) return;
        // Positions are stored in table coordinates, so a GUI resize needs only a new transform.
        RenderSystem.getModelViewMatrix().mul(context.getMatrices().peek().getPositionMatrix(), transform);
        RenderSystem.disableDepthTest();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        try {
            RenderSystem.setShaderTexture(0, ATLAS);
            mesh.bind();
            mesh.draw(transform, RenderSystem.getProjectionMatrix(), GameRenderer.getPositionTexProgram());
        } finally {
            VertexBuffer.unbind();
            RenderSystem.disableBlend();
            RenderSystem.enableDepthTest();
        }
    }

    void close() {
        if (mesh != null) mesh.close();
        mesh = null;
        visible = false;
    }

    private static int leftEdge(Unit unit, Phase phase) {
        return phase == Phase.PLAN ? 32 : 25 + unit.piece().stars() * 6;
    }

    private static int height(Unit unit, Phase phase) {
        return phase == Phase.PLAN ? 21 : phase == Phase.FIGHT && unit.goal() > 0 ? 12 : 8;
    }

    static void highlight(DrawContext ctx, Unit unit, int x, int y, Phase phase, int color) {
        int left = leftEdge(unit, phase);
        ctx.drawBorder(x - left - 1, y - 1, left + (phase == Phase.PLAN ? 32 : 24) + 2, height(unit, phase) + 2, color);
    }

    void plan(Unit unit, int x, int top) {
        int stars = unit.piece().stars() * 6;
        quad(x - 32, top, 64, 21, 102, 0, 2, 4);
        sprite(x - 29, top + 15, 104, 0, stars - 2, 4);
        health(unit, unit.hp(), unit.shield(), x - 28 + stars, x + 29, top + 15);
    }

    void combat(Unit unit, int x, int y, int hp, int shield, boolean marked, int tauntWidth, boolean fighting) {
        // Crop the three-star frame from the left. Summons have no charge track.
        int trim = (3 - unit.piece().stars()) * 6;
        int goal = fighting ? unit.goal() : 0;
        sprite(x - 43 + trim, y, trim, 0, 67 - trim, goal > 0 ? 12 : 8);
        health(unit, hp, shield, x - 22, x + 22, y + 2);
        if (goal > 0) {
            if (unit.ringTicks() > 0) {
                quad(x - 22, y + 8, 44 * unit.ringTicks() / unit.piece().form().ability.get("max_ticks"), 2, 48, 12, 2, 2);
            } else if (goal > 4) {
                quad(x - 22, y + 8, 44 * unit.charge() / goal, 2, 48, 12, 2, 2);
            } else {
                // One 44x2 strip per charge state, for two, three or four actions.
                int v = (goal == 3 ? 22 : 16) + 2 * unit.charge();
                sprite(x - 22, y + 8, goal == 4 ? 44 : 0, v, 44, 2);
            }
        }
        boolean taunted = tauntWidth >= 0;
        if (marked) sprite(x + 25, taunted ? y - 10 : y - 1, 68, 0, 11, 12);
        if (taunted) {
            sprite(x - 23, y - 4, 0, 12, 46, 4);
            quad(x - 22, y - 3, tauntWidth, 2, 46, 12, 2, 2);
            sprite(marked ? x + 26 : x + 25, marked ? y + 3 : y - 4, 80, 0, 9, 14);
        }
    }

    private void health(Unit unit, int hp, int shield, int left, int right, int top) {
        int width = right - left;
        int capacity = Math.max(unit.max(), hp + shield);
        int hpWidth = MathHelper.clamp(Math.round((float) width * hp / capacity), 1, shield > 0 ? width - 1 : width);
        int end = left + hpWidth;
        quad(left, top, hpWidth, 4, unit.enemy() ? ENEMY_HP : HP, 0, 2, 4);
        int shieldEnd = end;
        if (shield > 0) {
            shieldEnd = Math.max(end + 1, left + Math.round((float) width * (hp + shield) / capacity));
            int span = shieldEnd - end;
            int split = span >= 5 ? span / 3 : span / 2;
            int tip = span >= 5 ? span * 2 / 3 : split;
            quad(end, top, split, 4, BLUE, 0, 2, 4);
            quad(end + split, top, tip - split, 4, AZURE, 0, 2, 4);
            quad(end + tip, top, span - tip, 4, CYAN, 0, 2, 4);
        }
        // Half-height marks inside the shield preserve even a one-pixel remainder.
        int previous = -1;
        for (int mark = 100; mark < unit.max(); mark += 100) {
            int x = left + MathHelper.clamp(Math.round((float) width * mark / capacity), 1, width - 2);
            if (previous == x) continue;
            previous = x;
            int notch = x >= end && x < shieldEnd ? 2 : 0;
            quad(x, top + notch, 1, 4 - notch, DIVIDER, 0, 2, 4);
        }
    }

    private void sprite(int x, int y, int u, int v, int w, int h) {
        quad(x, y, w, h, u, v, w, h);
    }

    private void quad(int x, int y, int w, int h, int u, int v, int sw, int sh) {
        if (w <= 0) return;
        float u0 = u / 128f, u1 = (u + sw) / 128f;
        float v0 = v / 32f, v1 = (v + sh) / 32f;
        buffer.vertex(x, y, 0).texture(u0, v0).next();
        buffer.vertex(x, y + h, 0).texture(u0, v1).next();
        buffer.vertex(x + w, y + h, 0).texture(u1, v1).next();
        buffer.vertex(x + w, y, 0).texture(u1, v0).next();
    }
}
