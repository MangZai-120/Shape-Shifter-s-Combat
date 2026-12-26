package net.jackcooper.shape_shifters_combat.client;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.ResourceTexture;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.resource.ResourceManager;
import net.minecraft.util.Identifier;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.cache.object.GeoQuad;
import software.bernie.geckolib.cache.object.GeoVertex;
import software.bernie.geckolib.util.RenderUtils;

/** A private form's drawable geometry, rebuilt with the model on resource reload. */
final class FormMesh {
    private final Part[] roots;
    private final GeoQuad[] faces, luminous;
    private final Identifier glow;
    private final boolean custom;
    private final Quaternionf rotation = new Quaternionf();

    FormMesh(BakedGeoModel model, ResourceManager resources, Identifier glow) {
        var quads = new ArrayList<GeoQuad>();
        roots = parts(model.topLevelBones(), quads, new ArrayList<>(), 0);
        faces = quads.toArray(GeoQuad[]::new);
        this.glow = glow;
        custom = resources == null;
        // Private pack textures have already been decoded in memory and do not live in the resource manager.
        luminous = glow == null || custom ? faces : luminousFaces(resources);
        if (custom && faces.length == 0) throw new IllegalArgumentException("geometry has no drawable faces");
    }

    // Most SSC fullbright layers only contain the eyes. Only discard faces whose entire
    // sampling footprint is transparent on the current pack's static emissive texture.
    private GeoQuad[] luminousFaces(ResourceManager resources) {
        var metadata = new Identifier(glow.getNamespace(), glow.getPath() + ".mcmeta");
        if (resources.getResource(metadata).isPresent()) return faces;
        try (var stream = resources.open(glow); var image = NativeImage.read(stream)) {
            if (image.getFormat() != NativeImage.Format.RGBA || image.getWidth() > 512 || image.getHeight() > 512) {
                return faces;
            }
            var visible = new ArrayList<GeoQuad>();
            for (GeoQuad face : faces) {
                if (samplesAlpha(image, face)) visible.add(face);
            }
            return visible.size() == faces.length ? faces : visible.toArray(GeoQuad[]::new);
        } catch (IOException unavailable) {
            // Leave missing textures and resource errors to Minecraft's normal texture handling.
            return faces;
        }
    }

    private static boolean samplesAlpha(NativeImage image, GeoQuad face) {
        float minU = 1, minV = 1, maxU = 0, maxV = 0;
        for (GeoVertex vertex : face.vertices()) {
            float u = vertex.texU(), v = vertex.texV();
            if (!(u >= 0 && u <= 1 && v >= 0 && v <= 1)) return true;
            minU = Math.min(minU, u);
            minV = Math.min(minV, v);
            maxU = Math.max(maxU, u);
            maxV = Math.max(maxV, v);
        }
        // Expand by one texel for interpolation and rounding. At the texture edge include
        // both the clamped border and the opposite texel in case the sampler repeats.
        int w = image.getWidth(), h = image.getHeight();
        int xMax = (int) Math.ceil((double) maxU * w), yMax = (int) Math.ceil((double) maxV * h);
        int xMin = (int) ((double) minU * w) - 1, yMin = (int) ((double) minV * h) - 1;
        for (int y = yMin; y <= yMax; y++) {
            for (int x = xMin; x <= xMax; x++) {
                if ((image.getColor((x + w) % w, (y + h) % h) >>> 24) != 0) return true;
            }
        }
        return false;
    }

    private static Part[] parts(List<GeoBone> bones, List<GeoQuad> faces, List<MatrixStack> levels, int depth) {
        if (bones.isEmpty()) return Part.EMPTY;
        // Depth-first traversal finishes each sibling before the next one needs its matrices.
        if (depth == levels.size()) levels.add(new MatrixStack());
        var result = new ArrayList<Part>(bones.size());
        for (GeoBone bone : bones) {
            Part part = new Part(bone, faces, levels, depth);
            if (part.corners.length > 0 || part.children.length > 0) result.add(part);
        }
        return result.toArray(Part[]::new);
    }

    void pose(MatrixStack matrices) {
        var parent = matrices.peek();
        for (Part root : roots) root.pose(parent, rotation, custom);
    }

    void measure(Vector3f min, Vector3f max) {
        for (Part root : roots) root.measure(min, max);
    }

    // Both layers reference the same posed corners and normals. UVs stay local to each face.
    void draw(VertexConsumer out, int overlay, int light, boolean emissive) {
        GeoQuad[] quads = faces;
        if (emissive && luminous != faces) {
            var texture = MinecraftClient.getInstance().getTextureManager().getOrDefault(glow, null);
            if (texture != null && texture.getClass() == ResourceTexture.class) quads = luminous;
        }
        if (SodiumFormBatch.draw(out, quads, overlay, light)) return;
        for (GeoQuad face : quads) {
            Vector3f n = face.normal();
            for (GeoVertex vertex : face.vertices()) {
                Vector3f p = vertex.position();
                out.vertex(p.x, p.y, p.z, 1, 1, 1, 1, vertex.texU(), vertex.texV(),
                        overlay, light, n.x, n.y, n.z);
            }
        }
    }

    private record Point(Vector3f local, Vector3f posed) {
        Point(Vector3f local) { this(local, new Vector3f()); }
    }

    private static final class Part {
        private static final Part[] EMPTY = new Part[0];
        private final GeoBone bone;
        private final MatrixStack local;
        private final Part[] children;
        private final Point[] corners, normals;

        Part(GeoBone bone, List<GeoQuad> faces, List<MatrixStack> levels, int depth) {
            this.bone = bone;
            local = levels.get(depth);
            var points = new HashMap<Vector3f, Point>();
            var directions = new HashMap<Vector3f, Point>();
            // Cube pivots and rotations are fixed in bone space, even on animated bones.
            for (var cube : bone.getCubes()) {
                local.push();
                RenderUtils.translateToPivotPoint(local, cube);
                RenderUtils.rotateMatrixAroundCube(local, cube);
                RenderUtils.translateAwayFromPivotPoint(local, cube);
                var entry = local.peek();
                for (var face : cube.quads()) {
                    if (face == null) continue;
                    GeoVertex[] source = face.vertices();
                    if (source.length != 4) throw new IllegalArgumentException("Non-quad form face on " + bone.getName());
                    GeoVertex[] vertices = new GeoVertex[source.length];
                    for (int i = 0; i < source.length; i++) {
                        GeoVertex v = source[i];
                        var xyz = entry.getPositionMatrix().transformPosition(v.position(), new Vector3f());
                        Point corner = points.computeIfAbsent(xyz, Point::new);
                        vertices[i] = new GeoVertex(corner.posed, v.texU(), v.texV());
                    }
                    // Zero-thickness leaves, wings and fur have four collapsed edges. Preserve
                    // both visible sides and keep all corners for the original standing bounds.
                    if (source[0].position().equals(source[1].position())
                            || source[1].position().equals(source[2].position())) continue;
                    var normal = entry.getNormalMatrix().transform(face.normal(), new Vector3f());
                    Point direction = directions.computeIfAbsent(normal, Point::new);
                    faces.add(new GeoQuad(vertices, direction.posed, face.direction()));
                }
                local.pop();
            }
            corners = points.values().toArray(Point[]::new);
            normals = directions.values().toArray(Point[]::new);
            children = parts(bone.getChildBones(), faces, levels, depth + 1);
        }

        void pose(MatrixStack.Entry parent, Quaternionf rotation, boolean custom) {
            var entry = local.peek();
            var positions = entry.getPositionMatrix().set(parent.getPositionMatrix());
            var directions = entry.getNormalMatrix().set(parent.getNormalMatrix());
            // Match GeckoLib's prepMatrixForBone order, reusing the quaternion for each axis.
            RenderUtils.translateMatrixToBone(local, bone);
            RenderUtils.translateToPivotPoint(local, bone);
            if (bone.getRotZ() != 0) local.multiply(rotation.rotationZ(bone.getRotZ()));
            if (bone.getRotY() != 0) local.multiply(rotation.rotationY(bone.getRotY()));
            if (bone.getRotX() != 0) local.multiply(rotation.rotationX(bone.getRotX()));
            if (custom) {
                // A zero scale can hide a limb. MatrixStack.scale takes reciprocals, so use
                // cofactors for normal directions even when an axis collapses to zero.
                float x = bone.getScaleX(), y = bone.getScaleY(), z = bone.getScaleZ();
                positions.scale(x, y, z);
                if (x != y || x != z) {
                    float largest = Math.max(y * z, Math.max(x * z, x * y));
                    if (largest > 0) directions.scale(y * z / largest, x * z / largest, x * y / largest);
                }
            } else RenderUtils.scaleMatrixForBone(local, bone);
            RenderUtils.translateAwayFromPivotPoint(local, bone);
            for (Point p : corners) positions.transformPosition(p.local, p.posed);
            for (Point n : normals) {
                directions.transform(n.local, n.posed);
                if (custom && n.posed.lengthSquared() > 0) n.posed.normalize();
            }
            for (Part child : children) child.pose(entry, rotation, custom);
        }

        void measure(Vector3f min, Vector3f max) {
            for (Point p : corners) {
                min.min(p.posed);
                max.max(p.posed);
            }
            for (Part child : children) child.measure(min, max);
        }
    }
}
