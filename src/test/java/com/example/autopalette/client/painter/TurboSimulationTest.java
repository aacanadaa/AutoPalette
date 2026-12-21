package com.example.autopalette.client.painter;

import com.example.autopalette.client.palette.ArtMapPalette;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Deterministic physics simulator verifying AutoPalette Turbo against exact server-side
 * ArtMap semantics (upstream 150ms + unconditional lastStroke lockout bug, legacy Fupery
 * ShadingDye.equals, modern BlockStack resultColor, Dye.flowBrush Bresenham interpolation,
 * Fill bucket, async Netty vs main-tick equip races, jitter, packet drops, and fallback).
 */
public final class TurboSimulationTest {
    private static final int[] COLOR_IDS = {4, 6, 9, 14, 15, 16, 17, 18, 19, 20, 23, 24, 25, 26, 27, 29, 30, 51};
    private static final String[] COLOR_ITEMS = {
            "minecraft:red_dye", "minecraft:light_gray_dye", "minecraft:gray_dye", "minecraft:bone_meal",
            "minecraft:orange_dye", "minecraft:magenta_dye", "minecraft:light_blue_dye", "minecraft:yellow_dye",
            "minecraft:lime_dye", "minecraft:pink_dye", "minecraft:cyan_dye", "minecraft:purple_dye",
            "minecraft:lapis_lazuli", "minecraft:cocoa_beans", "minecraft:green_dye", "minecraft:ink_sac",
            "minecraft:gold_nugget", "minecraft:charcoal"
    };

    private static final ArtMapPalette.PaletteEntry[] ENTRIES = buildEntries();

    private static ArtMapPalette.PaletteEntry[] buildEntries() {
        ArtMapPalette.PaletteEntry[] arr = new ArtMapPalette.PaletteEntry[COLOR_IDS.length];
        for (int i = 0; i < COLOR_IDS.length; i++) {
            int r = (COLOR_IDS[i] * 53) & 0xFF;
            int g = (COLOR_IDS[i] * 97) & 0xFF;
            int b = (COLOR_IDS[i] * 149) & 0xFF;
            arr[i] = new ArtMapPalette.PaletteEntry(COLOR_ITEMS[i], COLOR_ITEMS[i], COLOR_IDS[i], r, g, b);
        }
        return arr;
    }

    private static ArtMapPalette.MappedColor mc(int entryIdx, ArtMapPalette.ShadeLevel shade) {
        ArtMapPalette.PaletteEntry e = ENTRIES[entryIdx];
        int r = Math.max(0, Math.min(255, e.r + shade.id * 10));
        int g = Math.max(0, Math.min(255, e.g + shade.id * 10));
        int b = Math.max(0, Math.min(255, e.b + shade.id * 10));
        return new ArtMapPalette.MappedColor(e, shade, r, g, b);
    }

    public static void main(String[] args) {
        int passed = 0;
        passed += runTest("Test 1: 32x32 realistic mural on strict upstream 150ms ArtMap + Bucket (TURBO_AUTO)", TurboSimulationTest::test1_32x32MuralUpstream150);
        passed += runTest("Test 1b: 32x32 high-entropy diamond on strict upstream 150ms ArtMap (TURBO_AUTO)", TurboSimulationTest::test1b_32x32HighEntropyDiamondUpstream150);
        passed += runTest("Test 2: 32x32 checkerboard/dither worst-case on strict upstream 150ms ArtMap", TurboSimulationTest::test2_32x32CheckerboardUpstream150);
        passed += runTest("Test 3: 128x128 shaded mural on strict upstream 150ms ArtMap + Bucket Pre-Fill", TurboSimulationTest::test3_128x128MuralWithBucket);
        passed += runTest("Test 4: 32x32 multi-color shaded on legacy Fupery ArtMap (ShadingDye.equals)", TurboSimulationTest::test4_32x32LegacyFupery);
        passed += runTest("Test 5: 32x32 on 0ms-cooldown server (TURBO_AUTO, BURST 4x/t, BURST 8x/t)", TurboSimulationTest::test5_32x32ZeroCooldown);
        passed += runTest("Test 6: 32x32 TURBO_BURST(8x/t) accidentally on strict 150ms ArtMap (Drop Guard)", TurboSimulationTest::test6_BurstOn150msServer);
        passed += runTest("Test 7: 32x32 strict 150ms ArtMap with ±20ms jitter + 3% packet drops", TurboSimulationTest::test7_JitterAndDrops);
        passed += runTest("Test 8: 32x32 non-flowBrush server (auto-fallback)", TurboSimulationTest::test8_NonFlowFallback);
        passed += runTest("Test 9: 64x64 partially painted canvas (smart shade-reachable skipping)", TurboSimulationTest::test9_64x64PartialCanvas);

        System.out.println("\nALL " + passed + "/10 SIMULATION TESTS PASSED!");
    }

    private static int runTest(String name, Runnable fn) {
        System.out.println("\n=== " + name + " ===");
        fn.run();
        System.out.println("PASS: " + name);
        return 1;
    }

    private static void test1_32x32MuralUpstream150() {
        ArtMapPalette.MappedColor[][] img = makeMuralCanvas(32);
        ServerConfig cfg = new ServerConfig(150, true, false, true, 60, 0, 0.0, 1L);
        SimResult res = simulate(img, makeBlankCanvas(), cfg, AdaptivePaceController.SpeedMode.TURBO_AUTO, 4, true, true, "Turbo-Optimized");
        assertExactMatch(res);
        assertZeroViolations(res);
        assertTrue(res.pixelsPerSecond > 20.0, "Expected >20 px/s (>1 px/t), got " + res.pixelsPerSecond);
    }

    private static void test1b_32x32HighEntropyDiamondUpstream150() {
        ArtMapPalette.MappedColor[][] img = makeGeometricCanvas(32);
        ServerConfig cfg = new ServerConfig(150, true, false, true, 60, 0, 0.0, 11L);
        SimResult res = simulate(img, makeBlankCanvas(), cfg, AdaptivePaceController.SpeedMode.TURBO_AUTO, 4, true, false, "Turbo-Optimized");
        assertExactMatch(res);
        assertZeroViolations(res);
        assertTrue(res.pixelsPerSecond > 7.5, "Expected >7.5 px/s on high-entropy 32x32 diamond, got " + res.pixelsPerSecond);
    }

    private static void test2_32x32CheckerboardUpstream150() {
        ArtMapPalette.MappedColor[][] img = makeCheckerboardCanvas(32, 42L);
        ServerConfig cfg = new ServerConfig(150, true, false, true, 60, 0, 0.0, 2L);
        SimResult res = simulate(img, makeBlankCanvas(), cfg, AdaptivePaceController.SpeedMode.TURBO_AUTO, 4, true, false, "Turbo-Optimized");
        assertExactMatch(res);
        assertZeroViolations(res);
        assertTrue(res.cooldownDetected, "Expected cooldown detection on 150ms server");
    }

    private static void test3_128x128MuralWithBucket() {
        ArtMapPalette.MappedColor[][] img = makeMuralCanvas(128);
        ServerConfig cfg = new ServerConfig(150, true, false, true, 60, 0, 0.0, 3L);
        SimResult res = simulate(img, makeBlankCanvas(), cfg, AdaptivePaceController.SpeedMode.TURBO_AUTO, 4, true, true, "Turbo-Optimized");
        assertExactMatch(res);
        assertZeroViolations(res);
        assertTrue(res.bucketFilled, "Expected Phase 0 bucket pre-fill to fire on 128x128 blank canvas");
        assertTrue(res.pixelsPerSecond > 40.0, "Expected >>40 px/s (>2 px/t) on 128x128 mural, got " + res.pixelsPerSecond);
    }

    private static void test4_32x32LegacyFupery() {
        ArtMapPalette.MappedColor[][] img = makeMultiColorShadedBands(32);
        ServerConfig cfg = new ServerConfig(150, true, true, true, 60, 0, 0.0, 4L);
        SimResult res = simulate(img, makeBlankCanvas(), cfg, AdaptivePaceController.SpeedMode.TURBO_AUTO, 4, true, false, "Turbo-Optimized");
        assertExactMatch(res);
        assertZeroViolations(res);
    }

    private static void test5_32x32ZeroCooldown() {
        ArtMapPalette.MappedColor[][] img = makeGeometricCanvas(32);

        SimResult rAuto = simulate(img, makeBlankCanvas(), new ServerConfig(0, false, false, true, 50, 0, 0.0, 51L),
                AdaptivePaceController.SpeedMode.TURBO_AUTO, 4, true, false, "Turbo-Optimized");
        assertExactMatch(rAuto);
        assertZeroViolations(rAuto);
        assertTrue(rAuto.clicksPerSecond > 20.0, "AUTO 0ms expected >20 clicks/s (>1/t), got " + rAuto.clicksPerSecond);

        SimResult rBurst4 = simulate(img, makeBlankCanvas(), new ServerConfig(0, false, false, true, 50, 0, 0.0, 52L),
                AdaptivePaceController.SpeedMode.TURBO_BURST, 4, true, false, "Turbo-Optimized");
        assertExactMatch(rBurst4);
        assertZeroViolations(rBurst4);
        assertTrue(rBurst4.clicksPerSecond > 20.0, "BURST 4x/t expected >20 clicks/s (>1/t), got " + rBurst4.clicksPerSecond);

        SimResult rBurst8 = simulate(img, makeBlankCanvas(), new ServerConfig(0, false, false, true, 50, 0, 0.0, 53L),
                AdaptivePaceController.SpeedMode.TURBO_BURST, 8, true, false, "Turbo-Optimized");
        assertExactMatch(rBurst8);
        assertZeroViolations(rBurst8);
        assertTrue(rBurst8.clicksPerSecond > 20.0, "BURST 8x/t expected >20 clicks/s (>1/t), got " + rBurst8.clicksPerSecond);
    }

    private static void test6_BurstOn150msServer() {
        ArtMapPalette.MappedColor[][] img = makeGeometricCanvas(32);
        ServerConfig cfg = new ServerConfig(150, true, false, true, 60, 0, 0.0, 6L);
        SimResult res = simulate(img, makeBlankCanvas(), cfg, AdaptivePaceController.SpeedMode.TURBO_BURST, 8, true, false, "Turbo-Optimized");
        assertExactMatch(res);
        assertZeroViolations(res);
        assertTrue(res.cooldownDetected, "Drop guard MUST detect 150ms cooldown when BURST(8x/t) is used on upstream ArtMap");
    }

    private static void test7_JitterAndDrops() {
        ArtMapPalette.MappedColor[][] img = makeGeometricCanvas(32);
        ServerConfig cfg = new ServerConfig(150, true, false, true, 70, 20, 0.03, 7L);
        SimResult res = simulate(img, makeBlankCanvas(), cfg, AdaptivePaceController.SpeedMode.TURBO_AUTO, 4, true, false, "Turbo-Optimized");
        assertExactMatch(res);
        assertZeroViolations(res);
    }

    private static void test8_NonFlowFallback() {
        ArtMapPalette.MappedColor[][] img = makeGeometricCanvas(32);
        ServerConfig cfg = new ServerConfig(150, true, false, false, 60, 0, 0.0, 8L);
        SimResult res = simulate(img, makeBlankCanvas(), cfg, AdaptivePaceController.SpeedMode.TURBO_AUTO, 4, true, false, "Turbo-Optimized");
        assertExactMatch(res);
        assertZeroViolations(res);
        assertTrue(res.flowFallbackTriggered, "Expected auto-fallback to disable flowBrush on non-flow server");
    }

    private static void test9_64x64PartialCanvas() {
        ArtMapPalette.MappedColor[][] img = makeGeometricCanvas(64);
        byte[] initial = makeBlankCanvas();
        int preMatched = 0;
        int shadeOnlyCount = 0;
        for (int y = 0; y < 64; y++) {
            for (int x = 0; x < 64; x++) {
                int idx = TurboStrokePlanner.mapIndex(x, y, 64);
                ArtMapPalette.MappedColor mc = img[x][y];
                if (y < 20) {
                    initial[idx] = TurboStrokePlanner.expectedByteFor(mc);
                    preMatched++;
                } else if (y < 40 && mc.shade != ArtMapPalette.ShadeLevel.BASE) {
                    initial[idx] = TurboStrokePlanner.baseByteFor(mc);
                    shadeOnlyCount++;
                } else if (y < 50 && mc.shade == ArtMapPalette.ShadeLevel.DARKENED_2) {
                    initial[idx] = (byte) (mc.baseEntry.colorId * 4 + ArtMapPalette.ShadeLevel.DARKENED_1.jsonIndex);
                    shadeOnlyCount++;
                }
            }
        }
        TurboStrokePlanner.PassPlan plan = TurboStrokePlanner.planPass(img, initial, 64, "Turbo-Optimized", true, false, null);
        assertTrue(plan.totalTargetPixels == (64 * 64 - preMatched),
                "Expected exact skip of already matching pixels (" + (64 * 64 - preMatched) + "), got " + plan.totalTargetPixels);

        ServerConfig cfg = new ServerConfig(150, true, false, true, 60, 0, 0.0, 9L);
        SimResult res = simulate(img, initial, cfg, AdaptivePaceController.SpeedMode.TURBO_AUTO, 4, true, false, "Turbo-Optimized");
        assertExactMatch(res);
        assertZeroViolations(res);
        assertTrue(shadeOnlyCount > 0, "Fixture should exercise shade-reachable skipping");
    }

    // =========================================================================
    // Canvas Generators
    // =========================================================================

    private static byte[] makeBlankCanvas() {
        byte[] map = new byte[128 * 128];
        Arrays.fill(map, (byte) 0);
        return map;
    }

    private static ArtMapPalette.MappedColor[][] makeGeometricCanvas(int res) {
        ArtMapPalette.MappedColor[][] grid = new ArtMapPalette.MappedColor[res][res];
        int quarter = res / 4;
        for (int y = 0; y < res; y++) {
            for (int x = 0; x < res; x++) {
                if (y < res / 2) {
                    grid[x][y] = mc(6, ArtMapPalette.ShadeLevel.BASE); // sky light blue
                } else {
                    grid[x][y] = mc(14, (x / 4 + y / 4) % 2 == 0 ? ArtMapPalette.ShadeLevel.BASE : ArtMapPalette.ShadeLevel.DARKENED_1);
                }
                if (x >= quarter && x < res - quarter && y >= quarter && y < res - quarter) {
                    int dist = Math.abs(x - res / 2) + Math.abs(y - res / 2);
                    ArtMapPalette.ShadeLevel shade = switch (dist % 4) {
                        case 0 -> ArtMapPalette.ShadeLevel.BASE;
                        case 1 -> ArtMapPalette.ShadeLevel.LIGHTENED;
                        case 2 -> ArtMapPalette.ShadeLevel.DARKENED_1;
                        default -> ArtMapPalette.ShadeLevel.DARKENED_2;
                    };
                    if (dist < quarter) {
                        grid[x][y] = mc(0, shade); // red diamond with all 4 shades
                    } else {
                        grid[x][y] = mc(7, shade); // yellow frame with all 4 shades
                    }
                }
            }
        }
        return grid;
    }

    private static ArtMapPalette.MappedColor[][] makeCheckerboardCanvas(int res, long seed) {
        Random rng = new Random(seed);
        ArtMapPalette.MappedColor[][] grid = new ArtMapPalette.MappedColor[res][res];
        ArtMapPalette.ShadeLevel[] shades = ArtMapPalette.ShadeLevel.values();
        for (int y = 0; y < res; y++) {
            for (int x = 0; x < res; x++) {
                int entryIdx = ((x + y) % 2 == 0) ? 0 : 12;
                if (rng.nextInt(5) == 0) {
                    entryIdx = rng.nextInt(6);
                }
                grid[x][y] = mc(entryIdx, shades[(x * 3 + y) % shades.length]);
            }
        }
        return grid;
    }

    private static ArtMapPalette.MappedColor[][] makeMuralCanvas(int res) {
        ArtMapPalette.MappedColor[][] grid = new ArtMapPalette.MappedColor[res][res];
        int trim = Math.max(2, res / 16);
        int winY = (res * 5) / 8;
        int winX1 = (res * 9) / 16;
        int winX2 = (res * 13) / 16;
        for (int y = 0; y < res; y++) {
            for (int x = 0; x < res; x++) {
                // Large uniform sky background (>65% of canvas) ideal for bucket pre-fill + flow lines
                grid[x][y] = mc(6, ArtMapPalette.ShadeLevel.BASE);
                if (y >= (res * 3) / 4) {
                    grid[x][y] = mc(14, ArtMapPalette.ShadeLevel.LIGHTENED); // sunlit grass ground (base + feather flow)
                }
                // Sun circle
                int dx = x - res / 4;
                int dy = y - res / 4;
                if (dx * dx + dy * dy <= (res / 10) * (res / 10)) {
                    grid[x][y] = mc(7, ArtMapPalette.ShadeLevel.LIGHTENED);
                }
                // Red building with BASE wall, DARKENED_2 roof trim, and DARKENED_1 window band
                if (x >= res / 2 && x < (res * 7) / 8 && y >= res / 2 && y < (res * 3) / 4) {
                    if (y < res / 2 + trim) {
                        grid[x][y] = mc(0, ArtMapPalette.ShadeLevel.DARKENED_2);
                    } else if (y >= winY && y < winY + trim && x >= winX1 && x < winX2) {
                        grid[x][y] = mc(0, ArtMapPalette.ShadeLevel.DARKENED_1);
                    } else {
                        grid[x][y] = mc(0, ArtMapPalette.ShadeLevel.BASE);
                    }
                }
            }
        }
        return grid;
    }

    private static ArtMapPalette.MappedColor[][] makeMultiColorShadedBands(int res) {
        ArtMapPalette.MappedColor[][] grid = new ArtMapPalette.MappedColor[res][res];
        for (int y = 0; y < res; y++) {
            int band = (y / 4) % 4;
            ArtMapPalette.ShadeLevel shade = switch (y % 4) {
                case 0 -> ArtMapPalette.ShadeLevel.LIGHTENED;
                case 1 -> ArtMapPalette.ShadeLevel.DARKENED_1;
                case 2 -> ArtMapPalette.ShadeLevel.DARKENED_2;
                default -> ArtMapPalette.ShadeLevel.BASE;
            };
            for (int x = 0; x < res; x++) {
                int entryIdx = (x / 8) * 2 + band;
                grid[x][y] = mc(entryIdx % ENTRIES.length, shade);
            }
        }
        return grid;
    }

    // =========================================================================
    // Discrete-Event ArtMap Server Physics Simulator
    // =========================================================================

    private record ServerConfig(
            long cooldownMs,
            boolean upstreamLockoutReset,
            boolean legacyFuperyEquals,
            boolean supportsFlowBrush,
            long oneWayRttMs,
            long jitterMs,
            double dropProb,
            long seed
    ) {
    }

    private static final class SimResult {
        int totalInitialPixels;
        int mismatches;
        int strayWrites;
        int equipRaceViolations;
        int passes;
        int totalClicksSent;
        long elapsedMs;
        double pixelsPerSecond;
        double clicksPerSecond;
        boolean cooldownDetected;
        boolean flowFallbackTriggered;
        boolean bucketFilled;
        String finalEngine;
    }

    private record ScheduledMapUpdate(long deliverAtMs, int mapIdx, byte value) {
    }

    private static final class SimulatedServer {
        final ServerConfig cfg;
        final int resolution;
        final ArtMapPalette.MappedColor[][] target;
        final byte[] canvas;
        final Random rng;
        final List<ScheduledMapUpdate> outbound = new ArrayList<>();
        final List<int[]> dirtyPixels = new ArrayList<>();
        final List<String> dirtyKeys = new ArrayList<>();
        final List<Byte> dirtyResultBytes = new ArrayList<>();
        long lastStrokeMs = -10_000L;
        int strayWrites = 0;

        SimulatedServer(ServerConfig cfg, int resolution, ArtMapPalette.MappedColor[][] target, byte[] initialCanvas) {
            this.cfg = cfg;
            this.resolution = resolution;
            this.target = target;
            this.canvas = Arrays.copyOf(initialCanvas, initialCanvas.length);
            this.rng = new Random(cfg.seed);
        }

        void handlePaintPacket(
                long arriveMs,
                String mainHandItem,
                String offHandItem,
                boolean leftClick,
                int x,
                int y,
                byte[] clientMapSnapshot
        ) {
            if (this.rng.nextDouble() < this.cfg.dropProb) {
                return;
            }

            // Bucket Fill brush (modern ArtMap Fill.java: main hand bucket + offhand dye, 350ms cooldown)
            if ("minecraft:bucket".equals(mainHandItem)) {
                if (this.cfg.legacyFuperyEquals) {
                    return; // Legacy ArtMap does not support plain BUCKET + offhand dye
                }
                long strokeTime = arriveMs - this.lastStrokeMs;
                if (leftClick && strokeTime > 350L && offHandItem != null) {
                    ArtMapPalette.PaletteEntry entry = entryByItemId(offHandItem);
                    if (entry != null) {
                        byte baseColor = (byte) (entry.colorId * 4 + 1);
                        floodFill(arriveMs, x, y, baseColor);
                    }
                }
                if (this.cfg.upstreamLockoutReset || strokeTime > 350L) {
                    this.lastStrokeMs = arriveMs;
                }
                return;
            }

            long strokeTime = arriveMs - this.lastStrokeMs;
            if (strokeTime > this.cfg.cooldownMs) {
                applyDyeOrShade(arriveMs, mainHandItem, leftClick, x, y);
                this.lastStrokeMs = arriveMs;
            } else if (this.cfg.upstreamLockoutReset) {
                // Exact upstream ArtMap bug: unconditionally resets lastStroke even on rejected click!
                this.lastStrokeMs = arriveMs;
            }
        }

        private void floodFill(long arriveMs, int sx, int sy, byte newColor) {
            int seedIdx = TurboStrokePlanner.mapIndex(sx, sy, this.resolution);
            byte srcColor = this.canvas[seedIdx];
            if (srcColor == newColor) {
                return;
            }
            boolean[][] vis = new boolean[this.resolution][this.resolution];
            ArrayDeque<int[]> q = new ArrayDeque<>();
            vis[sx][sy] = true;
            q.add(new int[]{sx, sy});
            while (!q.isEmpty()) {
                int[] p = q.poll();
                int cx = p[0];
                int cy = p[1];
                int idx = TurboStrokePlanner.mapIndex(cx, cy, this.resolution);
                if (this.canvas[idx] != srcColor) {
                    continue;
                }
                this.canvas[idx] = newColor;
                scheduleClientUpdate(arriveMs, idx, newColor);
                if (cx > 0 && !vis[cx - 1][cy]) { vis[cx - 1][cy] = true; q.add(new int[]{cx - 1, cy}); }
                if (cx + 1 < this.resolution && !vis[cx + 1][cy]) { vis[cx + 1][cy] = true; q.add(new int[]{cx + 1, cy}); }
                if (cy > 0 && !vis[cx][cy - 1]) { vis[cx][cy - 1] = true; q.add(new int[]{cx, cy - 1}); }
                if (cy + 1 < this.resolution && !vis[cx][cy + 1]) { vis[cx][cy + 1] = true; q.add(new int[]{cx, cy + 1}); }
            }
        }

        private void applyDyeOrShade(long arriveMs, String itemId, boolean leftClick, int x, int y) {
            long strokeTime = arriveMs - this.lastStrokeMs;
            boolean isFeather = "minecraft:feather".equals(itemId);
            boolean isCoal = "minecraft:coal".equals(itemId);
            ArtMapPalette.PaletteEntry baseEntry = (isFeather || isCoal) ? null : entryByItemId(itemId);
            if (!isFeather && !isCoal && baseEntry == null) {
                return;
            }

            if (leftClick || !this.cfg.supportsFlowBrush) {
                clean();
                paintPixel(arriveMs, x, y, baseEntry, isFeather, isCoal);
                return;
            }

            if (strokeTime > 250L) {
                clean();
            }

            String dyeKey = isFeather ? "feather" : (isCoal ? "coal" : baseEntry.itemId);
            int curIdx = TurboStrokePlanner.mapIndex(x, y, this.resolution);
            byte curByte = this.canvas[curIdx];
            byte resultByte = computeResultByte(curByte, baseEntry, isFeather, isCoal);

            if (!this.dirtyPixels.isEmpty()) {
                int lastIdx = this.dirtyPixels.size() - 1;
                int[] lastPos = this.dirtyPixels.get(lastIdx);
                boolean sameBrush;
                if (this.cfg.legacyFuperyEquals) {
                    sameBrush = this.dirtyKeys.get(lastIdx).equals(dyeKey);
                } else {
                    sameBrush = this.dirtyResultBytes.get(lastIdx) == resultByte;
                }
                if (!sameBrush) {
                    clean();
                } else {
                    int[] line = TurboStrokePlanner.rasterizeLineCoords(lastPos[0], lastPos[1], x, y);
                    for (int packed : line) {
                        int lx = TurboStrokePlanner.unpackX(packed);
                        int ly = TurboStrokePlanner.unpackY(packed);
                        int lIdx = TurboStrokePlanner.mapIndex(lx, ly, this.resolution);
                        byte lResult = computeResultByte(this.canvas[lIdx], baseEntry, isFeather, isCoal);
                        if (!containsDirty(lx, ly, dyeKey, lResult)) {
                            paintPixel(arriveMs, lx, ly, baseEntry, isFeather, isCoal);
                        }
                    }
                    this.dirtyPixels.add(new int[]{x, y});
                    this.dirtyKeys.add(dyeKey);
                    byte postResultByte = computeResultByte(this.canvas[curIdx], baseEntry, isFeather, isCoal);
                    this.dirtyResultBytes.add(postResultByte);
                    return;
                }
            }

            paintPixel(arriveMs, x, y, baseEntry, isFeather, isCoal);
            this.dirtyPixels.add(new int[]{x, y});
            this.dirtyKeys.add(dyeKey);
            byte postResultByte = computeResultByte(this.canvas[curIdx], baseEntry, isFeather, isCoal);
            this.dirtyResultBytes.add(postResultByte);
        }

        private boolean containsDirty(int x, int y, String dyeKey, byte resultByte) {
            for (int i = 0; i < this.dirtyPixels.size(); i++) {
                int[] p = this.dirtyPixels.get(i);
                if (p[0] == x && p[1] == y) {
                    if (this.cfg.legacyFuperyEquals ? this.dirtyKeys.get(i).equals(dyeKey) : this.dirtyResultBytes.get(i) == resultByte) {
                        return true;
                    }
                }
            }
            return false;
        }

        private void paintPixel(long arriveMs, int x, int y, ArtMapPalette.PaletteEntry baseEntry, boolean isFeather, boolean isCoal) {
            int idx = TurboStrokePlanner.mapIndex(x, y, this.resolution);
            byte cur = this.canvas[idx];
            byte next = computeResultByte(cur, baseEntry, isFeather, isCoal);
            this.canvas[idx] = next;
            scheduleClientUpdate(arriveMs, idx, next);

            // Strict stray-pixel audit: no pixel may ever be written to a WRONG colorId,
            // and no shading tool may ever touch a pixel whose target shade doesn't require that tool.
            ArtMapPalette.MappedColor want = this.target[x][y];
            if (want != null && want.baseEntry != null) {
                int nextColorId = (next & 0xFF) / 4;
                if (nextColorId != want.baseEntry.colorId) {
                    this.strayWrites++;
                    System.err.printf("STRAY COLOR WRITE at (%d,%d): got colorId=%d want=%d (item=%s)%n",
                            x, y, nextColorId, want.baseEntry.colorId,
                            isFeather ? "feather" : (isCoal ? "coal" : baseEntry.itemId));
                } else if (isFeather && want.shade != ArtMapPalette.ShadeLevel.LIGHTENED) {
                    this.strayWrites++;
                    System.err.printf("STRAY FEATHER WRITE at (%d,%d): want shade=%s%n", x, y, want.shade);
                } else if (isCoal && want.shade != ArtMapPalette.ShadeLevel.DARKENED_1 && want.shade != ArtMapPalette.ShadeLevel.DARKENED_2) {
                    this.strayWrites++;
                    System.err.printf("STRAY COAL WRITE at (%d,%d): want shade=%s%n", x, y, want.shade);
                }
            }
        }

        private static byte computeResultByte(byte cur, ArtMapPalette.PaletteEntry baseEntry, boolean isFeather, boolean isCoal) {
            if (baseEntry != null) {
                return (byte) (baseEntry.colorId * 4 + 1);
            }
            int unsigned = cur & 0xFF;
            int shade = unsigned % 4;
            if (isCoal) {
                int shift = (shade > 0 && shade < 3) ? -1 : (shade == 0 ? 3 : 0);
                return (byte) (unsigned + shift);
            }
            if (isFeather) {
                int shift = (shade < 2) ? 1 : (shade == 3 ? -3 : 0);
                return (byte) (unsigned + shift);
            }
            return cur;
        }

        private void clean() {
            this.dirtyPixels.clear();
            this.dirtyKeys.clear();
            this.dirtyResultBytes.clear();
        }

        private void scheduleClientUpdate(long arriveMs, int mapIdx, byte val) {
            long jitter = this.cfg.jitterMs > 0
                    ? Math.round((this.rng.nextDouble() * 2.0 - 1.0) * this.cfg.jitterMs)
                    : 0L;
            long deliverAt = Math.max(arriveMs, arriveMs + this.cfg.oneWayRttMs + jitter);
            this.outbound.add(new ScheduledMapUpdate(deliverAt, mapIdx, val));
        }

        void flushToClient(long nowMs, byte[] clientMap) {
            this.outbound.removeIf(u -> {
                if (u.deliverAtMs <= nowMs) {
                    clientMap[u.mapIdx] = u.value;
                    return true;
                }
                return false;
            });
        }
    }

    private static ArtMapPalette.PaletteEntry entryByItemId(String id) {
        for (ArtMapPalette.PaletteEntry e : ENTRIES) {
            if (e.itemId.equals(id)) {
                return e;
            }
        }
        return null;
    }

    private static SimResult simulate(
            ArtMapPalette.MappedColor[][] target,
            byte[] initialCanvas,
            ServerConfig cfg,
            AdaptivePaceController.SpeedMode speedMode,
            int turboClicksPerTick,
            boolean flowLines,
            boolean bucketFill,
            String paintOrder
    ) {
        int res = target.length;
        SimulatedServer server = new SimulatedServer(cfg, res, target, initialCanvas);
        byte[] clientMap = Arrays.copyOf(initialCanvas, initialCanvas.length);
        AdaptivePaceController pace = new AdaptivePaceController(speedMode, 0, turboClicksPerTick);

        // Simulated 36-slot inventory (every dye + coal + feather + bucket)
        String[] inv = new String[36];
        int slotIdx = 0;
        inv[slotIdx++] = "minecraft:feather";
        inv[slotIdx++] = "minecraft:coal";
        inv[slotIdx++] = "minecraft:bucket";
        for (String item : COLOR_ITEMS) {
            inv[slotIdx++] = item;
        }
        int selectedSlot = 0;
        String offhandItem = null;
        int equipRaceViolations = 0;
        long equipReadyMs = 0L;
        long lastEquipSentMs = -1000L;
        long lastEquipRequiredBarrierMs = 0L;

        int initialRemaining = TurboStrokePlanner.countRemainingPixels(target, clientMap, res, null);
        SimResult out = new SimResult();
        out.totalInitialPixels = initialRemaining;

        long nowMs = 0L;
        long stepMs = 2L;

        // Optional Phase 0 Bucket Pre-Fill
        if (bucketFill) {
            TurboStrokePlanner.BucketFillPlan bPlan = TurboStrokePlanner.planBucketPreFill(
                    target, clientMap, res, true, id -> true, null
            );
            if (bPlan != null) {
                int dyeSlot = findSlot(inv, bPlan.dyeItemId);
                int returnSlot = Math.min(dyeSlot, 8);
                if (dyeSlot > 8) {
                    String tmp = inv[8]; inv[8] = inv[dyeSlot]; inv[dyeSlot] = tmp;
                    returnSlot = 8;
                    nowMs += 200;
                } else {
                    nowMs += 100;
                }
                selectedSlot = returnSlot;
                offhandItem = inv[selectedSlot];
                inv[selectedSlot] = null;
                nowMs += 150;
                int bSlot = findSlot(inv, "minecraft:bucket");
                selectedSlot = bSlot;
                nowMs += 100;
                server.handlePaintPacket(nowMs + cfg.oneWayRttMs, inv[selectedSlot], offhandItem, true, bPlan.sampleX, bPlan.sampleY, clientMap);
                nowMs += 500;
                server.flushToClient(nowMs, clientMap);
                int matched = 0;
                for (int packed : bPlan.sampleCheckCoords) {
                    int idx = TurboStrokePlanner.mapIndex(TurboStrokePlanner.unpackX(packed), TurboStrokePlanner.unpackY(packed), res);
                    if (clientMap[idx] == bPlan.expectedBaseByte) {
                        matched++;
                    }
                }
                out.bucketFilled = matched * 2 >= bPlan.sampleCheckCoords.length;
                selectedSlot = returnSlot;
                inv[selectedSlot] = offhandItem;
                offhandItem = null;
                nowMs += 200;
            }
        }

        int pass = 1;
        int lastRemaining = TurboStrokePlanner.countRemainingPixels(target, clientMap, res, null);
        long waitUntilMs = nowMs;
        int maxPasses = 6;
        Random jitterRng = new Random(cfg.seed + 999);

        while (pass <= maxPasses && nowMs < 600_000L) {
            boolean surgical = pass >= 2 && lastRemaining <= 64;
            boolean allowFlow = flowLines && pace.isFlowSupported() && !surgical;
            boolean reserveCalibration = (pass == 1) && pace.isTurboActive();
            TurboStrokePlanner.PassPlan plan = TurboStrokePlanner.planPass(
                    target, clientMap, res, paintOrder, allowFlow, surgical, reserveCalibration, null
            );
            if (plan.totalTargetPixels == 0) {
                break;
            }
            Deque<TurboStrokePlanner.StrokeOp> queue = new ArrayDeque<>(plan.ops);
            boolean skipRemainingFlowChain = false;
            if (pass > 1) {
                pace.resetForNewPass(true);
            }
            boolean rebuiltForFallback = false;

            while (!queue.isEmpty() && nowMs < 600_000L) {
                server.flushToClient(nowMs, clientMap);
                AdaptivePaceController.PollResult poll = pace.pollConfirmations(clientMap, nowMs * 1_000_000L);
                if (poll.cooldownDetected) {
                    out.cooldownDetected = true;
                }
                if (poll.disableFlowFallback) {
                    out.flowFallbackTriggered = true;
                    rebuiltForFallback = true;
                    break;
                }

                if (nowMs >= waitUntilMs) {
                    int maxClicks = pace.getMaxClicksPerPump();
                    int sentThisPump = 0;
                    while (!queue.isEmpty()) {
                        TurboStrokePlanner.StrokeOp op = queue.peek();
                        if (op.kind == TurboStrokePlanner.StrokeOp.Kind.WAIT_TICKS) {
                            queue.poll();
                            skipRemainingFlowChain = false;
                            waitUntilMs = Math.max(waitUntilMs, nowMs + Math.max(1, op.waitTicks) * 50L);
                            if (waitUntilMs > nowMs) {
                                break;
                            }
                            continue;
                        }
                        if (op.kind == TurboStrokePlanner.StrokeOp.Kind.EQUIP) {
                            if (!pace.canPipelineEquip(nowMs * 1_000_000L)) {
                                break;
                            }
                            int s = findSlot(inv, op.itemId);
                            long barrierMs = 0L;
                            if (s >= 0 && s <= 8) {
                                if (selectedSlot != s) {
                                    selectedSlot = s;
                                    barrierMs = 100L;
                                }
                            } else {
                                int dst = chooseHotbarSlot(inv, queue);
                                String tmp = inv[dst];
                                inv[dst] = inv[s];
                                inv[s] = tmp;
                                selectedSlot = dst;
                                barrierMs = 200L;
                            }
                            if (barrierMs > 0L) {
                                lastEquipSentMs = nowMs;
                                lastEquipRequiredBarrierMs = barrierMs;
                                equipReadyMs = Math.max(equipReadyMs, nowMs + barrierMs);
                            }
                            skipRemainingFlowChain = false;
                            queue.poll();
                            if (nowMs < equipReadyMs) {
                                break;
                            }
                            continue;
                        }
                        if (op.isClick()) {
                            if (op.kind == TurboStrokePlanner.StrokeOp.Kind.RIGHT_CLICK_FLOW && skipRemainingFlowChain) {
                                queue.poll();
                                continue;
                            }
                            if (op.isShadeOp) {
                                int targetColorId = (op.expectedByte & 0xFF) / 4;
                                boolean colorMismatch = false;
                                if (op.coveredCoords.length > 0) {
                                    for (int packed : op.coveredCoords) {
                                        int cIdx = TurboStrokePlanner.mapIndex(
                                                TurboStrokePlanner.unpackX(packed),
                                                TurboStrokePlanner.unpackY(packed),
                                                res
                                        );
                                        if (cIdx < 0 || cIdx >= clientMap.length || (clientMap[cIdx] & 0xFF) / 4 != targetColorId) {
                                            colorMismatch = true;
                                            break;
                                        }
                                    }
                                } else {
                                    int cIdx = TurboStrokePlanner.mapIndex(op.x, op.y, res);
                                    if (cIdx < 0 || cIdx >= clientMap.length || (clientMap[cIdx] & 0xFF) / 4 != targetColorId) {
                                        colorMismatch = true;
                                    }
                                }
                                if (colorMismatch) {
                                    if (op.kind == TurboStrokePlanner.StrokeOp.Kind.RIGHT_CLICK_START
                                            || op.kind == TurboStrokePlanner.StrokeOp.Kind.RIGHT_CLICK_FLOW
                                            || op.isBreaker) {
                                        skipRemainingFlowChain = true;
                                    }
                                    queue.poll();
                                    continue;
                                }
                                if (op.kind == TurboStrokePlanner.StrokeOp.Kind.LEFT_CLICK && !op.isBreaker) {
                                    int cIdx = TurboStrokePlanner.mapIndex(op.x, op.y, res);
                                    if (cIdx >= 0 && cIdx < clientMap.length && clientMap[cIdx] == op.expectedByte) {
                                        queue.poll();
                                        continue;
                                    }
                                }
                            }
                            if (sentThisPump >= maxClicks) {
                                break;
                            }
                            if (!pace.canSendClickNow(op, nowMs * 1_000_000L, equipReadyMs * 1_000_000L)) {
                                break;
                            }
                            // Verify async Netty equip race barrier!
                            if (lastEquipRequiredBarrierMs > 0L && (nowMs - lastEquipSentMs) < lastEquipRequiredBarrierMs) {
                                equipRaceViolations++;
                            }
                            boolean flowSafe = op.kind != TurboStrokePlanner.StrokeOp.Kind.RIGHT_CLICK_FLOW
                                    || !pace.isFlowWindowExpired(nowMs * 1_000_000L);
                            long arriveJitter = cfg.jitterMs > 0
                                    ? Math.round((jitterRng.nextDouble() * 2.0 - 1.0) * (cfg.jitterMs / 2.0))
                                    : 0L;
                            long arriveMs = Math.max(nowMs, nowMs + cfg.oneWayRttMs + arriveJitter);
                            server.handlePaintPacket(
                                    arriveMs,
                                    inv[selectedSlot],
                                    offhandItem,
                                    op.kind == TurboStrokePlanner.StrokeOp.Kind.LEFT_CLICK,
                                    op.x,
                                    op.y,
                                    clientMap
                            );
                            if (op.kind == TurboStrokePlanner.StrokeOp.Kind.LEFT_CLICK) {
                                skipRemainingFlowChain = false;
                            }
                            pace.recordClickSent(op, clientMap, res, nowMs * 1_000_000L, flowSafe);
                            out.totalClicksSent++;
                            sentThisPump++;
                            queue.poll();
                            continue;
                        }
                        queue.poll();
                    }
                }
                nowMs += stepMs;
            }

            if (rebuiltForFallback) {
                // Immediately continue same pass number without flow lines
                continue;
            }

            // Wait 750ms (15 ticks) before CHECK_PASS
            long waitEnd = nowMs + 750L;
            while (nowMs < waitEnd) {
                server.flushToClient(nowMs, clientMap);
                AdaptivePaceController.PollResult poll = pace.pollConfirmations(clientMap, nowMs * 1_000_000L);
                if (poll.cooldownDetected) out.cooldownDetected = true;
                if (poll.disableFlowFallback) out.flowFallbackTriggered = true;
                nowMs += stepMs;
            }
            server.flushToClient(nowMs, clientMap);
            int remaining = TurboStrokePlanner.countRemainingPixels(target, clientMap, res, null);
            if (remaining == 0) {
                break;
            }
            lastRemaining = remaining;
            pass++;
        }

        // Flush any final in-flight packets and verify exact byte-for-byte server canvas
        server.flushToClient(Long.MAX_VALUE / 2, clientMap);
        int mismatches = 0;
        for (int y = 0; y < res; y++) {
            for (int x = 0; x < res; x++) {
                int idx = TurboStrokePlanner.mapIndex(x, y, res);
                byte want = TurboStrokePlanner.expectedByteFor(target[x][y]);
                if (server.canvas[idx] != want) {
                    mismatches++;
                }
            }
        }

        out.mismatches = mismatches;
        out.strayWrites = server.strayWrites;
        out.equipRaceViolations = equipRaceViolations;
        out.passes = pass;
        out.elapsedMs = Math.max(1L, nowMs);
        out.pixelsPerSecond = (out.totalInitialPixels * 1000.0) / out.elapsedMs;
        out.clicksPerSecond = (out.totalClicksSent * 1000.0) / out.elapsedMs;
        out.finalEngine = pace.getEngineSummary();

        System.out.printf("  elapsed=%.2fs | px=%d | clicks=%d (ratio=%.2fx) | speed=%.1f px/s (%.2f px/t) | clicks/s=%.1f | passes=%d | bucket=%s | stray=%d | race=%d | engine=%s%n",
                out.elapsedMs / 1000.0,
                out.totalInitialPixels,
                out.totalClicksSent,
                out.totalClicksSent > 0 ? (double) out.totalInitialPixels / out.totalClicksSent : 0.0,
                out.pixelsPerSecond,
                out.pixelsPerSecond / 20.0,
                out.clicksPerSecond,
                out.passes,
                out.bucketFilled,
                out.strayWrites,
                out.equipRaceViolations,
                out.finalEngine);
        return out;
    }

    private static int findSlot(String[] inv, String itemId) {
        for (int i = 0; i < 9; i++) {
            if (itemId.equals(inv[i])) return i;
        }
        for (int i = 9; i < 36; i++) {
            if (itemId.equals(inv[i])) return i;
        }
        throw new IllegalStateException("Missing item in test inventory: " + itemId);
    }

    private static int chooseHotbarSlot(String[] inv, Deque<TurboStrokePlanner.StrokeOp> queue) {
        for (int s = 0; s < 9; s++) {
            if (inv[s] == null) return s;
        }
        Set<String> needed = new HashSet<>();
        for (TurboStrokePlanner.StrokeOp op : queue) {
            if (op.kind == TurboStrokePlanner.StrokeOp.Kind.EQUIP && op.itemId != null) {
                needed.add(op.itemId);
            }
        }
        for (int s = 0; s < 9; s++) {
            String id = inv[s];
            if (!"minecraft:coal".equals(id) && !"minecraft:feather".equals(id) && !"minecraft:bucket".equals(id) && !needed.contains(id)) {
                return s;
            }
        }
        for (int s = 0; s < 9; s++) {
            String id = inv[s];
            if (!"minecraft:coal".equals(id) && !"minecraft:feather".equals(id) && !"minecraft:bucket".equals(id)) {
                return s;
            }
        }
        return 0;
    }

    private static void assertExactMatch(SimResult res) {
        if (res.mismatches != 0) {
            throw new AssertionError("Canvas mismatch! Remaining wrong pixels: " + res.mismatches);
        }
    }

    private static void assertZeroViolations(SimResult res) {
        if (res.strayWrites != 0) {
            throw new AssertionError("Stray pixel writes detected: " + res.strayWrites);
        }
        if (res.equipRaceViolations != 0) {
            throw new AssertionError("Equip race violations detected: " + res.equipRaceViolations);
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }
}
