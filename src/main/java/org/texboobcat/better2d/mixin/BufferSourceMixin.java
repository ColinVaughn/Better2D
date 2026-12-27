package org.texboobcat.better2d.mixin;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.better2d.render.CapturedItems;

/** Keeps the renderer of an item being recorded away from geometry that other entities have queued here. */
@Mixin(MultiBufferSource.BufferSource.class)
abstract class BufferSourceMixin {
    @Inject(method = "getBuffer", at = @At("HEAD"), cancellable = true)
    private void better2d$getBuffer(RenderType type, CallbackInfoReturnable<VertexConsumer> cir) {
        if (CapturedItems.isRecording()) cir.setReturnValue(CapturedItems.sharedBuffers().getBuffer(type));
    }

    @Inject(method = {"endLastBatch", "endBatch()V"}, at = @At("HEAD"), cancellable = true)
    private void better2d$end(CallbackInfo ci) {
        if (!CapturedItems.isRecording()) return;
        CapturedItems.flush(null);
        ci.cancel();
    }

    @Inject(method = "endBatch(Lnet/minecraft/client/renderer/RenderType;)V", at = @At("HEAD"), cancellable = true)
    private void better2d$end(RenderType type, CallbackInfo ci) {
        if (!CapturedItems.isRecording()) return;
        CapturedItems.flush(type);
        ci.cancel();
    }
}
