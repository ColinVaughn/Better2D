package org.texboobcat.better2d.render;

import java.util.ArrayList;
import java.util.List;

/** The outer level's queue while another level is drawn inside it (portals, cameras). */
final class Suspended {
    private record Queued(ItemMesh mesh, int[] plain, int plainCount, int[] foil, int foilCount, int[] outlines, int outlineCount, int[] turns, int[] outlineTurns) {
    }

    private static final int[] NONE = new int[0];

    private final List<ItemMesh> simple, layered, outlined;
    private final List<Queued> meshes = new ArrayList<>();
    private final float[] shadows = ShadowBatcher.instances;
    private final int shadowCount = ShadowBatcher.count;

    Suspended(List<ItemMesh> simple, List<ItemMesh> layered, List<ItemMesh> outlined) {
        this.simple = List.copyOf(simple);
        this.layered = List.copyOf(layered);
        this.outlined = List.copyOf(outlined);
        simple.clear();
        layered.clear();
        outlined.clear();
        take(this.simple);
        take(this.layered);
        ShadowBatcher.instances = new float[ShadowBatcher.INSTANCE_FLOATS * 256];
        ShadowBatcher.count = 0;
    }

    private void take(List<ItemMesh> from) {
        for (ItemMesh mesh : from) {
            meshes.add(new Queued(mesh, mesh.plain, mesh.plainCount, mesh.foil, mesh.foilCount, mesh.outlines, mesh.outlineCount, mesh.turns, mesh.outlineTurns));
            mesh.plain = mesh.foil = mesh.outlines = mesh.turns = mesh.outlineTurns = NONE;
            mesh.plainCount = mesh.foilCount = mesh.outlineCount = 0;
            mesh.queued = false;
        }
    }

    void resume(List<ItemMesh> simple, List<ItemMesh> layered, List<ItemMesh> outlined) {
        simple.addAll(this.simple);
        layered.addAll(this.layered);
        outlined.addAll(this.outlined);
        for (Queued q : meshes) {
            q.mesh.plain = q.plain;
            q.mesh.plainCount = q.plainCount;
            q.mesh.foil = q.foil;
            q.mesh.foilCount = q.foilCount;
            q.mesh.outlines = q.outlines;
            q.mesh.outlineCount = q.outlineCount;
            q.mesh.turns = q.turns;
            q.mesh.outlineTurns = q.outlineTurns;
            q.mesh.queued = true;
        }
        ShadowBatcher.instances = shadows;
        ShadowBatcher.count = shadowCount;
    }
}
