package org.texboobcat.better2d.mixin;

import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderBuffers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.better2d.render.CapturedItems;

/** Priority 900 runs this before Iris swaps in its own buffers. */
@Mixin(value = RenderBuffers.class, priority = 900)
abstract class RenderBuffersMixin {
    @Inject(method = "bufferSource", at = @At("HEAD"), cancellable = true)
    private void better2d$bufferSource(CallbackInfoReturnable<MultiBufferSource.BufferSource> cir) {
        if (CapturedItems.isRecording()) cir.setReturnValue(CapturedItems.sharedBuffers());
    }
}
