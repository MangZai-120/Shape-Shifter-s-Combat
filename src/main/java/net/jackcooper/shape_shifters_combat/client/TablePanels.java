package net.jackcooper.shape_shifters_combat.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;

/** Only the fixed HUD panels are cached. The board, actors, effects and input remain live. */
final class TablePanels {
    private SimpleFramebuffer panels;
    private boolean dirty = true;

    void invalidate() { dirty = true; }

    void close() {
        if (panels == null) return;
        panels.delete();
        panels = null;
        dirty = true;
    }

    void draw(DrawContext context, Runnable paint) {
        var client = MinecraftClient.getInstance();
        var target = client.getFramebuffer();
        int width = target.textureWidth, height = target.textureHeight;
        if (width <= 0 || height <= 0) return;
        if (panels != null && (width != panels.textureWidth || height != panels.textureHeight)) close();
        context.draw();
        if (dirty) {
            try {
                if (panels == null) {
                    panels = new SimpleFramebuffer(width, height, true, MinecraftClient.IS_SYSTEM_MAC);
                    panels.setClearColor(0, 0, 0, 0);
                }
                panels.clear(MinecraftClient.IS_SYSTEM_MAC);
                panels.beginWrite(true);
                paint.run();
                context.draw();
                dirty = false;
            } finally {
                target.beginWrite(true);
            }
        }
        // The intermediate texture already contains premultiplied GUI colors.
        int w = client.getWindow().getScaledWidth(), h = client.getWindow().getScaledHeight();
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SrcFactor.ONE, GlStateManager.DstFactor.ONE_MINUS_SRC_ALPHA);
        RenderSystem.disableDepthTest();
        try {
            RenderSystem.setShader(GameRenderer::getPositionTexProgram);
            RenderSystem.setShaderTexture(0, panels.getColorAttachment());
            var b = Tessellator.getInstance().getBuffer();
            b.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_TEXTURE);
            b.vertex(0, h, 0).texture(0, 0).next();
            b.vertex(w, h, 0).texture(1, 0).next();
            b.vertex(w, 0, 0).texture(1, 1).next();
            b.vertex(0, 0, 0).texture(0, 1).next();
            BufferRenderer.drawWithGlobalProgram(b.end());
        } finally {
            RenderSystem.enableDepthTest();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
        }
    }
}
