package org.texboobcat.better2d.compat;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.texboobcat.better2d.Better2D;

public final class Compat {
    private static MethodHandle shaderPackInUse;
    private static MethodHandle markSpriteActive;

    static {
        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
        try {
            Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            Object instance = lookup.findStatic(api, "getInstance", MethodType.methodType(api)).invoke();
            shaderPackInUse = lookup.findVirtual(api, "isShaderPackInUse", MethodType.methodType(boolean.class)).bindTo(instance)
                .asType(MethodType.methodType(boolean.class));
        } catch (ClassNotFoundException ignored) {
            // Iris is not installed
        } catch (Throwable t) {
            Better2D.LOG.warn("Could not hook into Iris", t);
        }
        try {
            Class<?> util = Class.forName("net.caffeinemc.mods.sodium.api.texture.SpriteUtil");
            Object instance = util.getField("INSTANCE").get(null);
            markSpriteActive = lookup.findVirtual(util, "markSpriteActive", MethodType.methodType(void.class, TextureAtlasSprite.class)).bindTo(instance);
        } catch (ClassNotFoundException ignored) {
            // Sodium is not installed
        } catch (Throwable t) {
            Better2D.LOG.warn("Could not hook into Sodium; animated item textures may pause", t);
        }
    }

    private Compat() {
    }

    public static boolean irisInstalled() {
        return shaderPackInUse != null;
    }

    public static boolean shaderPackActive() {
        if (shaderPackInUse == null) return false;
        try {
            return (boolean) shaderPackInUse.invokeExact();
        } catch (Throwable t) {
            return true;
        }
    }

    /** Sodium only animates textures it has seen drawn. */
    public static void markSpriteActive(TextureAtlasSprite sprite) {
        if (markSpriteActive == null) return;
        try {
            markSpriteActive.invokeExact(sprite);
        } catch (Throwable t) {
            markSpriteActive = null;
        }
    }
}
