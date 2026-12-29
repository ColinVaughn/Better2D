package org.texboobcat.better2d.dev;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;

public final class BillboardItems {
    static final boolean ENABLED = Boolean.getBoolean("better2d.bench.billboard");
    private static final boolean OPAQUE = Boolean.getBoolean("better2d.bench.opaque");

    private BillboardItems() {
    }

    public static boolean render(ItemStack stack, PoseStack pose, MultiBufferSource buffers, int light) {
        if (!ENABLED) return false;
        int kind = BuiltInRegistries.ITEM.getId(stack.getItem()) % 3;
        boolean upright = kind == 0, seeThrough = kind == 1 && !OPAQUE;
        var camera = Minecraft.getInstance().gameRenderer.getMainCamera();
        pose.pushPose();
        PoseStack.Pose p = pose.last();
        p.pose().set3x3(new Matrix4f().rotation(upright ? Axis.YP.rotationDegrees(180F - camera.getYRot()) : camera.rotation()));
        p.normal().set(p.pose());
        RenderType type = seeThrough ? RenderType.entityTranslucent(OddItems.TEXTURE) : RenderType.entityCutout(OddItems.TEXTURE);
        OddItems.cube(p, buffers.getBuffer(type), light, OverlayTexture.NO_OVERLAY, seeThrough ? 0xA0FFFFFF : -1, 0.4F);
        pose.popPose();
        return true;
    }
}
