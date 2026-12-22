package net.jackcooper.shape_shifters_combat.client;

import net.minecraft.client.MinecraftClient;
import org.lwjgl.opengl.EXTWindowRectangles;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/** Leave a margin inside the opaque vanilla panels for the bevels and shader filtering. */
final class PanelOcclusion {
    private static final int[] PANELS = {
            21, 490, 1059, 594,    // bench
            23, 80, 199, 385,      // bonds
            863, 80, 1057, 394,    // standings
            353, 14, 727, 41       // timer
    };
    private static final int[] EMPTY = {};
    private final int[] viewport = new int[4];
    private final int[] boxes = new int[PANELS.length];
    private final boolean supported;

    PanelOcclusion() {
        supported = GL.getCapabilities().GL_EXT_window_rectangles &&
                GL11.glGetInteger(EXTWindowRectangles.GL_MAX_WINDOW_RECTANGLES_EXT) >= PANELS.length / 4 &&
                MinecraftClient.getInstance().getResourceManager().getResource(Vanilla.WINDOW)
                        .filter(r -> "vanilla".equals(r.getResourcePackName())).isPresent();
    }

    boolean begin() {
        if (!supported || GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING) == 0
                || GL11.glGetInteger(EXTWindowRectangles.GL_NUM_WINDOW_RECTANGLES_EXT) != 0
                || GL11.glGetInteger(EXTWindowRectangles.GL_WINDOW_RECTANGLE_MODE_EXT) != EXTWindowRectangles.GL_EXCLUSIVE_EXT) {
            return false;
        }
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
        var window = MinecraftClient.getInstance().getWindow();
        int w = window.getScaledWidth(), h = window.getScaledHeight();
        if (w < 320 || h < 180 || viewport[2] < 1280 || viewport[3] < 720) return false;
        float scale = Math.min(w / 1080f, h / 608f);
        float sx = scale * viewport[2] / w, sy = scale * viewport[3] / h;
        for (int i = 0; i < PANELS.length; i += 4) {
            boxes[i] = viewport[0] + Math.round(viewport[2] * .5f + (PANELS[i] - 540) * sx);
            boxes[i + 1] = viewport[1] + Math.round(viewport[3] * .5f + (304 - PANELS[i + 3]) * sy);
            boxes[i + 2] = Math.round((PANELS[i + 2] - PANELS[i]) * sx);
            boxes[i + 3] = Math.round((PANELS[i + 3] - PANELS[i + 1]) * sy);
        }
        EXTWindowRectangles.glWindowRectanglesEXT(EXTWindowRectangles.GL_EXCLUSIVE_EXT, boxes);
        return true;
    }

    static void end() {
        EXTWindowRectangles.glWindowRectanglesEXT(EXTWindowRectangles.GL_EXCLUSIVE_EXT, EMPTY);
    }
}
