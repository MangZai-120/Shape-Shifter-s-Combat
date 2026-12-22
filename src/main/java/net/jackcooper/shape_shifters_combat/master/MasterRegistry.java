package net.jackcooper.shape_shifters_combat.master;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricEntityTypeBuilder;
import net.jackcooper.shape_shifters_combat.ShapeShiftersCombat;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.EntityDimensions;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnGroup;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.SpawnRestriction;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.GameRules;
import net.minecraft.world.Heightmap;
import net.minecraft.world.SpawnHelper;
import net.minecraft.world.World;

public final class MasterRegistry {
    static final EntityType<MasterEntity> MASTER =
            FabricEntityTypeBuilder.<MasterEntity>create(SpawnGroup.MISC, MasterEntity::new)
                    .dimensions(EntityDimensions.fixed(0.65f, 1.95f)).trackRangeChunks(6).build();

    private MasterRegistry() {}

    public static void register() {
        Registry.register(Registries.ENTITY_TYPE, new Identifier(ShapeShiftersCombat.MOD_ID, "master"), MASTER);
        FabricDefaultAttributeRegistry.register(MASTER, MobEntity.createMobAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 32.0)
                .add(EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE, 1.0));
        ServerTickEvents.END_WORLD_TICK.register(MasterRegistry::visitPlayers);
    }

    private static void visitPlayers(ServerWorld world) {
        if (world.getRegistryKey() != World.OVERWORLD || world.getTime() % 20 != 0
                || !world.isDay() || !world.getGameRules().getBoolean(GameRules.DO_MOB_SPAWNING)) return;
        // Spread checks across the minute, including in chunks generated before installation.
        for (ServerPlayerEntity player : world.getPlayers()) {
            if ((world.getTime() / 20 + player.getId()) % 60 != 0 || !player.isAlive() || player.isSpectator()) continue;
            if (world.getEntitiesByClass(MasterEntity.class, player.getBoundingBox().expand(96), MasterEntity::isAlive).isEmpty()) {
                tryVisit(world, player);
            }
        }
    }

    private static void tryVisit(ServerWorld world, ServerPlayerEntity player) {
        Random random = world.getRandom();
        for (int attempt = 0; attempt < 16; attempt++) {
            double angle = random.nextDouble() * Math.PI * 2;
            double distance = 12 + random.nextDouble() * 16;
            BlockPos column = BlockPos.ofFloored(player.getX() + Math.cos(angle) * distance, 0,
                    player.getZ() + Math.sin(angle) * distance);
            if (!world.isChunkLoaded(ChunkPos.toLong(column))) continue;
            BlockPos pos = world.getTopPosition(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, column);
            if (Math.abs(pos.getY() - player.getBlockY()) > 8 || !world.isInBuildLimit(pos.up())) continue;
            BlockState ground = world.getBlockState(pos.down());
            if (!ground.isIn(BlockTags.DIRT) && !ground.isIn(BlockTags.SAND)
                    && !ground.isIn(BlockTags.BASE_STONE_OVERWORLD) && !ground.isIn(BlockTags.TERRACOTTA)
                    && !ground.isOf(Blocks.GRAVEL) && !ground.isOf(Blocks.SNOW_BLOCK)) continue;
            if (!SpawnHelper.canSpawn(SpawnRestriction.Location.ON_GROUND, world, pos, MASTER)) continue;
            Box box = MASTER.getDimensions().getBoxAt(Vec3d.ofBottomCenter(pos));
            if (!world.isSpaceEmpty(box) || !world.getOtherEntities(null, box).isEmpty()) continue;
            MasterEntity master = MASTER.spawn(world, pos, SpawnReason.NATURAL);
            if (master != null) {
                player.sendMessage(Text.translatable("message.shape_shifters_combat.master_arrived",
                        pos.getX(), pos.getY(), pos.getZ()).formatted(Formatting.GOLD), true);
            }
            return;
        }
    }
}
