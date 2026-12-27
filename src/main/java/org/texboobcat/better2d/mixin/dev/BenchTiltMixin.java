package org.texboobcat.better2d.mixin.dev;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.ItemEntityRenderer;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemDisplayContext;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ItemEntityRenderer.class, priority = 900)
abstract class BenchTiltMixin {
    @Shadow
    @Final
    private ItemRenderer itemRenderer;

    @Inject(
        method = "render(Lnet/minecraft/world/entity/item/ItemEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
        at = @At("HEAD"), cancellable = true
    )
    private void better2d$physics(ItemEntity entity, float yaw, float partialTick, PoseStack pose, MultiBufferSource buffers, int light, CallbackInfo ci) {
        int id = entity.getId();
        pose.pushPose();
        pose.translate(0F, 0.2F, 0F);
        pose.mulPose(Axis.YP.rotation(entity.getSpin(partialTick)));
        if (Boolean.getBoolean("better2d.bench.squash")) pose.scale(1F, 1.2F + 0.5F * net.minecraft.util.Mth.sin(net.minecraft.Util.getMillis() / 200F + id), 1F);
        else if (Boolean.getBoolean("better2d.bench.tumble")) pose.mulPose(Axis.XP.rotation(net.minecraft.Util.getMillis() / 300F + id));
        else switch (id % 4) {
            case 0 -> pose.mulPose(Axis.XP.rotationDegrees(90F));
            case 1 -> pose.scale(1.6F, 1.6F, 1.6F);
            case 2 -> pose.mulPose(Axis.ZP.rotationDegrees(id % 8 == 2 ? 90F : id * 37 % 90));
            default -> pose.scale(1.5F, 0.6F, 1F);
        }
        if (Boolean.getBoolean("better2d.bench.normals") && id % 2 == 0) pose.last().normal().identity();
        var model = this.itemRenderer.getModel(entity.getItem(), entity.level(), null, id);
        this.itemRenderer.render(entity.getItem(), id % 5 == 0 ? ItemDisplayContext.FIXED : ItemDisplayContext.GROUND, id % 7 == 0, pose, buffers, light, id % 6 == 0 ? OverlayTexture.pack(0.5F, id % 12 == 0) : OverlayTexture.NO_OVERLAY, model);
        pose.popPose();
        ci.cancel();
    }
}
