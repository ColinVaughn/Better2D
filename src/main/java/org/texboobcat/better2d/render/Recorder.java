package org.texboobcat.better2d.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.joml.Matrix4f;
import org.joml.Vector3f;

final class Recorder {
    static final int NONE = -1;
    private static final Set<String> KNOWN = Set.of("Position", "Color", "UV0", "UV1", "UV2", "Normal", "Padding",
        "iris_Entity", "mc_midTexCoord", "at_tangent");
    /** Mesh indices are shorts. */
    private static final int MAX_QUADS = 0xFFFF / 4;

    private record Target(RenderType type, boolean shared, boolean direct) {
        @Override
        public int hashCode() {
            return System.identityHashCode(type) * 4 + (shared ? 1 : 0) + (direct ? 2 : 0);
        }
    }

    record BufferDraw(ByteBuffer vertices, RenderType type, VertexFormat format, VertexFormat.Mode mode, Matrix4f moved) {
        boolean isSame(BufferDraw other) {
            return vertices == other.vertices && type == other.type && moved.equals(other.moved, 1.0E-5F);
        }
    }

    final List<BufferDraw> bufferDraws = new ArrayList<>();
    private boolean expanded, onlyBuffers;
    /** One bit per part, in order: its normals do not turn with the item. */
    long fixedNormals;

    void addBuffer(BufferDraw draw) {
        getPart(new Target(draw.type, true, true));
        bufferDraws.add(draw);
    }

    boolean isOnlyBuffers() {
        if (expanded) return onlyBuffers;
        for (Part part : parts.values()) if (part.count > 0) return false;
        return !bufferDraws.isEmpty();
    }

    int bufferVertices() {
        int count = 0;
        for (BufferDraw draw : bufferDraws) count += draw.vertices.capacity() / draw.format.getVertexSize();
        return count;
    }

    /** Must run before anything reads the vertices. */
    void expand() {
        if (expanded) return;
        onlyBuffers = isOnlyBuffers();
        expanded = true;
        for (BufferDraw draw : bufferDraws) {
            addDirect(draw.type, draw.vertices, draw.vertices.capacity() / draw.format.getVertexSize(), draw.format, draw.mode, draw.moved, null);
        }
    }

    private final Map<Target, Part> parts = new LinkedHashMap<>();
    private float originX, originY, originZ;

    void setOrigin(Matrix4f at) {
        originX = at.m30();
        originY = at.m31();
        originZ = at.m32();
    }

    VertexConsumer getBuffer(RenderType type, boolean shared) {
        return getPart(new Target(type, shared, false));
    }

    private Part getPart(Target target) {
        Part part = parts.get(target);
        if (part == null) parts.put(target, part = new Part(target));
        else part.newBatch();
        return part;
    }

    /**
     * Takes over something that was about to be drawn straight to the screen.
     *
     * @param moved what the renderer did to the model view matrix, which it may use instead of the pose
     */
    void addDirect(RenderType type, ByteBuffer vertices, int count, VertexFormat format, VertexFormat.Mode mode, Matrix4f moved, float[] color) {
        Part out = getPart(new Target(type, true, true));
        ByteBuffer in = vertices.duplicate().order(ByteOrder.nativeOrder());
        Vector3f position = new Vector3f();
        int size = format.getVertexSize();
        // A finished buffer has the ends of lines twice, to make them wide; here that happens later
        int step = mode == VertexFormat.Mode.LINES || mode == VertexFormat.Mode.LINE_STRIP ? 2 : 1;
        for (int v = 0, at = in.position(); v < count; v += step, at += step * size) {
            int o = at + format.getOffset(VertexFormatElement.POSITION);
            moved.transformPosition(in.getFloat(o), in.getFloat(o + 4), in.getFloat(o + 8), position);
            out.addVertex(position.x, position.y, position.z);
            for (VertexFormatElement element : format.getElements()) {
                o = at + format.getOffset(element);
                if (element == VertexFormatElement.COLOR) out.setColor(in.get(o) & 255, in.get(o + 1) & 255, in.get(o + 2) & 255, in.get(o + 3) & 255);
                else if (element == VertexFormatElement.UV0) out.setUv(in.getFloat(o), in.getFloat(o + 4));
                else if (element == VertexFormatElement.UV1) out.setUv1(in.getShort(o), in.getShort(o + 2));
                else if (element == VertexFormatElement.UV2) out.setUv2(in.getShort(o), in.getShort(o + 2));
                else if (element == VertexFormatElement.NORMAL) {
                    position.set(in.get(o) / 127F, in.get(o + 1) / 127F, in.get(o + 2) / 127F);
                    if (step == 2) moved.transformDirection(position).normalize(); // a line's normal is its direction; other normals ignore the view
                    out.setNormal(position.x, position.y, position.z);
                }
            }
            if (color != null) out.data[out.at + 6] = Part.tint(out.data[out.at + 6], color);
        }
    }

    /**
     * Applies what a renderer set by hand around the draw of a batch to the batch's vertices.
     *
     * @param type null for all types. Whether that is the level's or the given buffer does not matter: usually they are the same
     * @param color what shaders multiply with, or null for white
     * @return false if that is not possible
     */
    boolean flush(RenderType type, Matrix4f moved, float[] color) {
        for (Part part : parts.values()) {
            if (part.direct || type != null && part.type != type) continue;
            if (part.flushed < part.count && color != null && !part.type.format().contains(VertexFormatElement.COLOR)) return false;
            part.flush(moved, color);
        }
        return true;
    }

    boolean isDirect() {
        for (Target target : parts.keySet()) if (target.type instanceof DirectType) return true;
        return false;
    }

    boolean isSupported() {
        for (Part part : parts.values()) if (part.count > 0 && !part.isSupported()) return false;
        return true;
    }

    long fingerprint() {
        long hash = 0;
        for (Map.Entry<Target, Part> entry : parts.entrySet()) {
            Part part = entry.getValue();
            hash = mix(hash, entry.getKey().hashCode());
            for (int i = 0; i < part.count * Part.INTS; i++) hash = mix(hash, part.data[i]);
        }
        return hash;
    }

    /** Spreads the high bits too, so that a change in alpha alone does not cancel out. */
    private static long mix(long hash, int value) {
        hash = (hash ^ value) * 0x9E3779B97F4A7C15L;
        return hash ^ hash >>> 32;
    }

    boolean isMoved(Recorder other, Matrix4f by, boolean vertices) {
        if (parts.size() != other.parts.size()) return false;
        Vector3f p = new Vector3f();
        for (Map.Entry<Target, Part> entry : parts.entrySet()) {
            Part a = entry.getValue(), b = other.parts.get(entry.getKey());
            if (b == null || a.count != b.count) return false;
            for (int at = 0; vertices && at < a.count * Part.INTS; at += Part.INTS) {
                by.transformPosition(Float.intBitsToFloat(b.data[at]), Float.intBitsToFloat(b.data[at + 1]), Float.intBitsToFloat(b.data[at + 2]), p);
                float limit = 1.0E-3F + 1.0E-5F * p.length();
                if (Math.abs(p.x - Float.intBitsToFloat(a.data[at])) > limit || Math.abs(p.y - Float.intBitsToFloat(a.data[at + 1])) > limit
                    || Math.abs(p.z - Float.intBitsToFloat(a.data[at + 2])) > limit) return false;
                if (a.data[at + 6] != b.data[at + 6]) return false;
                // Compass glint derives these from the pose
                for (int i = 3; i < 5; i++) if (Math.abs(Float.intBitsToFloat(a.data[at + i]) - Float.intBitsToFloat(b.data[at + i])) > 1.0E-3F) return false;
            }
        }
        return true;
    }

    /** Whether this is the other recording with every vertex moved by the same amount, which {@code shift} receives. */
    boolean isShifted(Recorder from, Vector3f shift) {
        if (parts.size() != from.parts.size()) return false;
        shift.zero();
        boolean known = false;
        for (Map.Entry<Target, Part> entry : parts.entrySet()) {
            Part a = entry.getValue(), b = from.parts.get(entry.getKey());
            if (b == null || a.count != b.count) return false;
            if (!known && a.count > 0) {
                shift.set(a.difference(b, 0), a.difference(b, 1), a.difference(b, 2));
                known = true;
            }
            if (!a.isShifted(b, shift)) return false;
        }
        return true;
    }

    /**
     * For two recordings with the same number of vertices: the parts whose normals should have turned with the item but are
     * the same in both. Other deviations are ignored, because some models have normals too long to be recorded exactly.
     */
    long findFixedNormals(Recorder other, Matrix4f by) {
        long found = 0;
        int index = -1;
        Vector3f n = new Vector3f();
        for (Map.Entry<Target, Part> entry : parts.entrySet()) {
            Part a = entry.getValue(), b = other.parts.get(entry.getKey());
            if (++index > 62 || a.isLines()) continue;
            boolean fixed = false, turned = false;
            for (int at = 5; at < a.count * Part.INTS; at += Part.INTS) {
                int is = a.data[at], was = b.data[at];
                by.transformDirection((byte) was, (byte) (was >> 8), (byte) (was >> 16), n);
                if (Math.abs(n.x - (byte) is) + Math.abs(n.y - (byte) (is >> 8)) + Math.abs(n.z - (byte) (is >> 16)) < 12F) continue;
                if (is == was) fixed = true;
                else turned = true;
            }
            if (fixed && !turned) found |= 1L << index;
        }
        return found;
    }

    /** Whether two recordings differ only in light, and only where each has the light it was made with. */
    boolean passesLightOn(int light, Recorder other, int otherLight) {
        if (parts.size() != other.parts.size()) return false;
        for (Map.Entry<Target, Part> entry : parts.entrySet()) {
            Part a = entry.getValue(), b = other.parts.get(entry.getKey());
            if (b == null || a.count != b.count) return false;
            for (int i = 0; i < a.count * Part.INTS; i++) {
                int x = a.data[i], y = b.data[i];
                if (i % Part.INTS == Part.LIGHT ? x != y && (x != light || y != otherLight) : x != y) return false;
            }
        }
        return true;
    }

    /**
     * @param cutout whether all textures are known to have nothing semi-transparent
     * @param light vertices with this light get that of the item they end up on
     * @return {@link ItemMesh#NOTHING} if nothing was drawn
     */
    ItemMesh build(boolean cutout, boolean animated, int light) {
        int used = 0;
        boolean plain = true;
        for (Part part : parts.values()) {
            if (part.count == 0) continue;
            used++;
            plain &= part.isPlain(light);
        }
        ItemMesh first = null, last = null;
        int order = 0, index = -1;
        Set<TextureAtlasSprite> sprites = new HashSet<>();
        for (Part part : parts.values()) {
            index++;
            if (part.count == 0) continue;
            part.fixedNormals = index < 63 && (fixedNormals >>> index & 1) != 0;
            int[] corners = part.quads();
            // Looks at every texel, so not worth it for something that lasts one pass
            boolean semiTransparent = !cutout && (animated || !part.isCutout());
            Layer layer = Layer.of(part.type, semiTransparent, used > 1 || animated || !plain, order++);
            for (TextureAtlasSprite sprite : part.sprites) if (sprite.contents().getUniqueFrames().limit(2).count() > 1) sprites.add(sprite);
            for (int from = 0; from < corners.length; from += MAX_QUADS * 4) {
                ItemMesh mesh = part.mesh(corners, from, Math.min(corners.length, from + MAX_QUADS * 4), layer, light, animated);
                if (first == null) first = mesh;
                else last.next = mesh;
                mesh.item = first;
                last = mesh;
            }
        }
        if (first == null) return ItemMesh.NOTHING;
        if (!sprites.isEmpty()) first.sprites = sprites.toArray(TextureAtlasSprite[]::new);
        return first;
    }

    boolean matches(ItemMesh mesh, RenderType type, RenderType foilType, int color0, int color1, int light) {
        for (Map.Entry<Target, Part> entry : parts.entrySet()) {
            Part part = entry.getValue();
            if (part.count > 0 && (part.shared || part.type != type && part.type != foilType)) return false;
        }
        Part part = parts.get(new Target(type, false, false)), foil = foilType == null ? null : parts.get(new Target(foilType, false, false));
        if (part == null || part.count != mesh.quads * 4 || foilType != null && (foil == null || foil.count != part.count)) return false;
        boolean alphaMatters = type != Sheets.cutoutBlockSheet();
        int[] expected = InstancedDraw.meshes.data;
        for (int v = 0; v < part.count; v++) {
            int in = v * Part.INTS, at = (mesh.baseVertex + v) * ItemMesh.VERTEX_INTS;
            for (int i = 0; i < 5; i++) {
                float value = Float.intBitsToFloat(expected[at + i]);
                if (!(Math.abs(value - Float.intBitsToFloat(part.data[in + i])) < 1.0E-4F)) return false;
                if (foil != null && !(Math.abs(value - Float.intBitsToFloat(foil.data[in + i])) < 1.0E-4F)) return false;
            }
            int slot = expected[at + 5] >>> 24, tint = slot == 0 ? -1 : slot == 1 ? color0 : color1;
            for (int shift = 0; shift < (alphaMatters ? 32 : 24); shift += 8) {
                int color = (expected[at + 6] >>> shift & 255) * (tint >>> shift & 255) / 255;
                if (Math.abs(color - (part.data[in + 6] >>> shift & 255)) > 2) return false;
            }
            for (int shift = 0; shift < 24; shift += 8) {
                if (Math.abs((byte) (expected[at + 5] >> shift) - (byte) (part.data[in + 5] >> shift)) > 2) return false;
            }
            if (part.data[in + Part.LIGHT] != light || part.data[in + Part.OVERLAY] != OverlayTexture.NO_OVERLAY) return false;
        }
        return true;
    }

    private final class Part implements VertexConsumer {
        final Set<TextureAtlasSprite> sprites = new HashSet<>(2);
        private TextureAtlasSprite lastSprite;
        private int fromQuads;
        static final int INTS = ItemMesh.VERTEX_INTS + 2, LIGHT = ItemMesh.VERTEX_INTS, OVERLAY = LIGHT + 1;

        final RenderType type;
        final boolean shared, direct;
        boolean fixedNormals;
        int[] data = new int[INTS * 96];
        int count;
        private int[] starts = new int[1];
        private int batches = 1;
        private int at;

        Part(Target target) {
            this.type = target.type;
            this.shared = target.shared;
            this.direct = target.direct;
        }

        float difference(Part other, int at) {
            return Float.intBitsToFloat(data[at]) - Float.intBitsToFloat(other.data[at]);
        }

        boolean isShifted(Part from, Vector3f shift) {
            for (int at = 0; at < count * INTS; at += INTS) {
                float moved = Math.abs(difference(from, at) - shift.x) + Math.abs(difference(from, at + 1) - shift.y) + Math.abs(difference(from, at + 2) - shift.z);
                float uv = Math.abs(difference(from, at + 3)) + Math.abs(difference(from, at + 4));
                boolean same = moved < 1.0E-3F && uv < 1.0E-3F && normalDifference(data[at + 5], from.data[at + 5]) <= 2
                    && data[at + 6] == from.data[at + 6] && data[at + LIGHT] == from.data[at + LIGHT] && data[at + OVERLAY] == from.data[at + OVERLAY];
                if (!same) return false;
            }
            return true;
        }

        private static int normalDifference(int a, int b) {
            int x = Math.abs((byte) a - (byte) b), y = Math.abs((byte) (a >> 8) - (byte) (b >> 8)), z = Math.abs((byte) (a >> 16) - (byte) (b >> 16));
            return Math.max(x, Math.max(y, z));
        }

        boolean isLines() {
            return type.mode() == VertexFormat.Mode.LINES || type.mode() == VertexFormat.Mode.LINE_STRIP;
        }

        void newBatch() {
            if (!type.mode().connectedPrimitives || starts[batches - 1] == count) return;
            if (batches == starts.length) starts = Arrays.copyOf(starts, batches * 2);
            starts[batches++] = count;
        }

        private int flushed;

        void flush(Matrix4f moved, float[] color) {
            Vector3f v = new Vector3f();
            boolean lines = isLines();
            for (; flushed < count; flushed++) {
                int i = flushed * INTS;
                if (moved != null) {
                    moved.transformPosition(Float.intBitsToFloat(data[i]) + originX, Float.intBitsToFloat(data[i + 1]) + originY, Float.intBitsToFloat(data[i + 2]) + originZ, v);
                    data[i] = Float.floatToRawIntBits(v.x - originX);
                    data[i + 1] = Float.floatToRawIntBits(v.y - originY);
                    data[i + 2] = Float.floatToRawIntBits(v.z - originZ);
                    if (lines) {
                        moved.transformDirection((byte) data[i + 5], (byte) (data[i + 5] >> 8), (byte) (data[i + 5] >> 16), v).normalize();
                        data[i + 5] = ItemMesh.snorm8(v.x) | ItemMesh.snorm8(v.y) << 8 | ItemMesh.snorm8(v.z) << 16;
                    }
                }
                if (color != null) data[i + 6] = tint(data[i + 6], color);
            }
        }

        private static int tint(int abgr, float[] color) {
            int tinted = 0;
            for (int c = 0; c < 4; c++) tinted |= Math.round(Math.max(0F, Math.min(255F, (abgr >>> c * 8 & 255) * color[c]))) << c * 8;
            return tinted;
        }

        boolean isSupported() {
            for (int i = 0; i < count * INTS; i += INTS) {
                int light = data[i + LIGHT], overlay = data[i + OVERLAY];
                if ((light & 0xFFFF) > 254 || light >>> 16 > 254 || (overlay & 0xFFFF) > 15 || overlay >>> 16 > 15) return false;
            }
            List<String> names = type.format().getElementAttributeNames();
            return KNOWN.containsAll(names) && switch (type.mode()) {
                case QUADS, TRIANGLES, TRIANGLE_STRIP, TRIANGLE_FAN, LINES, LINE_STRIP -> true;
                default -> false;
            };
        }

        boolean isPlain(int light) {
            for (int i = 0; i < count * INTS; i += INTS) {
                if (data[i + LIGHT] != light || data[i + OVERLAY] != OverlayTexture.NO_OVERLAY) return false;
            }
            return true;
        }

        /** Everything as quads: triangles repeat their last corner, lines both ends like vanilla's. */
        int[] quads() {
            VertexFormat.Mode mode = type.mode();
            int[] out = new int[mode == VertexFormat.Mode.QUADS ? count / 4 * 4 : count * 4];
            int o = 0;
            switch (mode) {
                case QUADS -> {
                    for (; o < out.length; o++) out[o] = o;
                }
                case TRIANGLES -> {
                    for (int v = 0; v + 2 < count; v += 3) o = triangle(out, o, v, v + 1, v + 2);
                }
                case LINES -> {
                    for (int v = 0; v + 1 < count; v += 2) o = line(out, o, v);
                }
                default -> {
                    for (int batch = 0; batch < batches; batch++) {
                        int start = starts[batch], end = batch + 1 < batches ? starts[batch + 1] : count;
                        for (int v = start; v + 1 < end; v++) {
                            if (mode == VertexFormat.Mode.LINE_STRIP) o = line(out, o, v);
                            else if (v + 2 >= end) break;
                            else if (mode == VertexFormat.Mode.TRIANGLE_FAN) o = triangle(out, o, start, v + 1, v + 2);
                            else if ((v - start) % 2 == 0) o = triangle(out, o, v, v + 1, v + 2);
                            else o = triangle(out, o, v + 1, v, v + 2);
                        }
                    }
                }
            }
            return o == out.length ? out : Arrays.copyOf(out, o);
        }

        private static int triangle(int[] out, int o, int a, int b, int c) {
            out[o] = a;
            out[o + 1] = b;
            out[o + 2] = c;
            out[o + 3] = c;
            return o + 4;
        }

        private static int line(int[] out, int o, int v) {
            out[o] = v;
            out[o + 1] = v;
            out[o + 2] = v + 1;
            out[o + 3] = v + 1;
            return o + 4;
        }

        ItemMesh mesh(int[] corners, int start, int end, Layer layer, int itemLight, boolean animated) {
            int[] vertices = new int[(end - start) * ItemMesh.VERTEX_INTS], own = new int[end - start];
            for (int i = 0; i < own.length; i++) {
                int from = corners[start + i] * INTS;
                System.arraycopy(data, from, vertices, i * ItemMesh.VERTEX_INTS, ItemMesh.VERTEX_INTS);
                if (fixedNormals) vertices[i * ItemMesh.VERTEX_INTS + 5] |= ItemMesh.FIXED_NORMAL << 24;
                int light = data[from + LIGHT], overlay = data[from + OVERLAY];
                int packed = light == itemLight ? 0xFFFF : light & 0xFF | (light >>> 16) << 8;
                own[i] = packed | (overlay & 0xF) << 16 | (overlay >>> 16) << 24;
            }
            ItemMesh mesh = ItemMesh.recorded(ItemBatcher.generation, vertices, own, layer, animated);
            mesh.hasOutline = !shared;
            if (animated) LayerDraw.upload(mesh);
            else InstancedDraw.upload(mesh);
            return mesh;
        }

        boolean isCutout() {
            if (fromQuads != count) return false;
            for (int in = 6; in < count * INTS; in += INTS) if (data[in] >>> 24 != 0xFF) return false;
            for (TextureAtlasSprite sprite : sprites) if (!ItemMesh.isCutout(sprite.contents())) return false;
            return true;
        }

        /** Sodium pauses animated textures it has not seen drawn, and it does not see these draws. */
        @Override
        public void putBulkData(PoseStack.Pose pose, BakedQuad quad, float[] brightness, float r, float g, float b, float a, int[] lights, int overlay, boolean colors) {
            if (quad.getSprite() != lastSprite) sprites.add(lastSprite = quad.getSprite());
            int before = count;
            VertexConsumer.super.putBulkData(pose, quad, brightness, r, g, b, a, lights, overlay, colors);
            fromQuads += count - before;
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            at = count++ * INTS;
            if (at == data.length) data = Arrays.copyOf(data, at * 2);
            data[at] = Float.floatToRawIntBits(x - originX);
            data[at + 1] = Float.floatToRawIntBits(y - originY);
            data[at + 2] = Float.floatToRawIntBits(z - originZ);
            data[at + 6] = -1;
            data[at + OVERLAY] = OverlayTexture.NO_OVERLAY;
            return this;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            data[at + 6] = r & 0xFF | (g & 0xFF) << 8 | (b & 0xFF) << 16 | a << 24;
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            data[at + 3] = Float.floatToRawIntBits(u);
            data[at + 4] = Float.floatToRawIntBits(v);
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            data[at + OVERLAY] = u & 0xFFFF | v << 16;
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            data[at + LIGHT] = u & 0xFFFF | v << 16;
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            data[at + 5] = ItemMesh.snorm8(x) | ItemMesh.snorm8(y) << 8 | ItemMesh.snorm8(z) << 16;
            return this;
        }
    }
}
