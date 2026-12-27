package org.texboobcat.better2d.render;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/**
 * The pose another mod gives a dropped item: lying flat, larger, tumbling. Spin is left out and stays with the
 * instance, so items that only differ in spin share a mesh.
 *
 * @param a the matrix without spin, three numbers in each, in steps of 1/4096
 * @param normals how much longer the pose's normal matrix is than the inverse of its matrix. Vanilla leaves normals alone
 *                when it scales all axes alike, and NeoForge does not normalize those that are baked into a model.
 * @param turned the mesh is upright; each instance brings its own {@link #turn}
 */
record Placement(ItemDisplayContext context, long a, long b, long c, int normals, boolean turned, boolean leftHand, int overlay) {
    private static final float STEP = 4096F;
    private static final int BITS = 21;

    /** Spin around the vertical axis of the last matrix given to {@link #of}. */
    static float sin, cos;

    static Placement of(ItemDisplayContext context, boolean leftHand, int overlay, Matrix4f m, Matrix3f normal) {
        // Any rule works, as long as turning the matrix turns the result by the same angle
        float x = m.m00(), z = m.m02(), length = Mth.sqrt(x * x + z * z);
        if (length > 0.5F * Mth.sqrt(length * length + m.m01() * m.m01())) {
            cos = x / length;
            sin = -z / length;
        } else {
            x = m.m20();
            z = m.m22();
            length = Mth.sqrt(x * x + z * z);
            if (length < 1.0E-6F) return null;
            sin = x / length;
            cos = z / length;
        }
        float limit = (1 << BITS - 1) / STEP - 1;
        for (int column = 0; column < 3; column++) {
            for (int row = 0; row < 3; row++) if (!(Math.abs(m.get(column, row)) < limit / 2)) return null;
        }
        double normals = Math.cbrt(Math.abs((double) m.determinant3x3() * normal.determinant()));
        return new Placement(context, pack(m.m00(), m.m01(), m.m02()), pack(m.m10(), m.m11(), m.m12()), pack(m.m20(), m.m21(), m.m22()),
            normals > 0 && normals < 1024 ? (int) Math.round(normals * STEP) : (int) STEP, false, leftHand, overlay);
    }

    private record Way(ItemDisplayContext context, boolean leftHand, int overlay) {
    }

    private static final Map<Way, Placement> TURNED = new HashMap<>();

    /** The last matrix given to {@link #turn}. */
    static final float[] TURN = new float[ItemMesh.TURN_INTS];

    /**
     * For items that are only turned and scaled evenly: these share one mesh, even while they tumble.
     *
     * @param changing also accept uneven scaling. Its normals are right on Fabric; on NeoForge some are too long, which
     *                 does not show while an item changes shape
     * @return null if the matrix does more than that
     */
    static Placement turn(ItemDisplayContext context, boolean leftHand, int overlay, Matrix4f m, Matrix3f normal, boolean changing) {
        if (!changing && !isEven(m, normal)) return null;
        for (int i = 0; i < 9; i++) TURN[i] = m.get(i / 3, i % 3);
        return TURNED.computeIfAbsent(new Way(context, leftHand, overlay), way -> {
            long one = Math.round(STEP);
            return new Placement(way.context, one, one << BITS, one << 2 * BITS, (int) STEP, true, way.leftHand, way.overlay);
        });
    }

    private static boolean isEven(Matrix4f m, Matrix3f normal) {
        float x0 = m.m00(), y0 = m.m01(), z0 = m.m02(), x1 = m.m10(), y1 = m.m11(), z1 = m.m12();
        float size = x0 * x0 + y0 * y0 + z0 * z0, limit = size * 2.0E-3F;
        if (!(size > 1.0E-6F) || Math.abs(x1 * x1 + y1 * y1 + z1 * z1 - size) > limit || Math.abs(x0 * x1 + y0 * y1 + z0 * z1) > limit) return false;
        float length = Mth.sqrt(size);
        if (Math.abs((y0 * z1 - z0 * y1) / length - m.m20()) + Math.abs((z0 * x1 - x0 * z1) / length - m.m21()) + Math.abs((x0 * y1 - y0 * x1) / length - m.m22()) > length * 2.0E-3F) return false;
        return Math.abs(normal.m00() * normal.m00() + normal.m01() * normal.m01() + normal.m02() * normal.m02() - 1F) <= 4.0E-3F;
    }

    /** Whether a pose's normals match its matrix. Only other mods break this. */
    static boolean normalsFit(PoseStack.Pose pose) {
        Matrix4f m = pose.pose();
        Matrix3f n = pose.normal();
        float ax = m.m11() * m.m22() - m.m12() * m.m21(), ay = m.m12() * m.m20() - m.m10() * m.m22(), az = m.m10() * m.m21() - m.m11() * m.m20();
        float bx = m.m21() * m.m02() - m.m22() * m.m01(), by = m.m22() * m.m00() - m.m20() * m.m02(), bz = m.m20() * m.m01() - m.m21() * m.m00();
        float cx = m.m01() * m.m12() - m.m02() * m.m11(), cy = m.m02() * m.m10() - m.m00() * m.m12(), cz = m.m00() * m.m11() - m.m01() * m.m10();
        float size = Mth.sqrt(ax * ax + ay * ay + az * az + bx * bx + by * by + bz * bz + cx * cx + cy * cy + cz * cz);
        float length = Mth.sqrt(n.m00() * n.m00() + n.m01() * n.m01() + n.m02() * n.m02() + n.m10() * n.m10() + n.m11() * n.m11() + n.m12() * n.m12()
            + n.m20() * n.m20() + n.m21() * n.m21() + n.m22() * n.m22());
        float determinant = m.m00() * ax + m.m01() * ay + m.m02() * az;
        if (Math.abs(determinant) < 1.0E-9F || !Float.isFinite(length) || length == 0F) return true;
        float f = (determinant < 0F ? -1F : 1F) * length / size;
        return Math.abs(ax * f - n.m00()) + Math.abs(ay * f - n.m01()) + Math.abs(az * f - n.m02()) + Math.abs(bx * f - n.m10()) + Math.abs(by * f - n.m11())
            + Math.abs(bz * f - n.m12()) + Math.abs(cx * f - n.m20()) + Math.abs(cy * f - n.m21()) + Math.abs(cz * f - n.m22()) < 0.03F * length;
    }

    void apply(PoseStack pose) {
        pose.mulPose(matrix());
        pose.last().normal().scale(normals / STEP);
    }

    private static long pack(float x, float y, float z) {
        long mask = (1L << BITS) - 1;
        return Math.round((cos * x - sin * z) * STEP) & mask | (Math.round(y * STEP) & mask) << BITS | (Math.round((sin * x + cos * z) * STEP) & mask) << 2 * BITS;
    }

    private Matrix4f matrix() {
        return new Matrix4f(get(a, 0), get(a, 1), get(a, 2), 0F, get(b, 0), get(b, 1), get(b, 2), 0F, get(c, 0), get(c, 1), get(c, 2), 0F, 0F, 0F, 0F, 1F);
    }

    private static float get(long packed, int i) {
        return (packed << 64 - BITS * (i + 1) >> 64 - BITS) / STEP;
    }
}
