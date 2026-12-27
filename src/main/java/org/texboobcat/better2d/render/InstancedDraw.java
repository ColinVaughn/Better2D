package org.texboobcat.better2d.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.List;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.opengl.ARBInstancedArrays;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryUtil;
import org.texboobcat.better2d.Better2D;
import org.texboobcat.better2d.compat.Compat;

/**
 * All meshes share one vertex buffer and all instances one instance buffer, so a frame's dropped items cost one
 * instanced draw per distinct model.
 *
 * <p>glMultiDrawElementsIndirect was no faster with 400 distinct models, and side faces went missing on an Intel Arc
 * driver.
 */
final class InstancedDraw {
    static final int VERTEX_BYTES = ItemMesh.VERTEX_INTS * 4;
    static final int INSTANCE_BYTES = ItemMesh.INSTANCE_INTS * 4;

    private static final String VERTEX = """
        #version 150
        in vec3 Position;
        in vec2 UV0;
        in vec4 NormalSlot;
        in vec4 Color;
        in vec3 Offset;
        in vec2 SinCos;
        in ivec2 Light;
        in vec4 Tint0;
        in vec4 Tint1;
        uniform sampler2D Sampler2;
        uniform mat4 ModelViewMat;
        uniform mat4 ProjMat;
        uniform mat4 TextureMat;
        uniform int FogShape;
        uniform bool Glint;
        uniform vec3 Light0_Direction;
        uniform vec3 Light1_Direction;
        out float vertexDistance;
        out vec4 vertexColor;
        out vec2 texCoord0;

        vec3 spin(vec3 v) {
            return vec3(SinCos.y * v.x + SinCos.x * v.z, v.y, SinCos.y * v.z - SinCos.x * v.x);
        }

        void main() {
            vec3 pos = spin(Position) + Offset;
            gl_Position = ProjMat * ModelViewMat * vec4(pos, 1.0);
            vertexDistance = FogShape == 0 ? length(pos) : max(length(pos.xz), abs(pos.y));
            if (Glint) {
                vertexColor = vec4(1.0);
                texCoord0 = (TextureMat * vec4(UV0, 0.0, 1.0)).xy;
            } else {
                vec3 normal = spin(NormalSlot.xyz / 127.0);
                float light = max(0.0, dot(Light0_Direction, normal)) + max(0.0, dot(Light1_Direction, normal));
                vec4 tint = NormalSlot.w < 0.5 ? vec4(1.0) : NormalSlot.w < 1.5 ? Tint0 : Tint1;
                vertexColor = vec4(Color.rgb * tint.rgb * min(1.0, light * 0.6 + 0.4), tint.a) * texelFetch(Sampler2, Light / 16, 0);
                texCoord0 = UV0;
            }
        }
        """;
    private static final String FRAGMENT = """
        #version 150
        uniform sampler2D Sampler0;
        uniform vec4 ColorModulator;
        uniform float FogStart;
        uniform float FogEnd;
        uniform vec4 FogColor;
        uniform float GlintAlpha;
        uniform bool Glint;
        in float vertexDistance;
        in vec4 vertexColor;
        in vec2 texCoord0;
        out vec4 fragColor;

        void main() {
            vec4 color = texture(Sampler0, texCoord0) * vertexColor * ColorModulator;
            if (color.a < 0.1) discard;
            float fog = vertexDistance <= FogStart ? 0.0 : vertexDistance < FogEnd ? smoothstep(FogStart, FogEnd, vertexDistance) : 1.0;
            fragColor = Glint
                ? vec4(color.rgb * (1.0 - fog) * GlintAlpha, color.a)
                : vec4(mix(color.rgb, FogColor.rgb, fog * FogColor.a), color.a);
        }
        """;
    private static final String SHADOW_VERTEX = """
        #version 150
        in vec4 Bounds;
        in vec3 Offset;
        in vec2 AlphaRadius;
        uniform mat4 ModelViewMat;
        uniform mat4 ProjMat;
        uniform int FogShape;
        out float vertexDistance;
        out vec4 vertexColor;
        out vec2 texCoord0;

        void main() {
            // Corners in vanilla's winding: x0z0, x0z1, x1z1, x1z0
            vec2 corner = vec2(gl_VertexID < 2 ? Bounds.x : Bounds.y, gl_VertexID == 1 || gl_VertexID == 2 ? Bounds.w : Bounds.z);
            vec3 pos = vec3(Offset.x + corner.x, Offset.y, Offset.z + corner.y);
            gl_Position = ProjMat * ModelViewMat * vec4(pos, 1.0);
            vertexDistance = FogShape == 0 ? length(pos) : max(length(pos.xz), abs(pos.y));
            vertexColor = vec4(1.0, 1.0, 1.0, AlphaRadius.x);
            texCoord0 = 0.5 - corner / (2.0 * AlphaRadius.y);
        }
        """;
    private static final String SHADOW_FRAGMENT = """
        #version 150
        uniform sampler2D Sampler0;
        uniform vec4 ColorModulator;
        uniform float FogStart;
        uniform float FogEnd;
        uniform vec4 FogColor;
        in float vertexDistance;
        in vec4 vertexColor;
        in vec2 texCoord0;
        out vec4 fragColor;

        void main() {
            vec4 color = texture(Sampler0, clamp(texCoord0, 0.0, 1.0)) * vertexColor * ColorModulator;
            float fog = vertexDistance <= FogStart ? 0.0 : vertexDistance < FogEnd ? smoothstep(FogStart, FogEnd, vertexDistance) : 1.0;
            fragColor = vec4(mix(color.rgb, FogColor.rgb, fog * FogColor.a), color.a);
        }
        """;
    static final String[] SHADOW_ATTRIBUTES = {"Bounds", "Offset", "AlphaRadius"};
    static final RenderType SHADOW = RenderType.entityShadow(ResourceLocation.withDefaultNamespace("textures/misc/shadow.png"));
    static final String[] ATTRIBUTES = {"Position", "UV0", "NormalSlot", "Color", "Offset", "SinCos", "Light", "Tint0", "Tint1"};

    private static Boolean available;
    private static boolean arbDivisor;
    private static Program items;
    private static Program shadows;
    private static int shadowVao, shadowBuffer;
    static MeshBuffer meshes, extra;
    static int indexBuffer;
    private static int vao, instanceBuffer;

    private static int neededQuads, indexedQuads;

    private static ByteBuffer staging = MemoryUtil.memAlloc(1 << 16);

    private InstancedDraw() {
    }

    static boolean available() {
        if (available == null) available = create();
        return available;
    }

    private static boolean create() {
        GLCapabilities caps = GL.getCapabilities();
        // Minecraft asks for a 3.2 context and some drivers (Intel) return exactly that, so go by extension, not version
        if (!caps.GL_ARB_instanced_arrays && !caps.OpenGL33) {
            Better2D.LOG.warn("This GPU driver has no instanced arrays; dropped items keep vanilla rendering");
            return false;
        }
        arbDivisor = caps.GL_ARB_instanced_arrays;
        items = Program.link(VERTEX, FRAGMENT, ATTRIBUTES);
        shadows = Program.link(SHADOW_VERTEX, SHADOW_FRAGMENT, SHADOW_ATTRIBUTES);
        if (items == null || shadows == null) return false;

        BufferUploader.invalidate();
        meshes = new MeshBuffer(false);
        extra = new MeshBuffer(false);
        indexBuffer = GL33C.glGenBuffers();
        instanceBuffer = GL33C.glGenBuffers();
        vao = createVao(meshes.id, instanceBuffer);

        shadowVao = GL33C.glGenVertexArrays();
        shadowBuffer = GL33C.glGenBuffers();
        GlStateManager._glBindVertexArray(shadowVao);
        pointShadows(shadowBuffer);
        GlStateManager._glBindVertexArray(0);
        GlStateManager._glBindBuffer(GL33C.GL_ARRAY_BUFFER, 0);
        Better2D.LOG.info("Instanced item rendering ready");
        return true;
    }

    static int createVao(int meshBuffer, int instanceBuffer) {
        int vao = GL33C.glGenVertexArrays();
        GlStateManager._glBindVertexArray(vao);
        for (int i = 0; i < ATTRIBUTES.length; i++) GL33C.glEnableVertexAttribArray(i);
        pointMeshes(meshBuffer);
        GlStateManager._glBindBuffer(GL33C.GL_ARRAY_BUFFER, instanceBuffer);
        for (int i = 4; i < ATTRIBUTES.length; i++) divisor(i);
        pointInstances(0);
        GlStateManager._glBindBuffer(GL33C.GL_ELEMENT_ARRAY_BUFFER, indexBuffer);
        return vao;
    }

    /** Attributes 0 to 3 of the bound vertex array: mesh data. */
    static void pointMeshes(int buffer) {
        GlStateManager._glBindBuffer(GL33C.GL_ARRAY_BUFFER, buffer);
        GL33C.glVertexAttribPointer(0, 3, GL33C.GL_FLOAT, false, VERTEX_BYTES, 0);
        GL33C.glVertexAttribPointer(1, 2, GL33C.GL_FLOAT, false, VERTEX_BYTES, 12);
        GL33C.glVertexAttribPointer(2, 4, GL33C.GL_BYTE, false, VERTEX_BYTES, 20);
        GL33C.glVertexAttribPointer(3, 4, GL33C.GL_UNSIGNED_BYTE, true, VERTEX_BYTES, 24);
    }

    static void pointShadows(int buffer) {
        GlStateManager._glBindBuffer(GL33C.GL_ARRAY_BUFFER, buffer);
        for (int i = 0; i < SHADOW_ATTRIBUTES.length; i++) {
            GL33C.glEnableVertexAttribArray(i);
            divisor(i);
        }
        int stride = ShadowBatcher.INSTANCE_FLOATS * 4;
        GL33C.glVertexAttribPointer(0, 4, GL33C.GL_FLOAT, false, stride, 0);
        GL33C.glVertexAttribPointer(1, 3, GL33C.GL_FLOAT, false, stride, 16);
        GL33C.glVertexAttribPointer(2, 2, GL33C.GL_FLOAT, false, stride, 28);
    }

    static void divisor(int attribute) {
        divisor(attribute, 1);
    }

    static void divisor(int attribute, int divisor) {
        if (arbDivisor) ARBInstancedArrays.glVertexAttribDivisorARB(attribute, divisor);
        else GL33C.glVertexAttribDivisor(attribute, divisor);
    }

    /** Attributes 4 to 8, read from the buffer bound now. */
    static void pointInstances(long offset) {
        GL33C.glVertexAttribPointer(4, 3, GL33C.GL_FLOAT, false, INSTANCE_BYTES, offset);
        GL33C.glVertexAttribPointer(5, 2, GL33C.GL_SHORT, true, INSTANCE_BYTES, offset + 12);
        GL33C.glVertexAttribIPointer(6, 2, GL33C.GL_SHORT, INSTANCE_BYTES, offset + 16);
        GL33C.glVertexAttribPointer(7, 4, GL33C.GL_UNSIGNED_BYTE, true, INSTANCE_BYTES, offset + 20);
        GL33C.glVertexAttribPointer(8, 4, GL33C.GL_UNSIGNED_BYTE, true, INSTANCE_BYTES, offset + 24);
    }

    static void clearMeshes() {
        meshes.clear();
        extra.clear();
    }

    static void upload(ItemMesh mesh) {
        upload(mesh, meshes, extra);
    }

    static void upload(ItemMesh mesh, MeshBuffer meshes, MeshBuffer extra) {
        mesh.baseVertex = meshes.size / ItemMesh.VERTEX_INTS;
        meshes.append(mesh.vertices);
        extra.append(mesh.extra);
        mesh.vertices = null;
        mesh.extra = null;
        neededQuads = Math.max(neededQuads, mesh.quads);
    }

    static ByteBuffer staging(int bytes) {
        if (staging.capacity() < bytes) {
            MemoryUtil.memFree(staging);
            staging = MemoryUtil.memAlloc(Integer.highestOneBit(bytes) * 2);
        }
        return staging.clear().limit(bytes);
    }

    static void draw(List<ItemMesh> meshes) {
        BufferUploader.invalidate();
        if (ShadowBatcher.count > 0) drawShadows();
        if (!meshes.isEmpty()) drawItems(meshes);
        GlStateManager._glBindVertexArray(0);
        GlStateManager._glBindBuffer(GL33C.GL_ARRAY_BUFFER, 0);
        GlStateManager._glUseProgram(0);
    }

    private static void drawShadows() {
        uploadShadows(shadowBuffer);
        GlStateManager._glBindVertexArray(shadowVao);
        SHADOW.setupRenderState();
        bindTexture(0);
        shadows.use(false);
        GL33C.glDrawArraysInstanced(GL33C.GL_TRIANGLE_FAN, 0, 4, ShadowBatcher.count);
        SHADOW.clearRenderState();
    }

    static void uploadShadows(int buffer) {
        int floats = ShadowBatcher.count * ShadowBatcher.INSTANCE_FLOATS;
        ByteBuffer bytes = staging(floats * 4);
        bytes.asFloatBuffer().put(ShadowBatcher.instances, 0, floats);
        GlStateManager._glBindBuffer(GL33C.GL_ARRAY_BUFFER, buffer);
        GL33C.glBufferData(GL33C.GL_ARRAY_BUFFER, bytes, GL33C.GL_STREAM_DRAW);
    }

    private static void drawItems(List<ItemMesh> meshes) {
        int plain = 0, foil = 0;
        for (int i = 0; i < meshes.size(); i++) {
            ItemMesh mesh = meshes.get(i);
            plain += mesh.plainCount;
            foil += mesh.foilCount;
            for (TextureAtlasSprite sprite : mesh.sprites) Compat.markSpriteActive(sprite);
        }

        GlStateManager._glBindVertexArray(vao);
        uploadMeshes(false);

        // Instances of one mesh are contiguous, glinting ones last, so the glint pass can reuse them
        ByteBuffer bytes = staging((plain + foil) * INSTANCE_BYTES);
        IntBuffer ints = bytes.asIntBuffer();
        for (int i = 0; i < meshes.size(); i++) {
            ItemMesh mesh = meshes.get(i);
            ints.put(mesh.plain, 0, mesh.plainCount * ItemMesh.INSTANCE_INTS);
            ints.put(mesh.foil, 0, mesh.foilCount * ItemMesh.INSTANCE_INTS);
        }
        GlStateManager._glBindBuffer(GL33C.GL_ARRAY_BUFFER, instanceBuffer);
        GL33C.glBufferData(GL33C.GL_ARRAY_BUFFER, bytes, GL33C.GL_STREAM_DRAW);

        pass(Sheets.translucentCullBlockSheet(), meshes, false);
        if (foil > 0) pass(RenderType.glint(), meshes, true);
    }

    private static void pass(RenderType state, List<ItemMesh> meshes, boolean glint) {
        state.setupRenderState();
        bindTexture(0);
        if (!glint) bindTexture(2);
        items.use(glint);
        long first = 0;
        for (int i = 0; i < meshes.size(); i++) {
            ItemMesh mesh = meshes.get(i);
            int count = glint ? mesh.foilCount : mesh.plainCount + mesh.foilCount;
            if (count > 0) {
                pointInstances((first + (glint ? mesh.plainCount : 0)) * INSTANCE_BYTES);
                GL33C.glDrawElementsInstancedBaseVertex(GL33C.GL_TRIANGLES, mesh.quads * 6, GL33C.GL_UNSIGNED_SHORT, 0, count, mesh.baseVertex);
            }
            first += mesh.plainCount + mesh.foilCount;
        }
        state.clearRenderState();
    }

    static void bindTexture(int unit) {
        GlStateManager._activeTexture(GL33C.GL_TEXTURE0 + unit);
        GlStateManager._bindTexture(RenderSystem.getShaderTexture(unit));
        GlStateManager._activeTexture(GL33C.GL_TEXTURE0);
    }

    /** The bound vertex array must use {@link #indexBuffer}. */
    static void uploadMeshes(boolean withExtra) {
        meshes.upload();
        if (withExtra) extra.upload();
        if (indexedQuads < neededQuads) {
            indexedQuads = neededQuads;
            ByteBuffer bytes = staging(indexedQuads * 12);
            for (int quad = 0; quad < indexedQuads; quad++) {
                int v = quad * 4;
                bytes.putShort((short) v).putShort((short) (v + 1)).putShort((short) (v + 2));
                bytes.putShort((short) (v + 2)).putShort((short) (v + 3)).putShort((short) v);
            }
            GL33C.glBufferData(GL33C.GL_ELEMENT_ARRAY_BUFFER, bytes.flip(), GL33C.GL_STATIC_DRAW);
        }
    }
}
