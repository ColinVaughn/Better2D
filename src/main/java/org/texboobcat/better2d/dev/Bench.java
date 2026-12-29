package org.texboobcat.better2d.dev;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;
import jdk.jfr.Configuration;
import jdk.jfr.Recording;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.lwjgl.opengl.GL33C;
import org.texboobcat.better2d.Better2D;

/**
 * In-game A/B benchmark: builds a flat world, spawns dropped items, freezes the world, then renders the exact same
 * frame with the mod off and on. Writes frame times, JFR recordings and screenshots to run/better2d-bench/, then exits.
 *
 * Scenes: flat (2D items), blocks, mixed (every registered item), special (see-through items and ones drawn by code),
 * modded (every item of the installed mods), empty (no items; the floor for the others).
 */
public final class Bench {
    private static final String SCENE = System.getProperty("better2d.bench", "flat");
    private static final int COUNT = Integer.getInteger("better2d.bench.count", 4096);
    private static final double SECONDS = Double.parseDouble(System.getProperty("better2d.bench.seconds", "5"));
    private static final boolean JFR = !"false".equals(System.getProperty("better2d.bench.jfr"));
    private static final String WORLD = "better2d_bench";
    private static final int SIDE = Integer.getInteger("better2d.bench.side", 64);
    private static final double SPAN = Integer.getInteger("better2d.bench.span", 16);
    /** Two timed passes, then one under JFR. JFR sampling slows that one, so ignore its timings. */
    private static final boolean[] PASSES = {false, true, true};

    private static final Minecraft MC = Minecraft.getInstance();
    private static final Path OUT = MC.gameDirectory.toPath().resolve("better2d-bench");

    private static int stage;
    private static long stageStart = System.nanoTime();
    private static int pass;
    private static java.util.concurrent.CompletableFuture<Void> reload;
    private static Recording recording;
    private static final com.sun.management.OperatingSystemMXBean SYSTEM =
        (com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean();
    private static long cpuStart;
    private static long lastFrame;
    private static final long[] frameNs = new long[1 << 20];
    private static final long[] cpuNs = new long[1 << 20];
    private static int frames;
    private static final int[] queries = new int[8];
    private static int queryHead;
    private static long gpuTotal;
    private static int gpuSamples;
    private static final List<String> report = new ArrayList<>();
    private static final NativeImage[] shots = new NativeImage[3];

    private Bench() {
    }

    private static double elapsed() {
        return (System.nanoTime() - stageStart) / 1e9;
    }

    private static void next() {
        stage++;
        stageStart = System.nanoTime();
    }

    public static void frameStart() {
        try {
            step();
        } catch (Throwable t) {
            Better2D.LOG.error("BENCH FAILED", t);
            MC.stop();
        }
        if (stage == 5) {
            int q = queryHead % queries.length;
            if (queryHead >= queries.length) {
                gpuTotal += GL33C.glGetQueryObjecti64(queries[q], GL33C.GL_QUERY_RESULT);
                gpuSamples++;
            }
            GL33C.glBeginQuery(GL33C.GL_TIME_ELAPSED, queries[q]);
        }
        cpuStart = System.nanoTime();
    }

    public static void frameEnd() {
        if (stage != 5) return;
        long now = System.nanoTime();
        GL33C.glEndQuery(GL33C.GL_TIME_ELAPSED);
        queryHead++;
        if (lastFrame != 0 && frames < frameNs.length) {
            cpuNs[frames] = now - cpuStart;
            frameNs[frames++] = now - lastFrame;
        }
        lastFrame = now;
    }

    private static void step() throws Exception {
        switch (stage) {
            case 0 -> {
                if (MC.getOverlay() != null || MC.screen == null || MC.level != null) return;
                Files.createDirectories(OUT);
                OddItems.registerColors();
                options();
                next(); // first: world creation renders frames and re-enters this method
                createWorld();
            }
            case 1 -> {
                if (MC.level == null || MC.player == null || MC.screen != null || elapsed() < 3) return;
                IntegratedServer server = MC.getSingleplayerServer();
                server.execute(() -> spawn(server));
                next();
            }
            case 2 -> {
                MC.options.hideGui = true;
                if (elapsed() < 3) return;
                IntegratedServer server = MC.getSingleplayerServer();
                server.execute(() -> server.tickRateManager().setFrozen(true));
                next();
            }
            case 3 -> {
                if (elapsed() < 2) return;
                GL33C.glGenQueries(queries);
                Better2D.enabled = PASSES[pass];
                next();
            }
            case 4 -> {
                if (elapsed() < 3) return;
                frames = 0;
                lastFrame = 0;
                queryHead = 0;
                gpuTotal = 0;
                gpuSamples = 0;
                SYSTEM.getCpuLoad();
                SYSTEM.getProcessCpuLoad();
                if (JFR && pass >= 2) {
                    recording = new Recording(Configuration.getConfiguration("profile"));
                    recording.enable("jdk.ExecutionSample").withPeriod(java.time.Duration.ofMillis(1));
                    recording.enable("jdk.NativeMethodSample").withPeriod(java.time.Duration.ofMillis(1));
                    recording.start();
                }
                next();
            }
            case 5 -> {
                if (elapsed() < SECONDS) return;
                finishPass();
                if (++pass < PASSES.length) {
                    stage = 3;
                    stageStart = System.nanoTime() - 3_000_000_000L;
                } else {
                    Better2D.enabled = false;
                    next();
                }
            }
            case 6, 7, 8 -> { // off, on, off in adjacent frames; the step runs before the frame it configures
                if (stage == 6 && Boolean.getBoolean("better2d.bench.reload")) {
                    if (reload == null) reload = MC.reloadResourcePacks();
                    if (!reload.isDone() || MC.getOverlay() != null) {
                        stageStart = System.nanoTime();
                        return;
                    }
                }
                if (elapsed() < 0.5 && stage == 6) return;
                shots[stage - 6] = Screenshot.takeScreenshot(MC.getMainRenderTarget());
                Better2D.enabled = stage == 6;
                next();
                if (stage == 9) {
                    compare();
                    Files.write(OUT.resolve(SCENE + ".txt"), report);
                    report.forEach(line -> Better2D.LOG.info("BENCH {}", line));
                    next();
                    MC.stop();
                }
            }
            default -> {
            }
        }
    }

    private static void finishPass() throws IOException {
        String mode = PASSES[pass] ? "on " : "off";
        if (recording != null) {
            recording.stop();
            recording.dump(OUT.resolve(SCENE + "-" + mode.trim() + ".jfr"));
            recording.close();
            recording = null;
        }
        long[] f = Arrays.copyOf(frameNs, frames);
        long[] c = Arrays.copyOf(cpuNs, frames);
        Arrays.sort(f);
        Arrays.sort(c);
        double avg = Arrays.stream(f).average().orElse(0) / 1e6;
        report.add(String.format("%s #%d %s | fps %.0f | frame avg %.3f p50 %.3f p99 %.3f ms | cpu p50 %.3f ms | gpu avg %.3f ms | other programs %.1f cores | %s",
            SCENE, pass, mode, 1000 / avg, avg, f[frames / 2] / 1e6, f[(int) (frames * 0.99)] / 1e6, c[frames / 2] / 1e6,
            gpuTotal / 1e6 / Math.max(1, gpuSamples),
            Math.max(0, SYSTEM.getCpuLoad() - SYSTEM.getProcessCpuLoad()) * SYSTEM.getAvailableProcessors(), MC.levelRenderer.getEntityStatistics()));
    }

    private static void compare() throws IOException {
        shots[0].writeToFile(OUT.resolve(SCENE + "-off.png"));
        shots[1].writeToFile(OUT.resolve(SCENE + "-on.png"));
        report.add(diff("noise off/off", shots[0], shots[2], null));
        report.add(diff("change off/on", shots[2], shots[1], OUT.resolve(SCENE + "-diff.png")));
        blame(shots[2], shots[1]);
        java.util.Set<String> vanilla = new java.util.TreeSet<>();
        int total = 0, batched = 0;
        for (var entity : MC.level.entitiesForRendering()) {
            if (!(entity instanceof ItemEntity item)) continue;
            total++;
            if (org.texboobcat.better2d.render.ItemBatcher.isBatched(item)) batched++;
            else if (org.texboobcat.better2d.render.ItemBatcher.isLeftToVanilla(item)) {
                vanilla.add(BuiltInRegistries.ITEM.getKey(item.getItem().getItem()).getPath());
            }
        }
        report.add("batched " + batched + "/" + total + ", through vanilla: " + vanilla);
    }

    private static void blame(NativeImage a, NativeImage b) {
        var camera = MC.gameRenderer.getMainCamera();
        var matrix = new org.joml.Matrix4f().perspective((float) Math.toRadians(MC.options.fov().get()), (float) a.getWidth() / a.getHeight(), 0.05F, 100F)
            .rotateX((float) Math.toRadians(camera.getXRot())).rotateY((float) Math.toRadians(camera.getYRot() + 180F));
        record Spot(float x, float y, float depth, ItemEntity entity) { }
        List<Spot> spots = new ArrayList<>();
        for (var entity : MC.level.entitiesForRendering()) {
            if (!(entity instanceof ItemEntity item)) continue;
            var p = entity.position().add(0, 0.25, 0).subtract(camera.getPosition());
            var v = matrix.transform(new org.joml.Vector4f((float) p.x, (float) p.y, (float) p.z, 1F));
            if (v.w > 0 && v.w < 17) spots.add(new Spot((v.x / v.w + 1) / 2 * a.getWidth(), (1 - v.y / v.w) / 2 * a.getHeight(), v.w, item));
        }
        java.util.Map<String, Integer> byItem = new java.util.TreeMap<>();
        for (int y = 0; y < a.getHeight(); y++) {
            for (int x = 0; x < a.getWidth(); x++) {
                int p = a.getPixelRGBA(x, y), q = b.getPixelRGBA(x, y), d = 0;
                for (int s = 0; s < 24; s += 8) d = Math.max(d, Math.abs((p >> s & 255) - (q >> s & 255)));
                if (d <= 8) continue;
                Spot best = null;
                float bestDistance = Float.MAX_VALUE;
                for (Spot spot : spots) {
                    float distance = (float) Math.hypot(spot.x - x, spot.y - y) * spot.depth;
                    if (distance < bestDistance) {
                        bestDistance = distance;
                        best = spot;
                    }
                }
                if (best != null) byItem.merge(BuiltInRegistries.ITEM.getKey(best.entity.getItem().getItem()).getPath(), 1, Integer::sum);
            }
        }
        report.add("nearest items: " + byItem.entrySet().stream().sorted((m, n) -> n.getValue() - m.getValue()).limit(40).map(Object::toString).toList());
    }

    private static String diff(String name, NativeImage a, NativeImage b, Path out) throws IOException {
        int differing = 0, large = 0, max = 0;
        try (NativeImage image = new NativeImage(a.getWidth(), a.getHeight(), false)) {
            for (int y = 0; y < a.getHeight(); y++) {
                for (int x = 0; x < a.getWidth(); x++) {
                    int p = a.getPixelRGBA(x, y), q = b.getPixelRGBA(x, y), d = 0;
                    for (int s = 0; s < 24; s += 8) d = Math.max(d, Math.abs((p >> s & 255) - (q >> s & 255)));
                    if (d > 0) differing++;
                    if (d > 8) large++;
                    max = Math.max(max, d);
                    int v = Math.min(255, d * 8);
                    image.setPixelRGBA(x, y, 0xFF000000 | v << 16 | v << 8 | v);
                }
            }
            if (out != null) image.writeToFile(out);
        }
        return String.format("%s: %d px differ, %d by more than 8/255, max %d", name, differing, large, max);
    }

    private static void options() {
        MC.options.enableVsync().set(false);
        MC.options.framerateLimit().set(260);
        MC.options.graphicsMode().set(Boolean.getBoolean("better2d.bench.fabulous") ? net.minecraft.client.GraphicsStatus.FABULOUS : net.minecraft.client.GraphicsStatus.FANCY);
        MC.options.renderDistance().set(4);
        MC.options.cloudStatus().set(CloudStatus.OFF);
        MC.options.particles().set(ParticleStatus.MINIMAL);
        MC.options.bobView().set(false);
        MC.options.glintSpeed().set(0.0); // glint scrolls with real time, which would show up in the image comparison
        MC.options.pauseOnLostFocus = false;
        MC.getTutorial().setStep(net.minecraft.client.tutorial.TutorialSteps.NONE);
    }

    private static void createWorld() throws IOException {
        if (MC.getLevelSource().levelExists(WORLD)) {
            try (var access = MC.getLevelSource().createAccess(WORLD)) {
                access.deleteLevel();
            }
        }
        GameRules rules = new GameRules();
        rules.getRule(GameRules.RULE_DAYLIGHT).set(false, null);
        rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, null);
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
        LevelSettings settings = new LevelSettings(WORLD, GameType.SPECTATOR, false, Difficulty.PEACEFUL, true, rules, WorldDataConfiguration.DEFAULT);
        MC.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(1L, false, false),
            access -> access.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions(),
            new TitleScreen());
    }

    private static boolean isSpecial(Item item) {
        var model = MC.getItemRenderer().getItemModelShaper().getItemModel(item);
        if (BillboardItems.ENABLED) return model != null && model.isCustomRenderer();
        return model != null && model.isCustomRenderer()
            || item instanceof BlockItem block && net.minecraft.client.renderer.ItemBlockRenderTypes.getChunkRenderType(block.getBlock().defaultBlockState()) == net.minecraft.client.renderer.RenderType.translucent()
            || List.of("trident", "spyglass", "wolf_armor", "filled_map", "compass", "clock").contains(BuiltInRegistries.ITEM.getKey(item).getPath());
    }

    private static net.minecraft.world.scores.PlayerTeam team(ServerLevel level) {
        var team = level.getScoreboard().getPlayerTeam("bench");
        if (team == null) {
            team = level.getScoreboard().addPlayerTeam("bench");
            team.setColor(net.minecraft.ChatFormatting.RED);
        }
        return team;
    }

    private static void decorate(ItemStack stack, int i, ServerLevel level) {
        if (i % 2 == 0) return;
        var colors = net.minecraft.world.item.DyeColor.values();
        if (stack.is(net.minecraft.world.item.Items.SHIELD) || stack.getItem() instanceof net.minecraft.world.item.BannerItem) {
            var patterns = level.registryAccess().registryOrThrow(Registries.BANNER_PATTERN).holders().toList();
            var layers = new net.minecraft.world.level.block.entity.BannerPatternLayers.Builder();
            for (int n = 0; n < 1 + i % 4; n++) layers.add(patterns.get((i / 7 + n * 5) % 6 * 6), colors[(i / 3 + n * 3) % 16]);
            stack.set(DataComponents.BANNER_PATTERNS, layers.build());
            if (stack.is(net.minecraft.world.item.Items.SHIELD)) stack.set(DataComponents.BASE_COLOR, colors[i % 16]);
        } else if (stack.is(net.minecraft.world.item.Items.PLAYER_HEAD)) {
            stack.set(DataComponents.PROFILE, new net.minecraft.world.item.component.ResolvableProfile(new com.mojang.authlib.GameProfile(new java.util.UUID(i, i * 31L), "bench" + i)));
        } else if (stack.is(net.minecraft.world.item.Items.DECORATED_POT)) {
            stack.set(DataComponents.POT_DECORATIONS, new net.minecraft.world.level.block.entity.PotDecorations(net.minecraft.world.item.Items.ARMS_UP_POTTERY_SHERD,
                net.minecraft.world.item.Items.BRICK, net.minecraft.world.item.Items.SKULL_POTTERY_SHERD, net.minecraft.world.item.Items.HEART_POTTERY_SHERD));
        }
    }

    private static void spawn(IntegratedServer server) {
        ServerLevel level = server.overworld();
        level.setDayTime(6000);
        int floor = -60;
        for (int i = 0; i < 4; i++) level.setBlockAndUpdate(new BlockPos(3 + i * 3, floor - 1, 8), Blocks.GLOWSTONE.defaultBlockState());

        ServerPlayer player = server.getPlayerList().getPlayers().get(0);
        player.teleportTo(level, 8, floor + 4, -1.5, 0, 35);

        Predicate<Item> filter = switch (SCENE) {
            case "blocks" -> item -> item instanceof BlockItem;
            case "mixed" -> item -> true;
            case "special" -> Bench::isSpecial;
            case "modded" -> item -> !BuiltInRegistries.ITEM.getKey(item).getNamespace().equals("minecraft")
                && BuiltInRegistries.ITEM.getKey(item).getNamespace().startsWith(System.getProperty("better2d.bench.namespace", ""));
            default -> item -> !(item instanceof BlockItem);
        };
        OddItems.spawnHolders(level, floor);
        List<Item> items = BuiltInRegistries.ITEM.stream().filter(filter)
            .filter(item -> item != net.minecraft.world.item.Items.AIR).toList();
        int count = SCENE.equals("empty") ? 0 : COUNT;
        for (int i = 0; i < count; i++) {
            // Stacks of 1, 16, 32, 48, 64 draw 1..5 copies
            Item item = items.get((i + Integer.getInteger("better2d.bench.first", 0)) * (items.size() % 7 == 0 ? 11 : 7) % items.size());
            ItemStack stack = new ItemStack(item, Math.min(item.getDefaultMaxStackSize(), Math.max(1, (i % 5) * 16)));
            if (!SCENE.equals("flat") && !SCENE.equals("blocks") && i % 11 == 0) stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            if (SCENE.equals("special")) decorate(stack, i, level);
            double x = 8 + ((i % SIDE + 0.5) / SIDE - 0.5) * SPAN;
            double z = (i / SIDE % SIDE + 0.5) * SPAN / SIDE;
            ItemEntity entity = new ItemEntity(level, x, floor + (i / (SIDE * SIDE)) * 0.3, z, stack, 0, 0, 0);
            if (Boolean.getBoolean("better2d.bench.glow") && i % 3 == 0) {
                entity.setGlowingTag(true);
                if (i % 2 == 0) level.getScoreboard().addPlayerToTeam(entity.getScoreboardName(), team(level));
            }
            entity.setNoGravity(true);
            entity.setNeverPickUp();
            entity.setUnlimitedLifetime();
            level.addFreshEntity(entity);
        }
    }
}
