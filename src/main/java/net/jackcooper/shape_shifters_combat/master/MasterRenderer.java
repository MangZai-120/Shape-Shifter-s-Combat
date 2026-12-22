package net.jackcooper.shape_shifters_combat.master;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.jackcooper.shape_shifters_combat.ShapeShiftersCombat;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.EntityRendererFactory;
import net.minecraft.client.render.entity.MobEntityRenderer;
import net.minecraft.client.render.entity.feature.FeatureRenderer;
import net.minecraft.client.render.entity.model.EntityModelLayers;
import net.minecraft.client.render.entity.model.VillagerResemblingModel;
import net.minecraft.client.render.item.HeldItemRenderer;
import net.minecraft.client.render.model.json.ModelTransformationMode;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.RotationAxis;

@Environment(EnvType.CLIENT)
public final class MasterRenderer extends MobEntityRenderer<MasterEntity, VillagerResemblingModel<MasterEntity>> {
    private static final Identifier ROBE = new Identifier("minecraft", "textures/entity/wandering_trader.png");

    public static void register() {
        EntityRendererRegistry.register(MasterRegistry.MASTER, MasterRenderer::new);
    }

    private MasterRenderer(EntityRendererFactory.Context context) {
        super(context, new VillagerResemblingModel<>(context.getPart(EntityModelLayers.WANDERING_TRADER)), 0.5f);
        addFeature(new Regalia(this, context.getHeldItemRenderer()));
    }

    @Override
    public Identifier getTexture(MasterEntity master) {
        return ROBE;
    }

    @Override
    protected void scale(MasterEntity master, MatrixStack matrices, float tickDelta) {
        matrices.scale(0.9375f, 0.9375f, 0.9375f);
    }

    private static final class Regalia extends FeatureRenderer<MasterEntity, VillagerResemblingModel<MasterEntity>> {
        private final HeldItemRenderer items;
        private final ItemStack board = new ItemStack(ShapeShiftersCombat.BOARD);
        private final ItemStack spade = new ItemStack(Items.GOLDEN_SHOVEL);

        Regalia(MasterRenderer renderer, HeldItemRenderer items) {
            super(renderer);
            this.items = items;
        }

        @Override
        public void render(MatrixStack matrices, VertexConsumerProvider vertices, int light, MasterEntity master,
                           float limbAngle, float limbDistance, float tickDelta, float age, float yaw, float pitch) {
            if (master.isInvisible()) return;
            // Tilt the board toward the challenger. Both props are cosmetic and cannot drop as equipment.
            matrices.push();
            matrices.translate(0, 0.14, -0.55);
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(195));
            matrices.scale(0.74f, 0.74f, 0.74f);
            items.renderItem(master, board, ModelTransformationMode.NONE, false, matrices, vertices, light);
            matrices.pop();

            matrices.push();
            matrices.translate(0.15, 0.22, 0.29);
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(180));
            matrices.scale(1.35f, 1.35f, 1.35f);
            items.renderItem(master, spade, ModelTransformationMode.NONE, false, matrices, vertices, light);
            matrices.pop();
        }
    }
}
