package org.texboobcat.better2d.render;

import java.util.Arrays;
import org.joml.Vector3f;

/**
 * Orders see-through faces from far to near by the middle of each quad, as vanilla does. A radix sort on 22 bits of the
 * squared distance is exact to about 1/100000 of the distance, and ties keep their order like in vanilla.
 */
final class QuadSorter {
    private static final int BITS = 11, BUCKETS = 1 << BITS, MAX_KEY = (1 << 2 * BITS) - 1;
    /** Float bits of 2^-10. Anything closer counts as equally near. */
    private static final int NEAREST = Float.floatToRawIntBits(1F / 1024F);

    private static int[] keys = new int[1 << 12], sortedKeys = new int[1 << 12];
    private static int[] quads = new int[1 << 12], sortedQuads = new int[1 << 12];
    private static final int[] LOW = new int[BUCKETS], HIGH = new int[BUCKETS];
    private static int count;

    private QuadSorter() {
    }

    static void begin() {
        count = 0;
    }

    static void add(float x, float y, float z, int quad) {
        reserve(1);
        keys[count] = key(x, y, z);
        quads[count++] = quad;
    }

    private static int key(float x, float y, float z) {
        int key = Float.floatToRawIntBits(x * x + y * y + z * z) - NEAREST >> 6;
        return MAX_KEY - Math.max(0, Math.min(MAX_KEY, key));
    }

    private static void reserve(int added) {
        if (count + added <= keys.length) return;
        int size = Math.max(keys.length * 2, count + added);
        keys = Arrays.copyOf(keys, size);
        quads = Arrays.copyOf(quads, size);
        sortedKeys = new int[size];
        sortedQuads = new int[size];
    }

    static void add(ItemMesh mesh, int[] instances, int instanceCount, int firstQuad, Vector3f eye) {
        reserve(instanceCount * mesh.quads);
        if (mesh.item.turned) {
            addTurned(mesh, instances, instanceCount, firstQuad, eye);
            return;
        }
        float[] centers = mesh.centers;
        int[] keys = QuadSorter.keys, quads = QuadSorter.quads;
        int o = count;
        for (int i = 0, in = 0; i < instanceCount; i++, in += ItemMesh.INSTANCE_INTS) {
            float x = Float.intBitsToFloat(instances[in]) - eye.x;
            float y = Float.intBitsToFloat(instances[in + 1]) - eye.y;
            float z = Float.intBitsToFloat(instances[in + 2]) - eye.z;
            float sin = (short) instances[in + 3] / 32767F, cos = (instances[in + 3] >> 16) / 32767F;
            for (int c = 0; c < centers.length; c += 3) {
                float cx = centers[c], cz = centers[c + 2];
                keys[o] = key(x + cos * cx + sin * cz, y + centers[c + 1], z + cos * cz - sin * cx);
                quads[o++] = firstQuad++;
            }
        }
        count = o;
    }

    private static void addTurned(ItemMesh mesh, int[] instances, int instanceCount, int firstQuad, Vector3f eye) {
        float[] centers = mesh.centers;
        int[] turns = mesh.item.turns;
        Vector3f a = new Vector3f(), b = new Vector3f(), c = new Vector3f();
        for (int i = 0; i < instanceCount; i++) {
            int in = i * ItemMesh.INSTANCE_INTS;
            float x = Float.intBitsToFloat(instances[in]) - eye.x;
            float y = Float.intBitsToFloat(instances[in + 1]) - eye.y;
            float z = Float.intBitsToFloat(instances[in + 2]) - eye.z;
            columns(turns, i, a, b, c);
            for (int at = 0; at < centers.length; at += 3) {
                float cx = centers[at], cy = centers[at + 1], cz = centers[at + 2];
                keys[count] = key(x + a.x * cx + b.x * cy + c.x * cz, y + a.y * cx + b.y * cy + c.y * cz, z + a.z * cx + b.z * cy + c.z * cz);
                quads[count++] = firstQuad++;
            }
        }
    }

    static void columns(int[] turns, int instance, Vector3f a, Vector3f b, Vector3f c) {
        int at = instance * ItemMesh.TURN_INTS;
        a.set(Float.intBitsToFloat(turns[at]), Float.intBitsToFloat(turns[at + 1]), Float.intBitsToFloat(turns[at + 2]));
        b.set(Float.intBitsToFloat(turns[at + 3]), Float.intBitsToFloat(turns[at + 4]), Float.intBitsToFloat(turns[at + 5]));
        c.set(Float.intBitsToFloat(turns[at + 6]), Float.intBitsToFloat(turns[at + 7]), Float.intBitsToFloat(turns[at + 8]));
    }

    static void finish(int[] out, int at) {
        Arrays.fill(LOW, 0);
        Arrays.fill(HIGH, 0);
        for (int i = 0; i < count; i++) {
            LOW[keys[i] & BUCKETS - 1]++;
            HIGH[keys[i] >>> BITS]++;
        }
        int low = 0, high = 0;
        for (int i = 0; i < BUCKETS; i++) {
            int l = LOW[i], h = HIGH[i];
            LOW[i] = low;
            HIGH[i] = high;
            low += l;
            high += h;
        }
        for (int i = 0; i < count; i++) {
            int to = LOW[keys[i] & BUCKETS - 1]++;
            sortedKeys[to] = keys[i];
            sortedQuads[to] = quads[i];
        }
        for (int i = 0; i < count; i++) quads[HIGH[sortedKeys[i] >>> BITS]++] = sortedQuads[i];
        for (int i = 0; i < count; i++) {
            int v = quads[i] * 4;
            out[at] = v;
            out[at + 1] = v + 1;
            out[at + 2] = v + 2;
            out[at + 3] = v + 2;
            out[at + 4] = v + 3;
            out[at + 5] = v;
            at += 6;
        }
    }
}
