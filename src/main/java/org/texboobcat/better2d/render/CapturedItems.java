package org.texboobcat.better2d.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.blockentity.SkullBlockRenderer;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.AbstractSkullBlock;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Vector3f;
import org.texboobcat.better2d.Better2D;
import org.texboobcat.better2d.mixin.RenderSystemAccessor;

/**
 * Items drawn by code, or by a model {@link ItemMesh#build} does not understand. Their own renderer draws one of them
 * into a {@link Recorder}, and all copies are instances of the recording. What looks the same every frame is recorded
 * once. Other mods' renderers may animate, so they are recorded again every pass.
 */
public final class CapturedItems {
    /** Unlikely light values, to see what a renderer does with the light it is given. */
    static final int LIGHT = LightTexture.pack(7, 11);
    private static final int OTHER_LIGHT = LightTexture.pack(0, 0);
    /** Still recordings leave their vertices behind when dropped, so they are kept longer. */
    private static final long IDLE_MS = 5000, STILL_IDLE_MS = 60_000;
    private static final int LIMIT = 8192;
    static final long CHECK_MS = 2000;
    private static final int SETTLED = 20;

    private static final Map<Object, Recording> RECORDINGS = new HashMap<>();
    private static final Set<Object> IMPOSSIBLE = new HashSet<>();
    private static final Set<Item> RESTLESS = new HashSet<>();
    private static final Map<Checked, Boolean> CHECKED = new HashMap<>();
    private static long prunedAt, placedPrunedAt;
    /** Animated recordings last for one of these: a frame, unless a shader pack goes on or off. */
    static int pass;
    static long now;

    private static boolean recording, impossible;
    private static Recorder recorder;
    private static final Matrix4fStack VIEW_STACK = new Matrix4fStack(16);
    private static final Matrix4f VIEW = new Matrix4f();
    private static int framebuffer;
    static boolean shadowMap;
    private static final Map<Object, Recording> PLACED = new HashMap<>();
    private static final long PLACED_IDLE_MS = 100;
    private static final Map<Kind, Habits> HABITS = new HashMap<>();

    /**
     * @param usesLight computes with light instead of only passing it on
     * @param watchesView depends on where the item is on the screen: billboards, own culling
     * @param fixedNormals see {@link Recorder#fixedNormals}
     */
    private record Habits(boolean usesLight, boolean watchesView, long fixedNormals) {
    }

    private static final Matrix4f ELSEWHERE = new Matrix4f().translation(2F, -3F, -5F).rotateY(2.2F);
    private static final Matrix4f TILTED = new Matrix4f().translation(2F, -3F, -5F).rotateYXZ(2.2F, 1.1F, -0.7F);

    private CapturedItems() {
    }

    /**
     * Everything vanilla's renderer looks at, and what other mods may have it look at. Not all components: those of a
     * full shulker box are slow to compare and do not show.
     */
    private record Look(Item item, BakedModel model, boolean foil, Object patterns, Object base, Object sherds, RenderType skin, Object others) {
    }

    private record Exact(ItemStack stack, int count, BakedModel model, Placement placement, int hash) {
        static Exact of(ItemStack stack, int count, BakedModel model, Placement placement) {
            int hash = (ItemStack.hashItemAndComponents(stack) * 31 + count) * 31 + System.identityHashCode(model);
            return new Exact(stack, count, model, placement, hash * 31 + Objects.hashCode(placement));
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Exact e && e.hash == hash && e.count == count && e.model == model && Objects.equals(e.placement, placement) && ItemStack.isSameItemSameComponents(e.stack, stack);
        }
    }

    private record Kind(Item item, Class<?> model, ItemDisplayContext context, boolean turned, boolean leftHand, int overlay, DataComponentPatch components) {
        static Kind of(ItemStack stack, BakedModel model, Placement placement) {
            return new Kind(stack.getItem(), model.getClass(), placement == null ? ItemDisplayContext.GROUND : placement.context(),
                placement != null && placement.turned(), placement != null && placement.leftHand(), placement == null ? OverlayTexture.NO_OVERLAY : placement.overlay(), stack.getComponentsPatch());
        }
    }

    private static final Set<Item> REPORTED = new HashSet<>();

    private static void report(Item item, String what) {
        if (REPORTED.add(item)) Better2D.LOG.info(what, item);
    }

    private record Checked(Item item, ItemMesh mesh, RenderType type, boolean foil, Object others) {
    }

    static void clear() {
        RECORDINGS.clear();
        IMPOSSIBLE.clear();
        RESTLESS.clear();
        CHECKED.clear();
        PLACED.clear();
        HABITS.clear();
        REPORTED.clear();
        DirectType.clear();
    }

    static boolean fewPlaced() {
        return PLACED.size() < 256;
    }

    static void beginPass(long millis) {
        pass++;
        now = millis;
        if (PLACED.size() > 256 && now - placedPrunedAt > PLACED_IDLE_MS) {
            placedPrunedAt = now;
            PLACED.values().removeIf(r -> now - r.usedAt > (r.animated ? PLACED_IDLE_MS : STILL_IDLE_MS));
        }
        if (now - prunedAt < IDLE_MS) return;
        prunedAt = now;
        RECORDINGS.values().removeIf(r -> now - r.usedAt > (r.animated ? IDLE_MS : STILL_IDLE_MS));
        if (IMPOSSIBLE.size() > LIMIT) IMPOSSIBLE.clear();
        if (CHECKED.size() > LIMIT) CHECKED.clear();
        if (HABITS.size() > LIMIT) HABITS.clear();
    }

    public static boolean isRecording() {
        return recording;
    }

    public static boolean interceptDraw() {
        if (!recording) return false;
        impossible = true;
        return true;
    }

    public static boolean interceptDraw(MeshData mesh) {
        return interceptDraw(null, mesh);
    }

    public static boolean interceptDraw(RenderType type, MeshData mesh) {
        if (!recording) return false;
        boolean own = type != null;
        if (own) {
            if (mesh.drawState().vertexCount() > 0) checkFramebuffer();
        } else {
            type = DirectType.current(RenderSystem.getShader(), mesh.drawState().format(), mesh.drawState().mode());
            checkFramebuffer();
        }
        Matrix4f moved = VIEW.invert(new Matrix4f()).mul(RenderSystem.getModelViewMatrix());
        if (type == null) {
            impossible = true;
        } else {
            VertexFormat format = mesh.drawState().format();
            float[] color = own ? shaderColor() : null;
            if (color != null && !format.contains(VertexFormatElement.COLOR) || own && !DirectType.isUsual()) impossible = true;
            recorder.addDirect(type, mesh.vertexBuffer(), mesh.drawState().vertexCount(), format, mesh.drawState().mode(), moved, color);
        }
        mesh.close();
        return true;
    }

    public static boolean isBig(int vertices) {
        return vertices > MANY_VERTICES;
    }

    public static void recordBuffer(ByteBuffer vertices, VertexFormat format, VertexFormat.Mode mode, Matrix4f view, Matrix4f projection, ShaderInstance shader) {
        checkFramebuffer();
        DirectType type = DirectType.current(shader, format, mode);
        if (type == null || !projection.equals(RenderSystem.getProjectionMatrix(), 1.0E-6F)) {
            impossible = true;
            return;
        }
        recorder.addBuffer(new Recorder.BufferDraw(vertices, type, format, mode, VIEW.invert(new Matrix4f()).mul(view)));
    }

    private static void checkFramebuffer() {
        int bound = GlStateManager.getBoundFramebuffer();
        if (framebuffer == -1) framebuffer = bound;
        else if (framebuffer != bound) impossible = true;
    }

    public static void flush(RenderType type) {
        if (!recording) return;
        Matrix4f view = RenderSystem.getModelViewMatrix();
        Matrix4f moved = view.equals(VIEW, 1.0E-6F) ? null : VIEW.invert(new Matrix4f()).mul(view);
        float[] color = shaderColor();
        if (!DirectType.isUsual() || !recorder.flush(type, moved, color)) impossible = true;
    }

    private static float[] shaderColor() {
        float[] color = RenderSystem.getShaderColor();
        return color[0] == 1F && color[1] == 1F && color[2] == 1F && color[3] == 1F ? null : color;
    }

    private static MultiBufferSource.BufferSource shared, given;

    public static MultiBufferSource.BufferSource sharedBuffers() {
        if (shared == null) shared = new Buffers(true);
        return shared;
    }

    /** Some renderers insist on the class that vanilla's level uses. */
    private static final class Buffers extends MultiBufferSource.BufferSource {
        private final boolean shared;

        Buffers(boolean shared) {
            super(new ByteBufferBuilder(16), new java.util.LinkedHashMap<>());
            this.shared = shared;
        }

        @Override
        public VertexConsumer getBuffer(RenderType type) {
            return recorder.getBuffer(type, shared);
        }

        @Override
        public void endLastBatch() {
            flush(null);
        }

        @Override
        public void endBatch() {
            flush(null);
        }

        @Override
        public void endBatch(RenderType type) {
            flush(type);
        }
    }

    /**
     * For items whose look is known to depend on nothing but {@link Look}.
     *
     * @param cutout whether the item's textures are known to have nothing semi-transparent
     * @return null if the item's own renderer has to draw it
     */
    static Recording still(ItemStack stack, BakedModel model, boolean cutout, ItemRenderer renderer) {
        RenderType skin = null;
        if (stack.getItem() instanceof BlockItem block && block.getBlock() instanceof AbstractSkullBlock skull) {
            var profile = stack.get(DataComponents.PROFILE);
            if (profile != null && !profile.isResolved()) {
                draw(stack, model, renderer, LIGHT); // resolves the profile and looks up the player
                profile = stack.get(DataComponents.PROFILE);
                if (profile != null && !profile.isResolved()) return changing(stack, model, renderer, true, null);
            }
            if (profile != null) skin = SkullBlockRenderer.getRenderType(skull.getType(), profile);
        }
        if (RESTLESS.contains(stack.getItem())) return changing(stack, model, renderer, true, null);
        Look look = new Look(stack.getItem(), model, stack.hasFoil(), stack.get(DataComponents.BANNER_PATTERNS), stack.get(DataComponents.BASE_COLOR),
            stack.get(DataComponents.POT_DECORATIONS), skin, others(stack));
        Recording recording = RECORDINGS.get(look);
        if (recording == null) {
            recording = create(look, stack, model, cutout, false, renderer, null);
        } else if (recording.hasChanged(stack, renderer)) {
            Better2D.LOG.info("{} does not always look the same; recording it every frame", stack.getItem());
            RECORDINGS.remove(look);
            RESTLESS.add(stack.getItem());
            return changing(stack, model, renderer, true, null);
        }
        return recording;
    }

    /** Vanilla components that do not change how vanilla draws an item, but that other mods choose glint or models by. */
    private static final Set<DataComponentType<?>> TELLING = Set.of(DataComponents.CUSTOM_DATA, DataComponents.CUSTOM_NAME, DataComponents.ENCHANTMENTS, DataComponents.STORED_ENCHANTMENTS);

    private static Object others(ItemStack stack) {
        if (stack.getComponentsPatch().isEmpty()) return null;
        Map<ResourceLocation, Optional<?>> others = null;
        for (Map.Entry<DataComponentType<?>, Optional<?>> entry : stack.getComponentsPatch().entrySet()) {
            ResourceLocation id = BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(entry.getKey());
            if (id == null || id.getNamespace().equals(ResourceLocation.DEFAULT_NAMESPACE) && !TELLING.contains(entry.getKey())) continue;
            if (others == null) others = new TreeMap<>();
            others.put(id, entry.getValue());
        }
        return others;
    }

    /**
     * For everything else.
     *
     * @param code drawn by code, which can change at any time, and not by a model, which hardly ever does
     * @param placement null for vanilla's
     * @return null if the item's own renderer has to draw it
     */
    static Recording changing(ItemStack stack, BakedModel model, ItemRenderer renderer, boolean code, Placement placement) {
        if (IMPOSSIBLE.contains(Kind.of(stack, model, placement))) return null;
        int count = code ? stack.getCount() : 0;
        Exact key = Exact.of(stack, count, model, placement);
        Recording recording = (placement == null ? RECORDINGS : PLACED).get(key);
        if (recording == null) {
            recording = create(new Exact(stack.copy(), count, model, placement, key.hash), stack, model, false, true, renderer, placement);
            if (recording != null) recording.maySettle = !code && !recording.usesLight;
        } else if (recording.hasChanged(stack, renderer)) {
            recording.animated = true;
            recording.maySettle = false;
            recording.variants.clear();
        }
        return recording;
    }

    private static Recording create(Object key, ItemStack stack, BakedModel model, boolean cutout, boolean animated, ItemRenderer renderer, Placement placement) {
        Kind kind = Kind.of(stack, model, placement);
        if (IMPOSSIBLE.contains(kind)) return null;
        Recorder first = drawLazily(stack, model, renderer, LIGHT, placement, null, false);
        if (first != null && first.bufferVertices() > MANY_VERTICES) first = null;
        if (first != null) {
            first.expand();
            if (!first.isSupported()) first = null;
        }
        Habits habits = first == null ? null : HABITS.get(kind);
        if (first != null && (habits == null || placement == null)) {
            Recorder second = draw(stack, model, renderer, OTHER_LIGHT, placement);
            if (second == null) {
                habits = null;
            } else {
                boolean watchesView = habits == null ? watchesView(first, stack, model, renderer, placement) : habits.watchesView;
                long fixed = habits == null ? fixedNormals(first, stack, model, renderer, placement) : habits.fixedNormals;
                if (watchesView && habits == null && !kind.turned) report(stack.getItem(), "{} looks different from every side; recording each of them every frame");
                HABITS.put(kind, habits = new Habits(!first.passesLightOn(LIGHT, second, OTHER_LIGHT), watchesView, fixed));
            }
        }
        if (habits == null) {
            IMPOSSIBLE.add(kind);
            report(stack.getItem(), "{} cannot be recorded; its own renderer keeps drawing it");
            return null;
        }
        Recording recording = new Recording(model, cutout, animated, first, habits, placement);
        Map<Object, Recording> recordings = placement == null ? RECORDINGS : PLACED;
        recording.checkAt = now + CHECK_MS / 2 + recordings.size() * 37L % CHECK_MS; // so they do not all check at once
        recordings.put(key, recording);
        return recording;
    }

    private static Matrix4f elsewhere(Placement placement) {
        return placement != null && placement.turned() ? TILTED : ELSEWHERE;
    }

    private static long fixedNormals(Recorder first, ItemStack stack, BakedModel model, ItemRenderer renderer, Placement placement) {
        Recorder moved = draw(stack, model, renderer, LIGHT, placement, elsewhere(placement), false);
        return moved != null && moved.isMoved(first, elsewhere(placement), false) ? moved.findFixedNormals(first, elsewhere(placement)) : 0;
    }

    private static boolean watchesView(Recorder first, ItemStack stack, BakedModel model, ItemRenderer renderer, Placement placement) {
        Matrix4f elsewhere = elsewhere(placement);
        Recorder moved = draw(stack, model, renderer, LIGHT, placement, elsewhere, false);
        if (moved == null) return true;
        if (moved.isMoved(first, elsewhere, true)) return false;
        Recorder again = draw(stack, model, renderer, LIGHT, placement);
        return again == null || again.fingerprint() == first.fingerprint() || again.isMoved(first, new Matrix4f(), false) && !moved.isMoved(first, elsewhere, false);
    }

    static boolean matches(ItemMesh mesh, ItemStack stack, BakedModel model, RenderType type, boolean foil, int color0, int color1, ItemRenderer renderer) {
        Checked key = new Checked(stack.getItem(), mesh, type, foil, others(stack));
        Boolean known = CHECKED.get(key);
        if (known != null) return known;
        Recorder recorder = draw(stack, model, renderer, LIGHT);
        boolean matches = recorder != null && recorder.matches(mesh, type, foil ? Layer.foilType(type) : null, color0, color1, LIGHT);
        if (!matches) Better2D.LOG.debug("{} is not drawn as its model says", stack.getItem());
        CHECKED.put(key, matches);
        return matches;
    }

    private static Recorder draw(ItemStack stack, BakedModel model, ItemRenderer renderer, int light) {
        return draw(stack, model, renderer, light, null);
    }

    private static Recorder draw(ItemStack stack, BakedModel model, ItemRenderer renderer, int light, Placement placement) {
        return draw(stack, model, renderer, light, placement, null, false);
    }

    private static Recorder draw(ItemStack stack, BakedModel model, ItemRenderer renderer, int light, Placement placement, Matrix4f at, boolean real) {
        Recorder recorder = drawLazily(stack, model, renderer, light, placement, at, real);
        if (recorder == null) return null;
        recorder.expand();
        return recorder.isSupported() ? recorder : null;
    }

    private static Recorder drawLazily(ItemStack stack, BakedModel model, ItemRenderer renderer, int light, Placement placement, Matrix4f at, boolean real) {
        if (recording) return null; // a renderer that draws dropped items itself
        PoseStack pose = new PoseStack();
        if (at != null) pose.mulPose(at);
        if (placement != null) placement.apply(pose);
        Recorder recorder = CapturedItems.recorder = new Recorder();
        if (real) recorder.setOrigin(at);
        Matrix4fStack viewStack = RenderSystemAccessor.better2d$viewStack();
        Matrix4f view = RenderSystem.getModelViewMatrix();
        // Some renderers leave out faces that look away from the camera, except in screens, which they recognize by this
        VIEW.set(view);
        if (!real) VIEW.m32(view.m32() - 0.001F);
        VIEW_STACK.clear().set(VIEW);
        RenderSystemAccessor.better2d$setViewStack(VIEW_STACK);
        RenderSystemAccessor.better2d$setView(new Matrix4f(VIEW));
        framebuffer = -1;
        if (given == null) given = new Buffers(false);
        recording = true;
        impossible = false;
        try {
            renderer.render(stack, placement == null ? ItemDisplayContext.GROUND : placement.context(), placement != null && placement.leftHand(), pose, given, light,
                placement == null ? OverlayTexture.NO_OVERLAY : placement.overlay(), model);
        } catch (RuntimeException e) {
            Better2D.LOG.debug("Could not record {}", stack.getItem(), e);
            DirectType.reset();
            return null;
        } finally {
            recording = false;
            RenderSystemAccessor.better2d$setViewStack(viewStack);
            RenderSystemAccessor.better2d$setView(view);
        }
        if (framebuffer != -1 && framebuffer != GlStateManager.getBoundFramebuffer()) impossible = true; // drew to a framebuffer other than the level's
        return impossible ? null : recorder;
    }

    /** Models a renderer has uploaded itself cost one cheap draw each. Expanding big ones takes the GPU longer than that. */
    private static final int MANY_VERTICES = 512;

    static final class Recording {
        private final BakedModel model;
        private final Placement placement;
        private final boolean cutout;
        private boolean animated;
        private boolean maySettle;
        private int unchanged;
        private final boolean usesLight;
        final boolean watchesView;
        private final long fixedNormals;
        private final Int2ObjectOpenHashMap<Variant> variants = new Int2ObjectOpenHashMap<>(1);
        private Recorder first;
        private long fingerprint;
        /** State set by hand for a draw belongs to the pass it was recorded in. */
        private final boolean direct, firstShadowMap = shadowMap;
        private long checkAt, usedAt;
        private Billboard billboard;

        private static final class Variant {
            ItemMesh mesh;
            int pass;
            boolean shadowMap;
            final Uploaded[] uploaded = {new Uploaded(), new Uploaded()};
        }

        private static final class Uploaded {
            List<Recorder.BufferDraw> draws = List.of();
            int same, needed = SETTLED;
            ItemMesh mesh;

            boolean isSame(List<Recorder.BufferDraw> other) {
                if (draws.size() != other.size()) return false;
                for (int i = 0; i < draws.size(); i++) if (!draws.get(i).isSame(other.get(i))) return false;
                return true;
            }
        }

        private ItemMesh uploadedMesh(Variant variant, Recorder recorder, int light) {
            Uploaded uploaded = variant.uploaded[shadowMap ? 1 : 0];
            if (uploaded.isSame(recorder.bufferDraws)) {
                uploaded.same++;
            } else {
                // Only replaced on a change: comparing with the previous pass would miss slow motion
                uploaded.draws = recorder.bufferDraws;
                uploaded.same = 0;
                if (uploaded.mesh != null) uploaded.needed = Math.min(uploaded.needed * 4, 1 << 20); // every rebuilt mesh stays in memory, so back off
                uploaded.mesh = null;
            }
            if (uploaded.mesh != null) return uploaded.mesh;
            boolean lasting = uploaded.same >= uploaded.needed;
            recorder.expand();
            if (!recorder.isSupported()) return null;
            ItemMesh mesh = recorder.build(cutout, !lasting, light);
            if (lasting) uploaded.mesh = mesh;
            return mesh;
        }

        private Recording(BakedModel model, boolean cutout, boolean animated, Recorder first, Habits habits, Placement placement) {
            this.model = model;
            this.placement = placement;
            this.cutout = cutout;
            this.first = first;
            this.fingerprint = first.fingerprint();
            this.usesLight = habits.usesLight;
            this.watchesView = habits.watchesView;
            this.fixedNormals = habits.fixedNormals;
            this.direct = first.isDirect();
            this.animated = animated || direct || habits.usesLight; // using light is indistinguishable from being animated
            this.usedAt = now;
        }

        boolean isAnimated() {
            return animated;
        }

        private boolean hasChanged(ItemStack stack, ItemRenderer renderer) {
            if (animated || now < checkAt) return false;
            checkAt = now + CHECK_MS;
            Recorder again = draw(stack, model, renderer, LIGHT, placement);
            return again == null || again.fingerprint() != fingerprint;
        }

        ItemMesh sharedMeshAt(Matrix4f at, ItemStack stack, ItemRenderer renderer, int light, Vector3f shift) {
            usedAt = now;
            if (billboard == null) billboard = new Billboard();
            return billboard.meshAt(at, usesLight ? light : LIGHT, usesLight ? Recorder.NONE : LIGHT,
                (place, placeLight) -> draw(stack, model, renderer, placeLight, placement, place, true), shift);
        }

        /** @return the copy at this place, spin included, for this pass only; null if the item's own renderer has to draw it */
        ItemMesh meshAt(Matrix4f at, ItemStack stack, ItemRenderer renderer, int light) {
            usedAt = now;
            Recorder recorder = drawLazily(stack, model, renderer, light, placement, at, true);
            if (recorder == null) return null;
            recorder.expand();
            return recorder.isSupported() ? recorder.build(false, true, light) : null;
        }

        ItemMesh mesh(ItemStack stack, ItemRenderer renderer, int light) {
            usedAt = now;
            int key = usesLight ? light : LIGHT;
            Variant variant = variants.get(key);
            if (variant == null) variants.put(key, variant = new Variant());
            else if (!animated || variant.pass == pass && (!direct || variant.shadowMap == shadowMap)) return variant.mesh;
            variant.pass = pass;
            variant.shadowMap = shadowMap;
            Recorder recorder = first != null && !usesLight && (!direct || firstShadowMap == shadowMap) ? first : drawLazily(stack, model, renderer, key, placement, null, false);
            first = null;
            if (recorder == null) return variant.mesh = null;
            recorder.fixedNormals = fixedNormals;
            if (recorder.isOnlyBuffers()) return variant.mesh = uploadedMesh(variant, recorder, usesLight ? Recorder.NONE : key);
            recorder.expand();
            if (!recorder.isSupported()) return variant.mesh = null;
            if (maySettle && !direct && animated) {
                long now = recorder.fingerprint();
                unchanged = now == fingerprint ? unchanged + 1 : 0;
                fingerprint = now;
                animated = unchanged < SETTLED;
            }
            return variant.mesh = recorder.build(cutout, animated, usesLight ? Recorder.NONE : key);
        }
    }
}
