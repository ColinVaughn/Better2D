package org.texboobcat.better2d.mixin;

import com.mojang.blaze3d.vertex.MeshData;
import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.better2d.render.CapturedItems;
import org.texboobcat.better2d.render.HeldQuads;

@Mixin(RenderType.class)
abstract class RenderTypeMixin {
    @Inject(method = "draw", at = @At("HEAD"), cancellable = true)
    private void better2d$draw(MeshData mesh, CallbackInfo ci) {
        if (CapturedItems.interceptDraw((RenderType) (Object) this, mesh) || HeldQuads.onDraw((RenderType) (Object) this, mesh)) ci.cancel();
    }
}
