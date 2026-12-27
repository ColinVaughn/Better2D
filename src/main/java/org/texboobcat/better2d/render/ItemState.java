package org.texboobcat.better2d.render;

import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.item.ItemStack;

/**
 * Per dropped item cache, refreshed at most once per 50 ms because vanilla's inputs only change per tick. Per-frame
 * values are computed in {@link ItemBatcher}.
 */
public final class ItemState {
    long epoch = Long.MIN_VALUE;
    int generation;
    ItemStack stack;
    ItemMesh mesh;
    CapturedItems.Recording recording;
    /** What the recording was looked up for. A new lookup compares every component, so it is avoided. */
    BakedModel recordedModel;
    ItemStack recordedStack;
    int recordedCount;
    int recordedGeneration;
    CapturedItems.Recording lastRecording;
    long lookUpAt;
    boolean still;
    Placement placement;
    BakedModel placedModel;
    ItemStack placedStack;
    int placedCount;
    int placedGeneration;
    long placedUntil;
    CapturedItems.Recording placed;
    boolean turnless;
    Placement resting;
    long restingSince;
    boolean batched;
    boolean seen;
    BakedModel model;
    boolean foil;
    boolean gui3d;
    boolean bob;
    boolean spread;
    float baseY;
    float step;
    int copies;
    long seed;
    int color0;
    int color1;
    int ids;

    long lightEpoch = Long.MIN_VALUE;
    int light;

    long shadowEpoch = Long.MIN_VALUE;
    double shadowX, shadowY, shadowZ;
    float shadowRadius;
    int shadowQuads;
    float[] shadow = new float[ShadowBatcher.QUAD_FLOATS];

    public interface Holder {
        ItemState better2d$state();
    }
}
