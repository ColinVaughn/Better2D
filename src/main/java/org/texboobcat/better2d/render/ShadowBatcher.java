package org.texboobcat.better2d.render;

import java.util.Arrays;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Same math as EntityRenderDispatcher.renderShadow. Finding the blocks below an item is the slow part, so a resting
 * item keeps the result for a tick; only the distance fade is per frame.
 */
final class ShadowBatcher {
    /** x0, x1, z0, z1, plane y (relative to the entity), entity height above the block position, brightness. */
    static final int QUAD_FLOATS = 7;
    /** x0, x1, z0, z1 relative to the entity; entity offset xyz; alpha; radius. */
    static final int INSTANCE_FLOATS = 9;

    static float[] instances = new float[INSTANCE_FLOATS * 256];
    static int count;

    private static final BlockPos.MutableBlockPos POS = new BlockPos.MutableBlockPos();
    private static final BlockPos.MutableBlockPos BELOW = new BlockPos.MutableBlockPos();

    private ShadowBatcher() {
    }

    static void add(ItemState state, ItemEntity entity, float poseX, float poseY, float poseZ, float strength, float partialTick, LevelReader level, float radius, long epoch) {
        double x = Mth.lerp((double) partialTick, entity.xOld, entity.getX());
        double y = Mth.lerp((double) partialTick, entity.yOld, entity.getY());
        double z = Mth.lerp((double) partialTick, entity.zOld, entity.getZ());
        if (state.shadowEpoch != epoch || state.shadowX != x || state.shadowY != y || state.shadowZ != z || state.shadowRadius != radius) {
            state.shadowEpoch = epoch;
            state.shadowX = x;
            state.shadowY = y;
            state.shadowZ = z;
            state.shadowRadius = radius;
            findQuads(state, x, y, z, level, radius);
        }

        // Vanilla only looks this far down; the cache covers the largest value it can take
        double reach = y - Mth.floor(y - (double) Math.min(strength / 0.5F, radius));
        float[] quads = state.shadow;
        for (int q = 0, end = state.shadowQuads * QUAD_FLOATS; q < end; q += QUAD_FLOATS) {
            float height = quads[q + 5];
            float alpha = (strength - height * 0.5F) * 0.5F * quads[q + 6];
            if (alpha < 0F || height > reach + 1.0E-4) continue;
            int o = count++ * INSTANCE_FLOATS;
            if (o == instances.length) instances = Arrays.copyOf(instances, o * 2);
            instances[o] = quads[q];
            instances[o + 1] = quads[q + 1];
            instances[o + 2] = quads[q + 2];
            instances[o + 3] = quads[q + 3];
            instances[o + 4] = poseX;
            instances[o + 5] = poseY + quads[q + 4];
            instances[o + 6] = poseZ;
            instances[o + 7] = Mth.floor(Math.min(alpha, 1F) * 255F) / 255F;
            instances[o + 8] = radius;
        }
    }

    private static void findQuads(ItemState state, double x, double y, double z, LevelReader level, float radius) {
        int minX = Mth.floor(x - radius), maxX = Mth.floor(x + radius);
        int minY = Mth.floor(y - radius), maxY = Mth.floor(y);
        int minZ = Mth.floor(z - radius), maxZ = Mth.floor(z + radius);
        state.shadowQuads = 0;
        for (int bz = minZ; bz <= maxZ; bz++) {
            for (int bx = minX; bx <= maxX; bx++) {
                ChunkAccess chunk = level.getChunk(POS.set(bx, 0, bz));
                for (int by = minY; by <= maxY; by++) {
                    POS.setY(by);
                    BELOW.set(bx, by - 1, bz);
                    BlockState block = chunk.getBlockState(BELOW);
                    if (block.getRenderShape() == RenderShape.INVISIBLE || !block.isCollisionShapeFullBlock(chunk, BELOW)) continue;
                    int light = level.getMaxLocalRawBrightness(POS);
                    if (light <= 3) continue;
                    VoxelShape shape = block.getShape(chunk, BELOW);
                    if (shape.isEmpty()) continue;
                    AABB box = shape.bounds();
                    int q = state.shadowQuads++ * QUAD_FLOATS;
                    if (q == state.shadow.length) state.shadow = Arrays.copyOf(state.shadow, q * 2);
                    float[] quads = state.shadow;
                    quads[q] = (float) (bx + box.minX - x);
                    quads[q + 1] = (float) (bx + box.maxX - x);
                    quads[q + 2] = (float) (bz + box.minZ - z);
                    quads[q + 3] = (float) (bz + box.maxZ - z);
                    quads[q + 4] = (float) (by + box.minY - y);
                    quads[q + 5] = (float) (y - by);
                    quads[q + 6] = LightTexture.getBrightness(level.dimensionType(), light);
                }
            }
        }
    }
}
