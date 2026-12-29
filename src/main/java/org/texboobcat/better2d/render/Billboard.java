package org.texboobcat.better2d.render;

import com.mojang.blaze3d.systems.RenderSystem;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Lets all copies of an item that always faces the camera share one recording per view. Copies only differ in where
 * their spin puts the anchor, the point that the item turns to the camera around.
 */
final class Billboard {
    /** {@link #solve} relies on the first having no spin. */
    private static final Matrix4f[] PLACES = {at(1F, -1F, -3F, 0F), at(2F, -3F, -5F, 2.2F), at(-17F, 4F, 24F, -0.9F), at(5F, -2F, 55F, 4F)};
    private static final float LIMIT = 2.0E-3F;

    private static final Matrix4f LAST_VIEW = new Matrix4f();
    private static final Quaternionf LAST_ROTATION = new Quaternionf();
    private static int view;

    interface Renderer {
        Recorder draw(Matrix4f at, int light);
    }

    private static final class Shared {
        final Vector3f anchor = new Vector3f();
        ItemMesh mesh;
        int pass, view;
    }

    private final int created = CapturedItems.pass;
    private final Int2ObjectOpenHashMap<Shared> sharedByLight = new Int2ObjectOpenHashMap<>(1);
    private long checkAt;
    private Vector3f anchor;

    /**
     * @param itemLight see {@link Recorder#build}
     * @param shift receives the offset to draw this copy's mesh at
     * @return null if this copy needs a recording of its own
     */
    ItemMesh meshAt(Matrix4f at, int light, int itemLight, Renderer renderer, Vector3f shift) {
        // Tumbling items get a new recording every pass, so checking those would never pay off
        if (created == CapturedItems.pass || !facesCamera(renderer)) return null;
        Shared shared = sharedByLight.computeIfAbsent(light, key -> new Shared());
        if (!isCurrent(shared)) record(shared, at, light, itemLight, renderer);
        if (shared.mesh == null) return null;
        at.transformDirection(anchor, shift).sub(shared.anchor);
        return shared.mesh;
    }

    private boolean facesCamera(Renderer renderer) {
        if (CapturedItems.now >= checkAt) {
            checkAt = CapturedItems.now + CapturedItems.CHECK_MS;
            anchor = findAnchor(renderer);
        }
        return anchor != null;
    }

    private static boolean isCurrent(Shared shared) {
        return shared.mesh != null && shared.pass == CapturedItems.pass && shared.view == currentView();
    }

    private void record(Shared shared, Matrix4f at, int light, int itemLight, Renderer renderer) {
        Recorder recorder = renderer.draw(at, light);
        shared.mesh = recorder == null ? null : recorder.build(false, true, itemLight);
        shared.pass = CapturedItems.pass;
        shared.view = currentView();
        at.transformDirection(anchor, shared.anchor);
    }

    /** The pass is not enough, because portals draw several views in one. */
    private static int currentView() {
        Matrix4f matrix = RenderSystem.getModelViewMatrix();
        Quaternionf rotation = Minecraft.getInstance().gameRenderer.getMainCamera().rotation();
        if (!matrix.equals(LAST_VIEW) || !rotation.equals(LAST_ROTATION)) {
            LAST_VIEW.set(matrix);
            LAST_ROTATION.set(rotation);
            view++;
        }
        return view;
    }

    private static Matrix4f at(float x, float y, float z, float spin) {
        return new Matrix4f().translation(x, y, z).rotateY(spin);
    }

    private static Vector3f findAnchor(Renderer renderer) {
        Recorder first = renderer.draw(PLACES[0], CapturedItems.LIGHT);
        if (first == null) return null;
        Vector3f anchor = null, shift = new Vector3f(), expected = new Vector3f();
        for (int i = 1; i < PLACES.length; i++) {
            Recorder other = renderer.draw(PLACES[i], CapturedItems.LIGHT);
            if (other == null || !other.isShifted(first, shift)) return null;
            if (anchor == null) anchor = solve(PLACES[i], shift);
            PLACES[i].transformDirection(anchor, expected).sub(anchor);
            if (expected.distance(shift) > LIMIT) return null;
        }
        return anchor;
    }

    /** Solves spin * anchor - anchor = shift. Spin is around y, so the anchor's height cancels out and is left at 0. */
    private static Vector3f solve(Matrix4f spin, Vector3f shift) {
        float p = spin.m00() - 1F, q = spin.m20(), determinant = p * p + q * q;
        return new Vector3f((p * shift.x - q * shift.z) / determinant, 0F, (q * shift.x + p * shift.z) / determinant);
    }
}
