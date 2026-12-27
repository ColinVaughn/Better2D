package org.texboobcat.better2d.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.better2d.render.ItemBatcher;

/**
 * Catches items whose dropped rendering another mod changes. The low priority puts this ahead of other mods' hooks in
 * the same method, so their changes are part of the recording.
 */
@Mixin(value = ItemRenderer.class, priority = 500)
abstract class ItemRendererMixin {
    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void better2d$copy(ItemStack stack, ItemDisplayContext context, boolean leftHand, PoseStack pose, MultiBufferSource buffers, int light, int overlay, BakedModel model, CallbackInfo ci) {
        if (ItemBatcher.addCopy(stack, context, leftHand, pose, buffers, light, overlay, model, (ItemRenderer) (Object) this)) ci.cancel();
    }
}
