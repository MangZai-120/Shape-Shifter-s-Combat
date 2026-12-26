package net.jackcooper.shape_shifters_combat.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.Vec3d;

/** Client-only diorama rendered in the world pass, with no synthetic chunks or saved blocks. */
public final class ArenaScene {
    public static final float PITCH = Garden.PITCH;
    private static final float UNIT = .25f;
    private static final double DISTANCE = 1 / Garden.DEPTH;
    private static TableScreen screen;
    private static Vec3d origin, camera;
    private static VertexConsumerProvider.Immediate consumers;
    private static BufferBuilder vertices;

    private ArenaScene() {}

    public static boolean active() {
        var mc = MinecraftClient.getInstance();
        return mc.world != null && mc.player != null && mc.currentScreen instanceof TableScreen;
    }

    public static boolean rendering() { return screen != null && RenderSystem.isOnRenderThread(); }

    public static void begin() {
        if (!active()) return;
        var mc = MinecraftClient.getInstance();
        screen = (TableScreen) mc.currentScreen;
        screen.beginFrame();
        // Keep the camera above the build limit. The offset puts the playing area above the bench.
        origin = new Vec3d(mc.player.getBlockX() + .5, mc.world.getTopY() + 48, mc.player.getBlockZ() + .5);
        camera = origin.add(0, UNIT * (Garden.SIN * DISTANCE - Garden.COS * Garden.OFFSET),
                UNIT * (Garden.COS * DISTANCE + Garden.SIN * Garden.OFFSET));
        if (consumers == null) {
            vertices = new BufferBuilder(1 << 20);
            consumers = VertexConsumerProvider.immediate(vertices);
        }
    }

    public static void end() { screen = null; }

    public static Vec3d cameraPosition() { return camera; }

    public static double fov() {
        var window = MinecraftClient.getInstance().getWindow();
        double halfHeight = Math.max(304, 540d * window.getScaledHeight() / window.getScaledWidth());
        return Math.toDegrees(2 * Math.atan(halfHeight / (DISTANCE * Garden.BLOCK)));
    }

    public static void draw(MatrixStack matrices, double cameraX, double cameraY, double cameraZ) {
        matrices.push();
        try {
            matrices.translate(origin.x - cameraX, origin.y - cameraY, origin.z - cameraZ);
            matrices.scale(UNIT, UNIT, UNIT);
            Garden.draw(matrices, screen.showingPanels(), vertices);
            if (BoardShaders.drawUnits()) screen.renderUnits(matrices, consumers);
        } finally {
            matrices.pop();
        }
    }
}
