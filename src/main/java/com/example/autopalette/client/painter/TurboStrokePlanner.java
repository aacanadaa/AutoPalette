package com.example.autopalette.client.painter;

import com.example.autopalette.client.palette.ArtMapPalette;
import com.example.autopalette.client.util.MaterialHighlighter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Pure, deterministic stroke planner for AutoPalette Turbo.
 * <p>
 * Compresses painting operations into:
 * <ul>
 *     <li>Optional Phase 0 Paint Bucket pre-fill for the largest uniform region</li>
 *     <li>2-Phase Base-Then-Shade pass ordering to eliminate dye &lt;-&gt; shade swap thrashing</li>
 *     <li>Zero-stray-line Bresenham {@code flowBrush} polyline chaining on ArtMap right-clicks</li>
 *     <li>Deterministic {@code LEFT_CLICK} breakers between separate polylines of the same color</li>
 * </ul>
 * This class has zero Minecraft client singleton dependencies so it can be unit-tested and
 * simulated directly against server-side ArtMap physics.
 */
public final class TurboStrokePlanner {
    private static final double MATCH_RGB_DISTANCE = 8.0;

    private TurboStrokePlanner() {
    }

    public static int packCoord(int x, int y) {
        return ((y & 0xFF) << 8) | (x & 0xFF);
    }

    public static int unpackX(int packed) {
        return packed & 0xFF;
    }

    public static int unpackY(int packed) {
        return (packed >>> 8) & 0xFF;
    }

    public static byte expectedByteFor(ArtMapPalette.MappedColor color) {
        return (byte) (color.baseEntry.colorId * 4 + color.shade.jsonIndex);
    }

    public static byte baseByteFor(ArtMapPalette.MappedColor color) {
        return (byte) (color.baseEntry.colorId * 4 + ArtMapPalette.ShadeLevel.BASE.jsonIndex);
    }

    public static boolean pixelMatchesTarget(byte currentByte, ArtMapPalette.MappedColor target, ArtMapPalette palette) {
        if (target == null || target.baseEntry == null || target.shade == null) {
            return true;
        }
        if (currentByte == expectedByteFor(target)) {
            return true;
        }
        int colorId = (currentByte & 0xFF) / 4;
        if (colorId == 0 || palette == null) {
            return false;
        }
        ArtMapPalette.MappedColor cur = palette.getByByte(currentByte);
        if (cur == null) {
            return false;
        }
        int rDiff = cur.r - target.r;
        int gDiff = cur.g - target.g;
        int bDiff = cur.b - target.b;
        return Math.sqrt(rDiff * rDiff + gDiff * gDiff + bDiff * bDiff) < MATCH_RGB_DISTANCE;
    }

    public static boolean isDirectlyShadeReachable(byte currentByte, ArtMapPalette.MappedColor target) {
        if (target == null || target.baseEntry == null || target.shade == null) {
            return false;
        }
        int currentUnsigned = currentByte & 0xFF;
        int currentColorId = currentUnsigned / 4;
        int currentShade = currentUnsigned % 4;
        if (currentColorId == 0 || currentColorId != target.baseEntry.colorId) {
            return false;
        }
        // Shade indices: 0=DARKENED_1, 1=BASE, 2=LIGHTENED, 3=DARKENED_2
        if (currentShade == 1) {
            return target.shade == ArtMapPalette.ShadeLevel.LIGHTENED
                    || target.shade == ArtMapPalette.ShadeLevel.DARKENED_1
                    || target.shade == ArtMapPalette.ShadeLevel.DARKENED_2;
        }
        if (currentShade == 0) {
            return target.shade == ArtMapPalette.ShadeLevel.DARKENED_2;
        }
        return false;
    }

    public static boolean sameItemFamily(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return MaterialHighlighter.matchesItem(a, b);
    }

    public static int countRemainingPixels(
            ArtMapPalette.MappedColor[][] target,
            byte[] currentMapColors,
            int resolution,
            ArtMapPalette palette
    ) {
        if (target == null) {
            return 0;
        }
        int count = 0;
        for (int y = 0; y < resolution; y++) {
            for (int x = 0; x < resolution; x++) {
                ArtMapPalette.MappedColor color = target[x][y];
                if (color == null || color.baseEntry == null) {
                    continue;
                }
                if (currentMapColors != null) {
                    int mapIdx = mapIndex(x, y, resolution);
                    if (mapIdx >= 0 && mapIdx < currentMapColors.length
                            && pixelMatchesTarget(currentMapColors[mapIdx], color, palette)) {
                        continue;
                    }
                }
                count++;
            }
        }
        return count;
    }

    public static int mapIndex(int x, int y, int resolution) {
        int mapX = CanvasLayout.mapCoordinate(x, resolution);
        int mapY = CanvasLayout.mapCoordinate(y, resolution);
        return mapX + mapY * CanvasLayout.MAP_SIZE;
    }

    /**
     * Plans an optional Phase 0 Paint Bucket pre-fill for the largest uniform 4-connected region.
     * Returns {@code null} when no profitable safe fill exists.
     */
    public static BucketFillPlan planBucketPreFill(
            ArtMapPalette.MappedColor[][] target,
            byte[] currentMapColors,
            int resolution,
            boolean playerHasBucket,
            Predicate<String> hasItemInInventory,
            ArtMapPalette palette
    ) {
        if (!playerHasBucket || currentMapColors == null || target == null) {
            return null;
        }
        int minCompSize = resolution <= 32 ? 64 : 256;
        int minNetGain = resolution <= 32 ? 32 : 64;

        byte[][] grid = new byte[resolution][resolution];
        for (int y = 0; y < resolution; y++) {
            for (int x = 0; x < resolution; x++) {
                int idx = mapIndex(x, y, resolution);
                grid[x][y] = (idx >= 0 && idx < currentMapColors.length) ? currentMapColors[idx] : 0;
            }
        }

        boolean[][] visited = new boolean[resolution][resolution];
        List<Integer> bestComp = null;
        byte bestByte = 0;
        int[] queueX = new int[resolution * resolution];
        int[] queueY = new int[resolution * resolution];

        for (int y = 0; y < resolution; y++) {
            for (int x = 0; x < resolution; x++) {
                if (visited[x][y]) {
                    continue;
                }
                byte seedByte = grid[x][y];
                int head = 0;
                int tail = 0;
                visited[x][y] = true;
                queueX[tail] = x;
                queueY[tail] = y;
                tail++;

                List<Integer> comp = new ArrayList<>();
                while (head < tail) {
                    int cx = queueX[head];
                    int cy = queueY[head];
                    head++;
                    comp.add(packCoord(cx, cy));
                    if (cx > 0 && !visited[cx - 1][cy] && grid[cx - 1][cy] == seedByte) {
                        visited[cx - 1][cy] = true;
                        queueX[tail] = cx - 1;
                        queueY[tail] = cy;
                        tail++;
                    }
                    if (cx + 1 < resolution && !visited[cx + 1][cy] && grid[cx + 1][cy] == seedByte) {
                        visited[cx + 1][cy] = true;
                        queueX[tail] = cx + 1;
                        queueY[tail] = cy;
                        tail++;
                    }
                    if (cy > 0 && !visited[cx][cy - 1] && grid[cx][cy - 1] == seedByte) {
                        visited[cx][cy - 1] = true;
                        queueX[tail] = cx;
                        queueY[tail] = cy - 1;
                        tail++;
                    }
                    if (cy + 1 < resolution && !visited[cx][cy + 1] && grid[cx][cy + 1] == seedByte) {
                        visited[cx][cy + 1] = true;
                        queueX[tail] = cx;
                        queueY[tail] = cy + 1;
                        tail++;
                    }
                }
                if (bestComp == null || comp.size() > bestComp.size()) {
                    bestComp = comp;
                    bestByte = seedByte;
                }
            }
        }

        if (bestComp == null || bestComp.size() < minCompSize) {
            return null;
        }

        int alreadyMatched = 0;
        Map<String, Integer> itemFreq = new HashMap<>();
        Map<String, ArtMapPalette.PaletteEntry> itemEntry = new HashMap<>();
        for (int packed : bestComp) {
            int x = unpackX(packed);
            int y = unpackY(packed);
            ArtMapPalette.MappedColor mc = target[x][y];
            if (mc == null || mc.baseEntry == null) {
                continue;
            }
            if (pixelMatchesTarget(bestByte, mc, palette)) {
                alreadyMatched++;
            }
            String itemId = mc.baseEntry.itemId;
            if (hasItemInInventory == null || hasItemInInventory.test(itemId)) {
                itemFreq.merge(itemId, 1, Integer::sum);
                itemEntry.putIfAbsent(itemId, mc.baseEntry);
            }
        }
        if (itemFreq.isEmpty()) {
            return null;
        }

        String domItemId = null;
        int domCount = 0;
        for (Map.Entry<String, Integer> e : itemFreq.entrySet()) {
            if (e.getValue() > domCount) {
                domCount = e.getValue();
                domItemId = e.getKey();
            }
        }
        if (domItemId == null) {
            return null;
        }
        ArtMapPalette.PaletteEntry domEntry = itemEntry.get(domItemId);
        byte expectedBase = (byte) (domEntry.colorId * 4 + ArtMapPalette.ShadeLevel.BASE.jsonIndex);
        if (bestByte == expectedBase) {
            return null;
        }

        int compSize = bestComp.size();
        int netGain = domCount - alreadyMatched;
        boolean blankDefault = (bestByte & 0xFF) == 0 || (bestByte & 0xFF) / 4 == 8 || (bestByte & 0xFF) / 4 == 34 || (bestByte & 0xFF) / 4 == 2;
        boolean worthwhile = (netGain >= minNetGain)
                && (domCount * 2 > compSize || (blankDefault && netGain * 4 >= compSize));
        if (!worthwhile) {
            return null;
        }

        int samplePacked = bestComp.get(bestComp.size() / 2);
        int checkCount = Math.min(8, bestComp.size());
        int[] checkCoords = new int[checkCount];
        for (int i = 0; i < checkCount; i++) {
            int idx = (int) ((i * (long) (bestComp.size() - 1)) / Math.max(1, checkCount - 1));
            checkCoords[i] = bestComp.get(idx);
        }
        return new BucketFillPlan(
                unpackX(samplePacked),
                unpackY(samplePacked),
                domItemId,
                expectedBase,
                netGain,
                checkCoords
        );
    }

    /**
     * Plans a complete painting pass using either 2-phase Turbo/Color-Optimized ordering with
     * {@code flowBrush} polyline compression, or a spatial order with collinear base-run compression.
     */
    public static PassPlan planPass(
            ArtMapPalette.MappedColor[][] target,
            byte[] currentMapColors,
            int resolution,
            String paintOrder,
            boolean allowFlowLines,
            boolean surgicalRepairMode,
            ArtMapPalette palette
    ) {
        return planPass(target, currentMapColors, resolution, paintOrder, allowFlowLines, surgicalRepairMode, false, null, palette);
    }

    /**
     * Plans a complete painting pass with optional Pass-1 calibration click reservation
     * (6 non-breaker {@code LEFT_CLICK}s across the first base runs so cooldown
     * detection never probes on a multi-pixel {@code flowBrush} stroke).
     */
    public static PassPlan planPass(
            ArtMapPalette.MappedColor[][] target,
            byte[] currentMapColors,
            int resolution,
            String paintOrder,
            boolean allowFlowLines,
            boolean surgicalRepairMode,
            boolean reserveCalibrationClicks,
            ArtMapPalette palette
    ) {
        return planPass(target, currentMapColors, resolution, paintOrder, allowFlowLines, surgicalRepairMode, reserveCalibrationClicks, null, palette);
    }

    /**
     * Plans a painting pass with optional partial-inventory filtering ({@code availableItemFilter}).
     * When {@code availableItemFilter} is non-null, only base colors and shading tools currently
     * held in inventory are scheduled, and shade ops only run on pixels whose base color is
     * already present on the canvas or being painted in Phase 1 of this same pass.
     */
    public static PassPlan planPass(
            ArtMapPalette.MappedColor[][] target,
            byte[] currentMapColors,
            int resolution,
            String paintOrder,
            boolean allowFlowLines,
            boolean surgicalRepairMode,
            boolean reserveCalibrationClicks,
            Predicate<String> availableItemFilter,
            ArtMapPalette palette
    ) {
        List<StrokeOp> ops = new ArrayList<>();
        if (target == null || resolution <= 0) {
            return new PassPlan(ops, 0, 0, 0, false);
        }

        int remainingPixels = 0;
        int baselineUncompressedClicks = 0;
        byte[][] currentGrid = new byte[resolution][resolution];
        boolean[][] needsWork = new boolean[resolution][resolution];

        for (int y = 0; y < resolution; y++) {
            for (int x = 0; x < resolution; x++) {
                ArtMapPalette.MappedColor mc = target[x][y];
                if (mc == null || mc.baseEntry == null || mc.shade == null) {
                    continue;
                }
                byte curByte = 0;
                boolean matched = false;
                if (currentMapColors != null) {
                    int idx = mapIndex(x, y, resolution);
                    if (idx >= 0 && idx < currentMapColors.length) {
                        curByte = currentMapColors[idx];
                        matched = pixelMatchesTarget(curByte, mc, palette);
                    }
                }
                currentGrid[x][y] = curByte;
                if (!matched) {
                    needsWork[x][y] = true;
                    remainingPixels++;
                    baselineUncompressedClicks += clickCostFor(curByte, mc);
                }
            }
        }

        if (remainingPixels == 0) {
            return new PassPlan(ops, 0, 0, 0, false);
        }

        boolean twoPhase = surgicalRepairMode
                || "Turbo-Optimized".equalsIgnoreCase(paintOrder)
                || "Color-Optimized".equalsIgnoreCase(paintOrder);
        boolean useFlow = allowFlowLines && !surgicalRepairMode;

        if (twoPhase) {
            buildTwoPhasePlan(ops, target, currentGrid, needsWork, resolution, useFlow, reserveCalibrationClicks && useFlow, availableItemFilter);
        } else {
            buildSpatialPlan(ops, target, currentGrid, needsWork, resolution, paintOrder, useFlow, availableItemFilter);
        }

        int totalClicks = 0;
        for (StrokeOp op : ops) {
            if (op.isClick()) {
                totalClicks++;
            }
        }
        int saved = Math.max(0, baselineUncompressedClicks - totalClicks);
        return new PassPlan(ops, remainingPixels, totalClicks, saved, twoPhase);
    }

    /**
     * Computes remaining required item counts (base dyes + feather + coal) for all unpainted pixels.
     */
    public static Map<String, Integer> computeRemainingMaterialCounts(
            ArtMapPalette.MappedColor[][] target,
            byte[] currentMapColors,
            int resolution,
            ArtMapPalette palette
    ) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        if (target == null || resolution <= 0) {
            return counts;
        }
        for (int y = 0; y < resolution; y++) {
            for (int x = 0; x < resolution; x++) {
                ArtMapPalette.MappedColor mc = target[x][y];
                if (mc == null || mc.baseEntry == null || mc.shade == null) {
                    continue;
                }
                byte curByte = 0;
                if (currentMapColors != null) {
                    int idx = mapIndex(x, y, resolution);
                    if (idx >= 0 && idx < currentMapColors.length) {
                        curByte = currentMapColors[idx];
                        if (pixelMatchesTarget(curByte, mc, palette)) {
                            continue;
                        }
                    }
                }
                boolean shadeOnly = isDirectlyShadeReachable(curByte, mc);
                if (!shadeOnly) {
                    counts.merge(mc.baseEntry.itemId, 1, Integer::sum);
                }
                int curColorId = (curByte & 0xFF) / 4;
                int curShade = (curByte & 0xFF) % 4;
                if (mc.shade == ArtMapPalette.ShadeLevel.LIGHTENED) {
                    counts.merge("minecraft:feather", 1, Integer::sum);
                } else if (mc.shade == ArtMapPalette.ShadeLevel.DARKENED_1) {
                    counts.merge("minecraft:coal", 1, Integer::sum);
                } else if (mc.shade == ArtMapPalette.ShadeLevel.DARKENED_2) {
                    int needCoal = (curColorId == mc.baseEntry.colorId && curShade == 0) ? 1 : 2;
                    counts.merge("minecraft:coal", needCoal, Integer::sum);
                }
            }
        }
        return counts;
    }

    private static int clickCostFor(byte curByte, ArtMapPalette.MappedColor target) {
        int curColorId = (curByte & 0xFF) / 4;
        int curShade = (curByte & 0xFF) % 4;
        if (curColorId != 0 && curColorId == target.baseEntry.colorId) {
            if (curShade == 1) {
                return target.shade == ArtMapPalette.ShadeLevel.DARKENED_2 ? 2 : 1;
            }
            if (curShade == 0 && target.shade == ArtMapPalette.ShadeLevel.DARKENED_2) {
                return 1;
            }
        }
        return switch (target.shade) {
            case BASE -> 1;
            case LIGHTENED, DARKENED_1 -> 2;
            case DARKENED_2 -> 3;
        };
    }

    private static void buildTwoPhasePlan(
            List<StrokeOp> ops,
            ArtMapPalette.MappedColor[][] target,
            byte[][] currentGrid,
            boolean[][] needsWork,
            int resolution,
            boolean allowFlowLines,
            boolean reserveCalibrationClicks,
            Predicate<String> availableItemFilter
    ) {
        // Phase 1: Base Color Pass grouped by itemId, largest group first
        Map<String, List<Integer>> baseGroups = new LinkedHashMap<>();
        Map<String, Integer> baseColorIds = new HashMap<>();
        Set<String> phase1BaseItems = new HashSet<>();
        for (int y = 0; y < resolution; y++) {
            for (int x = 0; x < resolution; x++) {
                if (!needsWork[x][y]) {
                    continue;
                }
                ArtMapPalette.MappedColor mc = target[x][y];
                if (isDirectlyShadeReachable(currentGrid[x][y], mc)) {
                    continue;
                }
                String itemId = mc.baseEntry.itemId;
                if (availableItemFilter != null && !availableItemFilter.test(itemId)) {
                    continue;
                }
                baseGroups.computeIfAbsent(itemId, k -> new ArrayList<>()).add(packCoord(x, y));
                baseColorIds.putIfAbsent(itemId, mc.baseEntry.colorId);
                phase1BaseItems.add(itemId);
            }
        }

        List<Map.Entry<String, List<Integer>>> sortedBase = new ArrayList<>(baseGroups.entrySet());
        sortedBase.sort((a, b) -> {
            int cmp = Integer.compare(b.getValue().size(), a.getValue().size());
            if (cmp != 0) {
                return cmp;
            }
            return Integer.compare(baseColorIds.getOrDefault(a.getKey(), 0), baseColorIds.getOrDefault(b.getKey(), 0));
        });

        FlowState flowState = new FlowState();
        flowState.calibrationClicksRemaining = (reserveCalibrationClicks && allowFlowLines) ? 6 : 0;
        for (Map.Entry<String, List<Integer>> entry : sortedBase) {
            String itemId = entry.getKey();
            List<Integer> coords = entry.getValue();
            int colorId = baseColorIds.get(itemId);
            byte baseByte = (byte) (colorId * 4 + ArtMapPalette.ShadeLevel.BASE.jsonIndex);

            boolean[][] mask = new boolean[resolution][resolution];
            for (int packed : coords) {
                mask[unpackX(packed)][unpackY(packed)] = true;
            }
            ops.add(StrokeOp.equip(itemId));
            emitCompressedMask(ops, mask, resolution, baseByte, allowFlowLines, flowState, false, false);
        }

        // Phase 2A: Feather (LIGHTENED) Pass grouped by target colorId
        boolean featherAvailable = availableItemFilter == null || availableItemFilter.test("minecraft:feather");
        Map<Integer, boolean[][]> lightGroups = new LinkedHashMap<>();
        boolean hasLight = false;
        if (featherAvailable) {
            for (int y = 0; y < resolution; y++) {
                for (int x = 0; x < resolution; x++) {
                    if (!needsWork[x][y]) {
                        continue;
                    }
                    ArtMapPalette.MappedColor mc = target[x][y];
                    if (mc.shade == ArtMapPalette.ShadeLevel.LIGHTENED) {
                        if (availableItemFilter != null) {
                            int curColorId = (currentGrid[x][y] & 0xFF) / 4;
                            boolean baseReady = (curColorId != 0 && curColorId == mc.baseEntry.colorId)
                                    || phase1BaseItems.contains(mc.baseEntry.itemId);
                            if (!baseReady) {
                                continue;
                            }
                        }
                        lightGroups.computeIfAbsent(mc.baseEntry.colorId, k -> new boolean[resolution][resolution])[x][y] = true;
                        hasLight = true;
                    }
                }
            }
        }

        // Phase 2B scan: Coal (DARKENED_1 & DARKENED_2) Pass
        boolean coalAvailable = availableItemFilter == null || availableItemFilter.test("minecraft:coal");
        boolean hasCoal = false;
        boolean[][] step1Mask = new boolean[resolution][resolution];
        Map<Integer, boolean[][]> dark2AllByColor = new LinkedHashMap<>();
        boolean[][] dark2AlreadyAtDark1 = new boolean[resolution][resolution];

        if (coalAvailable) {
            for (int y = 0; y < resolution; y++) {
                for (int x = 0; x < resolution; x++) {
                    if (!needsWork[x][y]) {
                        continue;
                    }
                    ArtMapPalette.MappedColor mc = target[x][y];
                    int curColorId = (currentGrid[x][y] & 0xFF) / 4;
                    int curShade = (currentGrid[x][y] & 0xFF) % 4;
                    if (mc.shade == ArtMapPalette.ShadeLevel.DARKENED_1 || mc.shade == ArtMapPalette.ShadeLevel.DARKENED_2) {
                        if (availableItemFilter != null) {
                            boolean baseReady = (curColorId != 0 && curColorId == mc.baseEntry.colorId)
                                    || phase1BaseItems.contains(mc.baseEntry.itemId);
                            if (!baseReady) {
                                continue;
                            }
                        }
                        if (mc.shade == ArtMapPalette.ShadeLevel.DARKENED_1) {
                            step1Mask[x][y] = true;
                            hasCoal = true;
                        } else {
                            hasCoal = true;
                            dark2AllByColor.computeIfAbsent(mc.baseEntry.colorId, k -> new boolean[resolution][resolution])[x][y] = true;
                            if (curColorId == mc.baseEntry.colorId && curShade == 0) {
                                dark2AlreadyAtDark1[x][y] = true;
                            } else {
                                step1Mask[x][y] = true;
                            }
                        }
                    }
                }
            }
        }

        // 400ms sync barrier between Phase 1 base dyes and Phase 2 shading so in-flight map updates
        // land before the live colorId pre-click guard evaluates shade ops.
        if (!sortedBase.isEmpty() && (hasLight || hasCoal)) {
            ops.add(StrokeOp.waitTicks(8));
        }

        if (hasLight) {
            ops.add(StrokeOp.equip("minecraft:feather"));
            // FlowState tracks dirty state across colorId groups so a LEFT_CLICK breaker is always
            // emitted before starting a new flow line in another colorId (safe on old & new ArtMap).
            flowState.resetForNewTool();
            List<Integer> lightColorIds = new ArrayList<>(lightGroups.keySet());
            lightColorIds.sort(Comparator.comparingInt(cid -> -countMask(lightGroups.get(cid), resolution)));
            for (int colorId : lightColorIds) {
                byte expected = (byte) (colorId * 4 + ArtMapPalette.ShadeLevel.LIGHTENED.jsonIndex);
                emitCompressedMask(ops, lightGroups.get(colorId), resolution, expected, allowFlowLines, flowState, true, true);
            }
        }

        if (!hasCoal) {
            return;
        }

        ops.add(StrokeOp.equip("minecraft:coal"));
        flowState.resetForNewTool();

        if (!allowFlowLines) {
            // Pure LEFT_CLICK Snake pass; emit 2 back-to-back clicks for DARKENED_2 starting from BASE
            for (int y = 0; y < resolution; y++) {
                boolean reverse = (y % 2 == 1);
                for (int i = 0; i < resolution; i++) {
                    int x = reverse ? (resolution - 1 - i) : i;
                    if (!needsWork[x][y]) {
                        continue;
                    }
                    ArtMapPalette.MappedColor mc = target[x][y];
                    if (mc.shade == ArtMapPalette.ShadeLevel.DARKENED_1) {
                        ops.add(StrokeOp.leftClickShade(x, y, expectedByteFor(mc)));
                    } else if (mc.shade == ArtMapPalette.ShadeLevel.DARKENED_2) {
                        byte dark1 = (byte) (mc.baseEntry.colorId * 4 + ArtMapPalette.ShadeLevel.DARKENED_1.jsonIndex);
                        byte dark2 = (byte) (mc.baseEntry.colorId * 4 + ArtMapPalette.ShadeLevel.DARKENED_2.jsonIndex);
                        if (step1Mask[x][y]) {
                            ops.add(StrokeOp.leftClickShade(x, y, dark1));
                        }
                        ops.add(StrokeOp.leftClickShade(x, y, dark2));
                    }
                }
            }
            return;
        }

        // Identify which DARKENED_2 pixels participate in a same-colorId H or V run of length >= 3.
        // Coal step 1 (BASE -> DARKENED_1) is NOT a fixed point, so it MUST ALWAYS use LEFT_CLICK!
        // Coal step 2 (DARKENED_1 -> DARKENED_2) IS a fixed point (coal(3) == 3), so flowBrush is safe.
        Map<Integer, boolean[][]> flowDark2ByColor = new LinkedHashMap<>();
        boolean[][] isFlowDark2 = new boolean[resolution][resolution];
        for (Map.Entry<Integer, boolean[][]> entry : dark2AllByColor.entrySet()) {
            int colorId = entry.getKey();
            boolean[][] mask = entry.getValue();
            boolean[][] eligible = markLongRunPixels(mask, resolution, 3);
            boolean anyEligible = false;
            for (int y = 0; y < resolution; y++) {
                for (int x = 0; x < resolution; x++) {
                    if (eligible[x][y]) {
                        isFlowDark2[x][y] = true;
                        anyEligible = true;
                    }
                }
            }
            if (anyEligible) {
                flowDark2ByColor.put(colorId, eligible);
            }
        }

        // Emit step 1 (LEFT_CLICK only). For DARKENED_2 pixels NOT in a flow run, immediately emit the
        // second LEFT_CLICK at the same (x, y) to save a rotation.
        for (int y = 0; y < resolution; y++) {
            boolean reverse = (y % 2 == 1);
            for (int i = 0; i < resolution; i++) {
                int x = reverse ? (resolution - 1 - i) : i;
                if (!step1Mask[x][y] && !dark2AlreadyAtDark1[x][y]) {
                    continue;
                }
                ArtMapPalette.MappedColor mc = target[x][y];
                byte dark1 = (byte) (mc.baseEntry.colorId * 4 + ArtMapPalette.ShadeLevel.DARKENED_1.jsonIndex);
                byte dark2 = (byte) (mc.baseEntry.colorId * 4 + ArtMapPalette.ShadeLevel.DARKENED_2.jsonIndex);
                if (mc.shade == ArtMapPalette.ShadeLevel.DARKENED_1) {
                    ops.add(StrokeOp.leftClickShade(x, y, dark1));
                    flowState.afterLeftClick();
                } else if (mc.shade == ArtMapPalette.ShadeLevel.DARKENED_2) {
                    if (step1Mask[x][y]) {
                        ops.add(StrokeOp.leftClickShade(x, y, dark1));
                        flowState.afterLeftClick();
                    }
                    if (!isFlowDark2[x][y]) {
                        ops.add(StrokeOp.leftClickShade(x, y, dark2));
                        flowState.afterLeftClick();
                    }
                }
            }
        }

        // Emit idempotent step 2 flow compression for long DARKENED_2 runs grouped by colorId.
        List<Integer> dark2ColorIds = new ArrayList<>(flowDark2ByColor.keySet());
        dark2ColorIds.sort(Comparator.comparingInt(cid -> -countMask(flowDark2ByColor.get(cid), resolution)));
        for (int colorId : dark2ColorIds) {
            byte dark2 = (byte) (colorId * 4 + ArtMapPalette.ShadeLevel.DARKENED_2.jsonIndex);
            emitCompressedMask(ops, flowDark2ByColor.get(colorId), resolution, dark2, true, flowState, true, true);
        }
    }

    private static void buildSpatialPlan(
            List<StrokeOp> ops,
            ArtMapPalette.MappedColor[][] target,
            byte[][] currentGrid,
            boolean[][] needsWork,
            int resolution,
            String paintOrder,
            boolean allowFlowLines,
            Predicate<String> availableItemFilter
    ) {
        List<int[]> pixels = new ArrayList<>();
        for (int y = 0; y < resolution; y++) {
            for (int x = 0; x < resolution; x++) {
                if (needsWork[x][y]) {
                    pixels.add(new int[]{x, y});
                }
            }
        }
        if ("Row by Row (L to R)".equalsIgnoreCase(paintOrder)) {
            pixels.sort(Comparator.<int[]>comparingInt(p -> p[1]).thenComparingInt(p -> p[0]));
        } else if ("Row by Row (R to L)".equalsIgnoreCase(paintOrder)) {
            pixels.sort(Comparator.<int[]>comparingInt(p -> p[1]).thenComparing((a, b) -> Integer.compare(b[0], a[0])));
        } else if ("Column by Column".equalsIgnoreCase(paintOrder)) {
            pixels.sort(Comparator.<int[]>comparingInt(p -> p[0]).thenComparingInt(p -> p[1]));
        } else {
            // Default: Snake
            pixels.sort((a, b) -> {
                if (a[1] != b[1]) {
                    return Integer.compare(a[1], b[1]);
                }
                return a[1] % 2 == 0 ? Integer.compare(a[0], b[0]) : Integer.compare(b[0], a[0]);
            });
        }

        String currentItem = null;
        FlowState flowState = new FlowState();
        int i = 0;
        while (i < pixels.size()) {
            int[] p = pixels.get(i);
            int x = p[0];
            int y = p[1];
            ArtMapPalette.MappedColor mc = target[x][y];
            boolean shadeOnly = isDirectlyShadeReachable(currentGrid[x][y], mc);
            boolean baseAvailable = shadeOnly || availableItemFilter == null || availableItemFilter.test(mc.baseEntry.itemId);
            if (!baseAvailable) {
                i++;
                continue;
            }
            boolean featherAvailable = availableItemFilter == null || availableItemFilter.test("minecraft:feather");
            boolean coalAvailable = availableItemFilter == null || availableItemFilter.test("minecraft:coal");

            // Check collinear run of >= 3 pure BASE pixels sharing exact same itemId
            if (allowFlowLines && !shadeOnly && mc.shade == ArtMapPalette.ShadeLevel.BASE) {
                int runEnd = i;
                int dx = 0;
                int dy = 0;
                if (i + 1 < pixels.size()) {
                    int[] next = pixels.get(i + 1);
                    ArtMapPalette.MappedColor nextMc = target[next[0]][next[1]];
                    if (nextMc.shade == ArtMapPalette.ShadeLevel.BASE
                            && !isDirectlyShadeReachable(currentGrid[next[0]][next[1]], nextMc)
                            && mc.baseEntry.itemId.equals(nextMc.baseEntry.itemId)) {
                        int sdx = next[0] - x;
                        int sdy = next[1] - y;
                        if (Math.abs(sdx) + Math.abs(sdy) == 1) {
                            dx = sdx;
                            dy = sdy;
                            runEnd = i + 1;
                            while (runEnd + 1 < pixels.size()) {
                                int[] prev = pixels.get(runEnd);
                                int[] cand = pixels.get(runEnd + 1);
                                ArtMapPalette.MappedColor candMc = target[cand[0]][cand[1]];
                                if (cand[0] - prev[0] == dx && cand[1] - prev[1] == dy
                                        && candMc.shade == ArtMapPalette.ShadeLevel.BASE
                                        && !isDirectlyShadeReachable(currentGrid[cand[0]][cand[1]], candMc)
                                        && mc.baseEntry.itemId.equals(candMc.baseEntry.itemId)) {
                                    runEnd++;
                                } else {
                                    break;
                                }
                            }
                        }
                    }
                }
                int runLen = runEnd - i + 1;
                if (runLen >= 3) {
                    String itemId = mc.baseEntry.itemId;
                    if (!sameItemFamily(itemId, currentItem)) {
                        ops.add(StrokeOp.equip(itemId));
                        currentItem = itemId;
                    }
                    byte baseByte = baseByteFor(mc);
                    int[] end = pixels.get(runEnd);
                    if (flowState.needsBreakerFor(baseByte)) {
                        // Paint start with LEFT_CLICK to clean any active anchor, then flow remaining >= 2 pixels
                        ops.add(StrokeOp.leftClickBreaker(x, y, baseByte));
                        flowState.afterLeftClick();
                        if (runLen == 3) {
                            int[] mid = pixels.get(i + 1);
                            ops.add(StrokeOp.leftClick(mid[0], mid[1], baseByte));
                            ops.add(StrokeOp.leftClick(end[0], end[1], baseByte));
                        } else {
                            int[] newStart = pixels.get(i + 1);
                            ops.add(StrokeOp.rightClickStart(newStart[0], newStart[1], baseByte));
                            ops.add(StrokeOp.rightClickFlow(
                                    end[0], end[1], baseByte,
                                    rasterizeLineCoords(newStart[0], newStart[1], end[0], end[1])
                            ));
                            flowState.afterFlow(baseByte);
                        }
                    } else {
                        ops.add(StrokeOp.rightClickStart(x, y, baseByte));
                        ops.add(StrokeOp.rightClickFlow(
                                end[0], end[1], baseByte,
                                rasterizeLineCoords(x, y, end[0], end[1])
                        ));
                        flowState.afterFlow(baseByte);
                    }
                    i = runEnd + 1;
                    continue;
                }
            }

            // Single pixel emit
            if (!shadeOnly) {
                String baseDye = mc.baseEntry.itemId;
                if (!sameItemFamily(baseDye, currentItem)) {
                    ops.add(StrokeOp.equip(baseDye));
                    currentItem = baseDye;
                }
                ops.add(StrokeOp.leftClick(x, y, baseByteFor(mc)));
                flowState.afterLeftClick();
            }
            if (mc.shade == ArtMapPalette.ShadeLevel.LIGHTENED && featherAvailable) {
                if (!sameItemFamily("minecraft:feather", currentItem)) {
                    ops.add(StrokeOp.equip("minecraft:feather"));
                    currentItem = "minecraft:feather";
                }
                ops.add(StrokeOp.leftClickShade(x, y, expectedByteFor(mc)));
                flowState.afterLeftClick();
            } else if (mc.shade == ArtMapPalette.ShadeLevel.DARKENED_1 && coalAvailable) {
                if (!sameItemFamily("minecraft:coal", currentItem)) {
                    ops.add(StrokeOp.equip("minecraft:coal"));
                    currentItem = "minecraft:coal";
                }
                ops.add(StrokeOp.leftClickShade(x, y, expectedByteFor(mc)));
                flowState.afterLeftClick();
            } else if (mc.shade == ArtMapPalette.ShadeLevel.DARKENED_2 && coalAvailable) {
                if (!sameItemFamily("minecraft:coal", currentItem)) {
                    ops.add(StrokeOp.equip("minecraft:coal"));
                    currentItem = "minecraft:coal";
                }
                int curShade = (currentGrid[x][y] & 0xFF) % 4;
                boolean alreadyDark1 = shadeOnly && curShade == 0;
                if (!alreadyDark1) {
                    byte dark1 = (byte) (mc.baseEntry.colorId * 4 + ArtMapPalette.ShadeLevel.DARKENED_1.jsonIndex);
                    ops.add(StrokeOp.leftClickShade(x, y, dark1));
                    flowState.afterLeftClick();
                }
                ops.add(StrokeOp.leftClickShade(x, y, expectedByteFor(mc)));
                flowState.afterLeftClick();
            }
            i++;
        }
    }

    /**
     * Compresses a single-color boolean mask into minimal zero-stray-line ArtMap strokes.
     * Guarantees 0% cross-pixel bleeding and safe anchor clearing on both old and modern ArtMap.
     */
    private static void emitCompressedMask(
            List<StrokeOp> ops,
            boolean[][] mask,
            int resolution,
            byte expectedByte,
            boolean allowFlowLines,
            FlowState flowState,
            boolean breakOnAnyDirty,
            boolean isShadeOp
    ) {
        if (!allowFlowLines) {
            for (int y = 0; y < resolution; y++) {
                boolean reverse = (y % 2 == 1);
                for (int i = 0; i < resolution; i++) {
                    int x = reverse ? (resolution - 1 - i) : i;
                    if (mask[x][y]) {
                        ops.add(isShadeOp ? StrokeOp.leftClickShade(x, y, expectedByte) : StrokeOp.leftClick(x, y, expectedByte));
                        flowState.afterLeftClick();
                    }
                }
            }
            return;
        }

        List<Run> horizRuns = extractRuns(mask, resolution, true);
        List<Run> vertRuns = extractRuns(mask, resolution, false);
        int horizCost = estimateRunsCost(horizRuns);
        int vertCost = estimateRunsCost(vertRuns);
        List<Run> chosen = (vertCost < horizCost) ? vertRuns : horizRuns;

        List<Run> longRuns = new ArrayList<>();
        ArrayDeque<Integer> shortDots = new ArrayDeque<>();
        for (Run r : chosen) {
            if (r.length() >= 3) {
                longRuns.add(r);
            } else {
                for (int packed : rasterizeLineCoords(r.x1, r.y1, r.x2, r.y2)) {
                    shortDots.add(packed);
                }
            }
        }

        // Chain long runs into 8-adjacent polylines so flowBrush turns corners with zero extra clicks
        // for any run transition that connects at Chebyshev distance 1!
        List<List<Run>> polylines = chainRunsIntoPolylines(longRuns);

        for (List<Run> poly : polylines) {
            if (poly.isEmpty()) {
                continue;
            }
            boolean needBreaker = breakOnAnyDirty ? flowState.serverDirty : flowState.needsBreakerFor(expectedByte);
            if (needBreaker) {
                if (!shortDots.isEmpty()) {
                    // Use an existing short dot as a free LEFT_CLICK breaker (zero wasted clicks!)
                    int dot = shortDots.pollFirst();
                    ops.add(isShadeOp
                            ? StrokeOp.leftClickBreakerShade(unpackX(dot), unpackY(dot), expectedByte)
                            : StrokeOp.leftClickBreaker(unpackX(dot), unpackY(dot), expectedByte));
                    flowState.afterLeftClick();
                } else if (poly.size() == 1 && poly.get(0).length() == 3) {
                    // 3 LEFT_CLICKs cost the same as 1 breaker + 2 flow clicks, and leave server clean
                    Run r = poly.get(0);
                    int[] coords = rasterizeLineCoords(r.x1, r.y1, r.x2, r.y2);
                    for (int ci = 0; ci < coords.length; ci++) {
                        int packed = coords[ci];
                        if (ci == 0) {
                            ops.add(isShadeOp
                                    ? StrokeOp.leftClickBreakerShade(unpackX(packed), unpackY(packed), expectedByte)
                                    : StrokeOp.leftClickBreaker(unpackX(packed), unpackY(packed), expectedByte));
                        } else {
                            ops.add(isShadeOp
                                    ? StrokeOp.leftClickShade(unpackX(packed), unpackY(packed), expectedByte)
                                    : StrokeOp.leftClick(unpackX(packed), unpackY(packed), expectedByte));
                        }
                    }
                    flowState.afterLeftClick();
                    continue;
                } else {
                    // Paint the polyline's first pixel via LEFT_CLICK to deterministically call Dye.clean(),
                    // then start the flow stroke at the second pixel of the first run.
                    Run first = poly.get(0);
                    ops.add(isShadeOp
                            ? StrokeOp.leftClickBreakerShade(first.x1, first.y1, expectedByte)
                            : StrokeOp.leftClickBreaker(first.x1, first.y1, expectedByte));
                    flowState.afterLeftClick();
                    int stepX = Integer.signum(first.x2 - first.x1);
                    int stepY = Integer.signum(first.y2 - first.y1);
                    poly.set(0, new Run(first.x1 + stepX, first.y1 + stepY, first.x2, first.y2));
                }
            } else if (flowState.calibrationClicksRemaining > 0 && !isShadeOp && poly.get(0).length() >= 4) {
                // Reserve up to 6 non-breaker LEFT_CLICKs across Pass 1's first base runs so both
                // FAST_40MS and BURST_16MS probes complete inside Phase 1 without dropping flow lines.
                Run first = poly.get(0);
                int peel = Math.min(flowState.calibrationClicksRemaining, first.length() - 3);
                int stepX = Integer.signum(first.x2 - first.x1);
                int stepY = Integer.signum(first.y2 - first.y1);
                for (int k = 0; k < peel; k++) {
                    ops.add(StrokeOp.leftClick(first.x1 + stepX * k, first.y1 + stepY * k, expectedByte));
                }
                flowState.afterLeftClick();
                flowState.calibrationClicksRemaining -= peel;
                poly.set(0, new Run(first.x1 + stepX * peel, first.y1 + stepY * peel, first.x2, first.y2));
            }

            Run first = poly.get(0);
            if (first.length() == 1 && poly.size() == 1) {
                ops.add(isShadeOp ? StrokeOp.leftClickShade(first.x1, first.y1, expectedByte) : StrokeOp.leftClick(first.x1, first.y1, expectedByte));
                flowState.afterLeftClick();
                if (!isShadeOp && flowState.calibrationClicksRemaining > 0) {
                    flowState.calibrationClicksRemaining = Math.max(0, flowState.calibrationClicksRemaining - 1);
                }
                continue;
            }
            if (first.length() == 2 && poly.size() == 1) {
                ops.add(isShadeOp ? StrokeOp.leftClickShade(first.x1, first.y1, expectedByte) : StrokeOp.leftClick(first.x1, first.y1, expectedByte));
                ops.add(isShadeOp ? StrokeOp.leftClickShade(first.x2, first.y2, expectedByte) : StrokeOp.leftClick(first.x2, first.y2, expectedByte));
                flowState.afterLeftClick();
                if (!isShadeOp && flowState.calibrationClicksRemaining > 0) {
                    flowState.calibrationClicksRemaining = Math.max(0, flowState.calibrationClicksRemaining - 2);
                }
                continue;
            }

            ops.add(isShadeOp ? StrokeOp.rightClickStartShade(first.x1, first.y1, expectedByte) : StrokeOp.rightClickStart(first.x1, first.y1, expectedByte));
            int prevX = first.x1;
            int prevY = first.y1;
            if (first.length() >= 2) {
                int[] coords = rasterizeLineCoords(prevX, prevY, first.x2, first.y2);
                ops.add(isShadeOp
                        ? StrokeOp.rightClickFlowShade(first.x2, first.y2, expectedByte, coords)
                        : StrokeOp.rightClickFlow(first.x2, first.y2, expectedByte, coords));
                prevX = first.x2;
                prevY = first.y2;
            }
            for (int rIdx = 1; rIdx < poly.size(); rIdx++) {
                Run r = poly.get(rIdx);
                // Because consecutive runs in a polyline have endpoints at Chebyshev distance <= 1,
                // clicking r.start continues the flow without crossing ANY non-target pixel!
                int[] joinCoords = rasterizeLineCoords(prevX, prevY, r.x1, r.y1);
                ops.add(isShadeOp
                        ? StrokeOp.rightClickFlowShade(r.x1, r.y1, expectedByte, joinCoords)
                        : StrokeOp.rightClickFlow(r.x1, r.y1, expectedByte, joinCoords));
                prevX = r.x1;
                prevY = r.y1;
                if (r.length() >= 2) {
                    int[] runCoords = rasterizeLineCoords(prevX, prevY, r.x2, r.y2);
                    ops.add(isShadeOp
                            ? StrokeOp.rightClickFlowShade(r.x2, r.y2, expectedByte, runCoords)
                            : StrokeOp.rightClickFlow(r.x2, r.y2, expectedByte, runCoords));
                    prevX = r.x2;
                    prevY = r.y2;
                }
            }
            flowState.afterFlow(expectedByte);
        }

        // Emit remaining short dots in Snake order as clean LEFT_CLICKs
        if (!shortDots.isEmpty()) {
            List<Integer> dots = new ArrayList<>(shortDots);
            dots.sort((a, b) -> {
                int ay = unpackY(a);
                int by = unpackY(b);
                if (ay != by) {
                    return Integer.compare(ay, by);
                }
                int ax = unpackX(a);
                int bx = unpackX(b);
                return ay % 2 == 0 ? Integer.compare(ax, bx) : Integer.compare(bx, ax);
            });
            for (int packed : dots) {
                ops.add(isShadeOp
                        ? StrokeOp.leftClickShade(unpackX(packed), unpackY(packed), expectedByte)
                        : StrokeOp.leftClick(unpackX(packed), unpackY(packed), expectedByte));
                flowState.afterLeftClick();
                if (!isShadeOp && flowState.calibrationClicksRemaining > 0) {
                    flowState.calibrationClicksRemaining = Math.max(0, flowState.calibrationClicksRemaining - 1);
                }
            }
        }
    }

    private static List<Run> extractRuns(boolean[][] mask, int resolution, boolean horizontal) {
        List<Run> runs = new ArrayList<>();
        if (horizontal) {
            for (int y = 0; y < resolution; y++) {
                int x = 0;
                while (x < resolution) {
                    if (!mask[x][y]) {
                        x++;
                        continue;
                    }
                    int start = x;
                    while (x + 1 < resolution && mask[x + 1][y]) {
                        x++;
                    }
                    runs.add(new Run(start, y, x, y));
                    x++;
                }
            }
        } else {
            for (int x = 0; x < resolution; x++) {
                int y = 0;
                while (y < resolution) {
                    if (!mask[x][y]) {
                        y++;
                        continue;
                    }
                    int start = y;
                    while (y + 1 < resolution && mask[x][y + 1]) {
                        y++;
                    }
                    runs.add(new Run(x, start, x, y));
                    y++;
                }
            }
        }
        return runs;
    }

    private static int estimateRunsCost(List<Run> runs) {
        int cost = 0;
        for (Run r : runs) {
            cost += (r.length() >= 3) ? 2 : r.length();
        }
        return cost;
    }

    private static List<List<Run>> chainRunsIntoPolylines(List<Run> runs) {
        List<List<Run>> polylines = new ArrayList<>();
        boolean[] used = new boolean[runs.size()];
        for (int i = 0; i < runs.size(); i++) {
            if (used[i]) {
                continue;
            }
            used[i] = true;
            List<Run> poly = new ArrayList<>();
            Run tail = runs.get(i);
            poly.add(tail);

            while (true) {
                int bestIdx = -1;
                boolean bestReverse = false;
                int bestMetric = Integer.MAX_VALUE;
                for (int j = 0; j < runs.size(); j++) {
                    if (used[j]) {
                        continue;
                    }
                    Run cand = runs.get(j);
                    int dStart = chebyshev(tail.x2, tail.y2, cand.x1, cand.y1);
                    if (dStart <= 1) {
                        int metric = manhattan(tail.x2, tail.y2, cand.x1, cand.y1);
                        if (metric < bestMetric) {
                            bestMetric = metric;
                            bestIdx = j;
                            bestReverse = false;
                        }
                    }
                    int dEnd = chebyshev(tail.x2, tail.y2, cand.x2, cand.y2);
                    if (dEnd <= 1) {
                        int metric = manhattan(tail.x2, tail.y2, cand.x2, cand.y2);
                        if (metric < bestMetric) {
                            bestMetric = metric;
                            bestIdx = j;
                            bestReverse = true;
                        }
                    }
                }
                if (bestIdx == -1) {
                    break;
                }
                used[bestIdx] = true;
                Run next = bestReverse ? runs.get(bestIdx).reversed() : runs.get(bestIdx);
                poly.add(next);
                tail = next;
            }
            polylines.add(poly);
        }
        return polylines;
    }

    private static boolean[][] markLongRunPixels(boolean[][] mask, int resolution, int minLen) {
        boolean[][] eligible = new boolean[resolution][resolution];
        for (Run r : extractRuns(mask, resolution, true)) {
            if (r.length() >= minLen) {
                for (int x = r.x1; x <= r.x2; x++) {
                    eligible[x][r.y1] = true;
                }
            }
        }
        for (Run r : extractRuns(mask, resolution, false)) {
            if (r.length() >= minLen) {
                for (int y = r.y1; y <= r.y2; y++) {
                    eligible[r.x1][y] = true;
                }
            }
        }
        return eligible;
    }

    private static int countMask(boolean[][] mask, int resolution) {
        int c = 0;
        for (int y = 0; y < resolution; y++) {
            for (int x = 0; x < resolution; x++) {
                if (mask[x][y]) {
                    c++;
                }
            }
        }
        return c;
    }

    private static int chebyshev(int x1, int y1, int x2, int y2) {
        return Math.max(Math.abs(x1 - x2), Math.abs(y1 - y2));
    }

    private static int manhattan(int x1, int y1, int x2, int y2) {
        return Math.abs(x1 - x2) + Math.abs(y1 - y2);
    }

    /**
     * Exact Bresenham rasterization matching ArtMap's {@code Dye.flowBrush}.
     */
    public static int[] rasterizeLineCoords(int x1, int y1, int x2, int y2) {
        int w = x2 - x1;
        int h = y2 - y1;
        int dx1 = w == 0 ? 0 : (w > 0 ? 1 : -1);
        int dx2 = dx1;
        int dy1 = h == 0 ? 0 : (h > 0 ? 1 : -1);
        int dy2 = 0;
        int longest = Math.abs(w);
        int shortest = Math.abs(h);
        if (longest <= shortest) {
            longest = Math.abs(h);
            shortest = Math.abs(w);
            if (h < 0) {
                dy2 = -1;
            } else if (h > 0) {
                dy2 = 1;
            }
            dx2 = 0;
        }
        int[] coords = new int[longest + 1];
        int numerator = longest >> 1;
        int cx = x1;
        int cy = y1;
        for (int i = 0; i <= longest; i++) {
            coords[i] = packCoord(cx, cy);
            numerator += shortest;
            if (numerator >= longest) {
                numerator -= longest;
                cx += dx1;
                cy += dy1;
            } else {
                cx += dx2;
                cy += dy2;
            }
        }
        return coords;
    }

    private static final class FlowState {
        boolean serverDirty = false;
        byte lastFlowExpectedByte = 0;
        int calibrationClicksRemaining = 0;

        boolean needsBreakerFor(byte currentExpectedByte) {
            return this.serverDirty && this.lastFlowExpectedByte == currentExpectedByte;
        }

        void afterFlow(byte expectedByte) {
            this.serverDirty = true;
            this.lastFlowExpectedByte = expectedByte;
        }

        void afterLeftClick() {
            this.serverDirty = false;
        }

        void resetForNewTool() {
            this.serverDirty = false;
        }
    }

    private record Run(int x1, int y1, int x2, int y2) {
        int length() {
            return Math.max(Math.abs(x2 - x1), Math.abs(y2 - y1)) + 1;
        }

        Run reversed() {
            return new Run(x2, y2, x1, y1);
        }
    }

    public static final class StrokeOp {
        public enum Kind {
            EQUIP,
            EQUIP_OFFHAND_SWAP,
            LEFT_CLICK,
            RIGHT_CLICK_START,
            RIGHT_CLICK_FLOW,
            WAIT_TICKS,
            CHECK_PASS
        }

        public final Kind kind;
        public final String itemId;
        public final int x;
        public final int y;
        public final byte expectedByte;
        public final int[] coveredCoords;
        public final int waitTicks;
        public final boolean isBreaker;
        public final boolean isShadeOp;

        public StrokeOp(Kind kind, String itemId, int x, int y, byte expectedByte, int[] coveredCoords, int waitTicks) {
            this(kind, itemId, x, y, expectedByte, coveredCoords, waitTicks, false, false);
        }

        public StrokeOp(
                Kind kind,
                String itemId,
                int x,
                int y,
                byte expectedByte,
                int[] coveredCoords,
                int waitTicks,
                boolean isBreaker
        ) {
            this(kind, itemId, x, y, expectedByte, coveredCoords, waitTicks, isBreaker, false);
        }

        public StrokeOp(
                Kind kind,
                String itemId,
                int x,
                int y,
                byte expectedByte,
                int[] coveredCoords,
                int waitTicks,
                boolean isBreaker,
                boolean isShadeOp
        ) {
            this.kind = kind;
            this.itemId = itemId;
            this.x = x;
            this.y = y;
            this.expectedByte = expectedByte;
            this.coveredCoords = coveredCoords == null ? new int[0] : coveredCoords;
            this.waitTicks = waitTicks;
            this.isBreaker = isBreaker;
            this.isShadeOp = isShadeOp;
        }

        public boolean isClick() {
            return this.kind == Kind.LEFT_CLICK
                    || this.kind == Kind.RIGHT_CLICK_START
                    || this.kind == Kind.RIGHT_CLICK_FLOW;
        }

        public int pixelCount() {
            return this.coveredCoords.length > 0 ? this.coveredCoords.length : (this.isClick() ? 1 : 0);
        }

        public static StrokeOp equip(String itemId) {
            return new StrokeOp(Kind.EQUIP, itemId, 0, 0, (byte) 0, null, 0, false, false);
        }

        public static StrokeOp offhandSwap() {
            return new StrokeOp(Kind.EQUIP_OFFHAND_SWAP, null, 0, 0, (byte) 0, null, 0, false, false);
        }

        public static StrokeOp leftClick(int x, int y, byte expectedByte) {
            return new StrokeOp(Kind.LEFT_CLICK, null, x, y, expectedByte, new int[]{packCoord(x, y)}, 0, false, false);
        }

        public static StrokeOp leftClickShade(int x, int y, byte expectedByte) {
            return new StrokeOp(Kind.LEFT_CLICK, null, x, y, expectedByte, new int[]{packCoord(x, y)}, 0, false, true);
        }

        public static StrokeOp leftClickBreaker(int x, int y, byte expectedByte) {
            return new StrokeOp(Kind.LEFT_CLICK, null, x, y, expectedByte, new int[]{packCoord(x, y)}, 0, true, false);
        }

        public static StrokeOp leftClickBreakerShade(int x, int y, byte expectedByte) {
            return new StrokeOp(Kind.LEFT_CLICK, null, x, y, expectedByte, new int[]{packCoord(x, y)}, 0, true, true);
        }

        public static StrokeOp rightClickStart(int x, int y, byte expectedByte) {
            return new StrokeOp(Kind.RIGHT_CLICK_START, null, x, y, expectedByte, new int[]{packCoord(x, y)}, 0, false, false);
        }

        public static StrokeOp rightClickStartShade(int x, int y, byte expectedByte) {
            return new StrokeOp(Kind.RIGHT_CLICK_START, null, x, y, expectedByte, new int[]{packCoord(x, y)}, 0, false, true);
        }

        public static StrokeOp rightClickFlow(int x, int y, byte expectedByte, int[] coveredCoords) {
            return new StrokeOp(Kind.RIGHT_CLICK_FLOW, null, x, y, expectedByte, coveredCoords, 0, false, false);
        }

        public static StrokeOp rightClickFlowShade(int x, int y, byte expectedByte, int[] coveredCoords) {
            return new StrokeOp(Kind.RIGHT_CLICK_FLOW, null, x, y, expectedByte, coveredCoords, 0, false, true);
        }

        public static StrokeOp waitTicks(int ticks) {
            return new StrokeOp(Kind.WAIT_TICKS, null, 0, 0, (byte) 0, null, ticks);
        }

        public static StrokeOp checkPass() {
            return new StrokeOp(Kind.CHECK_PASS, null, 0, 0, (byte) 0, null, 0);
        }

        @Override
        public String toString() {
            return switch (this.kind) {
                case EQUIP -> "EQUIP(" + this.itemId + ")";
                case EQUIP_OFFHAND_SWAP -> "OFFHAND_SWAP";
                case LEFT_CLICK -> "L(" + this.x + "," + this.y + "->" + (this.expectedByte & 0xFF) + ")";
                case RIGHT_CLICK_START -> "RS(" + this.x + "," + this.y + "->" + (this.expectedByte & 0xFF) + ")";
                case RIGHT_CLICK_FLOW -> "RF(" + this.x + "," + this.y + ",n=" + this.coveredCoords.length + "->" + (this.expectedByte & 0xFF) + ")";
                case WAIT_TICKS -> "WAIT(" + this.waitTicks + "t)";
                case CHECK_PASS -> "CHECK_PASS";
            };
        }
    }

    public static final class BucketFillPlan {
        public final int sampleX;
        public final int sampleY;
        public final String dyeItemId;
        public final byte expectedBaseByte;
        public final int estimatedGain;
        public final int[] sampleCheckCoords;

        public BucketFillPlan(
                int sampleX,
                int sampleY,
                String dyeItemId,
                byte expectedBaseByte,
                int estimatedGain,
                int[] sampleCheckCoords
        ) {
            this.sampleX = sampleX;
            this.sampleY = sampleY;
            this.dyeItemId = dyeItemId;
            this.expectedBaseByte = expectedBaseByte;
            this.estimatedGain = estimatedGain;
            this.sampleCheckCoords = sampleCheckCoords == null ? new int[0] : Arrays.copyOf(sampleCheckCoords, sampleCheckCoords.length);
        }
    }

    public static final class PassPlan {
        public final List<StrokeOp> ops;
        public final int totalTargetPixels;
        public final int totalClicks;
        public final int flowCompressedClicksSaved;
        public final boolean usedTwoPhase;

        public PassPlan(
                List<StrokeOp> ops,
                int totalTargetPixels,
                int totalClicks,
                int flowCompressedClicksSaved,
                boolean usedTwoPhase
        ) {
            this.ops = ops;
            this.totalTargetPixels = totalTargetPixels;
            this.totalClicks = totalClicks;
            this.flowCompressedClicksSaved = flowCompressedClicksSaved;
            this.usedTwoPhase = usedTwoPhase;
        }
    }
}
