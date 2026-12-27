package org.texboobcat.better2d.compat;

import net.irisshaders.iris.Iris;
import net.irisshaders.iris.layer.BufferSourceWrapper;
import net.irisshaders.iris.layer.GbufferPrograms;
import net.irisshaders.iris.shaderpack.materialmap.NamespacedId;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.vertices.ImmediateState;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SolidBucketItem;
import org.texboobcat.better2d.Better2D;

/** Links directly against Iris, so only touch this class while {@link Compat#shaderPackActive()} is true. */
public final class IrisCompat {
    private static final NamespacedId ENTITY_SHADOW = new NamespacedId("minecraft", "entity_shadow");

    private IrisCompat() {
    }

    /** Calls every Iris method used below once, so an incompatible version fails here and not in the middle of a frame. */
    public static boolean works() {
        try {
            unwrap(null);
            itemIds(Items.STONE);
            itemIds(Items.STICK);
            entityShadowId();
            entityShadowsDisabled();
            separateEntityDraws();
            usesTessellation();
            beginEntities();
            endEntities();
            return true;
        } catch (LinkageError e) {
            Better2D.LOG.warn("This Iris version is not supported; dropped items will not be batched while a shader pack is on", e);
            return false;
        }
    }

    /** Iris wraps the buffers of every entity it draws; this returns the ones the level renderer passed in. */
    public static MultiBufferSource unwrap(MultiBufferSource buffers) {
        while (buffers instanceof BufferSourceWrapper wrapper) buffers = wrapper.getOriginal();
        return buffers;
    }

    public static int entityId() {
        return CapturedRenderingState.INSTANCE.getCurrentRenderedEntity();
    }

    /** Block entity id (low half) and item id (high half), as Iris's own ItemRenderer hook sets them. */
    public static int itemIds(Item item) {
        WorldRenderingSettings settings = WorldRenderingSettings.INSTANCE;
        int blockEntity = CapturedRenderingState.INSTANCE.getCurrentRenderedBlockEntity();
        if (settings.getItemIds() == null) return pack(blockEntity, CapturedRenderingState.INSTANCE.getCurrentRenderedItem());
        if (item instanceof BlockItem block && !(item instanceof SolidBucketItem)) {
            if (settings.getBlockStateIds() == null) return pack(blockEntity, CapturedRenderingState.INSTANCE.getCurrentRenderedItem());
            return pack(1, settings.getBlockStateIds().getOrDefault(block.getBlock().defaultBlockState(), 0));
        }
        var key = BuiltInRegistries.ITEM.getKey(item);
        return pack(blockEntity, settings.getItemIds().applyAsInt(new NamespacedId(key.getNamespace(), key.getPath())));
    }

    private static int pack(int blockEntity, int item) {
        return blockEntity & 0xFFFF | item << 16;
    }

    public static int entityShadowId() {
        var ids = WorldRenderingSettings.INSTANCE.getEntityIds();
        return ids == null ? entityId() : ids.getInt(ENTITY_SHADOW);
    }

    public static boolean entityShadowsDisabled() {
        var pipeline = Iris.getPipelineManager().getPipelineNullable();
        return pipeline != null && pipeline.shouldDisableVanillaEntityShadows();
    }

    public static boolean separateEntityDraws() {
        return WorldRenderingSettings.INSTANCE.shouldSeparateEntityDraws();
    }

    /** Only valid between a program's apply and clear. */
    public static boolean usesTessellation() {
        return ImmediateState.usingTessellation;
    }

    public static void beginEntities() {
        GbufferPrograms.beginEntities();
    }

    public static void endEntities() {
        GbufferPrograms.endEntities();
    }
}
