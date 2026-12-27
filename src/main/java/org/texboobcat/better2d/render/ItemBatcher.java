package org.texboobcat.better2d.render;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.item.ItemColors;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.OutlineBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.ItemEntityRenderer;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.BuiltInModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.HalfTransparentBlock;
import net.minecraft.world.level.block.StainedGlassPaneBlock;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.texboobcat.better2d.Better2D;
import org.texboobcat.better2d.compat.Compat;
import org.texboobcat.better2d.compat.IrisCompat;
import org.texboobcat.better2d.compat.OtherMods;
import org.texboobcat.better2d.mixin.ItemRendererAccessor;
import org.texboobcat.better2d.mixin.OutlineColorAccessor;

public final class ItemBatcher {
    /** State of java.util.Random's generator, which vanilla's RandomSource also uses, without the atomics. */
    private static long random;
    private static final List<ItemMesh> SIMPLE = new ArrayList<>();
    private static final List<ItemMesh> LAYERED = new ArrayList<>();
    private static final ModelResourceLocation TRIDENT = ModelResourceLocation.inventory(ResourceLocation.withDefaultNamespace("trident"));
    private static final ModelResourceLocation SPYGLASS = ModelResourceLocation.inventory(ResourceLocation.withDefaultNamespace("spyglass"));

    private static final boolean ALL_ANIMATED = Boolean.getBoolean("better2d.allAnimated");

    private static boolean collecting;
    private static long frameMillis;
    private static BakedModel missingModel;
    private static boolean fabulous;
    static int generation;
    private static MultiBufferSource mainBuffers;
    private static OutlineBufferSource glowBuffers;
    private static boolean glowing;
    private static final List<ItemMesh> OUTLINED = new ArrayList<>();

    private enum Mode { VANILLA, PACK, PACK_SHADOW_MAP }

    private static Mode mode = Mode.VANILLA;
    /** What the pose stack contains besides the offset from the camera. Only Iris's shadow pass has any. */
    private static final Matrix4f BASE = new Matrix4f();
    private static final Matrix4f INVERSE_BASE = new Matrix4f();
    private static final Vector3f OFFSET = new Vector3f();
    private static boolean deferred;

    private ItemBatcher() {
    }

    public static void begin() {
        if (barred()) return;
        boolean pack = Compat.shaderPackActive();
        begin(pack ? Mode.PACK : Mode.VANILLA, Minecraft.getInstance().renderBuffers().bufferSource());
        glowBuffers = Minecraft.getInstance().renderBuffers().outlineBufferSource();
    }

    public static void beginShadowMap(MultiBufferSource buffers, Matrix4f base) {
        if (barred()) return;
        begin(Mode.PACK_SHADOW_MAP, buffers);
        BASE.set(base);
        BASE.invertAffine(INVERSE_BASE);
    }

    /** Outer levels, while other mods' portals or cameras draw another one inside them. */
    private static final List<Outer> OUTER = new ArrayList<>();
    private static int depth;

    private record Outer(int depth, Suspended queue, Mode mode, boolean collecting, MultiBufferSource mainBuffers, OutlineBufferSource glowBuffers, Matrix4f base, Matrix4f inverseBase, ItemEntity followed) {
    }

    /** In a level that started while the outer one was half drawn. Vanilla draws that one. */
    private static boolean barred() {
        return depth > 1 && (OUTER.isEmpty() || OUTER.get(OUTER.size() - 1).depth != depth);
    }

    public static void beginFrame() {
        depth = 0; // in case an exception skipped the way out
        OUTER.clear();
        newFrame = true;
        followed = null;
    }

    private static boolean newFrame;

    public static void enterLevel() {
        if (++depth == 1 || deferred || barred()) return;
        OUTER.add(new Outer(depth, new Suspended(SIMPLE, LAYERED, OUTLINED), mode, collecting, mainBuffers, glowBuffers, new Matrix4f(BASE), new Matrix4f(INVERSE_BASE), followed));
        collecting = false;
        followed = null;
    }

    public static void leaveLevel() {
        if (depth > 1 && !barred()) {
            Outer outer = OUTER.remove(OUTER.size() - 1);
            discard();
            deferred = false;
            outer.queue.resume(SIMPLE, LAYERED, OUTLINED);
            mode = outer.mode;
            CapturedItems.shadowMap = mode == Mode.PACK_SHADOW_MAP;
            collecting = outer.collecting;
            mainBuffers = outer.mainBuffers;
            glowBuffers = outer.glowBuffers;
            BASE.set(outer.base);
            INVERSE_BASE.set(outer.inverseBase);
            followed = outer.followed;
        }
        depth--;
    }

    private static boolean disturbsOuter(boolean fresh) {
        return !OUTER.isEmpty() && (fresh || LayerDraw.pack != (mode != Mode.VANILLA));
    }

    private static void begin(Mode newMode, MultiBufferSource buffers) {
        discard();
        deferred = false;
        mode = newMode;
        CapturedItems.shadowMap = mode == Mode.PACK_SHADOW_MAP;
        collecting = Better2D.enabled && (mode == Mode.VANILLA ? InstancedDraw.available() : LayerDraw.available() && irisWorks());
        if (!collecting) return;
        frameMillis = Util.getMillis();
        mainBuffers = buffers;
        glowBuffers = null;
        boolean pack = mode != Mode.VANILLA;
        // The missing model is rebuilt by every resource reload, so it doubles as a cheap reload check
        BakedModel missing = Minecraft.getInstance().getModelManager().getMissingModel();
        boolean fresh = missing != missingModel || fabulous != Minecraft.useShaderTransparency()
            || InstancedDraw.meshes.size > MESH_LIMIT && frameMillis - meshesClearedAt > 30_000;
        if (disturbsOuter(fresh)) {
            collecting = false;
            return;
        }
        if (newFrame || LayerDraw.pack != pack) { // the shadow map and the main pass share recordings
            newFrame = false;
            CapturedItems.beginPass(frameMillis);
            LayerDraw.clearAnimated();
        }
        LayerDraw.beginPass(pack);
        BASE.identity();
        if (fresh) {
            meshesClearedAt = frameMillis;
            missingModel = missing;
            fabulous = Minecraft.useShaderTransparency(); // moves see-through items to another render type
            generation++;
            InstancedDraw.clearMeshes();
            CapturedItems.clear();
            Layer.clear();
            CoreShaders.check();
        }
    }

    private static boolean irisWorks() {
        if (irisWorks == null) irisWorks = IrisCompat.works();
        return irisWorks;
    }

    private static Boolean irisWorks;
    /** In ints. Some mods bake new models all the time; start over at 64 MB, and stop adding at 256 MB. */
    private static final int MESH_LIMIT = 1 << 24;
    private static long meshesClearedAt;

    public static void flushOutlines() {
        if (OUTLINED.isEmpty() || barred()) return;
        OutlineDraw.draw(OUTLINED);
        discardOutlines();
    }

    private static void discardOutlines() {
        for (ItemMesh mesh : OUTLINED) mesh.outlineCount = 0;
        OUTLINED.clear();
    }

    public static void flush() {
        if (!collecting || mode != Mode.VANILLA || barred()) return;
        collecting = false;
        if (isEmpty()) return;
        boolean ownShadows = !CoreShaders.itemsReplaced;
        if (!SIMPLE.isEmpty() || ownShadows && ShadowBatcher.count > 0) InstancedDraw.draw(SIMPLE);
        if (LAYERED.isEmpty() && (ownShadows || ShadowBatcher.count == 0)) {
            discard();
            return;
        }
        if (Compat.irisInstalled()) {
            for (ItemMesh mesh : LAYERED) (LayerDraw.sortsWithHeld(mesh) ? WITH_HELD : BEFORE_HELD).add(mesh);
            if (!WITH_HELD.isEmpty()) {
                drawLayered(BEFORE_HELD, !ownShadows);
                LayerDraw.drawLate();
                HeldQuads.drawAllWith(() -> {
                    drawLayered(WITH_HELD, false);
                    LayerDraw.drawLate();
                });
                WITH_HELD.clear();
                BEFORE_HELD.clear();
                discard();
                return;
            }
            BEFORE_HELD.clear();
        }
        drawLayered(LAYERED, !ownShadows);
        deferred = true;
    }

    private static final List<ItemMesh> BEFORE_HELD = new ArrayList<>(), WITH_HELD = new ArrayList<>();

    private static void drawLayered(List<ItemMesh> meshes, boolean roundShadows) {
        LayerDraw.prepare(meshes, BASE, roundShadows, 0, false);
        LayerDraw.drawOpaque();
        LayerDraw.drawTranslucent();
    }

    public static void flushSeeThrough() {
        if (!deferred || mode != Mode.VANILLA || barred()) return;
        deferred = false;

        LayerDraw.drawLate();
        discard();
    }

    public static void flushBeforeDeferred() {
        if (!collecting || mode != Mode.PACK || barred()) return;
        collecting = false;
        if (isEmpty()) return;
        LayerDraw.prepare(LAYERED, BASE, true, IrisCompat.entityShadowId(), false);
        deferred = true;
        LayerDraw.drawOpaque();
        if (!IrisCompat.separateEntityDraws()) flushAfterDeferred();
    }

    public static void flushAfterDeferred() {
        if (!deferred || mode != Mode.PACK || barred()) return;
        deferred = false;
        LayerDraw.drawTranslucent();
        LayerDraw.drawLate();
        discard();
    }

    public static void flushShadowMap() {
        if (!collecting || mode != Mode.PACK_SHADOW_MAP || barred()) return;
        collecting = false;
        if (isEmpty()) return;
        LayerDraw.prepare(LAYERED, BASE, true, IrisCompat.entityShadowId(), true);
        LayerDraw.drawOpaque();
        LayerDraw.drawTranslucent();
        LayerDraw.drawLate();
        discard();
    }

    private static boolean isEmpty() {
        return SIMPLE.isEmpty() && LAYERED.isEmpty() && ShadowBatcher.count == 0;
    }

    /** Works out an entity's offset from the camera. Returns false if this is not a plain draw of the level. */
    private static boolean locate(PoseStack poseStack, MultiBufferSource buffers) {
        if (!isOurs(buffers)) return false;
        Matrix4f pose = poseStack.last().pose();
        if (mode == Mode.PACK_SHADOW_MAP) {
            if (pose.m00() != BASE.m00() || pose.m11() != BASE.m11() || pose.m22() != BASE.m22() || pose.m01() != BASE.m01()) return false;
            INVERSE_BASE.transformPosition(pose.m30(), pose.m31(), pose.m32(), OFFSET);
            return true;
        }
        OFFSET.set(pose.m30(), pose.m31(), pose.m32());
        return (pose.properties() & Matrix4f.PROPERTY_TRANSLATION) != 0;
    }

    private static boolean isOurs(MultiBufferSource buffers) {
        if (!collecting || barred()) return false;
        if (mode != Mode.VANILLA) buffers = IrisCompat.unwrap(buffers);
        glowing = buffers == glowBuffers && glowBuffers != null;
        return glowing || buffers == mainBuffers;
    }

    private static void discard() {
        discard(SIMPLE);
        discard(LAYERED);
        discardOutlines();
        LayerDraw.clear();
        ShadowBatcher.count = 0;
    }

    private static void discard(List<ItemMesh> queue) {
        for (ItemMesh mesh : queue) {
            mesh.plainCount = 0;
            mesh.foilCount = 0;
            mesh.queued = false;
        }
        queue.clear();
    }

    public static boolean add(ItemEntity entity, float partialTick, PoseStack poseStack, MultiBufferSource buffers, int packedLight, ItemRenderer renderer) {
        if (!collecting || followed != null) return false;
        ItemState state = ((ItemState.Holder) entity).better2d$state();
        state.seen = true;
        state.batched = locate(poseStack, buffers) && canGlow() && place(state, entity, partialTick, packedLight, renderer);
        return state.batched;
    }

    private static boolean canGlow() {
        return !glowing || OutlineDraw.available();
    }

    private static ItemEntity followed;
    private static final Matrix4f POSE = new Matrix4f();

    public static void follow(ItemEntity entity, EntityRenderer<?> renderer) {
        followed = collecting && (OtherMods.HOOK_ITEM_ENTITIES || renderer.getClass() != ItemEntityRenderer.class) ? entity : null;
    }

    public static void unfollow() {
        followed = null;
    }

    public static boolean addCopy(ItemStack stack, ItemDisplayContext context, boolean leftHand, PoseStack poseStack, MultiBufferSource buffers, int light, int overlay,
                                  BakedModel model, ItemRenderer renderer) {
        ItemEntity entity = followed;
        if (entity == null || CapturedItems.isRecording() || stack.isEmpty()) return false;
        ItemState state = ((ItemState.Holder) entity).better2d$state();
        state.seen = true;
        state.batched = isOurs(buffers) && canGlow() && (mode != Mode.VANILLA || Placement.normalsFit(poseStack.last()))
            && placeCopy(state, entity, stack, context, leftHand, overlay, poseStack.last(), light, model, renderer);
        return state.batched;
    }

    private static boolean placeCopy(ItemState state, ItemEntity entity, ItemStack stack, ItemDisplayContext context, boolean leftHand, int overlay, PoseStack.Pose pose, int light, BakedModel model, ItemRenderer renderer) {
        Matrix4f m = mode == Mode.PACK_SHADOW_MAP ? INVERSE_BASE.mul(pose.pose(), POSE) : pose.pose();
        boolean likeVanilla = context == ItemDisplayContext.GROUND && !leftHand && overlay == OverlayTexture.NO_OVERLAY && stack == entity.getItem()
            && Math.abs(m.m01()) + Math.abs(m.m10()) + Math.abs(m.m12()) + Math.abs(m.m21()) + Math.abs(m.m11() - 1F) + Math.abs(m.m00() - m.m22())
            + Math.abs(m.m02() + m.m20()) + Math.abs(m.m00() * m.m00() + m.m20() * m.m20() - 1F) < 1.0E-3F;
        update(state, entity, renderer);
        if (likeVanilla && state.model == model) {
            if (state.recording != null && watchesView(state.recording)) {
                return putCopy(state.recording, m.m30(), m.m31(), m.m32(), m.m20(), m.m00(), light, stack, renderer, state.ids);
            }
            ItemMesh mesh = mesh(state, stack, light, renderer);
            if (mesh == null) return false;
            begin(mesh);
            put(state, mesh, m.m30(), m.m31(), m.m32(), pack(m.m20(), m.m00()), light);
            return true;
        }
        if (!LayerDraw.available()) return false;
        if (state.placedStack != stack || state.placedModel != model || state.placedGeneration != generation) state.turnless = false;
        Placement turned = null;
        if (!state.turnless) {
            if (mode == Mode.VANILLA) turned = Placement.turn(context, leftHand, overlay, m, pose.normal(), false);
            if (turned == null && !rests(state, context, leftHand, overlay, m, pose)) turned = Placement.turn(context, leftHand, overlay, m, pose.normal(), true);
        }
        if (turned != null) {
            lookUp(state, entity, stack, model, turned, renderer);
            if (state.placed != null && !state.placed.watchesView) {
                ItemMesh mesh = state.placed.mesh(stack, renderer, light);
                if (mesh == null) return false;
                begin(mesh);
                putTurned(mesh, m.m30(), m.m31(), m.m32(), light, state.ids);
                return true;
            }
            state.turnless = true;
        }
        Placement placement = Placement.of(context, leftHand, overlay, m, pose.normal());
        if (placement == null) return false;
        int rotation = pack(Placement.sin, Placement.cos);
        lookUp(state, entity, stack, model, placement, renderer);
        if (state.placed != null && watchesView(state.placed)) {
            return putCopy(state.placed, m.m30(), m.m31(), m.m32(), Placement.sin, Placement.cos, light, stack, renderer, state.ids);
        }
        ItemMesh mesh = state.placed == null ? null : state.placed.mesh(stack, renderer, light);
        if (mesh == null) return false;
        begin(mesh);
        put(mesh, false, m.m30(), m.m31(), m.m32(), rotation, light, -1, -1, state.ids);
        return true;
    }

    /**
     * Whether to make a mesh for this exact pose. That is also right for uneven scaling, and shader packs can draw the
     * instances directly because spin is all they add.
     */
    private static boolean rests(ItemState state, ItemDisplayContext context, boolean leftHand, int overlay, Matrix4f m, PoseStack.Pose pose) {
        Placement placement = Placement.of(context, leftHand, overlay, m, pose.normal());
        if (placement == null || !placement.equals(state.resting)) {
            state.resting = placement;
            state.restingSince = frameMillis;
            return false;
        }
        return frameMillis - state.restingSince > (mode == Mode.VANILLA ? 100 : 1000)
            && (mode == Mode.VANILLA || placement.equals(state.placement) || CapturedItems.fewPlaced());
    }

    private static void lookUp(ItemState state, ItemEntity entity, ItemStack stack, BakedModel model, Placement placement, ItemRenderer renderer) {
        if (state.placedStack == stack && state.placedModel == model && state.placedCount == stack.getCount() && state.placedGeneration == generation
            && placement.equals(state.placement) && frameMillis < state.placedUntil) return;
        state.placed = CapturedItems.changing(stack, model, renderer, ALL_ANIMATED || model.isCustomRenderer() && !(state.still && stack == entity.getItem()), placement);
        state.placedStack = stack;
        state.placedModel = model;
        state.placedCount = stack.getCount();
        state.placedGeneration = generation;
        state.placement = placement;
        state.placedUntil = frameMillis + 1000 + entity.getId() * 13L % 1000;
    }

    private static int pack(float sin, float cos) {
        return Math.round(Mth.clamp(sin, -1F, 1F) * 32767F) & 0xFFFF | Math.round(Mth.clamp(cos, -1F, 1F) * 32767F) << 16;
    }

    private static void update(ItemState state, ItemEntity entity, ItemRenderer renderer) {
        long epoch = epoch(entity);
        ItemStack stack = entity.getItem();
        if (state.epoch != epoch || state.stack != stack || state.generation != generation) {
            state.epoch = epoch;
            state.stack = stack;
            state.generation = generation;
            state.mesh = null;
            state.recording = null;
            refresh(state, entity, stack, renderer);
        }
    }

    private static ItemMesh mesh(ItemState state, ItemStack stack, int packedLight, ItemRenderer renderer) {
        ItemMesh mesh = state.recording != null ? state.recording.mesh(stack, renderer, packedLight) : state.mesh;
        return mesh != null && (mesh == ItemMesh.NOTHING || isSimple(mesh) || LayerDraw.available()) ? mesh : null;
    }

    private static boolean isSimple(ItemMesh mesh) {
        return mode == Mode.VANILLA && mesh.simple && !CoreShaders.itemsReplaced;
    }

    private static void begin(ItemMesh mesh) {
        if (mesh == ItemMesh.NOTHING) return;
        if (!mesh.queued) {
            mesh.queued = true;
            (isSimple(mesh) ? SIMPLE : LAYERED).add(mesh);
        }
        if (glowing && mesh.outlineCount == 0) OUTLINED.add(mesh);
    }

    private static void put(ItemState state, ItemMesh mesh, float x, float y, float z, int rotation, int light) {
        put(mesh, state.foil, x, y, z, rotation, light, state.color0, state.color1, state.ids);
    }

    private static void put(ItemMesh mesh, boolean foil, float x, float y, float z, int rotation, int light, int color0, int color1, int ids) {
        if (mesh == ItemMesh.NOTHING) return;
        int ids0 = 0, ids1 = 0;
        if (mode != Mode.VANILLA) {
            ids0 = IrisCompat.entityId() & 0xFFFF | ids << 16;
            ids1 = ids >>> 16;
        }
        // Glint does not show in a shadow map
        mesh.add(foil && mode != Mode.PACK_SHADOW_MAP, x, y, z, rotation, light, color0, color1, ids0, ids1);
        if (glowing) {
            OutlineColorAccessor color = (OutlineColorAccessor) glowBuffers;
            mesh.addOutline(x, y, z, rotation, 0xFF000000 | color.better2d$blue() << 16 | color.better2d$green() << 8 | color.better2d$red());
        }
    }

    private static void putTurned(ItemMesh mesh, float x, float y, float z, int light, int ids) {
        if (mesh == ItemMesh.NOTHING) return;
        mesh.turn(glowing);
        put(mesh, false, x, y, z, NO_SPIN, light, -1, -1, ids);
    }

    /** Shadow maps have no viewer to turn to. */
    private static boolean watchesView(CapturedItems.Recording recording) {
        return recording.watchesView && mode != Mode.PACK_SHADOW_MAP;
    }

    private static final Matrix4f PLACE = new Matrix4f();
    private static final int NO_SPIN = pack(0F, 1F);

    private static boolean putCopy(CapturedItems.Recording recording, float x, float y, float z, float sin, float cos, int light, ItemStack stack, ItemRenderer renderer, int ids) {
        PLACE.set(cos, 0F, -sin, 0F, 0F, 1F, 0F, 0F, sin, 0F, cos, 0F, x, y, z, 1F);
        ItemMesh mesh = recording.meshAt(PLACE, stack, renderer, light);
        if (mesh == null) return false;
        begin(mesh);
        put(mesh, false, x, y, z, NO_SPIN, light, -1, -1, ids);
        return true;
    }

    private static boolean place(ItemState state, ItemEntity entity, float partialTick, int light, ItemRenderer renderer) {
        update(state, entity, renderer);
        ItemStack stack = entity.getItem();
        CapturedItems.Recording own = state.recording != null && watchesView(state.recording) ? state.recording : null;
        ItemMesh mesh = own != null ? null : mesh(state, stack, light, renderer);
        if (own == null) {
            if (mesh == null) return false;
            begin(mesh);
        }

        // ItemEntityRenderer.render and renderMultipleFromCount, without the matrix stack
        float x = OFFSET.x;
        float y = OFFSET.y + state.baseY;
        if (state.bob) y += Mth.sin((entity.getAge() + partialTick) / 10.0F + entity.bobOffs) * 0.1F + 0.1F;
        float z = OFFSET.z;
        float spin = entity.getSpin(partialTick);
        float sin = (float) Math.sin(spin), cos = (float) Math.cos(spin);
        int rotation = pack(sin, cos);
        int copies = state.copies;
        if (copies == 1) {
            if (own != null) return putCopy(own, x, y, z, sin, cos, light, stack, renderer, state.ids);
            put(state, mesh, x, y, z, rotation, light);
            return true;
        }
        boolean gui3d = state.gui3d;
        float step = state.step;
        float depth = step * (copies - 1) * -0.5F;
        random = (state.seed ^ 0x5DEECE66DL) & 0xFFFFFFFFFFFFL;
        for (int i = 0; i < copies; i++) {
            float dx = 0F, dy = 0F, dz = depth;
            if (i > 0 && state.spread) {
                if (gui3d) {
                    dx = (nextFloat() * 2.0F - 1.0F) * 0.15F;
                    dy = (nextFloat() * 2.0F - 1.0F) * 0.15F;
                    dz = (nextFloat() * 2.0F - 1.0F) * 0.15F;
                } else {
                    dx = (nextFloat() * 2.0F - 1.0F) * 0.15F * 0.5F;
                    dy = (nextFloat() * 2.0F - 1.0F) * 0.15F * 0.5F;
                }
            }
            float px = x + cos * dx + sin * dz, py = y + dy, pz = z - sin * dx + cos * dz;
            if (own == null) put(state, mesh, px, py, pz, rotation, light);
            else if (!putCopy(own, px, py, pz, sin, cos, light, stack, renderer, state.ids) && i == 0) return false;
            depth += step;
        }
        return true;
    }

    private static float nextFloat() {
        random = random * 0x5DEECE66DL + 0xBL & 0xFFFFFFFFFFFFL;
        return (int) (random >> 24) * 5.9604645E-8F;
    }

    /** Changes every 50 ms, offset per entity so refreshes do not pile up in one frame. */
    private static long epoch(ItemEntity entity) {
        return (frameMillis + entity.getId() * 13L) / 50L;
    }

    private static void refresh(ItemState state, ItemEntity entity, ItemStack stack, ItemRenderer renderer) {
        if (stack.isEmpty()) return;
        // Vanilla places an item by this model even where it draws another
        BakedModel model = renderer.getModel(stack, entity.level(), null, entity.getId()), drawn = model;
        if (stack.is(Items.TRIDENT)) drawn = Minecraft.getInstance().getModelManager().getModel(TRIDENT);
        else if (stack.is(Items.SPYGLASS)) drawn = Minecraft.getInstance().getModelManager().getModel(SPYGLASS);

        state.model = model;
        state.still = true;
        state.foil = stack.hasFoil();
        ItemMesh mesh = drawn.isCustomRenderer() ? null : bakedMesh(drawn);
        boolean ownGlint = state.foil && (stack.is(ItemTags.COMPASSES) || stack.is(Items.CLOCK)); // these project glint differently
        if (mesh != null && !ownGlint && fitsBaked(state, stack, model, drawn, mesh, renderer)) {
            state.mesh = mesh;
        } else {
            if (!LayerDraw.available()) return;
            boolean still = !ALL_ANIMATED && (mesh != null ? ownGlint : drawn.getClass() == BuiltInModel.class)
                && BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace().equals(ResourceLocation.DEFAULT_NAMESPACE);
            state.still = still;
            state.recording = still ? CapturedItems.still(stack, model, mesh != null && mesh.cutout, renderer) : changing(state, entity, stack, model, renderer);
            state.foil = false;
            state.color0 = -1;
            state.color1 = -1;
        }
        if (mode != Mode.VANILLA) state.ids = IrisCompat.itemIds(stack.getItem());

        state.bob = true;
        state.spread = true;
        //? if neoforge {
        /*var extensions = net.neoforged.neoforge.client.extensions.common.IClientItemExtensions.of(stack);
        state.bob = extensions.shouldBobAsEntity(stack);
        state.spread = extensions.shouldSpreadAsEntity(stack);
        *///?}

        var ground = model.getTransforms().getTransform(ItemDisplayContext.GROUND);
        state.gui3d = model.isGui3d();
        state.baseY = 0.25F * ground.scale.y();
        state.step = state.gui3d ? 0F : 0.09375F * ground.scale.z();
        state.copies = copies(stack.getCount());
        state.seed = ItemEntityRenderer.getSeedForItemStack(stack);
    }

    /** Asks {@link CapturedItems#changing} only once a second while the stack is the same object. */
    private static CapturedItems.Recording changing(ItemState state, ItemEntity entity, ItemStack stack, BakedModel model, ItemRenderer renderer) {
        if (state.recordedStack != stack || state.recordedModel != model || state.recordedCount != stack.getCount()
            || state.recordedGeneration != generation || frameMillis >= state.lookUpAt) {
            state.lastRecording = CapturedItems.changing(stack, model, renderer, ALL_ANIMATED || model.isCustomRenderer(), null);
            state.recordedStack = stack;
            state.recordedModel = model;
            state.recordedCount = stack.getCount();
            state.recordedGeneration = generation;
            state.lookUpAt = frameMillis + 1000 + entity.getId() * 13L % 1000;
        }
        return state.lastRecording;
    }

    private static ItemMesh bakedMesh(BakedModel model) {
        if (model.getClass() != SimpleBakedModel.class) return null;
        ItemMesh mesh = ((MeshHolder) model).better2d$mesh();
        if (mesh == null || mesh.generation != generation) mesh = createMesh(model);
        return mesh.batchable ? mesh : null;
    }

    private static boolean fitsBaked(ItemState state, ItemStack stack, BakedModel model, BakedModel drawn, ItemMesh mesh, ItemRenderer renderer) {
        RenderType type = renderType(stack, drawn);
        if (type != Sheets.cutoutBlockSheet() && type != Sheets.translucentCullBlockSheet() && type != Sheets.translucentItemSheet()) return false;
        if (mesh.layer == null) {
            mesh.layer = Layer.of(type, !mesh.cutout, false, 0);
            mesh.simple = mesh.cutout && type != Sheets.translucentItemSheet();
        } else if (mesh.layer.type != type && !isSimple(mesh)) {
            return false; // two items share a model but not a render type
        }
        int color0 = -1, color1 = -1;
        if (mesh.tint0 != -1) {
            ItemColors colors = ((ItemRendererAccessor) renderer).better2d$itemColors();
            color0 = colors.getColor(stack, mesh.tint0);
            if (mesh.tint1 != -1) color1 = colors.getColor(stack, mesh.tint1);
            if (!mesh.layer.sorted && !(isPlain(color0) && isPlain(color1))) return false; // would make an opaque texture see-through
        }
        state.color0 = argbToAbgr(color0);
        state.color1 = argbToAbgr(color1);
        if (!CapturedItems.matches(mesh, stack, model, type, state.foil, state.color0, state.color1, renderer)) return false;
        if (type == Sheets.cutoutBlockSheet() && isSimple(mesh)) { // vanilla's shader for these ignores the tint's alpha
            state.color0 |= 0xFF000000;
            state.color1 |= 0xFF000000;
        }
        return true;
    }

    /** Fully opaque, or fully transparent like undyed wolf armor's dye. */
    private static boolean isPlain(int argb) {
        return argb >>> 24 == 0xFF || argb >>> 24 == 0;
    }

    public static int light(ItemEntity entity, float partialTick, EntityRenderer<? super ItemEntity> renderer) {
        if (!collecting) return -1;
        ItemState state = ((ItemState.Holder) entity).better2d$state();
        long epoch = epoch(entity);
        if (state.lightEpoch != epoch) {
            state.lightEpoch = epoch;
            state.light = renderer.getPackedLightCoords(entity, partialTick);
        }
        return state.light;
    }

    public static boolean addShadow(ItemEntity entity, PoseStack poseStack, MultiBufferSource buffers, float strength, float partialTick, LevelReader level, float radius) {
        if (!locate(poseStack, buffers)) return false;
        if (mode == Mode.VANILLA && CoreShaders.itemsReplaced && !LayerDraw.available()) return false;
        if (mode != Mode.VANILLA && IrisCompat.entityShadowsDisabled()) return true;
        ShadowBatcher.add(((ItemState.Holder) entity).better2d$state(), entity, OFFSET.x, OFFSET.y, OFFSET.z, strength, partialTick, level, radius, epoch(entity));
        return true;
    }

    public static boolean isLeftToVanilla(ItemEntity entity) {
        ItemState state = ((ItemState.Holder) entity).better2d$state();
        return state.seen && !state.batched;
    }

    public static boolean isBatched(ItemEntity entity) {
        return ((ItemState.Holder) entity).better2d$state().batched;
    }

    private static ItemMesh createMesh(BakedModel model) {
        ItemMesh mesh = ItemMesh.build(model, generation);
        if (mesh.batchable && InstancedDraw.meshes.size > MESH_LIMIT * 4) mesh = ItemMesh.rejected(generation);
        if (mesh.batchable) InstancedDraw.upload(mesh);
        ((MeshHolder) model).better2d$setMesh(mesh);
        return mesh;
    }

    private static RenderType renderType(ItemStack stack, BakedModel model) {
        // Only matters with Fabulous graphics; same condition as in ItemRenderer.render
        boolean direct = !(stack.getItem() instanceof BlockItem item)
            || !(item.getBlock() instanceof HalfTransparentBlock) && !(item.getBlock() instanceof StainedGlassPaneBlock);
        //? if neoforge {
        /*List<RenderType> types = model.getRenderTypes(stack, direct);
        return types.size() == 1 ? types.get(0) : null;
        *///?} else {
        return ItemBlockRenderTypes.getRenderType(stack, direct);
        //?}
    }

    private static int copies(int count) {
        return count <= 1 ? 1 : count <= 16 ? 2 : count <= 32 ? 3 : count <= 48 ? 4 : 5;
    }

    private static int argbToAbgr(int c) {
        return c & 0xFF00FF00 | (c & 0xFF) << 16 | c >> 16 & 0xFF;
    }
}
