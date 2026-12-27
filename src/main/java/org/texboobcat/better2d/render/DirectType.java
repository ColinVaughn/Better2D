package org.texboobcat.better2d.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL33C;

/** Render type for something drawn without one, built from the GL state its renderer set by hand. */
final class DirectType extends RenderType {
    private record State(ShaderInstance shader, VertexFormat format, VertexFormat.Mode mode, int texture0, int texture1, int texture2, int color,
                         Matrix4f textureMatrix, float lineWidth, boolean blend, int sourceColor, int targetColor, int sourceAlpha, int targetAlpha, boolean depthTest, int depthFunction, boolean depthMask, boolean cull) {
        void apply() {
            RenderSystem.setShader(() -> shader);
            RenderSystem.setShaderTexture(0, texture0);
            RenderSystem.setShaderTexture(1, texture1);
            RenderSystem.setShaderTexture(2, texture2);
            RenderSystem.setShaderColor((color & 255) / 255F, (color >> 8 & 255) / 255F, (color >> 16 & 255) / 255F, (color >>> 24) / 255F);
            RenderSystem.setTextureMatrix(textureMatrix);
            RenderSystem.lineWidth(lineWidth);
            if (blend) RenderSystem.enableBlend();
            else RenderSystem.disableBlend();
            RenderSystem.blendFuncSeparate(sourceColor, targetColor, sourceAlpha, targetAlpha);
            if (depthTest) RenderSystem.enableDepthTest();
            else RenderSystem.disableDepthTest();
            RenderSystem.depthFunc(depthFunction);
            RenderSystem.depthMask(depthMask);
            if (cull) RenderSystem.enableCull();
            else RenderSystem.disableCull();
        }

    }

    static void reset() {
        RenderSystem.setShaderColor(1F, 1F, 1F, 1F);
        RenderSystem.resetTextureMatrix();
        RenderSystem.lineWidth(1F);
        RenderSystem.disableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableDepthTest();
        RenderSystem.depthFunc(GL33C.GL_LEQUAL);
        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
    }

    private static final Map<State, DirectType> ALL = new HashMap<>();

    private DirectType(State state) {
        super("better2d_direct", state.format, state.mode, 256, false, state.blend, state::apply, DirectType::reset);
    }

    static DirectType current(ShaderInstance shader, VertexFormat format, VertexFormat.Mode mode) {
        if (shader == null || shader.getName().contains(":") && !shader.getName().startsWith("minecraft:")) return null;
        if (GL33C.glIsEnabled(GL33C.GL_POLYGON_OFFSET_FILL) || GL33C.glIsEnabled(GL33C.GL_STENCIL_TEST) || GL33C.glIsEnabled(GL33C.GL_COLOR_LOGIC_OP)) return null;
        float[] c = RenderSystem.getShaderColor();
        int color = 0;
        for (int i = 0; i < 4; i++) color |= Math.round(Math.max(0F, Math.min(1F, c[i])) * 255F) << i * 8;
        State state = new State(shader, format, mode,
            RenderSystem.getShaderTexture(0), RenderSystem.getShaderTexture(1), RenderSystem.getShaderTexture(2), color,
            new Matrix4f(RenderSystem.getTextureMatrix()), RenderSystem.getShaderLineWidth(),
            GL33C.glIsEnabled(GL33C.GL_BLEND), GlStateManager._getInteger(GL33C.GL_BLEND_SRC_RGB), GlStateManager._getInteger(GL33C.GL_BLEND_DST_RGB),
            GlStateManager._getInteger(GL33C.GL_BLEND_SRC_ALPHA), GlStateManager._getInteger(GL33C.GL_BLEND_DST_ALPHA),
            GL33C.glIsEnabled(GL33C.GL_DEPTH_TEST), GlStateManager._getInteger(GL33C.GL_DEPTH_FUNC), GL33C.glGetBoolean(GL33C.GL_DEPTH_WRITEMASK), GL33C.glIsEnabled(GL33C.GL_CULL_FACE));
        if (ALL.size() > 256) ALL.clear();
        return ALL.computeIfAbsent(state, DirectType::new);
    }

    static boolean isUsual() {
        return RenderSystem.getTextureMatrix().equals(IDENTITY, 1.0E-6F) && !GL33C.glIsEnabled(GL33C.GL_POLYGON_OFFSET_FILL)
            && !GL33C.glIsEnabled(GL33C.GL_STENCIL_TEST) && !GL33C.glIsEnabled(GL33C.GL_COLOR_LOGIC_OP);
    }

    private static final Matrix4f IDENTITY = new Matrix4f();

    static void clear() {
        ALL.clear();
    }
}
