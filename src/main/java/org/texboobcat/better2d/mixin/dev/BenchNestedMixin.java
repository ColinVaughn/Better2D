package org.texboobcat.better2d.mixin.dev;

import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Simulates a portal: draws the whole level again from the middle of its entity loop. */
@Mixin(LevelRenderer.class)
abstract class BenchNestedMixin {
    @Unique
    private Runnable better2d$again;
    @Unique
    private boolean better2d$inside;

    @Shadow
    public abstract void renderLevel(DeltaTracker delta, boolean outline, Camera camera, GameRenderer renderer, LightTexture light, Matrix4f view, Matrix4f projection);

    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void better2d$remember(DeltaTracker delta, boolean outline, Camera camera, GameRenderer renderer, LightTexture light, Matrix4f view, Matrix4f projection, CallbackInfo ci) {
        if (!this.better2d$inside) this.better2d$again = () -> this.renderLevel(delta, outline, camera, renderer, light, view, projection);
    }

    @Inject(method = "renderEntity", at = @At("HEAD"))
    private void better2d$nest(Entity entity, double x, double y, double z, float partialTick, com.mojang.blaze3d.vertex.PoseStack pose, net.minecraft.client.renderer.MultiBufferSource buffers, CallbackInfo ci) {
        if (this.better2d$again == null || this.better2d$inside || !(entity instanceof ArmorStand) || entity.getX() < 8) return;
        Runnable again = this.better2d$again;
        this.better2d$again = null;
        this.better2d$inside = true;
        again.run();
        this.better2d$inside = false;
        Minecraft.getInstance().getMainRenderTarget().bindWrite(false);
    }
}
