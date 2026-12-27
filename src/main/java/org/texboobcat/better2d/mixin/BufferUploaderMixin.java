package org.texboobcat.better2d.mixin;

import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.MeshData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.better2d.render.CapturedItems;

@Mixin(BufferUploader.class)
abstract class BufferUploaderMixin {
    @Inject(method = "drawWithShader", at = @At("HEAD"), cancellable = true)
    private static void better2d$record(MeshData mesh, CallbackInfo ci) {
        if (CapturedItems.interceptDraw(mesh)) ci.cancel();
    }
}
