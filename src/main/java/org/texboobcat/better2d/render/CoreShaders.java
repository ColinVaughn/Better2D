package org.texboobcat.better2d.render;

import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import org.texboobcat.better2d.Better2D;

/** {@link InstancedDraw} and {@link OutlineDraw} imitate vanilla shaders, which is wrong if a resource pack replaces them. */
final class CoreShaders {
    private static final List<String> ITEMS = List.of("rendertype_entity_translucent_cull", "rendertype_entity_cutout", "rendertype_glint", "rendertype_entity_shadow");
    private static final List<String> OUTLINE = List.of("rendertype_outline");

    static boolean itemsReplaced, outlineReplaced;

    private CoreShaders() {
    }

    static void check() {
        itemsReplaced = replaced(ITEMS) || isReplaced("shaders/include/light.glsl") || isReplaced("shaders/include/fog.glsl");
        outlineReplaced = replaced(OUTLINE);
        if (itemsReplaced || outlineReplaced) Better2D.LOG.info("A resource pack replaces item shaders; drawing dropped items with those");
    }

    private static boolean replaced(List<String> names) {
        for (String name : names) {
            for (String extension : List.of(".json", ".vsh", ".fsh")) if (isReplaced("shaders/core/" + name + extension)) return true;
        }
        return false;
    }

    private static boolean isReplaced(String path) {
        var resource = Minecraft.getInstance().getResourceManager().getResource(ResourceLocation.withDefaultNamespace(path));
        return resource.isPresent() && !resource.get().sourcePackId().equals("vanilla");
    }
}
