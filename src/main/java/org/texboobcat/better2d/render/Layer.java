package org.texboobcat.better2d.render;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;

final class Layer {
    private record Key(RenderType type, boolean sorted, boolean exact) {
    }

    private static final Map<Key, Layer> ALL = new HashMap<>();
    /** Some renderers make a new render type every frame. Layers in use do not need to be in the map. */
    private static final int LIMIT = 1024;

    final RenderType type;
    final boolean sorted;
    /** Overlaps another layer of the same item, so both need bit-identical positions. */
    final boolean exact;
    final boolean opaque;
    final boolean glint;
    /** Drawn after all other items in the level, which this may cover. */
    final boolean late;
    final boolean lines;
    final RenderType foilType;
    int order;

    final List<ItemMesh> meshes = new ArrayList<>();
    int plainQuads, foilQuads;
    int firstPlainQuad, firstFoilQuad;
    int firstSortedQuad;
    boolean instanced;

    private Layer(Key key) {
        this.key = key;
        this.type = key.type;
        this.sorted = key.sorted;
        this.exact = key.exact;
        this.glint = isGlint(key.type);
        this.opaque = !glint && !key.type.sortOnUpload();
        this.lines = key.type.mode() == VertexFormat.Mode.LINES || key.type.mode() == VertexFormat.Mode.LINE_STRIP;
        this.foilType = foilType(key.type);
        this.late = glint || sorted && isBlockSheet(key.type);
    }

    /** The same once more, for {@link ItemMesh#turned} items; those cannot be {@link #instanced}. */
    Layer forTurned() {
        if (sorted || exact) return this;
        if (turned == null) turned = new Layer(key);
        turned.order = order;
        return turned;
    }

    private final Key key;
    private Layer turned;

    static Layer of(RenderType type, boolean semiTransparent, boolean exact, int position) {
        // Banner and shield patterns blend too, but lie flat on an opaque base and do not write depth: any order works
        boolean sorted = semiTransparent && type.sortOnUpload() && type.mode() == VertexFormat.Mode.QUADS && !isGlint(type) && type != Sheets.bannerSheet() && type != Sheets.shieldSheet();
        if (ALL.size() > LIMIT) ALL.clear();
        Layer layer = ALL.computeIfAbsent(new Key(type, sorted, exact && !sorted), Layer::new);
        int stage = layer.glint ? 4 : layer.late ? 3 : layer.sorted ? 2 : layer.opaque ? 0 : 1;
        layer.order = Math.max(layer.order, stage * 1000 + position);
        return layer;
    }

    static RenderType foilType(RenderType type) {
        return type == Sheets.translucentItemSheet() ? RenderType.glintTranslucent() : RenderType.glint();
    }

    private static boolean isBlockSheet(RenderType type) {
        return type == Sheets.translucentCullBlockSheet() || type == Sheets.translucentItemSheet();
    }

    static boolean isGlint(RenderType type) {
        return type.format() == DefaultVertexFormat.POSITION_TEX && !(type instanceof DirectType);
    }

    static void clear() {
        ALL.clear();
    }
}
