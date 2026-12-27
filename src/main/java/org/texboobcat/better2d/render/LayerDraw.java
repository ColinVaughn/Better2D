package org.texboobcat.better2d.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL33C;
import org.texboobcat.better2d.Better2D;
import org.texboobcat.better2d.compat.Compat;
import org.texboobcat.better2d.compat.IrisCompat;

/**
 * Draws items one render type at a time with the program that render type uses: vanilla's for see-through and special
 * items, a shader pack's for everything while one is active. There are two routes:
 * <ul>
 * <li>Programs {@link PackPatcher} could patch read the instances directly, one instanced draw per model.
 * <li>For the rest the GPU expands the instances into ordinary entity vertices with transform feedback. Glinting items
 * always go this way: a second program draws glint with an exact depth comparison, so both need identical positions.
 * See-through items do too, because their faces are sorted across items.
 * </ul>
 */
final class LayerDraw {
    /**
     * An expanded vertex: position 3f, color 4ub, uv 2f, light 2 x u16, normal 3b + pad, entity/block entity/item id
     * 3 x u16, overlay 2b, sprite center 2f, tangent 4b. Iris's entity format, except for word alignment.
     */
    static final int VERTEX_BYTES = 52;
    private static final String[] OUTPUTS = {"oPosition", "oColor", "oUv", "oLight", "oNormal", "oIds", "oMid", "oTangent"};
    private static final int EXTRA_BYTES = ItemMesh.EXTRA_INTS * 4;

    private static final String HEADER = """
        #version 150
        uniform mat4 Base;
        out vec3 oPosition;
        flat out uint oColor;
        out vec2 oUv;
        flat out uint oLight;
        flat out uint oNormal;
        flat out uvec2 oIds;
        out vec2 oMid;
        flat out uint oTangent;

        uint bytes(ivec4 v) {
            return uint(v.x & 255) | uint(v.y & 255) << 8 | uint(v.z & 255) << 16 | uint(v.w & 255) << 24;
        }
        uint direction(vec3 v, float w) {
            return bytes(ivec4(vec4(mat3(Base) * v, w) * 127.0));
        }
        """;
    private static final String ITEMS = HEADER + """
        in vec3 Position;
        in vec2 UV0;
        in vec4 NormalSlot;
        in vec4 Color;
        in vec3 Offset;
        in vec3 SinCos;
        in ivec2 Light;
        in vec4 Tint0;
        in vec4 Tint1;
        in ivec3 Ids;
        in vec2 Mid;
        in vec4 Tangent;
        in vec3 Normal;
        in uvec4 Own;
        uniform int Pack;
        uniform int Turned; // then SinCos, Tint0 and Tint1 are the columns of a matrix

        vec3 spin(vec3 v) {
            if (Turned != 0) return mat3(SinCos, Tint0.xyz, Tint1.xyz) * v;
            return vec3(SinCos.y * v.x + SinCos.x * v.z, v.y, SinCos.y * v.z - SinCos.x * v.x);
        }
        vec3 scaled(vec3 v, float size) {
            return v * (size / max(length(v), 1.0e-20));
        }
        vec3 spinNormal(vec3 v) {
            if (Turned == 0) return spin(v);
            vec3 a = SinCos, b = Tint0.xyz, c = Tint1.xyz, bc = cross(b, c);
            return scaled(mat3(bc, cross(c, a), cross(a, b)) * v, Pack == 0 && dot(a, bc) < 0.0 ? -length(v) : length(v)); // Iris takes them from the geometry
        }
        uint shorts(ivec2 v) {
            return uint(v.x & 65535) | uint(v.y & 65535) << 16;
        }

        void main() {
            oPosition = (Base * vec4(spin(Position) + Offset, 1.0)).xyz;
            bool fixedNormal = NormalSlot.w > 2.5;
            vec4 tint = Turned != 0 || fixedNormal || NormalSlot.w < 0.5 ? vec4(1.0) : NormalSlot.w < 1.5 ? Tint0 : Tint1;
            oColor = bytes(ivec4(Color * tint * 255.0 + 0.5));
            oUv = UV0;
            oLight = shorts(Own.x == 255u ? Light : ivec2(Own.xy));
            oNormal = direction(fixedNormal && Pack == 0 ? Normal : spinNormal(Normal), 0.0);
            oIds = uvec2(shorts(Ids.xy), uint(Ids.z & 65535) | Own.z << 16 | Own.w << 24);
            oMid = Mid;
            oTangent = direction(Turned != 0 ? scaled(spin(Tangent.xyz), length(Tangent.xyz)) : spin(Tangent.xyz), Tangent.w);
            gl_Position = vec4(0.0);
        }
        """;
    private static final String SHADOWS = HEADER + """
        in vec4 Bounds;
        in vec3 Offset;
        in vec2 AlphaRadius;
        uniform int EntityId;

        void main() {
            vec2 corner = vec2(gl_VertexID < 2 ? Bounds.x : Bounds.y, gl_VertexID == 1 || gl_VertexID == 2 ? Bounds.w : Bounds.z);
            oPosition = (Base * vec4(Offset.x + corner.x, Offset.y, Offset.z + corner.y, 1.0)).xyz;
            oColor = bytes(ivec4(255, 255, 255, int(AlphaRadius.x * 255.0 + 0.5)));
            oUv = 0.5 - corner / (2.0 * AlphaRadius.y);
            oLight = 0x00F000F0u;
            oNormal = direction(vec3(0.0, 1.0, 0.0), 0.0);
            oIds = uvec2(uint(EntityId & 65535), 10u << 24);
            oMid = 0.5 - vec2(Bounds.x + Bounds.y, Bounds.z + Bounds.w) / (4.0 * AlphaRadius.y);
            oTangent = direction(vec3(-1.0, 0.0, 0.0), 1.0);
            gl_Position = vec4(0.0);
        }
        """;
    private static final String FRAGMENT = """
        #version 150
        out vec4 fragColor;
        void main() {
            fragColor = vec4(0.0);
        }
        """;
    private static final String[] ITEM_ATTRIBUTES = {"Position", "UV0", "NormalSlot", "Color", "Offset", "SinCos", "Light", "Tint0", "Tint1",
        "Ids", "Mid", "Tangent", "Normal", "Own"};
    private static final int IDS = 9, MID = 10, TANGENT = 11, NORMAL = 12, OWN = 13;

    private static final int GL_PATCHES = 14; // GL 4.0

    private static final float[] MATRIX = new float[16];

    private static Boolean available;
    private static int items, itemsBase, itemsTurned, itemsPack;
    private static long turnsAt;
    private static int shadows, shadowsBase, shadowsEntity;
    private static int expandVao, expandAnimatedVao, shadowVao, drawVao, instancedVao;
    private static int instanceBuffer, shadowBuffer, sortedBuffer;
    static MeshBuffer animatedMeshes, animatedExtra;
    /** Where expanded vertices go. The shadow map and main pass each keep their own, so neither waits for the other. */
    private static final Target MAIN = new Target(), SHADOW_MAP = new Target();
    private static Target target = MAIN;

    private static final class Target {
        int buffer;
        long capacity, peak;
        int passes;

        void trim() {
            if (++passes < 600) return;
            if (capacity > 4 * Math.max(peak, MIN_BYTES)) {
                capacity = Math.max(peak * 5 / 4, MIN_BYTES);
                allocate();
            }
            passes = 0;
            peak = 0;
        }

        void allocate() {
            GlStateManager._glBindBuffer(GL33C.GL_ARRAY_BUFFER, buffer);
            GL33C.glBufferData(GL33C.GL_ARRAY_BUFFER, capacity, GL33C.GL_STREAM_COPY);
        }
    }

    private static final long MIN_BYTES = 1 << 20;

    private static final List<Layer> LAYERS = new ArrayList<>();
    static boolean pack;
    private static int shadowQuads;
    private static int[] sorted = new int[0];

    private LayerDraw() {
    }

    static boolean available() {
        if (available == null) available = InstancedDraw.available() && create();
        return available;
    }

    private static boolean create() {
        items = link(ITEMS, ITEM_ATTRIBUTES);
        shadows = link(SHADOWS, InstancedDraw.SHADOW_ATTRIBUTES);
        if (items == 0 || shadows == 0) return false;
        itemsBase = GL33C.glGetUniformLocation(items, "Base");
        itemsTurned = GL33C.glGetUniformLocation(items, "Turned");
        itemsPack = GL33C.glGetUniformLocation(items, "Pack");
        shadowsBase = GL33C.glGetUniformLocation(shadows, "Base");
        shadowsEntity = GL33C.glGetUniformLocation(shadows, "EntityId");

        BufferUploader.invalidate();
        animatedMeshes = new MeshBuffer(true);
        animatedExtra = new MeshBuffer(true);
        instanceBuffer = GL33C.glGenBuffers();
        shadowBuffer = GL33C.glGenBuffers();
        sortedBuffer = GL33C.glGenBuffers();
        MAIN.buffer = GL33C.glGenBuffers();
        SHADOW_MAP.buffer = GL33C.glGenBuffers();
        drawVao = GL33C.glGenVertexArrays();

        instancedVao = GL33C.glGenVertexArrays();
        GlStateManager._glBindVertexArray(instancedVao);
        GlStateManager._glBindBuffer(GL33C.GL_ELEMENT_ARRAY_BUFFER, InstancedDraw.indexBuffer);

        expandVao = createExpandVao(InstancedDraw.meshes, InstancedDraw.extra);
        expandAnimatedVao = createExpandVao(animatedMeshes, animatedExtra);

        shadowVao = GL33C.glGenVertexArrays();
        GlStateManager._glBindVertexArray(shadowVao);
        InstancedDraw.pointShadows(shadowBuffer);
        GlStateManager._glBindVertexArray(0);
        GlStateManager._glBindBuffer(GL33C.GL_ARRAY_BUFFER, 0);
        Better2D.LOG.info("Layered item rendering ready");
        return true;
    }

    private static int createExpandVao(MeshBuffer meshes, MeshBuffer extra) {
        int vao = GL33C.glGenVertexArrays();
        GlStateManager._glBindVertexArray(vao);
        for (int i = 0; i < ITEM_ATTRIBUTES.length; i++) GL33C.glEnableVertexAttribArray(i);
        InstancedDraw.pointMeshes(meshes.id);
        for (int i = 4; i <= IDS; i++) InstancedDraw.divisor(i);
        GlStateManager._glBindBuffer(GL33C.GL_ARRAY_BUFFER, extra.id);
        GL33C.glVertexAttribPointer(MID, 2, GL33C.GL_FLOAT, false, EXTRA_BYTES, 0);
        GL33C.glVertexAttribPointer(TANGENT, 4, GL33C.GL_BYTE, true, EXTRA_BYTES, 8);
        GL33C.glVertexAttribIPointer(OWN, 4, GL33C.GL_UNSIGNED_BYTE, EXTRA_BYTES, 16);
        return vao;
    }

    /** Iris replaces every normal with that of the actual geometry; vanilla lights items by the model's own. */
    private static void pointNormals(int vao, MeshBuffer meshes, MeshBuffer extra) {
        GlStateManager._glBindVertexArray(vao);
        GlStateManager._glBindBuffer(GL33C.GL_ARRAY_BUFFER, pack ? extra.id : meshes.id);
        if (pack) GL33C.glVertexAttribPointer(NORMAL, 3, GL33C.GL_BYTE, true, EXTRA_BYTES, 12);
        else GL33C.glVertexAttribPointer(NORMAL, 3, GL33C.GL_BYTE, true, InstancedDraw.VERTEX_BYTES, 20);
    }

    static void upload(ItemMesh mesh) {
        InstancedDraw.upload(mesh, animatedMeshes, animatedExtra);
    }

    static void uploadAnimated() {
        animatedMeshes.upload();
        animatedExtra.upload();
    }

    private static int link(String source, String[] attributes) {
        int id = Program.linkRaw(source, FRAGMENT, attributes, OUTPUTS);
        if (id == 0) Better2D.LOG.warn("See-through and special items, and all items while a shader pack is on, keep vanilla rendering");
        return id;
    }

    static void beginPass(boolean withPack) {
        pack = withPack;
        if (available != Boolean.TRUE) return;
        MAIN.trim();
        SHADOW_MAP.trim();
    }

    private static boolean sortsWithHeld(Layer layer) {
        return layer.sorted && layer.type == Sheets.translucentCullBlockSheet();
    }

    static boolean sortsWithHeld(ItemMesh item) {
        for (ItemMesh mesh = item; mesh != null; mesh = mesh.next) if (sortsWithHeld(mesh.layer)) return true;
        return false;
    }

    static void clearAnimated() {
        if (available != Boolean.TRUE || animatedMeshes.size == 0) return;
        animatedMeshes.clear();
        animatedExtra.clear();
    }

    /** The meshes must stay queued until the pass is drawn. */
    static void prepare(List<ItemMesh> queued, Matrix4f base, boolean roundShadows, int shadowEntityId, boolean shadowMap) {
        shadowQuads = roundShadows ? ShadowBatcher.count : 0;
        target = shadowMap ? SHADOW_MAP : MAIN;
        base.get(MATRIX);
        clear();
        held = null;
        int instances = 0, turns = 0;
        for (int i = 0; i < queued.size(); i++) {
            ItemMesh item = queued.get(i);
            item.firstInstance = instances;
            instances += item.plainCount + item.foilCount;
            item.firstTurn = turns;
            if (item.turned) turns += item.plainCount;
            for (ItemMesh mesh = item; mesh != null; mesh = mesh.next) {
                Layer layer = pack && item.turned ? mesh.layer.forTurned() : mesh.layer;
                if (shadowMap && layer.glint) continue;
                if (layer.meshes.isEmpty()) LAYERS.add(layer);
                layer.meshes.add(mesh);
                layer.plainQuads += item.plainCount * mesh.quads;
                layer.foilQuads += item.foilCount * mesh.quads;
            }
            for (TextureAtlasSprite sprite : item.sprites) Compat.markSpriteActive(sprite);
        }
        LAYERS.sort(Comparator.comparingInt(layer -> layer.order));
        for (int i = 0; i < LAYERS.size() && !pack && held == null; i++) {
            Layer layer = LAYERS.get(i);
            if (sortsWithHeld(layer)) held = layer;
        }
        if (held != null) HeldQuads.take();
        else HeldQuads.count = 0;

        int quads = shadowQuads, sortedQuads = 0;
        for (int i = 0; i < LAYERS.size(); i++) {
            Layer layer = LAYERS.get(i);
            layer.instanced = !layer.meshes.get(0).item.turned && !layer.sorted && !layer.exact && layer.plainQuads > 0 && canInstance(layer.type);
            layer.firstPlainQuad = quads;
            if (!layer.instanced) quads += layer.plainQuads;
            layer.firstSortedQuad = sortedQuads;
            if (layer.sorted) sortedQuads += sortedQuads(layer);
        }
        for (int i = 0; i < LAYERS.size(); i++) {
            Layer layer = LAYERS.get(i);
            layer.firstFoilQuad = quads;
            quads += layer.foilQuads;
        }
        firstHeldQuad = quads;
        quads += HeldQuads.count;

        BufferUploader.invalidate();
        if (instances > 0) {
            GlStateManager._glBindVertexArray(instancedVao);
            InstancedDraw.uploadMeshes(true);
            uploadAnimated();
            uploadInstances(queued, instances, turns);
        }
        if (quads > 0) expand(shadowEntityId, quads);
        if (sortedQuads > 0) sort(base, sortedQuads);
        unbind();
    }

    private static Layer held;
    private static int firstHeldQuad;

    private static int sortedQuads(Layer layer) {
        return layer.plainQuads + layer.foilQuads + (layer == held ? HeldQuads.count : 0);
    }

    static void clear() {
        for (Layer layer : LAYERS) {
            layer.meshes.clear();
            layer.plainQuads = 0;
            layer.foilQuads = 0;
        }
        LAYERS.clear();
    }

    private static void uploadInstances(List<ItemMesh> queued, int instances, int turns) {
        turnsAt = (long) instances * InstancedDraw.INSTANCE_BYTES;
        ByteBuffer bytes = InstancedDraw.staging(instances * InstancedDraw.INSTANCE_BYTES + turns * TURN_BYTES);
        IntBuffer ints = bytes.asIntBuffer();
        for (int i = 0; i < queued.size(); i++) {
            ItemMesh item = queued.get(i);
            ints.put(item.plain, 0, item.plainCount * ItemMesh.INSTANCE_INTS);
            ints.put(item.foil, 0, item.foilCount * ItemMesh.INSTANCE_INTS);
        }
        for (int i = 0; i < queued.size() && turns > 0; i++) {
            ItemMesh item = queued.get(i);
            if (item.turned) ints.put(item.turns, 0, item.plainCount * ItemMesh.TURN_INTS);
        }
        GlStateManager._glBindBuffer(GL33C.GL_ARRAY_BUFFER, instanceBuffer);
        GL33C.glBufferData(GL33C.GL_ARRAY_BUFFER, bytes, GL33C.GL_STREAM_DRAW);
    }

    private static void expand(int shadowEntityId, int quads) {
        long bytes = quads * 4L * VERTEX_BYTES;
        target.peak = Math.max(target.peak, bytes);
        if (target.capacity < bytes) {
            target.capacity = Math.max(MIN_BYTES, bytes * 5 / 4);
            target.allocate();
        }
        GL33C.glEnable(GL33C.GL_RASTERIZER_DISCARD);
        long offset = 0;
        if (shadowQuads > 0) {
            InstancedDraw.uploadShadows(shadowBuffer);
            GlStateManager._glBindVertexArray(shadowVao);
            begin(shadows, shadowsBase, offset, bytes);
            GL33C.glUniform1i(shadowsEntity, shadowEntityId);
            GL33C.glDrawArraysInstanced(GL33C.GL_POINTS, 0, 4, shadowQuads);
            GL33C.glEndTransformFeedback();
            offset = shadowQuads * 4L * VERTEX_BYTES;
        }
        if (offset < bytes) {
            pointNormals(expandVao, InstancedDraw.meshes, InstancedDraw.extra);
            pointNormals(expandAnimatedVao, animatedMeshes, animatedExtra);
            GlStateManager._glBindBuffer(GL33C.GL_ARRAY_BUFFER, instanceBuffer);
            begin(items, itemsBase, offset, bytes - offset);
            GL33C.glUniform1i(itemsPack, pack ? 1 : 0);
            GL33C.glUniform1i(itemsTurned, 0);
            turning = false;
            for (int i = 0; i < LAYERS.size(); i++) if (!LAYERS.get(i).instanced) expand(LAYERS.get(i), false);
            for (int i = 0; i < LAYERS.size(); i++) if (LAYERS.get(i).foilQuads > 0) expand(LAYERS.get(i), true);
            GL33C.glEndTransformFeedback();
        }
        GL33C.glDisable(GL33C.GL_RASTERIZER_DISCARD);
        GL33C.glBindBufferBase(GL33C.GL_TRANSFORM_FEEDBACK_BUFFER, 0, 0);
        if (HeldQuads.count > 0) {
            int size = HeldQuads.count * 4 * VERTEX_BYTES;
            ByteBuffer vertices = InstancedDraw.staging(size);
            vertices.asIntBuffer().put(HeldQuads.vertices, 0, size / 4);
            GlStateManager._glBindBuffer(GL33C.GL_ARRAY_BUFFER, target.buffer);
            GL33C.glBufferSubData(GL33C.GL_ARRAY_BUFFER, firstHeldQuad * 4L * VERTEX_BYTES, vertices);
        }
    }

    private static void begin(int program, int base, long offset, long size) {
        GlStateManager._glUseProgram(program);
        GL33C.glUniformMatrix4fv(base, false, MATRIX);
        GL33C.glBindBufferRange(GL33C.GL_TRANSFORM_FEEDBACK_BUFFER, 0, target.buffer, offset, size);
        GL33C.glBeginTransformFeedback(GL33C.GL_POINTS);
    }

    static final int TURN_BYTES = ItemMesh.TURN_INTS * 4;
    private static boolean turning;

    static void pointTurns(int first, int second, int third, long at) {
        GL33C.glVertexAttribPointer(first, 3, GL33C.GL_FLOAT, false, TURN_BYTES, at);
        GL33C.glVertexAttribPointer(second, 3, GL33C.GL_FLOAT, false, TURN_BYTES, at + 12);
        GL33C.glVertexAttribPointer(third, 3, GL33C.GL_FLOAT, false, TURN_BYTES, at + 24);
    }

    private static void expand(Layer layer, boolean foil) {
        for (int i = 0; i < layer.meshes.size(); i++) {
            ItemMesh mesh = layer.meshes.get(i), item = mesh.item;
            int count = foil ? item.foilCount : item.plainCount;
            if (count == 0) continue;
            long at = (long) (foil ? item.firstInstance + item.plainCount : item.firstInstance) * InstancedDraw.INSTANCE_BYTES;
            GlStateManager._glBindVertexArray(mesh.animated ? expandAnimatedVao : expandVao);
            InstancedDraw.pointInstances(at);
            GL33C.glVertexAttribIPointer(IDS, 3, GL33C.GL_SHORT, InstancedDraw.INSTANCE_BYTES, at + 28);
            if (item.turned) pointTurns(5, 7, 8, turnsAt + (long) item.firstTurn * TURN_BYTES);
            if (item.turned != turning) {
                turning = item.turned;
                GL33C.glUniform1i(itemsTurned, turning ? 1 : 0);
            }
            GL33C.glDrawArraysInstanced(GL33C.GL_POINTS, mesh.baseVertex, mesh.quads * 4, count);
        }
    }

    private static void sort(Matrix4f base, int quads) {
        Vector3f eye = base.invertAffine(new Matrix4f()).getTranslation(new Vector3f());
        if (sorted.length < quads * 6) sorted = new int[Math.max(sorted.length * 2, quads * 6)];
        for (int l = 0; l < LAYERS.size(); l++) {
            Layer layer = LAYERS.get(l);
            if (!layer.sorted) continue;
            QuadSorter.begin();
            int plain = layer.firstPlainQuad, foil = layer.firstFoilQuad;
            for (int i = 0; i < layer.meshes.size(); i++) {
                ItemMesh mesh = layer.meshes.get(i), item = mesh.item;
                QuadSorter.add(mesh, item.plain, item.plainCount, plain, eye);
                QuadSorter.add(mesh, item.foil, item.foilCount, foil, eye);
                plain += item.plainCount * mesh.quads;
                foil += item.foilCount * mesh.quads;
            }
            if (layer == held) HeldQuads.addTo(firstHeldQuad);
            QuadSorter.finish(sorted, layer.firstSortedQuad * 6);
        }
        ByteBuffer bytes = InstancedDraw.staging(quads * 24);
        bytes.asIntBuffer().put(sorted, 0, quads * 6);
        GlStateManager._glBindBuffer(GL33C.GL_ARRAY_BUFFER, sortedBuffer);
        GL33C.glBufferData(GL33C.GL_ARRAY_BUFFER, bytes, GL33C.GL_STREAM_DRAW);
    }

    private static boolean canInstance(RenderType type) {
        if (!pack) return false;
        IrisCompat.beginEntities();
        type.setupRenderState();
        ShaderInstance shader = RenderSystem.getShader();
        type.clearRenderState();
        IrisCompat.endEntities();
        return shader != null && PackPatcher.slots(shader) != null;
    }

    static void drawOpaque() {
        for (int i = 0; i < LAYERS.size(); i++) if (LAYERS.get(i).opaque) draw(LAYERS.get(i));
    }

    static void drawTranslucent() {
        if (shadowQuads > 0) draw(InstancedDraw.SHADOW, () -> drawExpanded(0, shadowQuads, false));
        for (int i = 0; i < LAYERS.size(); i++) {
            Layer layer = LAYERS.get(i);
            if (!layer.opaque && !layer.late) draw(layer);
        }
    }

    static void drawLate() {
        for (int i = 0; i < LAYERS.size(); i++) if (LAYERS.get(i).late) draw(LAYERS.get(i));
        if (target == SHADOW_MAP) return;
        for (int i = 0; i < LAYERS.size(); i++) {
            Layer layer = LAYERS.get(i);
            if (layer.foilQuads > 0) draw(layer.foilType, () -> drawExpanded(layer.firstFoilQuad, layer.foilQuads, false));
        }
    }

    private static void draw(Layer layer) {
        draw(layer.type, () -> {
            if (layer.sorted) {
                drawSorted(layer.firstSortedQuad, sortedQuads(layer));
                return;
            }
            if (layer.instanced) drawInstances(layer);
            else if (layer.plainQuads > 0) drawExpanded(layer.firstPlainQuad, layer.plainQuads, layer.lines);
            if (layer.foilQuads > 0) drawExpanded(layer.firstFoilQuad, layer.foilQuads, layer.lines);
        });
    }

    private static void draw(RenderType type, Runnable content) {
        BufferUploader.invalidate();
        if (pack) IrisCompat.beginEntities();
        type.setupRenderState();
        shader = RenderSystem.getShader(); // Iris swaps in the shader pack's program here
        if (shader != null) {
            shader.setDefaultUniforms(type.mode(), RenderSystem.getModelViewMatrix(), RenderSystem.getProjectionMatrix(), Minecraft.getInstance().getWindow());
            shader.apply();
            content.run();
            shader.clear();
        }
        type.clearRenderState();
        if (pack) IrisCompat.endEntities();
        unbind();
    }

    private static ShaderInstance shader;

    private static void drawExpanded(int firstQuad, int quads, boolean lines) {
        bindExpanded(firstQuad);
        RenderSystem.AutoStorageIndexBuffer indices = RenderSystem.getSequentialBuffer(lines ? VertexFormat.Mode.LINES : VertexFormat.Mode.QUADS);
        indices.bind(quads * 6);
        RenderSystem.drawElements(GL33C.GL_TRIANGLES, quads * 6, indices.type().asGLType);
    }

    private static void drawSorted(int firstQuad, int quads) {
        bindExpanded(0);
        GlStateManager._glBindBuffer(GL33C.GL_ELEMENT_ARRAY_BUFFER, sortedBuffer);
        GL33C.glDrawElements(primitive(), quads * 6, GL33C.GL_UNSIGNED_INT, firstQuad * 24L);
    }

    private static void bindExpanded(int firstQuad) {
        GlStateManager._glBindVertexArray(drawVao);
        GlStateManager._glBindBuffer(GL33C.GL_ARRAY_BUFFER, target.buffer);
        pointVertices(shader.getVertexFormat(), firstQuad * 4L * VERTEX_BYTES);
    }

    private static int primitive() {
        return pack && IrisCompat.usesTessellation() ? GL_PATCHES : GL33C.GL_TRIANGLES;
    }

    private static void drawInstances(Layer layer) {
        PackPatcher.Slots slots = PackPatcher.slots(shader);
        if (slots == null) return;
        GlStateManager._glBindVertexArray(instancedVao);
        for (int i = 0; i < 16; i++) GL33C.glDisableVertexAttribArray(i);

        GlStateManager._glBindBuffer(GL33C.GL_ARRAY_BUFFER, InstancedDraw.meshes.id);
        int stride = InstancedDraw.VERTEX_BYTES;
        int index = enable(slots.position(), 0);
        if (index >= 0) GL33C.glVertexAttribPointer(index, 3, GL33C.GL_FLOAT, false, stride, 0);
        index = enable(slots.uv(), 0);
        if (index >= 0) GL33C.glVertexAttribPointer(index, 2, GL33C.GL_FLOAT, false, stride, 12);
        index = enable(slots.color(), 0);
        if (index >= 0) GL33C.glVertexAttribPointer(index, 4, GL33C.GL_UNSIGNED_BYTE, true, stride, 24);
        index = enable(slots.slot(), 0);
        if (index >= 0) GL33C.glVertexAttribIPointer(index, 1, GL33C.GL_UNSIGNED_INT, stride, 20);
        GlStateManager._glBindBuffer(GL33C.GL_ARRAY_BUFFER, InstancedDraw.extra.id);
        index = enable(slots.middle(), 0);
        if (index >= 0) GL33C.glVertexAttribPointer(index, 2, GL33C.GL_FLOAT, false, EXTRA_BYTES, 0);
        index = enable(slots.tangent(), 0);
        if (index >= 0) GL33C.glVertexAttribPointer(index, 4, GL33C.GL_BYTE, false, EXTRA_BYTES, 8);
        index = enable(slots.normal(), 0);
        if (index >= 0) GL33C.glVertexAttribPointer(index, 3, GL33C.GL_BYTE, true, EXTRA_BYTES, 12);
        index = slots.overlay();
        if (index >= 0) GL33C.glVertexAttribI2i(index, 0, 10); // OverlayTexture.NO_OVERLAY

        GlStateManager._glBindBuffer(GL33C.GL_ARRAY_BUFFER, instanceBuffer);
        int place = enable(slots.place(), 1), tints = enable(slots.tints(), 1);
        int light = enable(slots.light(), 1), ids = enable(slots.ids(), 1);
        GL33C.glUniform1i(slots.mode(), 1);
        GL33C.glUniformMatrix4fv(slots.base(), false, MATRIX);
        int primitive = primitive();
        int bytes = InstancedDraw.INSTANCE_BYTES;
        for (int i = 0; i < layer.meshes.size(); i++) {
            ItemMesh mesh = layer.meshes.get(i);
            int count = mesh.item.plainCount;
            if (count == 0) continue;
            long at = (long) mesh.item.firstInstance * bytes;
            if (place >= 0) GL33C.glVertexAttribIPointer(place, 4, GL33C.GL_UNSIGNED_INT, bytes, at);
            if (light >= 0) GL33C.glVertexAttribIPointer(light, 2, GL33C.GL_SHORT, bytes, at + 16);
            if (tints >= 0) GL33C.glVertexAttribIPointer(tints, 2, GL33C.GL_UNSIGNED_INT, bytes, at + 20);
            if (ids >= 0) GL33C.glVertexAttribIPointer(ids, 3, GL33C.GL_UNSIGNED_SHORT, bytes, at + 28);
            GL33C.glDrawElementsInstancedBaseVertex(primitive, mesh.quads * 6, GL33C.GL_UNSIGNED_SHORT, 0, count, mesh.baseVertex);
        }
        GL33C.glUniform1i(slots.mode(), 0); // other entities use the same program without instances
    }

    private static int enable(int index, int divisor) {
        if (index >= 0) {
            GL33C.glEnableVertexAttribArray(index);
            InstancedDraw.divisor(index, divisor);
        }
        return index;
    }

    /** Vanilla binds each attribute to its index in the program's vertex format. */
    private static void pointVertices(VertexFormat format, long offset) {
        List<String> names = format.getElementAttributeNames();
        for (int i = 0; i < 12; i++) {
            boolean known = true;
            switch (i < names.size() ? names.get(i) : "") {
                case "Position" -> GL33C.glVertexAttribPointer(i, 3, GL33C.GL_FLOAT, false, VERTEX_BYTES, offset);
                case "Color" -> GL33C.glVertexAttribPointer(i, 4, GL33C.GL_UNSIGNED_BYTE, true, VERTEX_BYTES, offset + 12);
                case "UV0" -> GL33C.glVertexAttribPointer(i, 2, GL33C.GL_FLOAT, false, VERTEX_BYTES, offset + 16);
                case "UV2" -> GL33C.glVertexAttribIPointer(i, 2, GL33C.GL_SHORT, VERTEX_BYTES, offset + 24);
                case "Normal" -> GL33C.glVertexAttribPointer(i, 3, GL33C.GL_BYTE, true, VERTEX_BYTES, offset + 28);
                case "iris_Entity" -> GL33C.glVertexAttribIPointer(i, 3, GL33C.GL_UNSIGNED_SHORT, VERTEX_BYTES, offset + 32);
                case "mc_midTexCoord" -> GL33C.glVertexAttribPointer(i, 2, GL33C.GL_FLOAT, false, VERTEX_BYTES, offset + 40);
                case "at_tangent" -> GL33C.glVertexAttribPointer(i, 4, GL33C.GL_BYTE, false, VERTEX_BYTES, offset + 48);
                case "UV1" -> GL33C.glVertexAttribIPointer(i, 2, GL33C.GL_BYTE, VERTEX_BYTES, offset + 38);
                default -> known = false;
            }
            if (known) GL33C.glEnableVertexAttribArray(i);
            else GL33C.glDisableVertexAttribArray(i);
        }
    }

    private static void unbind() {
        GlStateManager._glBindVertexArray(0);
        GlStateManager._glBindBuffer(GL33C.GL_ARRAY_BUFFER, 0);
        GlStateManager._glUseProgram(0);
    }
}
