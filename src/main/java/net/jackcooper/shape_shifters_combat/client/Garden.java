package net.jackcooper.shape_shifters_combat.client;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.jackcooper.shape_shifters_combat.game.Board;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.VertexBuffer;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.model.BakedQuad;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.EmptyBlockView;
import org.joml.Matrix4f;


/** A small block world. Its ground plane is also used to project units and pick hexes. */
final class Garden {
    static final float PITCH = 37f;
    static final float SIN = MathHelper.sin(PITCH * MathHelper.RADIANS_PER_DEGREE);
    static final float COS = MathHelper.cos(PITCH * MathHelper.RADIANS_PER_DEGREE);
    static final float BLOCK = 39.75f, DEPTH = .016f, OFFSET = 36f / BLOCK;
    static final float ROW = (float) Math.sqrt(3);

    private static final Identifier WATER = new Identifier("minecraft", "block/water_still");
    private static VertexBuffer terrain;
    private static boolean shaderFormat;
    private static PanelOcclusion occlusion;
    private final VertexConsumer mesh;
    private final Random random = Random.create(31755);
    private record Tile(Block block, int x, float y, int z) {
        float depth() { return z * COS + y * SIN; }
    }
    private final List<Tile> tiles = new ArrayList<>();
    private final Set<Long> solid = new HashSet<>();

    static float z(int cell) { return (4 - Board.row(cell)) * ROW; }
    static float scale(float z) { return BLOCK / (1 - DEPTH * COS * z); }
    static float x(float x, float z) { return 540 + x * scale(z); }
    static float y(float z) { return 304 + (SIN * z - OFFSET) * scale(z); }
    static double groundZ(double y) { return (y - 268) / (BLOCK * SIN + (y - 304) * DEPTH * COS); }
    static double groundX(double x, double z) { return (x - 540) * (1 - DEPTH * COS * z) / BLOCK; }

    static void clear() {
        occlusion = null;
        BoardShaders.reset();
        if (terrain == null) return;
        VertexBuffer old = terrain;
        terrain = null;
        if (RenderSystem.isOnRenderThread()) old.close();
        else RenderSystem.recordRenderCall(old::close);
    }

    // Bake in board space during a world pass so Iris can supply its extended vertex format.
    // Both the shadow and camera passes still use their own live matrices and shader programs.
    static void draw(MatrixStack matrices, boolean panels, BufferBuilder vertices) {
        boolean shaders = BoardShaders.shadersEnabled();
        if (shaderFormat != shaders) {
            clear();
            shaderFormat = shaders;
        }
        RenderLayer layer = RenderLayer.getCutoutMipped();
        layer.startDrawing();
        try {
            if (terrain == null) {
                vertices.begin(layer.getDrawMode(), layer.getVertexFormat());
                new Garden(vertices);
                VertexBuffer buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
                try {
                    buffer.bind();
                    buffer.upload(vertices.end());
                    terrain = buffer;
                } finally {
                    if (terrain == null) buffer.close();
                }
            } else {
                terrain.bind();
            }
            Matrix4f view = RenderSystem.getModelViewMatrix().mul(matrices.peek().getPositionMatrix(), new Matrix4f());
            if (occlusion == null) occlusion = new PanelOcclusion();
            boolean clip = panels && shaders && BoardShaders.cameraPass() && occlusion.begin();
            try {
                terrain.draw(view, RenderSystem.getProjectionMatrix(), RenderSystem.getShader());
            } finally {
                if (clip) PanelOcclusion.end();
            }
        } finally {
            VertexBuffer.unbind();
            layer.endDrawing();
        }
    }

    // The isolated board has no light engine. Use the world's lightmap with skylight and
    // a local block-light falloff from each actual lantern, without touching world blocks.
    static int light(float x, float z) {
        float dx = Math.abs(Math.abs(x) - 5.5f);
        float dz = Math.min(Math.min(Math.abs(z + 6.5f), Math.abs(z + .5f)), Math.abs(z - 6.5f));
        float toBridge = Math.abs(Math.abs(x) - 1.5f) + Math.abs(z + 8.5f);
        float distance = Math.min(dx + dz, toBridge);
        return LightmapTextureManager.pack(Math.max(0, 15 - Math.round(distance * 1.75f)), 15);
    }

    private void vertex(float x, float h, float z, int color, float u, float v, Direction face) {
        mesh.vertex(x, h, z).color(color >> 16 & 255, color >> 8 & 255, color & 255, 255)
                .texture(u, v).light(light(x, z))
                .normal(face.getOffsetX(), face.getOffsetY(), face.getOffsetZ()).next();
    }

    private void block(Block block, int x, float h, int z) {
        tiles.add(new Tile(block, x, h, z));
        if (h == (int) h && block.getDefaultState().isOpaqueFullCube(EmptyBlockView.INSTANCE, BlockPos.ORIGIN)) {
            solid.add(BlockPos.asLong(x, (int) h, z));
        }
    }

    // Read block quads after resource loading so resource packs change both the models and the UVs.
    private void bake(Block block, int x, float h, int z) {
        if (block == Blocks.WATER) {
            water(x, z);
            return;
        }
        var state = block.getDefaultState();
        var model = MinecraftClient.getInstance().getBlockRenderManager().getModel(state);
        int tint = block == Blocks.LILY_PAD ? 0x63953c : block == Blocks.OAK_LEAVES ? 0x78a948 :
                block == Blocks.GRASS || block == Blocks.GRASS_BLOCK || block == Blocks.FERN ? 0x93bf5f : 0xffffff;
        long seed = x * 139L + 3757L * z;
        for (Direction side : Direction.values()) {
            if (side == Direction.DOWN) continue;
            if (block == Blocks.DIRT_PATH && side != Direction.UP) continue;
            if (h == (int) h && solid.contains(BlockPos.asLong(x + side.getOffsetX(),
                    (int) h + side.getOffsetY(), z + side.getOffsetZ()))) continue;
            random.setSeed(seed);
            for (var quad : model.getQuads(state, side, random)) face(quad, x, h, z, tint);
        }
        random.setSeed(seed);
        for (var quad : model.getQuads(state, null, random)) face(quad, x, h, z, tint);
    }

    private void face(BakedQuad face, int x, float h, int z, int tint) {
        int[] data = face.getVertexData();
        int color = face.hasColor() ? tint : 0xffffff;
        float shade = switch (face.getFace()) {
            case UP -> 1;
            case DOWN -> .55f;
            case SOUTH, NORTH -> .82f;
            default -> .72f;
        };
        int rgb = (int) ((color >> 16) * shade) << 16 | (int) ((color >> 8 & 255) * shade) << 8 | (int) ((color & 255) * shade);
        for (int i = 0; i < data.length; i += data.length / 4) {
            vertex(x + Float.intBitsToFloat(data[i]), h + Float.intBitsToFloat(data[i + 1]),
                    z + Float.intBitsToFloat(data[i + 2]), rgb,
                    Float.intBitsToFloat(data[i + 4]), Float.intBitsToFloat(data[i + 5]), face.getFace());
        }
    }

    private void water(int x, int z) {
        var sprite = MinecraftClient.getInstance().getSpriteAtlas(PlayerScreenHandler.BLOCK_ATLAS_TEXTURE).apply(WATER);
        int blue = 0x4292cf;
        vertex(x, -.35f, z, blue, sprite.getMinU(), sprite.getMinV(), Direction.UP);
        vertex(x, -.35f, z + 1, blue, sprite.getMinU(), sprite.getMaxV(), Direction.UP);
        vertex(x + 1, -.35f, z + 1, blue, sprite.getMaxU(), sprite.getMaxV(), Direction.UP);
        vertex(x + 1, -.35f, z, blue, sprite.getMaxU(), sprite.getMinV(), Direction.UP);
    }

    private Garden(VertexConsumer mesh) {
        this.mesh = mesh;
        Random scatter = Random.create(84511);
        for (int z = -19; z <= 14; z++) {
            for (int x = -18; x < 18; x++) {
                int side = x >= 0 ? x : -x - 1;
                if (side < 5 && z >= -8 && z < 8) {
                    block(Blocks.DIRT_PATH, x, -.9375f, z);
                } else if (side < 2 && z < -8) {
                    block(Blocks.SPRUCE_PLANKS, x, -1, z);
                } else if ((side == 6 || side == 7) && z < 10 || z < -9 && side < 9) {
                    block(Blocks.WATER, x, -.35f, z);
                    if (scatter.nextInt(11) == 0) block(Blocks.LILY_PAD, x, -.35f, z);
                } else {
                    boolean rim = side == 5 && z >= -8 && z < 8 || side < 5 && (z == -9 || z == 8);
                    int rise = side < 9 ? 0 : scatter.nextInt(2) + (side - 9) / 3;
                    block(rim ? (scatter.nextInt(5) == 0 ? Blocks.MOSSY_STONE_BRICKS : Blocks.STONE_BRICKS)
                            : Blocks.GRASS_BLOCK, x, rise - 1, z);
                    if (rise > 0) block(Blocks.DIRT, x, rise - 2, z);
                    if (!rim && side >= 8 && scatter.nextInt(4) == 0) {
                        block(switch (scatter.nextInt(5)) {
                            case 0 -> Blocks.POPPY;
                            case 1 -> Blocks.OXEYE_DAISY;
                            case 2 -> Blocks.DANDELION;
                            default -> Blocks.GRASS;
                        }, x, rise, z);
                    }
                }
            }
        }
        for (int sign : new int[]{-1, 1}) {
            int edge = sign == 1 ? 5 : -6;
            int post = sign == 1 ? 1 : -2;
            for (int z = -15; z < -8; z++) {
                block(Blocks.SPRUCE_SLAB, post, 0, z);
                if (z == -9 || z == -13) {
                    block(Blocks.STRIPPED_SPRUCE_LOG, post, .5f, z);
                    block(Blocks.LANTERN, post, 1.5f, z);
                }
            }
            for (int z : new int[]{-7, -1, 6}) {
                block(Blocks.STONE_BRICK_WALL, edge, 0, z);
                block(Blocks.LANTERN, edge, 1, z);
            }
            tree(sign == 1 ? 9 : -10, -6, true);
            tree(sign == 1 ? 10 : -11, 2, false);
            tree(sign == 1 ? 9 : -10, 8, true);
            for (int z : new int[]{-4, -3, 2, 3}) {
                block(Blocks.GRASS_BLOCK, edge + sign, -1, z);
                block(z == -4 || z == 2 ? Blocks.FLOWERING_AZALEA : Blocks.FERN, edge + sign, 0, z);
            }
        }
        // Keep scatter RNG and model variants independent of the drawing order. Front-to-back
        // submission lets depth testing reject hidden ground before shading it.
        tiles.sort(Comparator.comparingDouble(Tile::depth).reversed());
        for (Tile tile : tiles) bake(tile.block, tile.x, tile.y, tile.z);
    }

    private void tree(int x, int z, boolean pink) {
        for (int i = 0; i < 4; i++) block(pink ? Blocks.CHERRY_LOG : Blocks.OAK_LOG, x, i, z);
        for (int h = 3; h <= 5; h++) {
            int radius = h == 5 ? 1 : 2;
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.abs(dx) + Math.abs(dz) > radius + 1 || h == 3 && dx == 0 && dz == 0) continue;
                    block(pink ? Blocks.CHERRY_LEAVES : Blocks.OAK_LEAVES, x + dx, h, z + dz);
                }
            }
        }
    }
}
