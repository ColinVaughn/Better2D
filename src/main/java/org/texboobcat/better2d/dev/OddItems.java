package org.texboobcat.better2d.dev;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.function.BiConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.joml.Vector3f;
import org.texboobcat.better2d.mixin.ItemRendererAccessor;

/** Item renderers that imitate what other mods do; enabled with {@code -Dbetter2d.bench.odd=true}. */
public final class OddItems {
    private static final boolean ENABLED = Boolean.getBoolean("better2d.bench.odd");
    private static final ResourceLocation TEXTURE = ResourceLocation.withDefaultNamespace("textures/block/furnace_front.png");
    private static final float[][] FACES = {
        {0, 0, 0, 0, 1, 0, 1, 1, 0, 1, 0, 0, 0, 0, -1}, {1, 0, 1, 1, 1, 1, 0, 1, 1, 0, 0, 1, 0, 0, 1},
        {0, 0, 1, 0, 1, 1, 0, 1, 0, 0, 0, 0, -1, 0, 0}, {1, 0, 0, 1, 1, 0, 1, 1, 1, 1, 0, 1, 1, 0, 0},
        {0, 1, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0, 0, 1, 0}, {0, 0, 1, 0, 0, 0, 1, 0, 0, 1, 0, 1, 0, -1, 0}};

    private static final boolean ALL_UPLOADED = Boolean.getBoolean("better2d.bench.uploaded");
    private static VertexBuffer uploaded;

    private static void uploaded(PoseStack.Pose p) {
        RenderType type = RenderType.entityCutout(TEXTURE);
        if (uploaded == null) {
            BufferBuilder builder = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, type.format());
            for (int i = 0; i < (ALL_UPLOADED ? Integer.getInteger("better2d.bench.uploadedCubes", 350) : 1); i++) cube(new PoseStack().last(), builder, 0xF000F0, OverlayTexture.NO_OVERLAY, 0xFF60FF60, 0.8F - i * 0.002F);
            uploaded = new VertexBuffer(VertexBuffer.Usage.STATIC);
            uploaded.bind();
            uploaded.upload(builder.buildOrThrow());
        }
        type.setupRenderState();
        uploaded.bind();
        uploaded.drawWithShader(new org.joml.Matrix4f(RenderSystem.getModelViewMatrix()).mul(p.pose()), RenderSystem.getProjectionMatrix(), RenderSystem.getShader());
        VertexBuffer.unbind();
        type.clearRenderState();
    }

    private OddItems() {
    }

    public static boolean render(ItemStack stack, PoseStack pose, MultiBufferSource buffers, int light) {
        if (!ENABLED) return false;
        PoseStack.Pose p = pose.last();
        if (ALL_UPLOADED) {
            uploaded(p);
        } else if (stack.is(Items.CHEST)) {
            cube(p, buffers.getBuffer(RenderType.entityCutout(TEXTURE)), LightTexture.FULL_BRIGHT, OverlayTexture.pack(0F, true), -1, 1F);
            cube(p, buffers.getBuffer(RenderType.entitySolid(TEXTURE)), light, OverlayTexture.NO_OVERLAY, -1, 0.5F);
        } else if (stack.is(Items.ENDER_CHEST)) { // computes with the light value
            int block = LightTexture.block(light);
            cube(p, buffers.getBuffer(RenderType.entityCutout(TEXTURE)), LightTexture.pack(15, 15 - block), OverlayTexture.NO_OVERLAY, 0xFF000000 | block * 17 << 16 | 0x40FF, 1F);
        } else if (stack.is(Items.TRAPPED_CHEST)) {
            cube(p, buffers.getBuffer(RenderType.endPortal()), light, OverlayTexture.NO_OVERLAY, -1, 1F);
        } else if (stack.is(Items.CONDUIT)) {
            VertexConsumer lines = buffers.getBuffer(RenderType.lines());
            edges((from, to) -> {
                Vector3f d = to.sub(from, new Vector3f());
                lines.addVertex(p, from).setColor(0xFFFF2020).setNormal(p, d.x, d.y, d.z);
                lines.addVertex(p, to).setColor(0xFF2020FF).setNormal(p, d.x, d.y, d.z);
            });
        } else if (stack.is(Items.CREEPER_HEAD)) {
            for (int i = 0; i < 3; i++) {
                VertexConsumer strip = buffers.getBuffer(RenderType.lineStrip());
                for (int v = 0; v <= 4; v++) {
                    float x = v == 1 || v == 2 ? 1 : 0, z = v == 2 || v == 3 ? 1 : 0;
                    strip.addVertex(p, x, i * 0.4F, z).setColor(0xFF20FF20).setNormal(p, v % 2 == 0 ? 1 : 0, 0, v % 2);
                }
            }
        } else if (stack.is(Items.DECORATED_POT)) {
            for (int i = 0; i < 2; i++) {
                VertexConsumer strip = buffers.getBuffer(RenderType.debugFilledBox());
                for (int v = 0; v < 8; v++) strip.addVertex(p, v / 2 / 4F + i * 0.1F, v % 2, i * 0.5F).setColor(v * 30, 100, 255 - v * 30, 255);
            }
        } else if (stack.is(Items.WITHER_SKELETON_SKULL)) {
            pose.pushPose();
            pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(Minecraft.getInstance().level.getGameTime() * 5F));
            cube(pose.last(), buffers.getBuffer(RenderType.entityTranslucent(TEXTURE)), light, OverlayTexture.NO_OVERLAY, 0x80FFFFFF, 0.6F);
            pose.popPose();
        } else if (stack.is(Items.DRAGON_HEAD)) {
            cube(p, Minecraft.getInstance().renderBuffers().bufferSource().getBuffer(RenderType.entityCutout(TEXTURE)), light, OverlayTexture.NO_OVERLAY, 0xFFFF80FF, 0.7F);
        } else if (stack.is(Items.SHIELD)) {
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            RenderSystem.enableDepthTest();
            BufferBuilder builder = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            for (float[] face : FACES) for (int v = 0; v < 12; v += 3) builder.addVertex(p, face[v], face[v + 1], face[v + 2]).setColor(v * 20, 255, 0, 255);
            BufferUploader.drawWithShader(builder.buildOrThrow());
        } else if (stack.is(Items.PLAYER_HEAD) || stack.is(Items.ZOMBIE_HEAD)) { // culls back faces itself; the player head skips that in screens
            if (stack.is(Items.PLAYER_HEAD) && RenderSystem.getModelViewMatrix().m32() != 0F) cube(p, buffers.getBuffer(RenderType.entityCutout(TEXTURE)), light, OverlayTexture.NO_OVERLAY, 0xFF80FFFF, 0.8F);
            else culledCube(p, buffers.getBuffer(RenderType.entityCutout(TEXTURE)), light, stack.is(Items.PLAYER_HEAD) ? 0xFF80FFFF : 0xFF80FF80, 0.8F);
        } else if (stack.is(Items.PIGLIN_HEAD)) { // billboard
            pose.pushPose();
            pose.last().pose().set3x3(new org.joml.Matrix4f().rotation(Minecraft.getInstance().gameRenderer.getMainCamera().rotation()));
            pose.last().normal().set(pose.last().pose());
            cube(pose.last(), buffers.getBuffer(RenderType.entityTranslucent(TEXTURE)), light, OverlayTexture.NO_OVERLAY, 0xA0FFFFFF, 0.6F);
            pose.popPose();
        } else if (stack.is(Items.SKELETON_SKULL)) { // moves the view instead of the vertices, then draws immediately
            RenderSystem.getModelViewStack().pushMatrix().mul(p.pose());
            RenderSystem.applyModelViewMatrix();
            BufferBuilder lines = Tesselator.getInstance().begin(VertexFormat.Mode.LINES, DefaultVertexFormat.POSITION_COLOR_NORMAL);
            edges((from, to) -> {
                Vector3f d = to.sub(from, new Vector3f());
                lines.addVertex(from).setColor(0xFFFFFF20).setNormal(d.x, d.y, d.z);
                lines.addVertex(to).setColor(0xFF20FFFF).setNormal(d.x, d.y, d.z);
            });
            RenderType.lines().draw(lines.buildOrThrow());
            RenderSystem.getModelViewStack().popMatrix();
            RenderSystem.applyModelViewMatrix();
        } else if (stack.is(Items.RED_BED)) { // needs the level's buffer class
            cube(p, (buffers instanceof MultiBufferSource.BufferSource level ? level : buffers).getBuffer(RenderType.entityCutout(TEXTURE)), light, OverlayTexture.NO_OVERLAY,
                buffers instanceof MultiBufferSource.BufferSource ? 0xFFFF4040 : 0xFF4040FF, 0.8F);
        } else if (stack.is(Items.PINK_BED)) {
            BufferBuilder builder = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, RenderType.entityCutout(TEXTURE).format());
            cube(p, builder, light, OverlayTexture.NO_OVERLAY, -1, 0.8F);
            RenderSystem.setShaderColor(1F, 0.2F, 0.6F, 1F);
            RenderType.entityCutout(TEXTURE).draw(builder.buildOrThrow());
            RenderSystem.setShaderColor(1F, 1F, 1F, 1F);
        } else if (stack.is(Items.LIME_BED) && buffers instanceof MultiBufferSource.BufferSource level) { // sets shader state around the end of a batch
            cube(p, level.getBuffer(RenderType.entityCutout(TEXTURE)), light, OverlayTexture.NO_OVERLAY, -1, 0.5F);
            RenderSystem.getModelViewStack().pushMatrix().translate(0F, 0.4F, 0F);
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setShaderColor(0.3F, 1F, 0.3F, 1F);
            Minecraft.getInstance().renderBuffers().bufferSource().endBatch(RenderType.entityCutout(TEXTURE));
            RenderSystem.setShaderColor(1F, 1F, 1F, 1F);
            RenderSystem.getModelViewStack().popMatrix();
            RenderSystem.applyModelViewMatrix();
        } else if (stack.is(Items.CYAN_BED)) {
            for (float[] face : FACES) for (int v = 0; v < 12; v += 3) buffers.getBuffer(RenderType.entityCutout(TEXTURE)).addVertex(p, face[v], face[v + 1], face[v + 2])
                .setColor(0xFFFFFFFF).setUv(0F, 0F).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(0F, 1F, 0F);
        } else if (stack.is(Items.GREEN_BED)) {
            uploaded(p);
        } else if (stack.is(Items.ORANGE_BED)) { // throws with the view stack still pushed
            RenderSystem.getModelViewStack().pushMatrix().rotateX(1F);
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setShaderColor(1F, 0F, 0F, 1F);
            RenderSystem.disableCull();
            if (org.texboobcat.better2d.render.CapturedItems.isRecording()) throw new ClassCastException();
            RenderSystem.enableCull();
            RenderSystem.setShaderColor(1F, 1F, 1F, 1F);
            RenderSystem.getModelViewStack().popMatrix();
            RenderSystem.applyModelViewMatrix();
            cube(p, buffers.getBuffer(RenderType.entityCutout(TEXTURE)), light, OverlayTexture.NO_OVERLAY, 0xFFFF4040, 0.8F);
        } else {
            return false;
        }
        return true;
    }

    private static void culledCube(PoseStack.Pose pose, VertexConsumer out, int light, int color, float size) {
        for (float[] face : FACES) {
            Vector3f normal = pose.normal().transform(new Vector3f(face[12], face[13], face[14]));
            if (normal.dot(pose.pose().transformPosition(new Vector3f(face[0], face[1], face[2]).mul(size))) >= 0) continue;
            for (int v = 0; v < 12; v += 3) {
                out.addVertex(pose, face[v] * size, face[v + 1] * size, face[v + 2] * size).setColor(color).setUv(v == 0 || v == 3 ? 0 : 1, v == 0 || v == 9 ? 1 : 0)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, face[12], face[13], face[14]);
            }
        }
    }

    public static BakedModel swap(ItemStack stack, BakedModel model) {
        if (!ENABLED) return model;
        if (stack.is(Items.BLUE_STAINED_GLASS)) return Minecraft.getInstance().getItemRenderer().getItemModelShaper().getItemModel(Items.BOOKSHELF);
        if (stack.is(Items.DIAMOND)) return Minecraft.getInstance().getItemRenderer().getItemModelShaper().getItemModel(Items.EMERALD);
        return model;
    }

    public static void registerColors() {
        if (ENABLED) ((ItemRendererAccessor) Minecraft.getInstance().getItemRenderer()).better2d$itemColors().register((stack, layer) -> 0x00FF80, Items.OAK_LEAVES, Items.GRASS_BLOCK, Items.VINE);
    }

    public static void spawnHolders(ServerLevel level, double floor) {
        if (!ENABLED) return;
        for (int i = 0; i < 40; i++) {
            ArmorStand stand = new ArmorStand(level, 8.5 + (i % 8 - 4) * 1.9, floor - 0.2, 1.3 + i / 8 * 2.1);
            stand.setInvisible(i % 2 == 0);
            stand.setNoGravity(true);
            stand.setItemSlot(EquipmentSlot.HEAD, new ItemStack(i % 3 == 0 ? Items.DIAMOND_SWORD : i % 3 == 1 ? Items.RED_STAINED_GLASS : Items.BOOKSHELF));
            level.addFreshEntity(stand);
        }
    }

    private static void cube(PoseStack.Pose pose, VertexConsumer out, int light, int overlay, int color, float size) {
        for (float[] face : FACES) {
            for (int v = 0; v < 12; v += 3) {
                out.addVertex(pose, face[v] * size, face[v + 1] * size, face[v + 2] * size).setColor(color).setUv(v == 0 || v == 3 ? 0 : 1, v == 0 || v == 9 ? 1 : 0)
                    .setOverlay(overlay).setLight(light).setNormal(pose, face[12], face[13], face[14]);
            }
        }
    }

    private static void edges(BiConsumer<Vector3f, Vector3f> line) {
        for (int a = 0; a < 8; a++) {
            for (int bit = 1; bit < 8; bit <<= 1) {
                if ((a & bit) == 0) line.accept(corner(a), corner(a | bit));
            }
        }
    }

    private static Vector3f corner(int i) {
        return new Vector3f(i & 1, i >> 1 & 1, i >> 2 & 1);
    }
}
