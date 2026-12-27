package org.texboobcat.better2d.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import net.minecraft.client.renderer.RenderType;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL33C;

/**
 * Silhouettes of glowing items. Vanilla turns whatever is in its outline target into outlines, with or without a
 * shader pack, so this draws into that target with vanilla's render types.
 */
final class OutlineDraw {
    private static final String VERTEX = """
        #version 150
        in vec3 Position;
        in vec2 UV0;
        in vec3 Offset;
        in vec3 SinCos;
        in vec4 Tint0;
        in vec3 Third; // means nothing unless there is a matrix
        in vec4 Tint1; // zero, or the second column of a matrix of which SinCos is the first
        uniform mat4 ModelViewMat;
        uniform mat4 ProjMat;
        out vec4 vertexColor;
        out vec2 texCoord0;

        void main() {
            vec3 pos = Tint1.xyz == vec3(0.0)
                ? vec3(SinCos.y * Position.x + SinCos.x * Position.z, Position.y, SinCos.y * Position.z - SinCos.x * Position.x)
                : mat3(SinCos, Tint1.xyz, Third) * Position;
            pos += Offset;
            gl_Position = ProjMat * ModelViewMat * vec4(pos, 1.0);
            vertexColor = Tint0;
            texCoord0 = UV0;
        }
        """;
    private static final String FRAGMENT = """
        #version 150
        uniform sampler2D Sampler0;
        uniform vec4 ColorModulator;
        in vec4 vertexColor;
        in vec2 texCoord0;
        out vec4 fragColor;

        void main() {
            if (texture(Sampler0, texCoord0).a == 0.0) discard;
            fragColor = vec4(ColorModulator.rgb * vertexColor.rgb, ColorModulator.a);
        }
        """;

    private static final String[] ATTRIBUTES = {"Position", "UV0", "NormalSlot", "Color", "Offset", "SinCos", "Third", "Tint0", "Tint1"};

    private static Boolean available;
    private static Program program;
    private static int stillVao, animatedVao, instanceBuffer;

    private OutlineDraw() {
    }

    static boolean available() {
        if (available == null) available = LayerDraw.available() && create();
        return available;
    }

    private static boolean create() {
        program = Program.link(VERTEX, FRAGMENT, ATTRIBUTES);
        if (program == null) return false;
        BufferUploader.invalidate();
        instanceBuffer = GL33C.glGenBuffers();
        stillVao = InstancedDraw.createVao(InstancedDraw.meshes.id, instanceBuffer);
        animatedVao = InstancedDraw.createVao(LayerDraw.animatedMeshes.id, instanceBuffer);
        GlStateManager._glBindVertexArray(0);
        GlStateManager._glBindBuffer(GL33C.GL_ARRAY_BUFFER, 0);
        return true;
    }

    private static void drawPlainly(RenderType type, List<ItemMesh> meshes) {
        int vertices = 0;
        for (ItemMesh mesh : meshes) vertices += mesh.quads * 4 * mesh.item.outlineCount;
        if (vertices == 0) return;
        try (ByteBufferBuilder bytes = new ByteBufferBuilder(vertices * type.format().getVertexSize())) {
            BufferBuilder out = new BufferBuilder(bytes, type.mode(), type.format());
            for (ItemMesh mesh : meshes) {
                int[] data = (mesh.animated ? LayerDraw.animatedMeshes : InstancedDraw.meshes).data, instances = mesh.item.outlines;
                Vector3f a = new Vector3f(), b = new Vector3f(0F, 1F, 0F), c = new Vector3f();
                for (int i = 0; i < mesh.item.outlineCount * ItemMesh.INSTANCE_INTS; i += ItemMesh.INSTANCE_INTS) {
                    float dx = Float.intBitsToFloat(instances[i]), dy = Float.intBitsToFloat(instances[i + 1]), dz = Float.intBitsToFloat(instances[i + 2]);
                    float sin = (short) instances[i + 3] / 32767F, cos = (instances[i + 3] >> 16) / 32767F;
                    int abgr = instances[i + 5];
                    if (mesh.item.turned) {
                        QuadSorter.columns(mesh.item.outlineTurns, i / ItemMesh.INSTANCE_INTS, a, b, c);
                    } else {
                        a.set(cos, 0F, -sin);
                        c.set(sin, 0F, cos);
                    }
                    for (int v = 0; v < mesh.quads * 4; v++) {
                        int at = (mesh.baseVertex + v) * ItemMesh.VERTEX_INTS;
                        float x = Float.intBitsToFloat(data[at]), y = Float.intBitsToFloat(data[at + 1]), z = Float.intBitsToFloat(data[at + 2]);
                        out.addVertex(a.x * x + b.x * y + c.x * z + dx, a.y * x + b.y * y + c.y * z + dy, a.z * x + b.z * y + c.z * z + dz)
                            .setUv(Float.intBitsToFloat(data[at + 3]), Float.intBitsToFloat(data[at + 4]))
                            .setColor(abgr & 255, abgr >> 8 & 255, abgr >> 16 & 255, 255);
                    }
                }
            }
            type.draw(out.buildOrThrow());
        }
    }

    static void draw(List<ItemMesh> items) {
        int instances = 0, turns = 0;
        Map<RenderType, List<ItemMesh>> byType = new LinkedHashMap<>();
        for (ItemMesh item : items) {
            item.firstOutline = instances;
            instances += item.outlineCount;
            item.firstTurn = turns;
            if (item.turned) turns += item.outlineCount;
            for (ItemMesh mesh = item; mesh != null; mesh = mesh.next) {
                if (!mesh.hasOutline || mesh.layer.lines || mesh.layer.type.outline().isEmpty()) continue;
                byType.computeIfAbsent(mesh.layer.type.outline().get(), type -> new ArrayList<>()).add(mesh);
            }
        }
        if (CoreShaders.outlineReplaced) {
            byType.forEach(OutlineDraw::drawPlainly);
            return;
        }
        BufferUploader.invalidate();
        GlStateManager._glBindVertexArray(stillVao);
        InstancedDraw.uploadMeshes(false);
        LayerDraw.uploadAnimated();
        long turnsAt = (long) instances * InstancedDraw.INSTANCE_BYTES;
        ByteBuffer bytes = InstancedDraw.staging(instances * InstancedDraw.INSTANCE_BYTES + turns * LayerDraw.TURN_BYTES);
        IntBuffer ints = bytes.asIntBuffer();
        for (ItemMesh item : items) ints.put(item.outlines, 0, item.outlineCount * ItemMesh.INSTANCE_INTS);
        for (ItemMesh item : items) if (item.turned) ints.put(item.outlineTurns, 0, item.outlineCount * ItemMesh.TURN_INTS);
        GlStateManager._glBindBuffer(GL33C.GL_ARRAY_BUFFER, instanceBuffer);
        GL33C.glBufferData(GL33C.GL_ARRAY_BUFFER, bytes, GL33C.GL_STREAM_DRAW);

        byType.forEach((type, meshes) -> {
            type.setupRenderState();
            InstancedDraw.bindTexture(0);
            program.use(false);
            for (ItemMesh mesh : meshes) {
                GlStateManager._glBindVertexArray(mesh.animated ? animatedVao : stillVao);
                InstancedDraw.pointInstances((long) mesh.item.firstOutline * InstancedDraw.INSTANCE_BYTES);
                if (mesh.item.turned) LayerDraw.pointTurns(5, 8, 6, turnsAt + (long) mesh.item.firstTurn * LayerDraw.TURN_BYTES);
                GL33C.glDrawElementsInstancedBaseVertex(GL33C.GL_TRIANGLES, mesh.quads * 6, GL33C.GL_UNSIGNED_SHORT, 0, mesh.item.outlineCount, mesh.baseVertex);
            }
            type.clearRenderState();
        });
        GlStateManager._glBindVertexArray(0);
        GlStateManager._glBindBuffer(GL33C.GL_ARRAY_BUFFER, 0);
        GlStateManager._glUseProgram(0);
    }
}
