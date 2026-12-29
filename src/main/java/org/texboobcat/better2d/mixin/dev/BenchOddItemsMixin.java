package org.texboobcat.better2d.mixin.dev;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.better2d.dev.BillboardItems;
import org.texboobcat.better2d.dev.OddItems;

@Mixin(BlockEntityWithoutLevelRenderer.class)
abstract class BenchOddItemsMixin {
    @Inject(method = "renderByItem", at = @At("HEAD"), cancellable = true)
    private void better2d$odd(ItemStack stack, ItemDisplayContext context, PoseStack pose, MultiBufferSource buffers, int light, int overlay, CallbackInfo ci) {
        if (BillboardItems.render(stack, pose, buffers, light) || OddItems.render(stack, pose, buffers, light)) ci.cancel();
    }
}
