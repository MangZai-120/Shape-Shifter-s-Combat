package net.jackcooper.shape_shifters_combat.client;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import net.jackcooper.shape_shifters_combat.game.Catalog;
import net.jackcooper.shape_shifters_combat.game.CustomModels;
import net.jackcooper.shape_shifters_combat.game.PackFiles;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import org.joml.Vector3f;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.loading.json.raw.Model;
import software.bernie.geckolib.loading.object.BakedModelFactory;
import software.bernie.geckolib.loading.object.GeometryTree;
import software.bernie.geckolib.util.JsonUtil;

/** Exercises the shipped art, private GeckoLib geometry and combat clock without starting a client. */
public final class CustomModelCheck {
    private static final String SNOW = "shape_shifters_combat:snow";

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static Catalog catalog(String style) {
        var builder = new Catalog.Builder();
        builder.apply(new Identifier("lantern:shape_shifters_combat/styles/lantern.json"), style);
        builder.apply(new Identifier("shape_shifters_combat:shape_shifters_combat/forms/snow.json"),
                "{\"style\":\"lantern:lantern\"}");
        return Catalog.decode(builder.build().encoded);
    }

    private static void index(GeoBone bone, Map<String, GeoBone> bones) {
        bone.saveInitialSnapshot();
        bones.put(bone.getName(), bone);
        bone.getChildBones().forEach(child -> index(child, bones));
    }

    private static void reject(Catalog catalog, Map<Identifier, byte[]> files, Identifier id, String data, String reason) {
        var copy = new HashMap<>(files);
        copy.put(id, data.getBytes(StandardCharsets.UTF_8));
        try {
            CustomModels.validate(catalog, copy);
            throw new AssertionError("accepted invalid asset " + id + " " + reason);
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().contains(id.toString()) && expected.getMessage().contains(reason), expected.toString());
        }
    }

    public static void run(Path lantern) throws IOException {
        String source = Files.readString(lantern.resolve("data/lantern/shape_shifters_combat/styles/lantern.json"));
        Catalog book = catalog(source);
        var form = book.forms.get(SNOW);
        var style = form.style;
        check(style.custom() && style.assetIds().size() == 4 && style.pitch() == 1
                && style.voice().toString().equals("minecraft:block.amethyst_block.chime"), "custom style defaults");
        check(Catalog.bundled().forms.values().stream().allMatch(f -> f.style.assetIds().isEmpty()), "bundled art stays local");
        Map<Identifier, byte[]> files = new HashMap<>();
        for (var id : style.assetIds()) files.put(id, Files.readAllBytes(lantern.resolve("assets/lantern").resolve(id.getPath())));
        var assets = CustomModels.validate(book, files);
        var aliases = BoardTextures.aliases(assets);
        check(aliases.size() == 2 && aliases.equals(BoardTextures.aliases(assets))
                && aliases.values().stream().noneMatch(files::containsKey), "stable private aliases");
        var geometry = JsonUtil.GEO_GSON.fromJson(assets.model(style), Model.class);
        var model = BakedModelFactory.DEFAULT_FACTORY.constructGeoModel(GeometryTree.fromModel(geometry));
        Map<String, GeoBone> bones = new HashMap<>();
        model.topLevelBones().forEach(bone -> index(bone, bones));
        var mesh = new FormMesh(model, null, aliases.get(style.glow()));
        var motion = new BlockbenchMotion(form, assets.animations(style), style.animations(), bones);
        var body = bones.get("body");
        motion.apply(.8f, 0, 0, -1, false);
        check(Math.abs(body.getPosY() - .75f) < .001f, "lantern idle");
        mesh.pose(new MatrixStack());
        var min = new Vector3f(Float.POSITIVE_INFINITY);
        var max = new Vector3f(Float.NEGATIVE_INFINITY);
        mesh.measure(min, max);
        check(min.isFinite() && max.isFinite() && max.y - min.y > 1 && max.x - min.x > 1, "standing bounds");
        motion.apply(0, 0, 1, -1, false);
        check(Math.abs(bones.get("left_foot").getRotX()) > .2f, "lantern walk");
        motion.apply(0, 0, 0, .205f / .68f, false);
        check(Math.abs(body.getPosZ() + 3) < .001f, "attack contact");
        motion.apply(0, 0, 0, .205f / .82f, true);
        check(Math.abs(body.getPosY() - 3.2f) < .001f, "cast contact");
        motion.apply(1.6f, 0, 0, -1, false);
        check(body.getPosY() == 0 && body.getPosZ() == 0 && bones.get("left_foot").getRotX() == 0, "no pose leakage");

        String geo = new String(files.get(style.model()), StandardCharsets.UTF_8);
        reject(book, files, style.model(), geo.replace("\"name\": \"body\"", "\"name\": \"body\", \"parent\": \"handle\""), "cycle");
        reject(book, files, style.texture(), "no image", "PNG");
        reject(book, files, style.glow(), "no image", "PNG");
        String animation = new String(files.get(style.animations()), StandardCharsets.UTF_8);
        reject(book, files, style.animations(), animation.replace("\"body\"", "\"no_such_bone\""), "no_such_bone");
        reject(book, files, style.animations(), animation.replace("lantern.attack", "other"), "clips.attack");
        reject(book, files, style.animations(), animation.replace("0.75", "\"query.anim_time\""), "finite number");
        reject(book, files, style.animations(), animation.replace("\"0.8\":", "\"0.0\":"), "duplicate");
        reject(book, files, style.animations(), animation.replace("\"animation_length\": 1.6",
                "\"animation_length\": 0"), "animation_length");

        Catalog translated = catalog(source.replace("lantern.idle", "灯灵.待机"));
        var translatedFiles = new HashMap<>(files);
        translatedFiles.put(style.animations(), animation.replace("lantern.idle", "灯灵.待机").getBytes(StandardCharsets.UTF_8));
        CustomModels.validate(translated, translatedFiles);
        JsonObject standalone = PackFiles.json(source.getBytes(StandardCharsets.UTF_8), "style");
        standalone.remove("clips");
        Catalog partial = catalog(standalone.toString());
        var oneAction = partial.forms.get(SNOW);
        var onlyAttack = new HashMap<>(files);
        onlyAttack.put(style.animations(), """
                {"animations":{"attack":{"animation_length":1,"bones":{
                    "body":{"position":{"0":[0,0,0],"0.5":{"pre":[2,0,0],"post":[4,0,0]}}},
                    "handle":{"scale":0}
                }}}}
                """.getBytes(StandardCharsets.UTF_8));
        var checked = CustomModels.validate(partial, onlyAttack);
        var action = new BlockbenchMotion(oneAction, checked.animations(oneAction.style), style.animations(), bones);
        action.apply(4, 3, 1, .25f, true);
        check(body.getPosX() == 1 && bones.get("handle").getScaleY() == 0, "cast falls back to attack before step");
        mesh.pose(new MatrixStack());
        action.apply(4, 3, 1, .5f, false);
        check(body.getPosX() == 4, "post value at step");
        action.apply(4, 3, 1, -1, false);
        check(body.getPosX() == 0 && bones.get("handle").getScaleY() == 1, "no idle or walk returns to rest");

        standalone.remove("animations");
        standalone.remove("glow");
        Catalog still = catalog(standalone.toString());
        check(still.forms.get(SNOW).style.assetIds().size() == 2, "static model only needs geo and PNG");
        CustomModels.validate(still, Map.of(style.model(), files.get(style.model()), style.texture(), files.get(style.texture())));
        System.out.println("Lantern geometry, PNG, clip timing, sparse poses and invalid asset checks passed.");
    }
}
