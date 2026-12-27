package org.texboobcat.better2d.render;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;

/**
 * Items vanilla has drawn for other entities: held, worn, framed, thrown. Glass writes depth, so drawing either those
 * or our dropped glass first would cut holes in the other. With dropped glass in view, these faces are sorted with it.
 */
public final class HeldQuads {
    private static final int VANILLA_BYTES = 36, INTS = LayerDraw.VERTEX_BYTES / 4;

    private static boolean taking;
    private static Runnable whenTaken;
    private static boolean ready;
    static int count;
    static int[] vertices = new int[0];

    private HeldQuads() {
    }

    /**
     * Iris holds everything back and draws it in its own order. This draws it now, with our items where these faces come:
     * after mobs, before glint.
     */
    static void drawAllWith(Runnable items) {
        count = 0;
        ready = true;
        taking = true;
        whenTaken = items;
        try {
            Minecraft.getInstance().renderBuffers().bufferSource().endBatch();
            taken();
        } finally {
            taking = false;
            ready = false;
            whenTaken = null;
        }
    }

    private static void taken() {
        Runnable items = whenTaken;
        if (items == null) return;
        taking = false;
        whenTaken = null;
        items.run();
        ready = false;
    }

    static void take() {
        if (ready) return;
        count = 0;
        taking = true;
        try {
            Minecraft.getInstance().renderBuffers().bufferSource().endBatch(Sheets.translucentCullBlockSheet());
        } finally {
            taking = false;
        }
    }

    public static boolean onDraw(RenderType type, MeshData mesh) {
        if (!taking || type != Sheets.translucentCullBlockSheet()) return false;
        MeshData.DrawState state = mesh.drawState();
        if (state.format() != DefaultVertexFormat.NEW_ENTITY || state.mode() != VertexFormat.Mode.QUADS) return false;
        int first = count * 4, added = state.vertexCount();
        if (vertices.length < (first + added) * INTS) vertices = java.util.Arrays.copyOf(vertices, Math.max(vertices.length * 2, (first + added) * INTS));
        ByteBuffer in = mesh.vertexBuffer().order(ByteOrder.nativeOrder());
        int start = in.position();
        for (int v = 0; v < added; v++) {
            int from = start + v * VANILLA_BYTES, to = (first + v) * INTS;
            for (int i = 0; i < 6; i++) vertices[to + i] = in.getInt(from + i * 4); // position, color, uv
            vertices[to + 6] = in.getInt(from + 28); // light
            vertices[to + 7] = in.getInt(from + 32); // normal
            int overlay = in.getInt(from + 24);
            vertices[to + 9] = (overlay & 255) << 16 | (overlay >> 16 & 255) << 24;
        }
        count += added / 4;
        mesh.close();
        taken();
        return true;
    }

    static void addTo(int firstQuad) {
        for (int i = 0; i < count; i++) {
            int a = i * 4 * INTS, c = a + 2 * INTS;
            QuadSorter.add(middle(a, c), middle(a + 1, c + 1), middle(a + 2, c + 2), firstQuad + i);
        }
    }

    private static float middle(int a, int b) {
        return (Float.intBitsToFloat(vertices[a]) + Float.intBitsToFloat(vertices[b])) * 0.5F;
    }
}
