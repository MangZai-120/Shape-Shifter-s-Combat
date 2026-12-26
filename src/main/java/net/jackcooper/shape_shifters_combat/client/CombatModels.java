package net.jackcooper.shape_shifters_combat.client;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.jackcooper.shape_shifters_combat.game.Catalog;
import net.jackcooper.shape_shifters_combat.game.CustomModels;
import net.jackcooper.shape_shifters_combat.game.Form;
import net.jackcooper.shape_shifters_combat.game.Style;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.model.Dilation;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.model.PlayerEntityModel;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.RotationAxis;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.slf4j.LoggerFactory;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.loading.FileLoader;
import software.bernie.geckolib.loading.json.raw.Model;
import software.bernie.geckolib.loading.object.BakedModelFactory;
import software.bernie.geckolib.loading.object.GeometryTree;
import software.bernie.geckolib.util.JsonUtil;

final class CombatModels {
    private static final Identifier SKIN = new Identifier("shape-shifter-curse", "textures/entity/base_player/ssc_base_skin.png");
    private static final Matrix4f FLIP = new Matrix4f().scaling(1, -1, 1);
    private static final int LIGHT = LightmapTextureManager.MAX_LIGHT_COORDINATE;
    private static final Map<Form, CombatModels> MODELS = new HashMap<>();
    private static final Set<Form> MISSING = new HashSet<>();
    private final FormAssets assets;
    private final FormMesh mesh;
    private final Map<String, GeoBone> bones = new HashMap<>();
    private final FormMotion motion;
    private final BlockbenchMotion blockbench;
    private final ModelPart player;
    private final Vector3f min = new Vector3f(Float.POSITIVE_INFINITY);
    private final Vector3f max = new Vector3f(Float.NEGATIVE_INFINITY);
    private final float height, centerZ;
    private int light;

    static void register() {
        FallenBow.register();
    }

    static void clear() {
        BoardTextures.clear();
        clearModels();
    }

    private static void clearModels() {
        MODELS.clear();
        MISSING.clear();
        FormMotion.clear();
        FormVoice.clear();
    }

    /** Validate and bake before publishing. A rejected pack must not replace the active board. */
    static void activate(Catalog catalog, CustomModels checked) {
        var textures = BoardTextures.aliases(checked);
        Map<Style, CombatModels> byStyle = new HashMap<>();
        Map<Form, CombatModels> staged = new HashMap<>();
        for (Form form : catalog.forms.values()) {
            if (!form.style.custom()) continue;
            if (MinecraftClient.getInstance().getSoundManager().get(form.style.voice()) == null)
                throw new IllegalArgumentException(form.id + " — missing voice " + form.style.voice());
            try {
                staged.put(form, byStyle.computeIfAbsent(form.style, style -> new CombatModels(form, checked, textures)));
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("Form " + form.id + " — cannot bake " + form.style.model()
                        + (form.style.animations() == null ? "" : " with " + form.style.animations())
                        + ": " + e.getMessage(), e);
            }
        }
        BoardTextures.install(checked, textures);
        clearModels();
        MODELS.putAll(staged);
    }

    static void preview(DrawContext ctx, Form form, float x, float y, float size, float yaw, float time) {
        var m = ctx.getMatrices();
        m.push();
        m.translate(x, y, 95 + y * .12f);
        m.multiplyPositionMatrix(FLIP);
        m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(14));
        draw(m, ctx.getVertexConsumers(), form, size, yaw, time, 0, 0, -1, false, 0, LIGHT);
        m.pop();
    }

    static void draw(MatrixStack m, VertexConsumerProvider buffers, Form form, float size, float yaw,
                     float time, float stride, float moving, float strike, boolean skill, float hurt, int light) {
        if (form.look == Form.Look.WOLF_PUP || form.look == Form.Look.VEX) {
            SummonModels.draw(m, buffers, form, size, yaw, time, stride, moving, strike, skill, hurt, light);
            return;
        }
        CombatModels rig = MODELS.get(form);
        if (rig == null && form.style.custom()) {
            // A stale screen can outlive its catalog during disconnect or pack replacement.
            if (MISSING.add(form)) LoggerFactory.getLogger("shape_shifters_combat").warn(
                    "Skipping inactive board model {} for {}", form.style.model(), form.id);
            return;
        }
        if (rig == null && !MISSING.contains(form)) {
            try {
                rig = new CombatModels(form, null, Map.of());
                MODELS.put(form, rig);
            } catch (RuntimeException error) {
                MISSING.add(form);
                LoggerFactory.getLogger("shape_shifters_combat").warn(
                        "Cannot load {} for {}, using vanilla Vex until resource reload", form.style.model(), form.id, error);
            }
        }
        if (rig == null) {
            SummonModels.draw(m, buffers, form, size, yaw, time, stride, moving, strike, skill, hurt, light);
            return;
        }
        rig.light = light;
        m.push();
        float scale = size / rig.height;
        m.scale(scale, scale, scale);
        m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(yaw));
        m.translate(0, -rig.min.y, -rig.centerZ);
        rig.pose(m, time, stride, moving, strike, skill, hurt);
        int overlay = hurt > .3f ? OverlayTexture.getUv(0, true) : OverlayTexture.DEFAULT_UV;
        if (rig.player != null) {
            rig.skin(m, buffers, SKIN, overlay);
            rig.skin(m, buffers, rig.assets.overlay(), overlay);
            rig.skin(m, buffers, rig.assets.emissiveOverlay(), overlay);
            if (form.look == Form.Look.FALLEN) {
                FallenBow.draw(m, buffers, rig.player.getChild("left_arm"), strike, skill, light);
            }
        }
        rig.mesh.pose(m);
        rig.mesh.draw(buffers.getBuffer(RenderLayer.getEntityCutoutNoCull(rig.assets.texture())), overlay, light, false);
        if (rig.assets.glow() != null) {
            rig.mesh.draw(buffers.getBuffer(RenderLayer.getEntityTranslucentEmissive(rig.assets.glow())), overlay, LIGHT, true);
        }
        m.pop();
    }

    private CombatModels(Form form, CustomModels checked, Map<Identifier, Identifier> textures) {
        var resources = checked == null ? MinecraftClient.getInstance().getResourceManager() : null;
        GeometryTree tree;
        BakedModelFactory factory;
        if (checked == null) {
            assets = FormAssets.load(resources, form);
            if (resources.getResource(assets.texture()).isEmpty()) throw new IllegalStateException("Missing " + assets.texture());
            tree = GeometryTree.fromModel(FileLoader.loadModelFile(assets.model(), resources));
            factory = BakedModelFactory.getForNamespace(assets.model().getNamespace());
        } else {
            assets = FormAssets.custom(form.style, textures);
            tree = GeometryTree.fromModel(JsonUtil.GEO_GSON.fromJson(checked.model(form.style), Model.class));
            // A pack's namespace must never select another mod's model factory.
            factory = BakedModelFactory.DEFAULT_FACTORY;
        }
        var model = factory.constructGeoModel(tree);
        model.topLevelBones().forEach(this::index);
        mesh = new FormMesh(model, resources, assets.glow());
        player = form.look == Form.Look.ALLAY || form.look == Form.Look.CRYSTAL || form.look == Form.Look.FALLEN
                ? PlayerEntityModel.getTexturedModelData(Dilation.NONE, false).getRoot().createPart(64, 64) : null;
        if (checked == null) {
            blockbench = assets.animations() == null ? null : new BlockbenchMotion(form, resources, assets.animations(), bones);
            motion = blockbench == null ? new FormMotion(form, assets, bones) : null;
        } else {
            blockbench = assets.animations() == null ? null :
                    new BlockbenchMotion(form, checked.animations(form.style), assets.animations(), bones);
            motion = null;
        }
        // Measure the standing pose once. Re-fitting on every render would cancel breathing and jumps.
        MatrixStack standing = new MatrixStack();
        pose(standing, 0, 0, 0, -1, false, 0);
        mesh.pose(standing);
        mesh.measure(min, max);
        if (!min.isFinite() || !max.isFinite()) throw new IllegalStateException("Invalid geometry " + assets.model());
        float span = Math.max(max.x - min.x, max.z - min.z);
        // The hatchling rests with its neck folded above the origin. Centering its long
        // trailing fluke would shift the torso off the hex and send a bite beyond its target.
        boolean hatchling = form.look == Form.Look.ORCAFIS;
        height = Math.max(max.y - min.y, span * (hatchling ? .9f : .76f));
        centerZ = hatchling ? 0 : (min.z + max.z) * .5f;
        if (checked != null && (!Float.isFinite(height) || height < .0001f || !Float.isFinite(centerZ)))
            throw new IllegalArgumentException("invalid standing bounds");
    }

    private void index(GeoBone bone) {
        bone.saveInitialSnapshot();
        bone.resetStateChanges();
        bones.put(bone.getName(), bone);
        bone.getChildBones().forEach(this::index);
    }

    private void pose(MatrixStack m, float time, float stride, float moving, float strike, boolean skill, float hurt) {
        // Blockbench writes all nine channels of every animated joint, including absent tracks.
        if (blockbench != null) {
            blockbench.apply(time, stride, moving, strike, skill);
            return;
        }
        if (motion == null) return; // Static custom model.
        // PlayerAnimator also applies additive motion. Restore only channels it has touched.
        for (GeoBone bone : bones.values()) {
            var rest = bone.getInitialSnapshot();
            if (bone.hasRotationChanged()) bone.updateRotation(rest.getRotX(), rest.getRotY(), rest.getRotZ());
            if (bone.hasPositionChanged()) bone.updatePosition(rest.getOffsetX(), rest.getOffsetY(), rest.getOffsetZ());
            if (bone.hasScaleChanged()) bone.updateScale(rest.getScaleX(), rest.getScaleY(), rest.getScaleZ());
        }
        motion.apply(m, time, stride, moving, strike, skill, hurt);
    }

    // Allay forms use the player's head and arms underneath their animated geo parts.
    private void skin(MatrixStack m, VertexConsumerProvider buffers, Identifier texture, int overlay) {
        if (texture == null) return;
        m.push();
        m.translate(0, 1.5, 0);
        m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(180));
        boolean emissive = texture.equals(assets.emissiveOverlay());
        var vertices = buffers.getBuffer(emissive ? RenderLayer.getEntityTranslucentEmissive(texture)
                : RenderLayer.getEntityCutoutNoCull(texture));
        int brightness = emissive ? LIGHT : light;
        renderPart(m, vertices, brightness, overlay, "head", "hat", "bipedHead");
        renderPart(m, vertices, brightness, overlay, "left_arm", "left_sleeve", "bipedLeftArm");
        renderPart(m, vertices, brightness, overlay, "right_arm", "right_sleeve", "bipedRightArm");
        m.pop();
    }

    private void renderPart(MatrixStack m, VertexConsumer out, int brightness, int overlay, String part, String outer, String name) {
        ModelPart inner = player.getChild(part);
        GeoBone bone = bones.get(name);
        inner.resetTransform();
        inner.setPivot(inner.pivotX - bone.getPosX(), inner.pivotY - bone.getPosY(), inner.pivotZ - bone.getPosZ());
        inner.setAngles(bone.getRotX(), -bone.getRotY(), -bone.getRotZ());
        inner.render(m, out, brightness, overlay);
        ModelPart layer = player.getChild(outer);
        layer.copyTransform(inner);
        layer.render(m, out, brightness, overlay);
    }
}
