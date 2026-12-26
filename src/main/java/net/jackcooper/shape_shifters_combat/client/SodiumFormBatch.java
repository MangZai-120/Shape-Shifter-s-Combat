package net.jackcooper.shape_shifters_combat.client;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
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
    private static final int QUAD_BYTES = 4 * STRIDE;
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
        if (faces.length == 0) return true;
        if (API == null) return false;
        var stack = MemoryStack.stackGet();
        // Leave two thirds of the remaining stack to the writer and Iris's expanded format.
        int batch = Math.min(Math.min(128, faces.length), stack.getPointer() / (3 * QUAD_BYTES));
        if (batch < Math.min(64, faces.length)) return false;
        try {
            Object writer = (Object) API.writer.invokeExact(out);
            if (writer == null) return false;
            // One bounded staging buffer for the whole layer, including large pack replacements.
            try (var frame = stack.push()) {
                long address = frame.nmalloc(4, batch * QUAD_BYTES);
                int scratch = frame.getPointer();
                for (int start = 0; start < faces.length; start += batch) {
                    int end = Math.min(start + batch, faces.length);
                    long cursor = address;
                    for (int i = start; i < end; i++) {
                        GeoQuad face = faces[i];
                        Vector3f n = face.normal();
                        int normal = pack(n.x) | pack(n.y) << 8 | pack(n.z) << 16;
                        // FormMesh validates quads. Always write exactly four ModelVertex records.
                        GeoVertex[] vertices = face.vertices();
                        for (int j = 0; j < 4; j++) {
                            GeoVertex vertex = vertices[j];
                            Vector3f p = vertex.position();
                            MemoryUtil.memPutFloat(cursor, p.x);
                            MemoryUtil.memPutFloat(cursor + 4, p.y);
                            MemoryUtil.memPutFloat(cursor + 8, p.z);
                            MemoryUtil.memPutInt(cursor + 12, -1);
                            MemoryUtil.memPutFloat(cursor + 16, vertex.texU());
                            MemoryUtil.memPutFloat(cursor + 20, vertex.texV());
                            MemoryUtil.memPutInt(cursor + 24, overlay);
                            MemoryUtil.memPutInt(cursor + 28, light);
                            MemoryUtil.memPutInt(cursor + 32, normal);
                            cursor += STRIDE;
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
