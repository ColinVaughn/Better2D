package org.texboobcat.better2d.mixin;

import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.better2d.render.ItemBatcher;

/**
 * Draws items where Iris draws its buffered entities: it hooks the same two spots with priority 999 and runs the
 * pack's deferred passes between them, so this has to be applied before Iris's main hooks (priority 1000) as well.
 */
@Mixin(value = LevelRenderer.class, priority = 998)
abstract class LevelRendererPackMixin {
    @Inject(method = "renderLevel", at = @At(value = "CONSTANT", args = "stringValue=translucent"))
    private void better2d$beforeDeferred(CallbackInfo ci) {
        ItemBatcher.flushBeforeDeferred();
    }

    @Inject(method = "renderLevel", at = @At(value = "CONSTANT", args = "stringValue=translucent", shift = At.Shift.AFTER))
    private void better2d$afterDeferred(CallbackInfo ci) {
        ItemBatcher.flushAfterDeferred();
    }
}
