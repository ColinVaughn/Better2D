package org.texboobcat.better2d.render;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemDisplayContext;
import org.joml.Vector3f;
import org.texboobcat.better2d.mixin.SpriteContentsAccessor;

/**
 * One item model on the GPU, with its GROUND display transform baked in, plus the instances queued for this frame. Each
 * instance has a position, a rotation around Y, light and up to two tint colors.
 */
public final class ItemMesh {
    /** Position 3f, uv 2f, normal 3b + tint slot 1b, color 4ub. */
    static final int VERTEX_INTS = 7;
    /** In place of a tint slot: the normal does not turn with the item. */
    static final int FIXED_NORMAL = 4;
    /** Position 3f, sin/cos 2 x snorm16, block/sky light 2 x u16, two tints 2 x 4ub, shader pack ids 3 x u16 + padding. */
    static final int INSTANCE_INTS = 9;

    /** Only {@link LayerDraw} reads these: sprite center 2f, tangent 4b, normal of the actual geometry 3b + padding, light and overlay 4ub. */
    static final int EXTRA_INTS = 5;
    /** The fifth: block light, sky light (255: the item's own), overlay u and v. Only recorded items have other values. */
    static final int NOTHING_OWN = 0xFFFF | OverlayTexture.NO_OVERLAY >>> 16 << 24;

    final int generation;
    public final boolean batchable;
    int[] vertices;
    int[] extra;
    final int quads;
    int baseVertex;
    /** Tint indices behind tint slots 1 and 2, or -1. */
    public final int tint0;
    public final int tint1;
    TextureAtlasSprite[] sprites;

    int[] plain = new int[INSTANCE_INTS * 4];
    int plainCount;
    int[] foil = new int[0];
    int foilCount;
    boolean queued;

    final boolean cutout;
    Layer layer;
    boolean simple;
    /** The next part of an item that takes several render types. Only the first part, {@link #item}, keeps instances. */
    ItemMesh next;
    ItemMesh item = this;
    int firstInstance;
    float[] centers;
    boolean animated;
    int[] outlines = new int[0];
    int outlineCount;
    int firstOutline;
    boolean hasOutline = true;
    /** Instances have a full matrix, not just spin, for {@link #plain} and {@link #outlines}. */
    boolean turned;
    static final int TURN_INTS = 9;
    int[] turns = new int[0], outlineTurns = new int[0];
    int firstTurn;

    private ItemMesh(int generation, int[] vertices, int[] extra, boolean cutout, int tint0, int tint1, TextureAtlasSprite[] sprites) {
        this.generation = generation;
        this.batchable = vertices != null;
        this.vertices = vertices;
        this.extra = extra;
        this.cutout = cutout;
        this.quads = vertices == null ? 0 : vertices.length / (VERTEX_INTS * 4);
        this.tint0 = tint0;
        this.tint1 = tint1;
        this.sprites = sprites;
    }

    static final ItemMesh NOTHING = rejected(0);

    static ItemMesh rejected(int generation) {
        return new ItemMesh(generation, null, null, false, -1, -1, new TextureAtlasSprite[0]);
    }

    static ItemMesh recorded(int generation, int[] vertices, int[] own, Layer layer, boolean animated) {
        // Vanilla's shaders do not use the rest, and animated meshes are rebuilt every pass
        int[] extra = animated && !LayerDraw.pack ? new int[vertices.length / VERTEX_INTS * EXTRA_INTS] : extra(vertices);
        for (int i = 0; i < own.length; i++) extra[i * EXTRA_INTS + 4] = own[i];
        ItemMesh mesh = new ItemMesh(generation, vertices, extra, false, -1, -1, new TextureAtlasSprite[0]);
        mesh.layer = layer;
        mesh.animated = animated;
        if (layer.sorted) mesh.centers = centers(vertices);
        return mesh;
    }

    static ItemMesh build(BakedModel model, int generation) {
        ItemMesh rejected = rejected(generation);
        RandomSource random = RandomSource.create();
        // Same order as ItemRenderer.renderModelLists: coplanar layers depend on it
        List<BakedQuad> quads = new ArrayList<>();
        for (Direction direction : Direction.values()) {
            random.setSeed(42L);
            quads.addAll(model.getQuads(null, direction, random));
        }
        random.setSeed(42L);
        quads.addAll(model.getQuads(null, null, random));
        if (quads.isEmpty() || quads.size() > 0xFFFF / 4) return rejected;

        PoseStack stack = new PoseStack();
        model.getTransforms().getTransform(ItemDisplayContext.GROUND).apply(false, stack);
        stack.translate(-0.5F, -0.5F, -0.5F);
        PoseStack.Pose pose = stack.last();

        int tint0 = -1, tint1 = -1;
        List<TextureAtlasSprite> sprites = new ArrayList<>();
        int[] out = new int[quads.size() * 4 * VERTEX_INTS];
        int o = 0;
        Vector3f v = new Vector3f();
        for (BakedQuad quad : quads) {
            int[] in = quad.getVertices();
            if (in.length != 32 || !quad.getSprite().atlasLocation().equals(TextureAtlas.LOCATION_BLOCKS)) return rejected;
            if (!sprites.contains(quad.getSprite())) sprites.add(quad.getSprite());

            int slot = 0;
            if (quad.isTinted()) {
                int index = quad.getTintIndex();
                if (tint0 == -1 || tint0 == index) {
                    tint0 = index;
                    slot = 1;
                } else if (tint1 == -1 || tint1 == index) {
                    tint1 = index;
                    slot = 2;
                } else {
                    return rejected;
                }
            }

            Vec3i face = quad.getDirection().getNormal();
            for (int i = 0; i < 32; i += 8) {
                pose.pose().transformPosition(Float.intBitsToFloat(in[i]), Float.intBitsToFloat(in[i + 1]), Float.intBitsToFloat(in[i + 2]), v);
                out[o++] = Float.floatToRawIntBits(v.x);
                out[o++] = Float.floatToRawIntBits(v.y);
                out[o++] = Float.floatToRawIntBits(v.z);
                out[o++] = in[i + 4];
                out[o++] = in[i + 5];
                float nx = face.getX(), ny = face.getY(), nz = face.getZ();
                int color = -1;
                //? if neoforge {
                /*// NeoForge honors color, light and normals baked into the quad
                if (in[i + 6] != 0) return rejected;
                color = in[i + 3];
                if (color >>> 24 != 0xFF) return rejected;
                if ((in[i + 7] & 0xFFFFFF) != 0) {
                    nx = (byte) in[i + 7] / 127F;
                    ny = (byte) (in[i + 7] >> 8) / 127F;
                    nz = (byte) (in[i + 7] >> 16) / 127F;
                }
                *///?}
                pose.transformNormal(nx, ny, nz, v);
                out[o++] = snorm8(v.x) | snorm8(v.y) << 8 | snorm8(v.z) << 16 | slot << 24;
                out[o++] = color;
            }
        }

        boolean cutout = true;
        for (TextureAtlasSprite sprite : sprites) cutout &= isCutout(sprite.contents());
        TextureAtlasSprite[] animated = sprites.stream()
            .filter(s -> s.contents().getUniqueFrames().count() > 1).toArray(TextureAtlasSprite[]::new);
        ItemMesh mesh = new ItemMesh(generation, out, extra(out), cutout, tint0, tint1, animated);
        if (!cutout) mesh.centers = centers(out);
        return mesh;
    }

    private static float[] centers(int[] vertices) {
        float[] centers = new float[vertices.length / (VERTEX_INTS * 4) * 3];
        for (int in = 0, out = 0; in < vertices.length; in += VERTEX_INTS * 4) {
            for (int axis = 0; axis < 3; axis++) {
                centers[out++] = (Float.intBitsToFloat(vertices[in + axis]) + Float.intBitsToFloat(vertices[in + VERTEX_INTS * 2 + axis])) / 2F;
            }
        }
        return centers;
    }

    /** Tangents as Iris computes them, but once per model instead of once per frame. */
    private static int[] extra(int[] vertices) {
        int[] extra = new int[vertices.length / VERTEX_INTS * EXTRA_INTS];
        Vector3f[] p = {new Vector3f(), new Vector3f(), new Vector3f(), new Vector3f()};
        float[] u = new float[4], v = new float[4];
        for (int in = 0, out = 0; in < vertices.length; in += VERTEX_INTS * 4) {
            for (int i = 0; i < 4; i++) {
                int o = in + i * VERTEX_INTS;
                p[i].set(Float.intBitsToFloat(vertices[o]), Float.intBitsToFloat(vertices[o + 1]), Float.intBitsToFloat(vertices[o + 2]));
                u[i] = Float.intBitsToFloat(vertices[o + 3]);
                v[i] = Float.intBitsToFloat(vertices[o + 4]);
            }
            Vector3f normal = p[2].sub(p[0], new Vector3f()).cross(p[3].sub(p[1], new Vector3f()));
            normalize(normal);
            Vector3f edge1 = p[1].sub(p[0], new Vector3f()), edge2 = p[2].sub(p[0], new Vector3f());
            float du1 = u[1] - u[0], dv1 = v[1] - v[0], du2 = u[2] - u[0], dv2 = v[2] - v[0];
            float determinant = du1 * dv2 - du2 * dv1;
            float f = determinant == 0F ? 1F : 1F / determinant;
            Vector3f tangent = edge1.mul(dv2, new Vector3f()).sub(edge2.mul(dv1, new Vector3f())).mul(f);
            Vector3f bitangent = edge2.mul(du1, new Vector3f()).sub(edge1.mul(du2, new Vector3f())).mul(f);
            normalize(tangent);
            float w = bitangent.dot(tangent.cross(normal, new Vector3f())) < 0F ? -1F : 1F;
            int packedTangent = snorm8(tangent.x) | snorm8(tangent.y) << 8 | snorm8(tangent.z) << 16 | snorm8(w) << 24;
            int packedNormal = snorm8(normal.x) | snorm8(normal.y) << 8 | snorm8(normal.z) << 16;
            for (int i = 0; i < 4; i++) {
                extra[out++] = Float.floatToRawIntBits((u[0] + u[1] + u[2] + u[3]) * 0.25F);
                extra[out++] = Float.floatToRawIntBits((v[0] + v[1] + v[2] + v[3]) * 0.25F);
                extra[out++] = packedTangent;
                // Lines have no surface; there the normal is the line's direction
                extra[out++] = packedNormal == 0 ? vertices[in + i * VERTEX_INTS + 5] & 0xFFFFFF : packedNormal;
                extra[out++] = NOTHING_OWN;
            }
        }
        return extra;
    }

    private static void normalize(Vector3f v) {
        if (v.lengthSquared() > 0F) v.normalize();
    }

    static int snorm8(float f) {
        return Math.round(Math.max(-1F, Math.min(1F, f)) * 127F) & 0xFF;
    }

    /**
     * True when every texel is either discarded by the shader (alpha below 0.1) or fully opaque. Blending is then
     * order-independent, so vanilla's per-frame distance sort can be skipped.
     */
    static boolean isCutout(SpriteContents contents) {
        NativeImage image = ((SpriteContentsAccessor) contents).better2d$originalImage();
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int alpha = image.getPixelRGBA(x, y) >>> 24;
                if (alpha > 25 && alpha < 255) return false;
            }
        }
        return true;
    }

    void add(boolean glint, float x, float y, float z, int rotation, int light, int color0, int color1, int ids0, int ids1) {
        if (glint) {
            foil = grow(foil, foilCount);
            put(foil, foilCount++, x, y, z, rotation, light, color0, color1, ids0, ids1);
        } else {
            plain = grow(plain, plainCount);
            put(plain, plainCount++, x, y, z, rotation, light, color0, color1, ids0, ids1);
        }
    }

    void addOutline(float x, float y, float z, int rotation, int color) {
        outlines = grow(outlines, outlineCount);
        put(outlines, outlineCount++, x, y, z, rotation, 0, color, 0, 0, 0);
    }

    /** Sets {@link Placement#TURN} for the instance that is added next. All instances of this mesh need one. */
    void turn(boolean outline) {
        turned = true;
        turns = putTurn(turns, plainCount);
        if (outline) outlineTurns = putTurn(outlineTurns, outlineCount);
    }

    private static int[] putTurn(int[] data, int at) {
        int i = at * TURN_INTS;
        if (i >= data.length) data = Arrays.copyOf(data, Math.max(TURN_INTS * 4, data.length * 2));
        for (float f : Placement.TURN) data[i++] = Float.floatToRawIntBits(f);
        return data;
    }

    private static int[] grow(int[] data, int count) {
        return count * INSTANCE_INTS < data.length ? data : Arrays.copyOf(data, Math.max(INSTANCE_INTS * 4, data.length * 2));
    }

    private static void put(int[] data, int at, float x, float y, float z, int rotation, int light, int color0, int color1, int ids0, int ids1) {
        int i = at * INSTANCE_INTS;
        data[i] = Float.floatToRawIntBits(x);
        data[i + 1] = Float.floatToRawIntBits(y);
        data[i + 2] = Float.floatToRawIntBits(z);
        data[i + 3] = rotation;
        data[i + 4] = light;
        data[i + 5] = color0;
        data[i + 6] = color1;
        data[i + 7] = ids0;
        data[i + 8] = ids1;
    }
}
