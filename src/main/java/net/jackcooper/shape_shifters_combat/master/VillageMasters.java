package net.jackcooper.shape_shifters_combat.master;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.HashMap;
import java.util.Map;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.jackcooper.shape_shifters_combat.ShapeShiftersCombat;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.SpawnRestriction;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.StructureTags;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.structure.StructureStart;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.random.ChunkRandom;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.GameRules;
import net.minecraft.world.Heightmap;
import net.minecraft.world.PersistentState;
import net.minecraft.world.SpawnHelper;
import net.minecraft.world.World;
import net.minecraft.world.chunk.WorldChunk;

final class VillageMasters extends PersistentState {
    private static final String SAVE_ID = ShapeShiftersCombat.MOD_ID + "_village_masters";
    private static final int SALT = 0x53434D;
    private final LongOpenHashSet spawned = new LongOpenHashSet();
    private final Map<ChunkPos, StructureStart> pending = new HashMap<>();

    static void register() {
        ServerChunkEvents.CHUNK_LOAD.register(VillageMasters::onLoad);
        ServerTickEvents.END_WORLD_TICK.register(world -> {
            if (world.getRegistryKey() == World.OVERWORLD && world.getTime() % 20 == 0) get(world).tick(world);
        });
    }

    private static VillageMasters get(ServerWorld world) {
        return world.getPersistentStateManager().getOrCreate(VillageMasters::read, VillageMasters::new, SAVE_ID);
    }

    static VillageMasters read(NbtCompound tag) {
        VillageMasters state = new VillageMasters();
        for (long pos : tag.getLongArray("Spawned")) state.spawned.add(pos);
        return state;
    }

    @Override public NbtCompound writeNbt(NbtCompound tag) {
        tag.putLongArray("Spawned", spawned.toLongArray());
        return tag;
    }

    // A village keeps the same 1-in-5 result across reloads, independent of player count and visit order.
    boolean eligible(long seed, ChunkPos pos) {
        if (spawned.contains(pos.toLong())) return false;
        ChunkRandom random = new ChunkRandom(Random.create(0L));
        random.setRegionSeed(seed, pos.x, pos.z, SALT);
        return random.nextInt(5) == 0;
    }

    private static void onLoad(ServerWorld world, WorldChunk chunk) {
        if (world.getRegistryKey() != World.OVERWORLD || chunk.getStructureStarts().isEmpty()) return;
        ChunkPos pos = chunk.getPos();
        var registry = world.getRegistryManager().get(RegistryKeys.STRUCTURE);
        for (StructureStart start : chunk.getStructureStarts().values()) {
            if (!start.hasChildren() || !pos.equals(start.getPos())
                    || !registry.getEntry(start.getStructure()).isIn(StructureTags.VILLAGE)) continue;
            VillageMasters state = get(world);
            if (state.eligible(world.getSeed(), pos)) state.pending.put(pos, start);
            return;
        }
    }

    // Chunk load precedes entity loading. Only inspect the village after both have finished.
    private void tick(ServerWorld world) {
        if (pending.isEmpty()) return;
        var it = pending.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            ChunkPos origin = entry.getKey();
            if (!world.getChunkManager().isChunkLoaded(origin.x, origin.z)) {
                it.remove();
                continue;
            }
            long key = origin.toLong();
            if (!world.isChunkLoaded(key) || !world.getGameRules().getBoolean(GameRules.DO_MOB_SPAWNING)) continue;
            StructureStart village = entry.getValue();
            it.remove();
            if (place(world, village)) {
                spawned.add(key);
                markDirty();
            }
        }
    }

    private static boolean place(ServerWorld world, StructureStart village) {
        var bounds = village.getBoundingBox();
        if (!world.getEntitiesByClass(MasterEntity.class, Box.from(bounds), MasterEntity::isAlive).isEmpty()) return true;
        // The first jigsaw piece is the meeting point, even in an asymmetric village.
        BlockPos center = village.getChildren().get(0).getBoundingBox().getCenter();
        for (BlockPos column : BlockPos.iterateOutwards(center, 16, 0, 16)) {
            if (!world.isChunkLoaded(ChunkPos.toLong(column))) continue;
            BlockPos pos = world.getTopPosition(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, column);
            if (world.getBlockState(pos.down()).isOf(Blocks.SNOW)) pos = pos.down();
            if (!bounds.contains(pos) || !world.isInBuildLimit(pos.up()) || !world.getWorldBorder().contains(pos)) continue;
            BlockState ground = world.getBlockState(pos.down());
            if (!ground.isIn(BlockTags.DIRT) && !ground.isIn(BlockTags.SAND)
                    && !ground.isIn(BlockTags.BASE_STONE_OVERWORLD) && !ground.isIn(BlockTags.TERRACOTTA)
                    && !ground.isOf(Blocks.GRAVEL) && !ground.isOf(Blocks.SNOW_BLOCK) && !ground.isOf(Blocks.DIRT_PATH)) continue;
            if (!ground.isOf(Blocks.DIRT_PATH) && !SpawnHelper.canSpawn(SpawnRestriction.Location.ON_GROUND, world, pos, MasterRegistry.MASTER)) continue;
            Box box = MasterRegistry.MASTER.getDimensions().getBoxAt(Vec3d.ofBottomCenter(pos));
            if (!world.isSpaceEmpty(box) || world.containsFluid(box) || !world.getOtherEntities(null, box).isEmpty()) continue;
            if (MasterRegistry.MASTER.spawn(world, pos, SpawnReason.STRUCTURE) != null) return true;
        }
        return false;
    }
}
