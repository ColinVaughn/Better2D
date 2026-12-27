package org.texboobcat.better2d.mixin;

import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.better2d.render.ItemBatcher;

@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin {
    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void better2d$enter(CallbackInfo ci) {
        ItemBatcher.enterLevel();
    }

    @Inject(method = "renderLevel", at = @At("RETURN"))
    private void better2d$leave(CallbackInfo ci) {
        ItemBatcher.leaveLevel();
    }

    @Inject(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientLevel;entitiesForRendering()Ljava/lang/Iterable;"))
    private void better2d$begin(CallbackInfo ci) {
        ItemBatcher.begin();
    }

    @Inject(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/OutlineBufferSource;endOutlineBatch()V"))
    private void better2d$outlines(CallbackInfo ci) {
        ItemBatcher.flushOutlines();
    }

    /** Right before vanilla flushes the items of all other entities. */
    @Inject(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/Sheets;translucentCullBlockSheet()Lnet/minecraft/client/renderer/RenderType;"))
    private void better2d$flush(CallbackInfo ci) {
        ItemBatcher.flush();
    }

    /** Right after that flush, so our glass does not hide those items. */
    @Inject(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/Sheets;bannerSheet()Lnet/minecraft/client/renderer/RenderType;"))
    private void better2d$flushSeeThrough(CallbackInfo ci) {
        ItemBatcher.flushSeeThrough();
    }
}
