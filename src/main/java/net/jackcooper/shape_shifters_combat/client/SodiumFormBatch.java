package net.jackcooper.shape_shifters_combat.client;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.util.math.MathHelper;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import software.bernie.geckolib.cache.object.GeoQuad;
import software.bernie.geckolib.cache.object.GeoVertex;

/** Optional Sodium bulk submission. Iris's own serializer supplies its extra entity attributes. */
final class SodiumFormBatch {
    private static final int STRIDE = 36;
    private static final int BATCH_QUADS = 64;
    private static final int BATCH_BYTES = BATCH_QUADS * 4 * STRIDE;
    private static final Api API = findApi();

    private SodiumFormBatch() {}

    private record Api(MethodHandle writer, MethodHandle push) {}

    // Bind only the public API, once. No Sodium classes occur in our class descriptors.
    private static Api findApi() {
        if (!FabricLoader.getInstance().isModLoaded("sodium") || ByteOrder.nativeOrder() != ByteOrder.LITTLE_ENDIAN) {
            return null;
        }
        try {
            String api = "net.caffeinemc.mods.sodium.api.vertex.";
            Class<?> writer = Class.forName(api + "buffer.VertexBufferWriter");
            Class<?> format = Class.forName(api + "format.VertexFormatDescription");
            Object model = Class.forName(api + "format.common.ModelVertex").getField("FORMAT").get(null);
            if ((int) format.getMethod("stride").invoke(model) != STRIDE) return null;
            var lookup = MethodHandles.publicLookup();
            var tryOf = lookup.findStatic(writer, "tryOf", MethodType.methodType(writer, VertexConsumer.class));
            var push = lookup.findVirtual(writer, "push",
                    MethodType.methodType(void.class, MemoryStack.class, long.class, int.class, format));
            return new Api(tryOf.asType(tryOf.type().changeReturnType(Object.class)),
                    MethodHandles.insertArguments(push, 4, model).asType(
                            MethodType.methodType(void.class, Object.class, MemoryStack.class, long.class, int.class)));
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            return null;
        }
    }

    static boolean draw(VertexConsumer out, GeoQuad[] faces, int overlay, int light) {
        if (API == null) return false;
        var stack = MemoryStack.stackGet();
        if (stack.getPointer() < 2 * BATCH_BYTES) return false;
        try {
            Object writer = (Object) API.writer.invokeExact(out);
            if (writer == null) return false;
            // One bounded staging buffer for the whole layer, including large pack replacements.
            try (var frame = stack.push()) {
                ByteBuffer data = frame.malloc(BATCH_BYTES);
                long address = MemoryUtil.memAddress(data);
                int scratch = frame.getPointer();
                for (int start = 0; start < faces.length; start += BATCH_QUADS) {
                    int end = Math.min(start + BATCH_QUADS, faces.length);
                    data.clear();
                    for (int i = start; i < end; i++) {
                        GeoQuad face = faces[i];
                        Vector3f n = face.normal();
                        int normal = pack(n.x) | pack(n.y) << 8 | pack(n.z) << 16;
                        for (GeoVertex vertex : face.vertices()) {
                            Vector3f p = vertex.position();
                            data.putFloat(p.x).putFloat(p.y).putFloat(p.z).putInt(-1)
                                    .putFloat(vertex.texU()).putFloat(vertex.texV())
                                    .putInt(overlay).putInt(light).putInt(normal);
                        }
                    }
                    API.push.invokeExact(writer, frame, address, (end - start) * 4);
                    frame.setPointer(scratch);
                }
            }
            return true;
        } catch (RuntimeException | Error cause) {
            throw cause;
        } catch (Throwable cause) {
            // Never submit a second copy if the writer already consumed part of this mesh.
            throw new IllegalStateException("Sodium model buffer submission failed", cause);
        }
    }

    private static int pack(float n) {
        return (int) (MathHelper.clamp(n, -1f, 1f) * 127) & 255;
    }
}
