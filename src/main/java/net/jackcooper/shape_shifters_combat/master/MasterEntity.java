package net.jackcooper.shape_shifters_combat.master;

import net.jackcooper.shape_shifters_combat.server.Duels;
import net.minecraft.entity.EntityData;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.ai.goal.LookAroundGoal;
import net.minecraft.entity.ai.goal.LookAtEntityGoal;
import net.minecraft.entity.ai.goal.SwimGoal;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.world.LocalDifficulty;
import net.minecraft.world.ServerWorldAccess;
import net.minecraft.world.World;

public final class MasterEntity extends MobEntity {
    public MasterEntity(EntityType<? extends MasterEntity> type, World world) {
        super(type, world);
    }

    @Override
    protected void initGoals() {
        goalSelector.add(0, new SwimGoal(this));
        goalSelector.add(1, new LookAtEntityGoal(this, PlayerEntity.class, 12.0f, 1.0f));
        goalSelector.add(2, new LookAroundGoal(this));
    }

    @Override
    public EntityData initialize(ServerWorldAccess world, LocalDifficulty difficulty, SpawnReason reason,
                                 EntityData data, NbtCompound nbt) {
        if (reason == SpawnReason.COMMAND || reason == SpawnReason.STRUCTURE) setPersistent();
        return super.initialize(world, difficulty, reason, data, nbt);
    }

    @Override
    public boolean canImmediatelyDespawn(double distanceSquared) {
        return distanceSquared > 48 * 48 && !Duels.isPlaying(this);
    }

    @Override
    public boolean canBeLeashedBy(PlayerEntity player) {
        return false;
    }

    @Override
    public boolean isPushable() {
        return false;
    }

    @Override
    public boolean shouldRenderName() {
        return true;
    }

    @Override
    protected ActionResult interactMob(PlayerEntity player, Hand hand) {
        if (hand != Hand.MAIN_HAND || player.isSpectator() || !player.isAlive()) return ActionResult.PASS;
        if (player instanceof ServerPlayerEntity challenger) Duels.open(challenger, this);
        return ActionResult.success(getWorld().isClient);
    }
}
