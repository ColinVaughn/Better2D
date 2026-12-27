package org.texboobcat.better2d.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.better2d.render.ItemBatcher;

/** If a future Iris moves this target, items still cast shadows through the vanilla path. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.shadows.ShadowRenderer", remap = false)
abstract class IrisShadowRendererMixin {
    @Inject(method = "renderEntities", at = @At("HEAD"), require = 0, remap = false)
    private void better2d$begin(CallbackInfoReturnable<Integer> cir, @Local(argsOnly = true) MultiBufferSource.BufferSource buffers, @Local(argsOnly = true) PoseStack modelView) {
        ItemBatcher.beginShadowMap(buffers, modelView.last().pose());
    }

    @Inject(method = "renderEntities", at = @At("RETURN"), require = 0, remap = false)
    private void better2d$flush(CallbackInfoReturnable<Integer> cir) {
        ItemBatcher.flushShadowMap();
    }
}
