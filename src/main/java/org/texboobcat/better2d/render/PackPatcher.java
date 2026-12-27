package org.texboobcat.better2d.render;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.renderer.ShaderInstance;
import org.lwjgl.opengl.GL33C;
import org.texboobcat.better2d.Better2D;
import org.texboobcat.better2d.compat.Compat;

/**
 * Lets a shader pack's entity programs read our instances directly. Iris hands the finished GLSL to Minecraft to
 * compile; at that point every per-vertex input is routed through a function that applies the instance's rotation,
 * offset and tint when {@code b2d_Mode} is set. With the mode off the program is unchanged, so other entities can share
 * it. {@link LayerDraw} expands vertices for programs that could not be patched.
 */
public final class PackPatcher {
    private static final List<String> PROGRAMS = List.of("entities_translucent", "entities_cutout_diffuse", "shadow_entities_cutout");

    private static final String HELPERS = """

        uniform int b2d_Mode;
        uniform mat4 b2d_Base;
        in uvec4 b2d_Place;
        in uvec2 b2d_Tints;
        in uint b2d_Slot;
        vec3 b2d_spin(vec3 v) {
            vec2 r = vec2(int(b2d_Place.w << 16) >> 16, int(b2d_Place.w) >> 16) / 32767.0;
            return vec3(r.y * v.x + r.x * v.z, v.y, r.y * v.z - r.x * v.x);
        }
        vec3 b2d_position(vec3 v) {
            return b2d_Mode == 0 ? v : (b2d_Base * vec4(b2d_spin(v) + uintBitsToFloat(b2d_Place.xyz), 1.0)).xyz;
        }
        vec3 b2d_direction(vec3 v) {
            return b2d_Mode == 0 ? v : mat3(b2d_Base) * b2d_spin(v);
        }
        vec4 b2d_direction(vec4 v) {
            return vec4(b2d_direction(v.xyz), v.w);
        }
        vec4 b2d_color(vec4 v) {
            uint slot = b2d_Slot >> 24;
            if (b2d_Mode == 0 || slot == 0u) return v;
            uint tint = slot == 1u ? b2d_Tints.x : b2d_Tints.y;
            return v * vec4(tint & 255u, tint >> 8 & 255u, tint >> 16 & 255u, tint >> 24) / 255.0;
        }
        """;

    private static final Pattern INPUT = Pattern.compile("\\bin\\s+(vec[34])\\s+((?:iris_)?(Position|Normal|Color)|at_tangent)\\s*;");
    private static final Pattern VERSION = Pattern.compile("#version\\s+(\\d{1,4})");

    /**
     * Locations in a linked program, -1 for what it does not use. The usual inputs have to be looked up as well: when
     * a pack ignores one, the driver is free to give its location to one of ours.
     */
    record Slots(int mode, int base, int place, int tints, int slot, int position, int color, int uv, int overlay, int light, int normal,
                 int ids, int middle, int tangent) {
        static Slots of(int id) {
            return new Slots(GL33C.glGetUniformLocation(id, "b2d_Mode"), GL33C.glGetUniformLocation(id, "b2d_Base"),
                input(id, "b2d_Place"), input(id, "b2d_Tints"), input(id, "b2d_Slot"),
                input(id, "Position"), input(id, "Color"), input(id, "UV0"), input(id, "UV1"), input(id, "UV2"), input(id, "Normal"),
                input(id, "iris_Entity"), input(id, "mc_midTexCoord"), input(id, "at_tangent"));
        }

        private static int input(int id, String name) {
            int location = GL33C.glGetAttribLocation(id, "iris_" + name);
            return location != -1 ? location : GL33C.glGetAttribLocation(id, name);
        }
    }

    private static final Map<ShaderInstance, Slots> SLOTS = new WeakHashMap<>();

    private static final boolean DISABLED = Boolean.getBoolean("better2d.noPatch");

    private PackPatcher() {
    }

    public static List<String> patch(String program, List<String> source) {
        if (DISABLED || !Better2D.enabled || !PROGRAMS.contains(program) || !Compat.irisInstalled()) return source;
        String patched = patch(String.join("", source));
        if (patched == null || !Program.compiles(patched)) {
            Better2D.LOG.info("Shader pack program {} cannot be instanced; items it draws take the slower route", program);
            return source;
        }
        return List.of(patched);
    }

    static String patch(String source) {
        Matcher version = VERSION.matcher(source);
        if (!version.find()) return null;
        // Iris's built-in shaders are written for 1.50; everything valid there is valid in 3.30 too
        if (Integer.parseInt(version.group(1)) < 330) source = version.replaceFirst("#version 330");
        StringBuilder out = new StringBuilder(source.length() + 4096);
        Matcher input = INPUT.matcher(source);
        int end = 0;
        boolean position = false, tangent = false;
        while (input.find()) {
            String name = input.group(2);
            String function = name.equals("at_tangent") ? "direction" : switch (input.group(3)) {
                case "Position" -> "position";
                case "Normal" -> "direction";
                default -> "color";
            };
            position |= function.equals("position");
            tangent |= name.equals("at_tangent");
            // The helpers go in front of the first input, which is after any #extension lines
            int start = source.lastIndexOf('\n', input.start()) + 1;
            if (start < end) start = end;
            if (end == 0) {
                // Keep "layout(...) in" together by inserting between whole declarations
                int boundary = Math.max(source.lastIndexOf(';', input.start()), source.lastIndexOf('}', input.start())) + 1;
                start = Math.max(start, boundary);
                out.append(source, 0, start).append(HELPERS);
                end = start;
            }
            out.append(source, end, input.end());
            // A macro does not expand inside itself, so the function still sees the real input
            out.append("\n#define ").append(name).append(" b2d_").append(function).append('(').append(name).append(")\n");
            end = input.end();
        }
        if (!position || !tangent && source.contains("at_tangent")) return null;
        return out.append(source, end, source.length()).toString();
    }

    static Slots slots(ShaderInstance shader) {
        Slots slots = SLOTS.computeIfAbsent(shader, s -> Slots.of(s.getId()));
        return slots.mode == -1 ? null : slots;
    }
}
