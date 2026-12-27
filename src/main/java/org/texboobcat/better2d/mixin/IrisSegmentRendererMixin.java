package org.texboobcat.better2d.mixin;

import net.irisshaders.batchedentityrendering.impl.BufferSegment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.better2d.render.HeldQuads;

/** {@link RenderTypeMixin} for the Iris versions that do not draw through the render type. */
@Pseudo
@Mixin(targets = "net.irisshaders.batchedentityrendering.impl.BufferSegmentRenderer", remap = false)
abstract class IrisSegmentRendererMixin {
    @Inject(method = "drawInner", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void better2d$draw(BufferSegment segment, CallbackInfo ci) {
        if (segment.meshData() != null && HeldQuads.onDraw(segment.type(), segment.meshData())) ci.cancel();
    }
}
