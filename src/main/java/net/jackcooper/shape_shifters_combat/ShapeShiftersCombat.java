package net.jackcooper.shape_shifters_combat;

import java.util.List;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.jackcooper.shape_shifters_combat.master.MasterRegistry;
import net.jackcooper.shape_shifters_combat.server.CombatData;
import net.jackcooper.shape_shifters_combat.server.Duels;
import net.minecraft.client.item.TooltipContext;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;

public final class ShapeShiftersCombat implements ModInitializer {
    public static final String MOD_ID = "shape_shifters_combat";
    public static final String MASTER_KEY = "entity." + MOD_ID + ".master";
    public static final Item BOARD = new Item(new Item.Settings().maxCount(1)) {
        @Override
        public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
            if (user instanceof ServerPlayerEntity player) Duels.open(player, null);
            return TypedActionResult.success(user.getStackInHand(hand), world.isClient);
        }

        @Override
        public void appendTooltip(ItemStack stack, World world, List<Text> lines, TooltipContext context) {
            lines.add(Text.translatable("shape_shifters_combat.board.use").formatted(Formatting.AQUA));
            lines.add(Text.translatable("shape_shifters_combat.board.seats").formatted(Formatting.GRAY));
        }
    };

    @Override
    public void onInitialize() {
        Registry.register(Registries.ITEM, new Identifier(MOD_ID, "board"), BOARD);
        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                new Identifier("minecraft", "tools_and_utilities"))).register(entries -> entries.add(BOARD));
        MasterRegistry.register();
        CombatData.register();
        Duels.register();
    }
}
