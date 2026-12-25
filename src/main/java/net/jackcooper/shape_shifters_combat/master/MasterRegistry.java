package net.jackcooper.shape_shifters_combat.master;

import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricEntityTypeBuilder;
import net.jackcooper.shape_shifters_combat.ShapeShiftersCombat;
import net.minecraft.entity.EntityDimensions;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnGroup;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.util.Identifier;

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
        VillageMasters.register();
    }
}
