package org.texboobcat.better2d.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL33C;
import org.texboobcat.better2d.Better2D;
import org.texboobcat.better2d.mixin.RenderSystemAccessor;

final class Program {
    private static final float[] MATRIX = new float[16];

    private final int id;
    private final int modelView, projection, texture, fogShape, glint, light0, light1, colorModulator, fogStart, fogEnd, fogColor, glintAlpha;

    private Program(int id) {
        this.id = id;
        this.modelView = GL33C.glGetUniformLocation(id, "ModelViewMat");
        this.projection = GL33C.glGetUniformLocation(id, "ProjMat");
        this.texture = GL33C.glGetUniformLocation(id, "TextureMat");
        this.fogShape = GL33C.glGetUniformLocation(id, "FogShape");
        this.glint = GL33C.glGetUniformLocation(id, "Glint");
        this.light0 = GL33C.glGetUniformLocation(id, "Light0_Direction");
        this.light1 = GL33C.glGetUniformLocation(id, "Light1_Direction");
        this.colorModulator = GL33C.glGetUniformLocation(id, "ColorModulator");
        this.fogStart = GL33C.glGetUniformLocation(id, "FogStart");
        this.fogEnd = GL33C.glGetUniformLocation(id, "FogEnd");
        this.fogColor = GL33C.glGetUniformLocation(id, "FogColor");
        this.glintAlpha = GL33C.glGetUniformLocation(id, "GlintAlpha");
        GlStateManager._glUseProgram(id);
        GL33C.glUniform1i(GL33C.glGetUniformLocation(id, "Sampler0"), 0);
        GL33C.glUniform1i(GL33C.glGetUniformLocation(id, "Sampler2"), 2);
        GlStateManager._glUseProgram(0);
    }

    static Program link(String vertexSource, String fragmentSource, String[] attributes) {
        int id = linkRaw(vertexSource, fragmentSource, attributes, null);
        return id == 0 ? null : new Program(id);
    }

    /**
     * @param captured vertex outputs to record with transform feedback, or null
     * @return 0 if the driver rejects the shader
     */
    static int linkRaw(String vertexSource, String fragmentSource, String[] attributes, String[] captured) {
        int vertex = compile(GL33C.GL_VERTEX_SHADER, vertexSource);
        int fragment = compile(GL33C.GL_FRAGMENT_SHADER, fragmentSource);
        if (vertex == 0 || fragment == 0) return 0;
        int id = GL33C.glCreateProgram();
        GL33C.glAttachShader(id, vertex);
        GL33C.glAttachShader(id, fragment);
        for (int i = 0; i < attributes.length; i++) GL33C.glBindAttribLocation(id, i, attributes[i]);
        if (captured != null) GL33C.glTransformFeedbackVaryings(id, captured, GL33C.GL_INTERLEAVED_ATTRIBS);
        GL33C.glLinkProgram(id);
        GL33C.glDeleteShader(vertex);
        GL33C.glDeleteShader(fragment);
        if (GL33C.glGetProgrami(id, GL33C.GL_LINK_STATUS) != 0) return id;
        Better2D.LOG.error("Shader failed to link; keeping vanilla rendering: {}", GL33C.glGetProgramInfoLog(id));
        return 0;
    }

    static boolean compiles(String source) {
        int shader = GL33C.glCreateShader(GL33C.GL_VERTEX_SHADER);
        GL33C.glShaderSource(shader, source);
        GL33C.glCompileShader(shader);
        boolean ok = GL33C.glGetShaderi(shader, GL33C.GL_COMPILE_STATUS) != 0;
        if (!ok) Better2D.LOG.debug("Patched shader failed to compile: {}", GL33C.glGetShaderInfoLog(shader));
        GL33C.glDeleteShader(shader);
        return ok;
    }

    private static int compile(int type, String source) {
        int shader = GL33C.glCreateShader(type);
        GL33C.glShaderSource(shader, source);
        GL33C.glCompileShader(shader);
        if (GL33C.glGetShaderi(shader, GL33C.GL_COMPILE_STATUS) != 0) return shader;
        Better2D.LOG.error("Shader failed to compile; keeping vanilla rendering: {}", GL33C.glGetShaderInfoLog(shader));
        return 0;
    }

    /** Uniforms the program lacks have location -1, which GL ignores. */
    void use(boolean glintPass) {
        GlStateManager._glUseProgram(id);
        matrix(modelView, RenderSystem.getModelViewMatrix());
        matrix(projection, RenderSystem.getProjectionMatrix());
        matrix(texture, RenderSystem.getTextureMatrix());
        GL33C.glUniform1i(glint, glintPass ? 1 : 0);
        GL33C.glUniform1f(glintAlpha, RenderSystem.getShaderGlintAlpha());
        GL33C.glUniform4fv(colorModulator, RenderSystem.getShaderColor());
        GL33C.glUniform1f(fogStart, RenderSystem.getShaderFogStart());
        GL33C.glUniform1f(fogEnd, RenderSystem.getShaderFogEnd());
        GL33C.glUniform1i(fogShape, RenderSystem.getShaderFogShape().getIndex());
        GL33C.glUniform4fv(fogColor, RenderSystem.getShaderFogColor());
        Vector3f[] lights = RenderSystemAccessor.better2d$lightDirections();
        GL33C.glUniform3f(light0, lights[0].x, lights[0].y, lights[0].z);
        GL33C.glUniform3f(light1, lights[1].x, lights[1].y, lights[1].z);
    }

    private static void matrix(int location, Matrix4f value) {
        GL33C.glUniformMatrix4fv(location, false, value.get(MATRIX));
    }
}
