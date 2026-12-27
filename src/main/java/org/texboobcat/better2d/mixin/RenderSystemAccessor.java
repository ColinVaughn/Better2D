package org.texboobcat.better2d.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = RenderSystem.class, remap = false)
public interface RenderSystemAccessor {
    @Accessor("shaderLightDirections")
    static Vector3f[] better2d$lightDirections() {
        throw new AssertionError();
    }

    @Accessor("modelViewStack")
    static Matrix4fStack better2d$viewStack() {
        throw new AssertionError();
    }

    @Mutable
    @Accessor("modelViewStack")
    static void better2d$setViewStack(Matrix4fStack stack) {
        throw new AssertionError();
    }

    @Accessor("modelViewMatrix")
    static void better2d$setView(Matrix4f view) {
        throw new AssertionError();
    }
}
