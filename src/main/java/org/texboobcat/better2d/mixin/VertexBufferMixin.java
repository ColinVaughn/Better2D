package org.texboobcat.better2d.mixin;

import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.nio.ByteBuffer;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL33C;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.better2d.render.CapturedItems;

@Mixin(VertexBuffer.class)
abstract class VertexBufferMixin {
    @Shadow
    private int vertexBufferId;
    @Shadow
    private VertexFormat format;
    @Shadow
    private VertexFormat.Mode mode;
    @Unique
    private ByteBuffer better2d$contents;

    @Inject(method = "upload", at = @At("HEAD"))
    private void better2d$forget(CallbackInfo ci) {
        better2d$contents = null;
    }

    @Inject(method = "_drawWithShader", at = @At("HEAD"), cancellable = true)
    private void better2d$record(Matrix4f view, Matrix4f projection, ShaderInstance shader, CallbackInfo ci) {
        if (!CapturedItems.isRecording()) return;
        if (better2d$contents == null && format != null) {
            int bound = GL33C.glGetInteger(GL33C.GL_COPY_READ_BUFFER);
            GL33C.glBindBuffer(GL33C.GL_COPY_READ_BUFFER, vertexBufferId);
            int size = GL33C.glGetBufferParameteri(GL33C.GL_COPY_READ_BUFFER, GL33C.GL_BUFFER_SIZE);
            if (!CapturedItems.isBig(size / format.getVertexSize())) {
                better2d$contents = BufferUtils.createByteBuffer(size);
                GL33C.glGetBufferSubData(GL33C.GL_COPY_READ_BUFFER, 0, better2d$contents);
            }
            GL33C.glBindBuffer(GL33C.GL_COPY_READ_BUFFER, bound);
        }
        if (better2d$contents == null) CapturedItems.interceptDraw();
        else CapturedItems.recordBuffer(better2d$contents, format, mode, view, projection, shader);
        ci.cancel();
    }

    @Inject(method = "draw", at = @At("HEAD"), cancellable = true)
    private void better2d$intercept(CallbackInfo ci) {
        if (CapturedItems.interceptDraw()) ci.cancel();
    }
}
