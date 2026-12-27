package org.texboobcat.better2d.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.LevelReader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.better2d.render.ItemBatcher;

@Mixin(EntityRenderDispatcher.class)
abstract class EntityRenderDispatcherMixin {
    @Shadow
    public abstract <T extends Entity> EntityRenderer<? super T> getRenderer(T entity);

    @Inject(method = "render", at = @At("HEAD"))
    private void better2d$follow(Entity entity, double x, double y, double z, float yaw, float partialTick, PoseStack pose, MultiBufferSource buffers, int light, CallbackInfo ci) {
        if (entity instanceof ItemEntity item) ItemBatcher.follow(item, this.getRenderer(item));
    }

    @Inject(method = "render", at = @At("RETURN"))
    private void better2d$unfollow(CallbackInfo ci) {
        ItemBatcher.unfollow();
    }

    @Inject(method = "getPackedLightCoords", at = @At("HEAD"), cancellable = true)
    private void better2d$light(Entity entity, float partialTick, CallbackInfoReturnable<Integer> cir) {
        if (entity instanceof ItemEntity item) {
            int light = ItemBatcher.light(item, partialTick, this.getRenderer(item));
            if (light != -1) cir.setReturnValue(light);
        }
    }

    @Inject(method = "renderShadow", at = @At("HEAD"), cancellable = true)
    private static void better2d$shadow(PoseStack pose, MultiBufferSource buffers, Entity entity, float strength, float partialTick, LevelReader level, float radius, CallbackInfo ci) {
        if (entity instanceof ItemEntity item && ItemBatcher.addShadow(item, pose, buffers, strength, partialTick, level, radius)) ci.cancel();
    }
}
