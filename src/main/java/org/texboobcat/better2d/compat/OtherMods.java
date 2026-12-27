package org.texboobcat.better2d.compat;

import java.lang.reflect.Method;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.client.renderer.entity.ItemEntityRenderer;
import org.spongepowered.asm.mixin.transformer.meta.MixinMerged;
import org.texboobcat.better2d.Better2D;

public final class OtherMods {
    /**
     * True if another mod injects into the dropped item renderer (labels, beams, a different bob or size). That renderer
     * then has to run, and only the drawing of the item itself is taken over.
     */
    public static final boolean HOOK_ITEM_ENTITIES = hooked();

    private static final String OWN = "org.texboobcat.better2d.mixin.ItemEntityRendererMixin";

    private OtherMods() {
    }

    private static boolean hooked() {
        try {
            Set<String> mixins = new TreeSet<>();
            for (Method method : ItemEntityRenderer.class.getDeclaredMethods()) {
                MixinMerged merged = method.getAnnotation(MixinMerged.class);
                if (merged != null && !merged.mixin().equals(OWN)) mixins.add(merged.mixin());
            }
            if (!mixins.isEmpty()) Better2D.LOG.info("Other mods change how dropped items are drawn; working around {}", mixins);
            return !mixins.isEmpty();
        } catch (LinkageError e) {
            Better2D.LOG.info("Could not look for other mods' changes to dropped items; assuming there are some", e);
            return true;
        }
    }
}
