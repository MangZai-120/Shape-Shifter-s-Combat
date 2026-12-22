package net.jackcooper.shape_shifters_combat.client;

import java.lang.reflect.Method;
import java.util.Optional;
import net.fabricmc.loader.api.FabricLoader;

/** Respect Iris's entity-shadow switch even though the board is drawn with the solid terrain. */
final class BoardShaders {
    private static final Iris IRIS = findIris();
    private static boolean unavailable;

    private BoardShaders() {}

    private static Iris findIris() {
        if (!FabricLoader.getInstance().isModLoaded("iris")) return null;
        try {
            Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            Class<?> iris = Class.forName("net.irisshaders.iris.Iris");
            return new Iris(api.getMethod("getInstance").invoke(null), api.getMethod("isRenderingShadowPass"),
                    api.getMethod("isShaderPackInUse"), iris.getMethod("getCurrentPack"), iris.getMethod("getCurrentDimension"));
        } catch (ReflectiveOperationException | LinkageError unsupported) {
            return null;
        }
    }

    static boolean cameraPass() {
        if (IRIS == null || unavailable) return false;
        try {
            return !((boolean) IRIS.shadow.invoke(IRIS.api));
        } catch (ReflectiveOperationException | LinkageError unsupported) {
            unavailable = true;
            return false;
        }
    }

    static void reset() {
        if (IRIS != null) IRIS.pack = null;
    }

    static boolean drawUnits() {
        if (IRIS == null || unavailable) return true;
        try {
            return !((boolean) IRIS.shadow.invoke(IRIS.api)) || IRIS.entityShadows();
        } catch (ReflectiveOperationException | LinkageError unsupported) {
            // Internal pack directives differ across Iris versions. Default to full rendering.
            unavailable = true;
            return true;
        }
    }

    static boolean shadersEnabled() {
        if (IRIS == null) return false;
        try {
            return (boolean) IRIS.enabled.invoke(IRIS.api);
        } catch (ReflectiveOperationException | LinkageError unsupported) {
            return false;
        }
    }

    private static final class Iris {
        final Object api;
        final Method shadow, enabled, currentPack, currentDimension;
        private Object pack, dimension;
        private boolean renderEntities;

        Iris(Object api, Method shadow, Method enabled, Method currentPack, Method currentDimension) {
            this.api = api;
            this.shadow = shadow;
            this.enabled = enabled;
            this.currentPack = currentPack;
            this.currentDimension = currentDimension;
        }

        boolean entityShadows() throws ReflectiveOperationException {
            Object active = ((Optional<?>) currentPack.invoke(null)).orElse(null);
            if (active == null) return true;
            Object world = currentDimension.invoke(null);
            if (world == null) return true;
            if (active != pack || !world.equals(dimension)) {
                Object programs = active.getClass().getMethod("getProgramSet", world.getClass()).invoke(active, world);
                Object directives = programs.getClass().getMethod("getPackDirectives").invoke(programs);
                Object shadows = directives.getClass().getMethod("getShadowDirectives").invoke(directives);
                renderEntities = (boolean) shadows.getClass().getMethod("shouldRenderEntities").invoke(shadows);
                pack = active;
                dimension = world;
            }
            return renderEntities;
        }
    }
}
