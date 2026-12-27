package org.texboobcat.better2d.render;

import com.mojang.blaze3d.platform.GlStateManager;
import java.nio.ByteBuffer;
import java.util.Arrays;
import org.lwjgl.opengl.GL33C;

final class MeshBuffer {
    final int id = GL33C.glGenBuffers();
    int[] data = new int[1 << 14];
    int size;
    private int uploaded, capacity;
    private final boolean brief;
    private int peak, clears;

    MeshBuffer(boolean brief) {
        this.brief = brief;
    }

    void append(int[] more) {
        if (size + more.length > data.length) data = Arrays.copyOf(data, Math.max(data.length * 2, size + more.length));
        System.arraycopy(more, 0, data, size, more.length);
        size += more.length;
    }

    void clear() {
        peak = Math.max(peak, size);
        if (++clears >= 600) {
            if (data.length > Math.max(1 << 14, peak * 4)) data = new int[Math.max(1 << 14, peak * 2)];
            clears = 0;
            peak = 0;
        }
        size = 0;
        uploaded = 0;
        capacity = 0; // frames the GPU is still drawing keep the old storage
    }

    void upload() {
        if (uploaded == size) return;
        GlStateManager._glBindBuffer(GL33C.GL_ARRAY_BUFFER, id);
        if (capacity < size) {
            capacity = brief ? size * 5 / 4 : data.length;
            uploaded = 0;
            GL33C.glBufferData(GL33C.GL_ARRAY_BUFFER, capacity * 4L, GL33C.GL_DYNAMIC_DRAW);
        }
        // Only writes where no earlier draw has read
        ByteBuffer bytes = InstancedDraw.staging((size - uploaded) * 4);
        bytes.asIntBuffer().put(data, uploaded, size - uploaded);
        GL33C.glBufferSubData(GL33C.GL_ARRAY_BUFFER, uploaded * 4L, bytes);
        uploaded = size;
    }
}
