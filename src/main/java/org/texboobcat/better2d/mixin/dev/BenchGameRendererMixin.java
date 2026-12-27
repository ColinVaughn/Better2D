package org.texboobcat.better2d.mixin.dev;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.better2d.dev.Bench;

@Mixin(GameRenderer.class)
abstract class BenchGameRendererMixin {
    @Inject(method = "render", at = @At("HEAD"))
    private void better2d$frameStart(DeltaTracker delta, boolean renderLevel, CallbackInfo ci) {
        Bench.frameStart();
    }

    @Inject(method = "render", at = @At("RETURN"))
    private void better2d$frameEnd(DeltaTracker delta, boolean renderLevel, CallbackInfo ci) {
        Bench.frameEnd();
    }
}
