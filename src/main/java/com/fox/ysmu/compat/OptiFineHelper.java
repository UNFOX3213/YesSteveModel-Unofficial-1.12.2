package com.fox.ysmu.compat;

import java.lang.reflect.Field;

/**
 * Optional OptiFine interop, resolved through reflection so the mod never hard-depends on OptiFine.
 *
 * <p>When OptiFine is absent, or present but shaders are off, {@link #isShadowPass()} always returns
 * {@code false}, so behaviour is completely unchanged for everyone else.
 */
public final class OptiFineHelper {

    private OptiFineHelper() {}

    private static volatile boolean resolved;
    private static Field shadowPassField;

    /**
     * Whether the shadow map is currently being rendered.
     *
     * <p>OptiFine renders entities a second time in order to fill the shadow map. The mod replaces
     * the vanilla player renderer, so without this check the whole custom render path (including the
     * animation solve, which advances per-render state) runs twice in a single frame. That leaves the
     * skeleton at a pose belonging to some other point in time, which shows up as bones rotating to
     * impossible angles — for example the head sinking into the chest.
     */
    public static boolean isShadowPass() {
        Field field = shadowPassField();
        if (field == null) {
            return false;
        }
        try {
            return field.getBoolean(null);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Field shadowPassField() {
        if (!resolved) {
            resolve();
        }
        return shadowPassField;
    }

    private static synchronized void resolve() {
        if (resolved) {
            return;
        }
        Field found = null;
        try {
            // net.optifine.shaders.Shaders.isShadowPass is a public static boolean in OptiFine.
            Field field = Class.forName("net.optifine.shaders.Shaders")
                    .getField("isShadowPass");
            if (field.getType() == boolean.class) {
                found = field;
            }
        } catch (Throwable ignored) {
            // OptiFine not installed, or a build that does not expose this field.
        }
        shadowPassField = found;
        resolved = true;
    }
}
