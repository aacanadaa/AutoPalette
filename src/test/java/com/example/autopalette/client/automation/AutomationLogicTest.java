package com.example.autopalette.client.automation;

import com.example.autopalette.client.painter.TurboStrokePlanner;
import com.example.autopalette.client.palette.ArtMapPalette;
import com.example.autopalette.client.palette.DitherEngine;
import com.example.autopalette.client.palette.PaletteFilterHelper;
import com.example.autopalette.client.util.DiscordWebhookNotifier;
import com.example.autopalette.client.util.FolderMosaicHelper;
import com.example.autopalette.client.util.ImageFileHelper;
import com.example.autopalette.client.util.ImageSplitter;
import com.example.autopalette.client.util.ProgressMilestoneTracker;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;

/**
 * Standalone unit test suite for AutoPalette Turbo v2.0.9 automation logic:
 * ArtTitleFormatter, natural sorting, ContainerTransferPlanner, partial-inventory
 * multi-trip TurboStrokePlanner convergence, batch helpers, Discord helpers,
 * EtaPredictor, save-slot reservation/freeing, custom batch file selection,
 * PaletteFilterHelper + DitherEngine filtering, ProgressMilestoneTracker,
 * large-grid ImageSplitter (>10x10), and FolderMosaicHelper grid detection.
 */
public final class AutomationLogicTest {
    private static int passed = 0;

    public static void main(String[] args) {
        run("ArtTitleFormatter rules & dedup", AutomationLogicTest::testArtTitleFormatter);
        run("ImageFileHelper.naturalCompare ordering", AutomationLogicTest::testNaturalCompare);
        run("ContainerTransferPlanner infinite paint (SPLIT_ONE + safe offload)", AutomationLogicTest::testTransferInfinitePaint);
        run("ContainerTransferPlanner finite paint (multi-stack)", AutomationLogicTest::testTransferFinitePaint);
        run("ContainerTransferPlanner output deposit", AutomationLogicTest::testOutputDeposit);
        run("TurboStrokePlanner partial-inventory 2-trip convergence", AutomationLogicTest::testPartialInventoryTwoTrip);
        run("Batch start index, error log & Discord helpers", AutomationLogicTest::testBatchAndDiscordHelpers);
        run("EtaPredictor live, static, batch & formatting", AutomationLogicTest::testEtaPredictor);
        run("ContainerTransferPlanner save-slot reserve & planFreeSlotDeposit", AutomationLogicTest::testSaveSlotReserveAndFree);
        run("BatchQueueHelper custom selection & toggling", AutomationLogicTest::testCustomBatchSelection);
        run("PaletteFilterHelper & DitherEngine shade/material filtering", AutomationLogicTest::testPaletteFilterHelper);
        run("ProgressMilestoneTracker milestones, throttle, timed & bars", AutomationLogicTest::testProgressMilestoneTracker);
        run("ImageSplitter large grids (>10x10), padding, cap & output", AutomationLogicTest::testImageSplitterLargeGrid);
        run("FolderMosaicHelper grid detection, layout.txt & sizing", AutomationLogicTest::testFolderMosaicHelper);

        System.out.println("\nALL " + passed + "/14 AUTOMATION LOGIC TESTS PASSED!");
    }

    private static void run(String name, Runnable fn) {
        System.out.println("=== " + name + " ===");
        fn.run();
        System.out.println("PASS: " + name);
        passed++;
    }

    private static void testArtTitleFormatter() {
        // Basic splice mural tile + custom word
        String t1 = ArtTitleFormatter.buildTitle("r1_c2.png", "mural", null);
        assertEq("r1_c2_mural", t1, "r1_c2 + mural");
        assertTrue(ArtTitleFormatter.isValidArtMapTitle(t1), "r1_c2_mural valid");

        // Blank custom word
        assertEq("sunset", ArtTitleFormatter.buildTitle("sunset.png", "", null), "blank custom word");
        assertEq("r1_c2", ArtTitleFormatter.buildTitle("r1_c2.jpg", "   ", null), "whitespace custom word");

        // 16-char truncation preserving r10_c10_ prefix
        String tLong = ArtTitleFormatter.buildTitle("r10_c10.png", "very_long_mural_name", null);
        assertTrue(tLong.startsWith("r10_c10_"), "prefix preserved: " + tLong);
        assertTrue(tLong.length() <= 16, "length <= 16: " + tLong);
        assertTrue(ArtTitleFormatter.isValidArtMapTitle(tLong), "long tile title valid: " + tLong);

        // Illegal char stripping
        String tClean = ArtTitleFormatter.buildTitle("my!art@#name.jpeg", "v2.0!", null);
        assertTrue(ArtTitleFormatter.isValidArtMapTitle(tClean), "cleaned title valid: " + tClean);
        assertTrue(!tClean.contains("!") && !tClean.contains("@") && !tClean.contains("."), "no illegal chars: " + tClean);

        // Short name padding to >= 3 chars
        String tShort1 = ArtTitleFormatter.buildTitle("a.png", "", null);
        String tShort2 = ArtTitleFormatter.buildTitle("ab.png", "", null);
        assertTrue(tShort1.length() >= 3 && ArtTitleFormatter.isValidArtMapTitle(tShort1), "padded 1-char: " + tShort1);
        assertTrue(tShort2.length() >= 3 && ArtTitleFormatter.isValidArtMapTitle(tShort2), "padded 2-char: " + tShort2);

        // Batch case-insensitive dedup
        Set<String> used = new HashSet<>();
        String d1 = ArtTitleFormatter.buildTitle("cat.png", "", used);
        String d2 = ArtTitleFormatter.buildTitle("CAT.PNG", "", used);
        String d3 = ArtTitleFormatter.buildTitle("cat.png", "", used);
        assertTrue(!d1.equalsIgnoreCase(d2) && !d2.equalsIgnoreCase(d3) && !d1.equalsIgnoreCase(d3),
                "dedup titles must differ: " + d1 + ", " + d2 + ", " + d3);
        assertTrue(ArtTitleFormatter.isValidArtMapTitle(d1)
                && ArtTitleFormatter.isValidArtMapTitle(d2)
                && ArtTitleFormatter.isValidArtMapTitle(d3), "dedup titles valid");

        // Retry title stays valid and differs from failed title
        String failed = "r10_c10_abcdefgh";
        assertEq(16, failed.length(), "fixture len 16");
        String retry = ArtTitleFormatter.buildRetryTitle(failed, 2);
        assertTrue(!retry.equals(failed), "retry differs: " + retry);
        assertTrue(retry.length() <= 16 && ArtTitleFormatter.isValidArtMapTitle(retry), "retry valid: " + retry);
    }

    private static void testNaturalCompare() {
        List<String> files = new ArrayList<>(List.of(
                "r2_c1.png", "r1_c10.png", "r1_c2.png", "r1_c1.png", "r10_c1.png"
        ));
        files.sort(ImageFileHelper::naturalCompare);
        assertEq(
                List.of("r1_c1.png", "r1_c2.png", "r1_c10.png", "r2_c1.png", "r10_c1.png"),
                files,
                "natural alphanumeric order"
        );
        assertTrue(ImageFileHelper.naturalCompare("Tile_2.png", "tile_10.png") < 0, "case-insensitive natural compare");
    }

    private static void testTransferInfinitePaint() {
        Set<String> paletteIds = Set.of(
                "minecraft:red_dye",
                "minecraft:blue_dye",
                "minecraft:green_dye",
                "minecraft:pink_dye",
                "minecraft:bone_meal",
                "minecraft:feather",
                "minecraft:coal"
        );

        Map<String, Integer> pixelCounts = new LinkedHashMap<>();
        pixelCounts.put("minecraft:red_dye", 500);
        pixelCounts.put("minecraft:blue_dye", 300);
        pixelCounts.put("minecraft:bone_meal", 120);
        pixelCounts.put("minecraft:feather", 80);
        pixelCounts.put("minecraft:coal", 40);
        Map<String, Integer> required = ContainerTransferPlanner.computeRequiredItems(pixelCounts, true, true);
        assertEq(1, required.get("minecraft:red_dye"), "inf red=1");
        assertEq(1, required.get("minecraft:bucket"), "inf bucket=1");

        List<ContainerTransferPlanner.SlotSnapshot> slots = new ArrayList<>();
        // Container slots (0..4)
        slots.add(slot(0, "minecraft:red_dye", 64, false, false, false, -1));     // stack -> SPLIT_ONE
        slots.add(slot(1, "minecraft:blue_dye", 1, false, false, false, -1));     // single -> QUICK_MOVE
        slots.add(slot(2, "minecraft:feather", 16, false, false, false, -1));     // tool -> SPLIT_ONE (before dyes!)
        slots.add(slot(3, "minecraft:green_dye", 10, false, false, false, -1));   // partial stack for offloading
        slots.add(slot(4, "minecraft:filled_map", 16, false, true, false, -1));   // blank canvas stack -> SPLIT_ONE

        // Player slots (10..18)
        slots.add(slot(10, "minecraft:diamond_sword", 1, true, false, false, -1)); // personal item - NEVER deposit
        slots.add(slot(11, "minecraft:cooked_beef", 32, true, false, false, -1));  // personal item - NEVER deposit
        slots.add(slot(12, "minecraft:coal", 5, true, false, false, -1));          // tool - NEVER deposit
        slots.add(slot(13, "minecraft:bone_meal", 1, true, false, false, -1));     // already owned - skip withdraw
        slots.add(slot(14, "minecraft:green_dye", 12, true, false, false, -1));    // unneeded palette dye matching container
        slots.add(slot(15, "minecraft:filled_map", 1, true, false, true, 42));     // finished map - NEVER deposit to supply
        slots.add(slot(16, "minecraft:air", 0, true, false, false, -1));
        slots.add(slot(17, "minecraft:air", 0, true, false, false, -1));
        slots.add(slot(18, "minecraft:air", 0, true, false, false, -1));

        List<ContainerTransferPlanner.TransferStep> steps = ContainerTransferPlanner.planSupplyTransfer(
                slots, required, paletteIds, true, true, Set.of()
        );

        // Must deposit ONLY slot 14 (green_dye)
        List<Integer> deposited = new ArrayList<>();
        Map<Integer, ContainerTransferPlanner.TransferStep.Kind> withdrawn = new LinkedHashMap<>();
        for (var st : steps) {
            if (st.kind() == ContainerTransferPlanner.TransferStep.Kind.DEPOSIT_QUICK_MOVE) {
                deposited.add(st.menuSlot());
            } else {
                withdrawn.put(st.menuSlot(), st.kind());
            }
        }
        assertEq(List.of(14), deposited, "only unneeded green_dye deposited");
        assertEq(ContainerTransferPlanner.TransferStep.Kind.SPLIT_ONE, withdrawn.get(4), "blank canvas SPLIT_ONE");
        assertEq(ContainerTransferPlanner.TransferStep.Kind.SPLIT_ONE, withdrawn.get(2), "feather SPLIT_ONE");
        assertEq(ContainerTransferPlanner.TransferStep.Kind.SPLIT_ONE, withdrawn.get(0), "red_dye SPLIT_ONE");
        assertEq(ContainerTransferPlanner.TransferStep.Kind.QUICK_MOVE, withdrawn.get(1), "blue_dye QUICK_MOVE");
        assertTrue(!deposited.contains(10) && !deposited.contains(11) && !deposited.contains(12) && !deposited.contains(15),
                "never deposits sword, food, coal, or finished map");

        // Verify feather (tool) withdrawal is scheduled before red_dye and blue_dye
        int featherIdx = -1;
        int redIdx = -1;
        for (int i = 0; i < steps.size(); i++) {
            if (steps.get(i).menuSlot() == 2) featherIdx = i;
            if (steps.get(i).menuSlot() == 0) redIdx = i;
        }
        assertTrue(featherIdx >= 0 && redIdx >= 0 && featherIdx < redIdx, "tool prioritized before dyes");

        // Verify pink_dye (unneeded, not in container) is still deposited when player needs slot space
        List<ContainerTransferPlanner.SlotSnapshot> tightSlots = new ArrayList<>();
        tightSlots.add(slot(0, "minecraft:red_dye", 64, false, false, false, -1));
        tightSlots.add(slot(1, "minecraft:air", 0, false, false, false, -1));
        tightSlots.add(slot(10, "minecraft:pink_dye", 12, true, false, false, -1));
        List<ContainerTransferPlanner.TransferStep> tightSteps = ContainerTransferPlanner.planSupplyTransfer(
                tightSlots, Map.of("minecraft:red_dye", 1), paletteIds, true, false, Set.of()
        );
        assertEq(2, tightSteps.size(), "tight offload + withdraw");
        assertEq(ContainerTransferPlanner.TransferStep.Kind.DEPOSIT_QUICK_MOVE, tightSteps.get(0).kind(), "offload pink_dye first");
        assertEq(ContainerTransferPlanner.TransferStep.Kind.SPLIT_ONE, tightSteps.get(1).kind(), "then pull 1 red_dye into freed slot");
    }

    private static void testTransferFinitePaint() {
        Set<String> paletteIds = Set.of("minecraft:red_dye", "minecraft:yellow_dye");
        Map<String, Integer> required = ContainerTransferPlanner.computeRequiredItems(
                Map.of("minecraft:red_dye", 100), false, false
        );
        assertEq(100, required.get("minecraft:red_dye"), "finite red=100");

        List<ContainerTransferPlanner.SlotSnapshot> slots = new ArrayList<>();
        slots.add(slot(0, "minecraft:red_dye", 64, false, false, false, -1));
        slots.add(slot(1, "minecraft:red_dye", 64, false, false, false, -1));
        slots.add(slot(2, "minecraft:red_dye", 32, false, false, false, -1));
        slots.add(slot(10, "minecraft:air", 0, true, false, false, -1));
        slots.add(slot(11, "minecraft:air", 0, true, false, false, -1));

        List<ContainerTransferPlanner.TransferStep> steps = ContainerTransferPlanner.planSupplyTransfer(
                slots, required, paletteIds, false, false, Set.of()
        );
        assertEq(2, steps.size(), "should pull 2 stacks (128 >= 100)");
        assertEq(ContainerTransferPlanner.TransferStep.Kind.QUICK_MOVE, steps.get(0).kind(), "first QUICK_MOVE");
        assertEq(ContainerTransferPlanner.TransferStep.Kind.QUICK_MOVE, steps.get(1).kind(), "second QUICK_MOVE");
        assertEq(0, steps.get(0).menuSlot(), "slot 0");
        assertEq(1, steps.get(1).menuSlot(), "slot 1");

        // Limited to 1 empty player slot -> only pulls 1 stack
        List<ContainerTransferPlanner.SlotSnapshot> oneSlot = List.of(
                slot(0, "minecraft:red_dye", 64, false, false, false, -1),
                slot(1, "minecraft:red_dye", 64, false, false, false, -1),
                slot(10, "minecraft:air", 0, true, false, false, -1)
        );
        List<ContainerTransferPlanner.TransferStep> oneStep = ContainerTransferPlanner.planSupplyTransfer(
                oneSlot, required, paletteIds, false, false, Set.of()
        );
        assertEq(1, oneStep.size(), "only 1 slot free -> 1 stack pulled");
    }

    private static void testOutputDeposit() {
        List<ContainerTransferPlanner.SlotSnapshot> slots = List.of(
                slot(0, "minecraft:air", 0, false, false, false, -1),               // only 1 free output slot
                slot(1, "minecraft:diamond", 1, false, false, false, -1),
                slot(10, "minecraft:filled_map", 1, true, false, true, 100),         // pre-existing map -> keep
                slot(11, "minecraft:filled_map", 1, true, true, false, -1),          // blank canvas -> keep
                slot(12, "minecraft:red_dye", 1, true, false, false, -1),            // dye -> keep
                slot(13, "minecraft:filled_map", 1, true, false, true, 101),         // new finished map -> deposit
                slot(14, "minecraft:filled_map", 1, true, false, false, 102)         // new map id -> exceeds chest cap
        );
        List<ContainerTransferPlanner.TransferStep> steps = ContainerTransferPlanner.planOutputDeposit(slots, Set.of(100));
        assertEq(1, steps.size(), "respects 1 empty chest slot");
        assertEq(13, steps.get(0).menuSlot(), "deposits new map 101 only");
        assertEq(ContainerTransferPlanner.TransferStep.Kind.DEPOSIT_QUICK_MOVE, steps.get(0).kind(), "DEPOSIT_QUICK_MOVE");

        assertTrue(ContainerTransferPlanner.hasAnyPaintableWork(
                Map.of("minecraft:red_dye", 5, "minecraft:lapis_lazuli", 3),
                Set.of("minecraft:lapis_lazuli")
        ), "hasAnyPaintableWork true");
        assertTrue(!ContainerTransferPlanner.hasAnyPaintableWork(
                Map.of("minecraft:red_dye", 5),
                Set.of("minecraft:lapis_lazuli")
        ), "hasAnyPaintableWork false");
    }

    private static void testPartialInventoryTwoTrip() {
        int res = 32;
        ArtMapPalette.PaletteEntry red = new ArtMapPalette.PaletteEntry("minecraft:red_dye", "Red", 4, 255, 0, 0);
        ArtMapPalette.PaletteEntry yellow = new ArtMapPalette.PaletteEntry("minecraft:yellow_dye", "Yellow", 18, 229, 229, 51);
        ArtMapPalette.PaletteEntry lapis = new ArtMapPalette.PaletteEntry("minecraft:lapis_lazuli", "Lapis", 25, 51, 76, 178);
        ArtMapPalette.PaletteEntry bone = new ArtMapPalette.PaletteEntry("minecraft:bone_meal", "Bone Meal", 14, 255, 255, 255);

        ArtMapPalette.MappedColor[][] target = new ArtMapPalette.MappedColor[res][res];
        for (int y = 0; y < res; y++) {
            for (int x = 0; x < res; x++) {
                int quad = (y < res / 2 ? 0 : 2) + (x < res / 2 ? 0 : 1);
                target[x][y] = switch (quad) {
                    case 0 -> new ArtMapPalette.MappedColor(red, ArtMapPalette.ShadeLevel.BASE, 220, 0, 0);
                    case 1 -> new ArtMapPalette.MappedColor(yellow, ArtMapPalette.ShadeLevel.LIGHTENED, 229, 229, 51);
                    case 2 -> new ArtMapPalette.MappedColor(lapis, ArtMapPalette.ShadeLevel.DARKENED_1, 40, 60, 140);
                    default -> new ArtMapPalette.MappedColor(bone, ArtMapPalette.ShadeLevel.BASE, 255, 255, 255);
                };
            }
        }

        byte[] canvas = new byte[128 * 128];
        Arrays.fill(canvas, (byte) 0);

        // Trip 1: only red_dye + yellow_dye (no lapis, no bone_meal, no feather, no coal)
        Set<String> trip1Inv = Set.of("minecraft:red_dye", "minecraft:yellow_dye");
        TurboStrokePlanner.PassPlan plan1 = TurboStrokePlanner.planPass(
                target, canvas, res, "Turbo-Optimized", true, false, false, trip1Inv::contains, null
        );
        assertTrue(!plan1.ops.isEmpty(), "trip 1 produces ops");
        for (TurboStrokePlanner.StrokeOp op : plan1.ops) {
            if (op.itemId != null && !op.itemId.isEmpty()) {
                assertTrue(trip1Inv.contains(op.itemId), "trip 1 must only use held items, saw " + op.itemId);
            }
            applySimulatedOp(canvas, res, op);
        }

        int afterTrip1 = TurboStrokePlanner.countRemainingPixels(target, canvas, res, null);
        // Red quad (256 px) is completely done; yellow quad has BASE applied (needs feather); lapis + bone untouched.
        assertEq(768, afterTrip1, "after trip 1: 256 yellow-shade + 256 lapis + 256 bone remaining");

        Map<String, Integer> remCounts = TurboStrokePlanner.computeRemainingMaterialCounts(target, canvas, res, null);
        assertTrue(!remCounts.containsKey("minecraft:red_dye"), "red_dye complete");
        assertTrue(!remCounts.containsKey("minecraft:yellow_dye"), "yellow base already painted");
        assertEq(256, remCounts.get("minecraft:lapis_lazuli"), "lapis needed");
        assertEq(256, remCounts.get("minecraft:bone_meal"), "bone_meal needed");
        assertEq(256, remCounts.get("minecraft:feather"), "feather needed");
        assertEq(256, remCounts.get("minecraft:coal"), "coal needed");

        // Trip 2: lapis + bone_meal + feather + coal
        Set<String> trip2Inv = Set.of("minecraft:lapis_lazuli", "minecraft:bone_meal", "minecraft:feather", "minecraft:coal");
        TurboStrokePlanner.PassPlan plan2 = TurboStrokePlanner.planPass(
                target, canvas, res, "Turbo-Optimized", true, false, false, trip2Inv::contains, null
        );
        assertTrue(!plan2.ops.isEmpty(), "trip 2 produces ops");
        for (TurboStrokePlanner.StrokeOp op : plan2.ops) {
            if (op.itemId != null && !op.itemId.isEmpty()) {
                assertTrue(trip2Inv.contains(op.itemId), "trip 2 must only use held items, saw " + op.itemId);
            }
            applySimulatedOp(canvas, res, op);
        }

        int afterTrip2 = TurboStrokePlanner.countRemainingPixels(target, canvas, res, null);
        assertEq(0, afterTrip2, "0 mismatches after 2 partial-inventory trips");
    }

    private static void testBatchAndDiscordHelpers() {
        assertEq(0, BatchQueueHelper.clampBatchStartIndex(5, 0), "empty list clamps to 0");
        assertEq(0, BatchQueueHelper.clampBatchStartIndex(-3, 5), "negative clamps to 0");
        assertEq(2, BatchQueueHelper.clampBatchStartIndex(2, 5), "in-range kept");
        assertEq(4, BatchQueueHelper.clampBatchStartIndex(99, 5), "overflow clamps to last");

        Map<String, Integer> mats = new LinkedHashMap<>();
        mats.put("minecraft:red_dye", 2);
        mats.put("minecraft:ink_sac", 15);
        mats.put("minecraft:coal", 9);
        mats.put("minecraft:feather", 6);
        String err = BatchQueueHelper.formatUnmatchedErrorEntry(3, "r1_c3.png", "r1_c3_mural", 18, mats);
        assertEq("#3 r1_c3.png ('r1_c3_mural'): 18 unmatched px [ink_sac, coal, feather]", err, "formatted error entry with top 3 mats");

        assertEq("#1 art.png ('art'): 4 unmatched px",
                BatchQueueHelper.formatUnmatchedErrorEntry(1, "art.png", "art", 4, Map.of()),
                "formatted error entry without mats");

        assertTrue(DiscordWebhookNotifier.validateUrl("https://discord.com/api/webhooks/12345/token") == null, "valid discord url");
        assertTrue(DiscordWebhookNotifier.validateUrl("") != null, "empty url rejected");
        assertTrue(DiscordWebhookNotifier.validateUrl("https://discord.com/invalid") != null, "bad discord path rejected");
        assertTrue(DiscordWebhookNotifier.validateUrl("ftp://example.com/hook") != null, "non-http rejected");

        assertEq("45s", DiscordWebhookNotifier.formatDuration(45_000L), "45s duration");
        assertEq("2m 5s", DiscordWebhookNotifier.formatDuration(125_000L), "2m 5s duration");
        assertEq("1h 2m 3s", DiscordWebhookNotifier.formatDuration(3_723_000L), "1h 2m 3s duration");
    }

    private static void testEtaPredictor() {
        EtaPredictor.resetSessionCalibration();

        assertEq(-1L, EtaPredictor.estimateRemainingMillis(0, 0, 0L, 170_000_000L, true), "0 total -> -1");
        assertEq(0L, EtaPredictor.estimateRemainingMillis(100, 100, 5000L, 170_000_000L, false), "done -> 0");

        // Early estimate (< 8 clicks): pure model (pace * 1.15)
        long early = EtaPredictor.estimateRemainingMillis(2, 102, 500L, 100_000_000L, false);
        assertEq(11_500L, early, "early model estimate = 100 * 115ms");

        // Blended estimate (40+ clicks -> weight 1.0 uses observed ms/click)
        long obs = EtaPredictor.estimateRemainingMillis(40, 140, 8_000L, 100_000_000L, false);
        assertEq(20_000L, obs, "blended observed = 100 * 200ms");

        // Verify tail adds *1.05 + 1500
        long withTail = EtaPredictor.estimateRemainingMillis(40, 140, 8_000L, 100_000_000L, true);
        assertEq(22_500L, withTail, "verify tail = 20000*1.05 + 1500");

        // Static estimate responds to resolution, flow, and session calibration
        long s32 = EtaPredictor.estimateStaticPaintingMillis(32, 16, "TURBO_AUTO", 0, 4, true);
        long s64 = EtaPredictor.estimateStaticPaintingMillis(64, 16, "TURBO_AUTO", 0, 4, true);
        assertTrue(s32 > 0L && s64 > s32 * 3L, "64x64 static estimate scales above 32x32");

        EtaPredictor.recordCompletedPainting(32, 42_000L);
        assertEq(42_000L, EtaPredictor.estimateStaticPaintingMillis(32, 16, "TURBO_AUTO", 0, 4, true), "uses session last duration for matching res");

        // Batch remaining ETA with 0 vs 2 completed durations
        long bFallback = EtaPredictor.estimateBatchRemainingMillis(10_000L, 3, List.of(), 20_000L, 5_000L);
        assertEq(85_000L, bFallback, "batch ETA fallback: 10s + 3*(20s+5s)");
        long bAvg = EtaPredictor.estimateBatchRemainingMillis(5_000L, 2, List.of(30_000L, 50_000L), 20_000L, 5_000L);
        assertEq(95_000L, bAvg, "batch ETA avg: 5s + 2*(40s+5s)");

        // Formatting & Discord timestamp
        assertEq("?", EtaPredictor.formatEtaShort(-5L), "negative -> ?");
        assertEq("<1s", EtaPredictor.formatEtaShort(200L), "<1s");
        assertEq("42s", EtaPredictor.formatEtaShort(42_000L), "42s");
        assertEq("2m", EtaPredictor.formatEtaShort(120_000L), "2m exact");
        assertEq("2m 15s", EtaPredictor.formatEtaShort(135_000L), "2m 15s");
        assertEq("1h 5m", EtaPredictor.formatEtaShort(3_900_000L), "1h 5m");
        assertEq("<t:1700000000:R> (<t:1700000000:t>)", EtaPredictor.discordTimestampWithRelative(1_700_000_000_000L), "discord timestamp");

        EtaPredictor.resetSessionCalibration();
    }

    private static void testSaveSlotReserveAndFree() {
        Set<String> paletteIds = Set.of(
                "minecraft:red_dye",
                "minecraft:blue_dye",
                "minecraft:green_dye",
                "minecraft:pink_dye",
                "minecraft:coal",
                "minecraft:feather",
                "minecraft:bucket"
        );

        // 1) reserveEmptyPlayerSlots = 1 with 2 empty slots and 2 needed inf-paint dyes -> pulls only 1 so 1 stays empty
        List<ContainerTransferPlanner.SlotSnapshot> reserve2 = List.of(
                slot(0, "minecraft:red_dye", 64, false, false, false, -1),
                slot(1, "minecraft:blue_dye", 64, false, false, false, -1),
                slot(10, "minecraft:air", 0, true, false, false, -1),
                slot(11, "minecraft:air", 0, true, false, false, -1)
        );
        List<ContainerTransferPlanner.TransferStep> reserve2Steps = ContainerTransferPlanner.planSupplyTransfer(
                reserve2,
                Map.of("minecraft:red_dye", 1, "minecraft:blue_dye", 1),
                paletteIds,
                true,
                false,
                Set.of(),
                1
        );
        assertEq(1, reserve2Steps.size(), "reserve=1 with 2 empty slots withdraws only 1 dye");
        assertEq(ContainerTransferPlanner.TransferStep.Kind.SPLIT_ONE, reserve2Steps.get(0).kind(), "withdraws 1 via SPLIT_ONE");

        // 2) reserveEmptyPlayerSlots = 1 with only 1 empty slot -> minEmptyToKeep=0 still allows pulling 1 dye (no deadlock)
        List<ContainerTransferPlanner.SlotSnapshot> reserve1 = List.of(
                slot(0, "minecraft:red_dye", 64, false, false, false, -1),
                slot(10, "minecraft:air", 0, true, false, false, -1)
        );
        List<ContainerTransferPlanner.TransferStep> reserve1Steps = ContainerTransferPlanner.planSupplyTransfer(
                reserve1,
                Map.of("minecraft:red_dye", 1),
                paletteIds,
                true,
                false,
                Set.of(),
                1
        );
        assertEq(1, reserve1Steps.size(), "reserve=1 with 1 empty slot still withdraws 1 item to avoid deadlock");

        // 3) Phase A proactively deposits unneeded palette dye when emptyPlayerSlots.size() == 1 and reserve == 1
        List<ContainerTransferPlanner.SlotSnapshot> proactive = List.of(
                slot(0, "minecraft:red_dye", 64, false, false, false, -1),
                slot(1, "minecraft:air", 0, false, false, false, -1),
                slot(10, "minecraft:pink_dye", 8, true, false, false, -1),
                slot(11, "minecraft:air", 0, true, false, false, -1)
        );
        List<ContainerTransferPlanner.TransferStep> proactiveSteps = ContainerTransferPlanner.planSupplyTransfer(
                proactive,
                Map.of("minecraft:red_dye", 1),
                paletteIds,
                true,
                false,
                Set.of(),
                1
        );
        assertEq(2, proactiveSteps.size(), "proactively offloads pink_dye then pulls red_dye while keeping 1 slot free");
        assertEq(ContainerTransferPlanner.TransferStep.Kind.DEPOSIT_QUICK_MOVE, proactiveSteps.get(0).kind(), "deposits pink_dye first");
        assertEq(10, proactiveSteps.get(0).menuSlot(), "deposits slot 10");
        assertEq(ContainerTransferPlanner.TransferStep.Kind.SPLIT_ONE, proactiveSteps.get(1).kind(), "then pulls red_dye");

        // 4) planFreeSlotDeposit: already has 1 empty player slot -> no-op
        List<ContainerTransferPlanner.SlotSnapshot> hasEmpty = List.of(
                slot(0, "minecraft:air", 0, false, false, false, -1),
                slot(10, "minecraft:green_dye", 1, true, false, false, -1),
                slot(11, "minecraft:air", 0, true, false, false, -1)
        );
        assertEq(List.of(), ContainerTransferPlanner.planFreeSlotDeposit(hasEmpty, paletteIds, 1), "no deposit needed when slot already empty");

        // 5) Pass 1: full inventory with sword, blank canvas, finished map, coal, pink_dye (not in box), green_dye (in box)
        List<ContainerTransferPlanner.SlotSnapshot> pass1 = List.of(
                slot(0, "minecraft:green_dye", 5, false, false, false, -1),
                slot(1, "minecraft:air", 0, false, false, false, -1),
                slot(10, "minecraft:diamond_sword", 1, true, false, false, -1),
                slot(11, "minecraft:filled_map", 1, true, true, false, -1),
                slot(12, "minecraft:filled_map", 1, true, false, true, 77),
                slot(13, "minecraft:coal", 1, true, false, false, -1),
                slot(14, "minecraft:pink_dye", 1, true, false, false, -1),
                slot(15, "minecraft:green_dye", 1, true, false, false, -1)
        );
        List<ContainerTransferPlanner.TransferStep> pass1Steps = ContainerTransferPlanner.planFreeSlotDeposit(pass1, paletteIds, 1);
        assertEq(1, pass1Steps.size(), "pass 1 deposits exactly 1 matching dye");
        assertEq(15, pass1Steps.get(0).menuSlot(), "pass 1 picks green_dye already in container");
        assertEq(ContainerTransferPlanner.TransferStep.Kind.DEPOSIT_QUICK_MOVE, pass1Steps.get(0).kind(), "DEPOSIT_QUICK_MOVE");

        // 6) Pass 2: no matching dye in box -> deposits another palette dye (never sword/canvas/finished map/coal)
        List<ContainerTransferPlanner.SlotSnapshot> pass2 = List.of(
                slot(0, "minecraft:air", 0, false, false, false, -1),
                slot(10, "minecraft:diamond_sword", 1, true, false, false, -1),
                slot(11, "minecraft:filled_map", 1, true, true, false, -1),
                slot(12, "minecraft:filled_map", 1, true, false, true, 77),
                slot(13, "minecraft:coal", 1, true, false, false, -1),
                slot(14, "minecraft:pink_dye", 1, true, false, false, -1)
        );
        List<ContainerTransferPlanner.TransferStep> pass2Steps = ContainerTransferPlanner.planFreeSlotDeposit(pass2, paletteIds, 1);
        assertEq(1, pass2Steps.size(), "pass 2 deposits 1 palette dye");
        assertEq(14, pass2Steps.get(0).menuSlot(), "pass 2 picks pink_dye");

        // 7) Pass 3 (last resort): only personal items, blank canvas, finished map, and coal -> deposits coal
        List<ContainerTransferPlanner.SlotSnapshot> pass3 = List.of(
                slot(0, "minecraft:air", 0, false, false, false, -1),
                slot(10, "minecraft:diamond_sword", 1, true, false, false, -1),
                slot(11, "minecraft:filled_map", 1, true, true, false, -1),
                slot(12, "minecraft:filled_map", 1, true, false, true, 77),
                slot(13, "minecraft:coal", 1, true, false, false, -1)
        );
        List<ContainerTransferPlanner.TransferStep> pass3Steps = ContainerTransferPlanner.planFreeSlotDeposit(pass3, paletteIds, 1);
        assertEq(1, pass3Steps.size(), "pass 3 falls back to protected tool");
        assertEq(13, pass3Steps.get(0).menuSlot(), "pass 3 picks coal, never sword/canvas/finished map");

        // 8) Only personal items / blank canvas / finished map -> empty (never deposits protected personal items)
        List<ContainerTransferPlanner.SlotSnapshot> unfreeable = List.of(
                slot(0, "minecraft:air", 0, false, false, false, -1),
                slot(10, "minecraft:diamond_sword", 1, true, false, false, -1),
                slot(11, "minecraft:filled_map", 1, true, true, false, -1),
                slot(12, "minecraft:filled_map", 1, true, false, true, 77)
        );
        assertEq(List.of(), ContainerTransferPlanner.planFreeSlotDeposit(unfreeable, paletteIds, 1),
                "never deposits personal items, blank canvas, or finished artwork");
    }

    private static void testCustomBatchSelection() {
        List<Path> folder = List.of(
                Path.of("r1_c1.png"),
                Path.of("r1_c2.png"),
                Path.of("r1_c3.png"),
                Path.of("r1_c4.png")
        );

        // Range mode starting at index 2
        Set<String> rangeNames = BatchQueueHelper.computeEffectiveSelectedNames(folder, false, List.of("r1_c1.png"), 2);
        assertEq(Set.of("r1_c3.png", "r1_c4.png"), rangeNames, "range mode uses startIndex=2");
        List<Path> rangeQueue = BatchQueueHelper.resolveBatchQueue(folder, false, List.of("r1_c1.png"), 2);
        assertEq(List.of(Path.of("r1_c3.png"), Path.of("r1_c4.png")), rangeQueue, "range queue matches startIndex=2");

        // Custom mode: case-insensitive match, natural folder order preserved
        List<String> customRaw = List.of("R1_C4.PNG", "r1_c1.png");
        Set<String> customNames = BatchQueueHelper.computeEffectiveSelectedNames(folder, true, customRaw, 2);
        assertEq(List.of("r1_c1.png", "r1_c4.png"), new ArrayList<>(customNames), "custom mode preserves folder order & disk casing");
        List<Path> customQueue = BatchQueueHelper.resolveBatchQueue(folder, true, customRaw, 2);
        assertEq(List.of(Path.of("r1_c1.png"), Path.of("r1_c4.png")), customQueue, "custom queue preserves folder order");

        // Toggle out r1_c2.png from range mode starting at 0
        List<String> afterRemove = BatchQueueHelper.toggleFileSelection(folder, false, List.of(), 0, "r1_c2.png");
        assertEq(List.of("r1_c1.png", "r1_c3.png", "r1_c4.png"), afterRemove, "toggling out r1_c2.png");

        // Toggle r1_c2.png back in (case-insensitive) -> all 4 in natural folder order
        List<String> afterAdd = BatchQueueHelper.toggleFileSelection(folder, true, afterRemove, 0, "R1_C2.PNG");
        assertEq(List.of("r1_c1.png", "r1_c2.png", "r1_c3.png", "r1_c4.png"), afterAdd, "toggling r1_c2.png back in restores all 4 in order");
    }

    private static void testPaletteFilterHelper() {
        ArtMapPalette.PaletteEntry red = new ArtMapPalette.PaletteEntry("minecraft:red_dye", "Red Dye", 4, 255, 0, 0);
        ArtMapPalette.PaletteEntry blue = new ArtMapPalette.PaletteEntry("minecraft:lapis_lazuli", "Lapis Lazuli", 25, 0, 0, 255);
        ArtMapPalette.PaletteEntry emerald = new ArtMapPalette.PaletteEntry("minecraft:emerald", "Emerald", 33, 0, 217, 58);
        List<ArtMapPalette.PaletteEntry> allEntries = List.of(red, blue, emerald);

        // Mode normalize & cycle
        assertEq(PaletteFilterHelper.MODE_ALL, PaletteFilterHelper.normalizeMode("bogus"), "invalid mode normalizes to ALL");
        assertEq(PaletteFilterHelper.MODE_EXCLUDE, PaletteFilterHelper.nextMode(PaletteFilterHelper.MODE_ALL), "ALL -> EXCLUDE");
        assertEq(PaletteFilterHelper.MODE_ALLOW_ONLY, PaletteFilterHelper.nextMode(PaletteFilterHelper.MODE_EXCLUDE), "EXCLUDE -> ALLOW_ONLY");
        assertEq(PaletteFilterHelper.MODE_ALL, PaletteFilterHelper.nextMode(PaletteFilterHelper.MODE_ALLOW_ONLY), "ALLOW_ONLY -> ALL");

        // ALL mode
        assertEq(Set.of(red, blue, emerald), PaletteFilterHelper.filterBaseEntries(allEntries, "ALL", Set.of("minecraft:emerald"), Set.of("minecraft:red_dye")), "ALL ignores filter sets");

        // EXCLUDE mode
        Set<ArtMapPalette.PaletteEntry> excluded = PaletteFilterHelper.filterBaseEntries(allEntries, "EXCLUDE", Set.of("minecraft:emerald"), Set.of());
        assertEq(Set.of(red, blue), excluded, "EXCLUDE drops emerald");
        assertTrue(!PaletteFilterHelper.isMaterialEnabled("minecraft:emerald", "EXCLUDE", Set.of("minecraft:emerald"), Set.of()), "emerald disabled");
        assertTrue(PaletteFilterHelper.isMaterialEnabled("minecraft:red_dye", "EXCLUDE", Set.of("minecraft:emerald"), Set.of()), "red enabled");

        // ALLOW_ONLY mode
        Set<ArtMapPalette.PaletteEntry> allowedOnly = PaletteFilterHelper.filterBaseEntries(allEntries, "ALLOW_ONLY", Set.of(), Set.of("minecraft:red_dye"));
        assertEq(Set.of(red), allowedOnly, "ALLOW_ONLY keeps only red");

        // Empty filter fallback returns all entries safely and reports isEmptyAfterFilter
        assertTrue(PaletteFilterHelper.isEmptyAfterFilter(allEntries, "ALLOW_ONLY", Set.of(), Set.of()), "empty ALLOW_ONLY detected");
        assertEq(Set.of(red, blue, emerald), PaletteFilterHelper.filterBaseEntries(allEntries, "ALLOW_ONLY", Set.of(), Set.of()), "empty ALLOW_ONLY falls back to all");

        // Shade rules
        assertTrue(PaletteFilterHelper.isShadeAllowed(ArtMapPalette.ShadeLevel.BASE, false, false, false), "BASE always allowed");
        assertTrue(!PaletteFilterHelper.isShadeAllowed(ArtMapPalette.ShadeLevel.LIGHTENED, false, true, false), "LIGHTENED blocked when feather OFF");
        assertTrue(PaletteFilterHelper.isShadeAllowed(ArtMapPalette.ShadeLevel.LIGHTENED, false, false, true), "LIGHTENED allowed when feather ON");
        assertTrue(!PaletteFilterHelper.isShadeAllowed(ArtMapPalette.ShadeLevel.DARKENED_1, false, false, true), "DARKENED_1 blocked when coal OFF");
        assertTrue(!PaletteFilterHelper.isShadeAllowed(ArtMapPalette.ShadeLevel.DARKENED_2, false, false, true), "DARKENED_2 blocked when coal OFF");
        assertTrue(!PaletteFilterHelper.isShadeAllowed(ArtMapPalette.ShadeLevel.LIGHTENED, true, true, true), "dyesOnly blocks LIGHTENED");

        // Badges
        assertEq("§cDis:-2", PaletteFilterHelper.shortBadge("EXCLUDE", Set.of("a", "b"), Set.of(), true, true), "exclude badge");
        assertEq("§bAlw:1", PaletteFilterHelper.shortBadge("ALLOW_ONLY", Set.of(), Set.of("a"), true, true), "allow badge");
        assertEq("§eShade", PaletteFilterHelper.shortBadge("ALL", Set.of(), Set.of(), false, true), "shade badge");
        assertEq("Palette", PaletteFilterHelper.shortBadge("ALL", Set.of(), Set.of(), true, true), "default badge");

        // DitherEngine.quantizeFromColors never emits excluded entries or disabled coal/feather shades
        List<ArtMapPalette.MappedColor> mappedColors = List.of(
                new ArtMapPalette.MappedColor(red, ArtMapPalette.ShadeLevel.BASE, 220, 0, 0),
                new ArtMapPalette.MappedColor(red, ArtMapPalette.ShadeLevel.DARKENED_1, 150, 0, 0),
                new ArtMapPalette.MappedColor(red, ArtMapPalette.ShadeLevel.LIGHTENED, 255, 100, 100),
                new ArtMapPalette.MappedColor(blue, ArtMapPalette.ShadeLevel.BASE, 0, 0, 220),
                new ArtMapPalette.MappedColor(emerald, ArtMapPalette.ShadeLevel.BASE, 0, 217, 58)
        );
        BufferedImage img = new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                // Top half matches emerald (excluded), bottom-left matches light red (feather OFF), bottom-right dark red (coal OFF)
                int rgb = y < 2 ? 0x00D93A : (x < 2 ? 0xFF6464 : 0x960000);
                img.setRGB(x, y, rgb);
            }
        }
        ArtMapPalette.MappedColor[][] out = DitherEngine.quantizeFromColors(
                img,
                mappedColors,
                excluded,
                false,
                false,
                false,
                DitherEngine.DitheringMode.NONE_NEAREST,
                100,
                false,
                DitherEngine.ColorMetric.RGB
        );
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                ArtMapPalette.MappedColor c = out[x][y];
                assertTrue(!"minecraft:emerald".equals(c.baseEntry.itemId), "excluded emerald must never appear");
                assertEq(ArtMapPalette.ShadeLevel.BASE, c.shade, "coal/feather disabled must emit BASE shade only");
            }
        }
    }

    private static void testProgressMilestoneTracker() {
        // Preset snapping & cycling
        assertEq(0, ProgressMilestoneTracker.snapProgressInterval(0), "snap 0");
        assertEq(50, ProgressMilestoneTracker.snapProgressInterval(48), "snap 48 -> 50");
        assertEq(50, ProgressMilestoneTracker.nextProgressInterval(0), "0 -> 50");
        assertEq(25, ProgressMilestoneTracker.nextProgressInterval(50), "50 -> 25");
        assertEq(0, ProgressMilestoneTracker.nextProgressInterval(10), "10 -> 0");
        assertEq("Off", ProgressMilestoneTracker.formatProgressInterval(0), "fmt Off");
        assertEq("50%", ProgressMilestoneTracker.formatProgressInterval(50), "fmt 50%");

        assertEq(0, ProgressMilestoneTracker.snapTimeInterval(-1), "snap time -1 -> 0");
        assertEq(15, ProgressMilestoneTracker.snapTimeInterval(14), "snap time 14 -> 15");
        assertEq(5, ProgressMilestoneTracker.nextTimeInterval(0), "time 0 -> 5");
        assertEq(0, ProgressMilestoneTracker.nextTimeInterval(60), "time 60 -> 0");
        assertEq("15m", ProgressMilestoneTracker.formatTimeInterval(15), "fmt time 15m");

        // ASCII progress bars
        assertEq("░░░░░░░░░░", ProgressMilestoneTracker.renderProgressBar(0, 10), "0% bar");
        assertEq("█████░░░░░", ProgressMilestoneTracker.renderProgressBar(50, 10), "50% bar");
        assertEq("██████████", ProgressMilestoneTracker.renderProgressBar(100, 10), "100% bar");

        // 50% milestone behavior
        ProgressMilestoneTracker t = new ProgressMilestoneTracker();
        t.resetSession(1_000L);
        assertEq(-1, t.checkProgressMilestone(49, 50, 2_000L, 4_000L), "49% < 50%");
        assertEq(50, t.checkProgressMilestone(50, 50, 3_000L, 4_000L), "50% fires");
        assertEq(-1, t.checkProgressMilestone(75, 50, 10_000L, 4_000L), "75% already fired 50%");
        assertEq(-1, t.checkProgressMilestone(100, 50, 15_000L, 4_000L), "100% handled by finished embed");

        // Disabled interval
        t.resetForNewPainting(20_000L);
        assertEq(-1, t.checkProgressMilestone(50, 0, 21_000L, 4_000L), "interval 0 never fires");

        // 25% interval with throttle and jump consolidation
        t.resetForNewPainting(0L);
        assertEq(25, t.checkProgressMilestone(26, 25, 1_000L, 4_000L), "25% fires at 1s");
        assertEq(-1, t.checkProgressMilestone(55, 25, 3_000L, 4_000L), "50% throttled within 4s gap");
        assertEq(75, t.checkProgressMilestone(80, 25, 6_000L, 4_000L), "after gap, jump consolidates straight to 75%");
        assertEq(-1, t.checkProgressMilestone(82, 25, 12_000L, 4_000L), "75% does not duplicate");

        // Timed heartbeat
        t.resetSession(100_000L);
        assertTrue(!t.checkTimedInterval(0, 999_000L), "time 0 disabled");
        assertTrue(!t.checkTimedInterval(5, 100_000L + 299_999L), "4m59.999s not due");
        assertTrue(t.checkTimedInterval(5, 100_000L + 300_000L), "5m fires");
        assertTrue(!t.checkTimedInterval(5, 100_000L + 350_000L), "does not re-fire immediately");
        assertTrue(t.checkTimedInterval(5, 100_000L + 600_000L), "10m fires next");
    }

    private static void testImageSplitterLargeGrid() {
        assertEq(100, ImageSplitter.MAX_GRID_DIM, "MAX_GRID_DIM is 100");

        assertEq("r1_c2.png", ImageSplitter.formatTileFileName(1, 2, 3, 3), "single-digit padding");
        assertEq("r01_c12.png", ImageSplitter.formatTileFileName(1, 12, 11, 12), "2-digit padding");
        assertEq("r001_c100.png", ImageSplitter.formatTileFileName(1, 100, 2, 100), "3-digit padding");

        // Huge Full Original split caps total pixels <= 67_108_864
        BufferedImage hugeFake = new BufferedImage(1000, 1000, BufferedImage.TYPE_INT_RGB);
        int cappedTile = ImageSplitter.computeOutputTileSize(hugeFake, 100, 100, 0, ImageSplitter.FitMode.FILL_CROP);
        long totalPx = (long) cappedTile * cappedTile * 100L * 100L;
        assertTrue(cappedTile >= 1 && totalPx <= 67_108_864L, "auto tile size capped safely: " + cappedTile + " total=" + totalPx);

        // composeToExactSize across all 3 FitModes for 16x9 ratio
        BufferedImage src = new BufferedImage(320, 180, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 180; y++) {
            for (int x = 0; x < 320; x++) {
                src.setRGB(x, y, ((x * 255 / 320) << 16) | ((y * 255 / 180) << 8) | 128);
            }
        }
        for (ImageSplitter.FitMode fm : ImageSplitter.FitMode.values()) {
            BufferedImage composed = ImageSplitter.composeToExactSize(src, 160, 90, fm);
            assertEq(160, composed.getWidth(), fm + " width");
            assertEq(90, composed.getHeight(), fm + " height");
        }

        // End-to-end 12x11 = 132 tile split (>10x10!) into temp dir
        Path tempDir = null;
        try {
            tempDir = Files.createTempDirectory("autopalette-split-test");
            AtomicInteger lastDone = new AtomicInteger(0);
            AtomicInteger lastTotal = new AtomicInteger(0);
            ImageSplitter.SplitResult res = ImageSplitter.splitAndSave(
                    src,
                    tempDir,
                    "mural_12x11",
                    12,
                    11,
                    ImageSplitter.FitMode.FILL_CROP,
                    32,
                    (done, total) -> {
                        lastDone.set(done);
                        lastTotal.set(total);
                    }
            );
            assertEq(132, res.tiles().size(), "132 tiles written");
            assertEq(132, lastDone.get(), "progress done == 132");
            assertEq(132, lastTotal.get(), "progress total == 132");
            Path first = res.outputFolder().resolve("r01_c01.png");
            Path last = res.outputFolder().resolve("r11_c12.png");
            Path layout = res.outputFolder().resolve("layout.txt");
            assertTrue(Files.isRegularFile(first), "r01_c01.png exists");
            assertTrue(Files.isRegularFile(last), "r11_c12.png exists");
            assertTrue(Files.isRegularFile(layout), "layout.txt exists");
            BufferedImage firstImg = ImageIO.read(first.toFile());
            BufferedImage lastImg = ImageIO.read(last.toFile());
            assertEq(32, firstImg.getWidth(), "first tile width 32");
            assertEq(32, firstImg.getHeight(), "first tile height 32");
            assertEq(32, lastImg.getWidth(), "last tile width 32");
            assertEq(32, lastImg.getHeight(), "last tile height 32");
        } catch (IOException e) {
            throw new AssertionError("ImageSplitter 12x11 test IO error: " + e.getMessage(), e);
        } finally {
            if (tempDir != null) {
                try (var stream = Files.walk(tempDir)) {
                    stream.sorted(Comparator.reverseOrder()).forEach(p -> {
                        try {
                            Files.deleteIfExists(p);
                        } catch (IOException ignored) {
                        }
                    });
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static void testFolderMosaicHelper() {
        // 1) parseRowCol matching & rejection
        assertEq(new FolderMosaicHelper.GridCoord(1, 1), FolderMosaicHelper.parseRowCol("r1_c1.png"), "r1_c1.png");
        assertEq(new FolderMosaicHelper.GridCoord(1, 12), FolderMosaicHelper.parseRowCol("r01_c12.png"), "r01_c12.png");
        assertEq(new FolderMosaicHelper.GridCoord(1, 100), FolderMosaicHelper.parseRowCol("r001_c100.png"), "r001_c100.png");
        assertEq(new FolderMosaicHelper.GridCoord(2, 3), FolderMosaicHelper.parseRowCol("mural_r2_c3.jpg"), "mural_r2_c3.jpg");
        assertEq(new FolderMosaicHelper.GridCoord(3, 4), FolderMosaicHelper.parseRowCol("row3_col4.png"), "row3_col4.png");
        assertEq(new FolderMosaicHelper.GridCoord(0, 0), FolderMosaicHelper.parseRowCol("r0_c0.png"), "r0_c0.png");
        assertEq(null, FolderMosaicHelper.parseRowCol("car1_cat2.png"), "reject non-grid car1_cat2.png");
        assertEq(null, FolderMosaicHelper.parseRowCol("photo_01.png"), "reject photo_01.png");

        // 2) Real ImageSplitter output (4x3) + layout.txt + missing tile + stray non-grid photo
        Path tmpDir = null;
        try {
            tmpDir = Files.createTempDirectory("autopalette_mosaic_test_");
            BufferedImage src = new BufferedImage(128, 96, BufferedImage.TYPE_INT_RGB);
            ImageSplitter.SplitResult split = ImageSplitter.splitAndSave(
                    src, tmpDir, "mural_4x3", 4, 3, ImageSplitter.FitMode.FILL_CROP, 32
            );
            List<Path> images = ImageFileHelper.listImagesInFolder(split.outputFolder());
            FolderMosaicHelper.GridLayout full = FolderMosaicHelper.detectLayout(split.outputFolder(), images, 2, 2);
            assertEq(4, full.cols(), "split 4x3 cols");
            assertEq(3, full.rows(), "split 4x3 rows");
            assertEq(12, full.placedTiles(), "split 4x3 placed tiles");
            assertEq(0, full.skippedNonGrid(), "split 4x3 zero skipped");
            assertEq("r_c + layout.txt", full.sourceLabel(), "split 4x3 sourceLabel");
            assertTrue(full.fromRcNames(), "fromRcNames true");
            for (int r = 0; r < 3; r++) {
                for (int c = 0; c < 4; c++) {
                    String expectedName = ImageSplitter.formatTileFileName(r + 1, c + 1, 3, 4);
                    assertEq(expectedName, full.cells()[r][c].getFileName().toString(), "cell " + r + "," + c);
                }
            }

            // Delete r3_c4.png and add stray source_photo.png -> still 4x3, 11 placed, 1 skipped
            Files.deleteIfExists(split.outputFolder().resolve(ImageSplitter.formatTileFileName(3, 4, 3, 4)));
            Files.write(split.outputFolder().resolve("source_photo.png"), new byte[]{1, 2, 3});
            List<Path> withGap = ImageFileHelper.listImagesInFolder(split.outputFolder());
            FolderMosaicHelper.GridLayout gapped = FolderMosaicHelper.detectLayout(split.outputFolder(), withGap, 2, 2);
            assertEq(4, gapped.cols(), "gapped cols preserved by layout.txt");
            assertEq(3, gapped.rows(), "gapped rows preserved by layout.txt");
            assertEq(11, gapped.placedTiles(), "gapped placed tiles");
            assertEq(1, gapped.skippedNonGrid(), "stray non-grid photo skipped");
            assertEq(null, gapped.cells()[2][3], "deleted tile slot stays null");

            // 3) 0-based r0_c0..r1_c2 -> normalized to 3x2 with 6 placed
            Path zeroDir = tmpDir.resolve("zero_based");
            Files.createDirectories(zeroDir);
            List<Path> zeroFiles = new ArrayList<>();
            for (int r = 0; r < 2; r++) {
                for (int c = 0; c < 3; c++) {
                    zeroFiles.add(zeroDir.resolve("r" + r + "_c" + c + ".png"));
                }
            }
            FolderMosaicHelper.GridLayout zeroLayout = FolderMosaicHelper.detectLayout(zeroDir, zeroFiles, 1, 1);
            assertEq(3, zeroLayout.cols(), "0-based cols");
            assertEq(2, zeroLayout.rows(), "0-based rows");
            assertEq(6, zeroLayout.placedTiles(), "0-based placed");
            assertEq("r0_c0.png", zeroLayout.cells()[0][0].getFileName().toString(), "0-based top-left");
            assertEq("r1_c2.png", zeroLayout.cells()[1][2].getFileName().toString(), "0-based bottom-right");

            // 4) Folder-name fallback (banner_3x2 with 6 plain files)
            Path bannerDir = tmpDir.resolve("banner_3x2");
            List<Path> plain6 = new ArrayList<>();
            for (int i = 1; i <= 6; i++) {
                plain6.add(bannerDir.resolve("img_" + i + ".png"));
            }
            FolderMosaicHelper.GridLayout bannerLayout = FolderMosaicHelper.detectLayout(bannerDir, plain6, 2, 2);
            assertEq(3, bannerLayout.cols(), "folder-name cols");
            assertEq(2, bannerLayout.rows(), "folder-name rows");
            assertEq("folder name", bannerLayout.sourceLabel(), "folder-name label");

            // 5) Splitter fallback (4x2 == 8 plain files)
            Path plainDir = tmpDir.resolve("misc");
            List<Path> plain8 = new ArrayList<>();
            for (int i = 1; i <= 8; i++) {
                plain8.add(plainDir.resolve("pic_" + i + ".png"));
            }
            FolderMosaicHelper.GridLayout splitFallback = FolderMosaicHelper.detectLayout(plainDir, plain8, 4, 2);
            assertEq(4, splitFallback.cols(), "splitter fallback cols");
            assertEq(2, splitFallback.rows(), "splitter fallback rows");
            assertEq("splitter grid", splitFallback.sourceLabel(), "splitter fallback label");

            // 6) Auto-square fallback (5 plain files -> 3x2)
            List<Path> plain5 = plain8.subList(0, 5);
            FolderMosaicHelper.GridLayout autoSq = FolderMosaicHelper.detectLayout(plainDir, plain5, 9, 9);
            assertEq(3, autoSq.cols(), "auto-square cols");
            assertEq(2, autoSq.rows(), "auto-square rows");
            assertEq("auto grid", autoSq.sourceLabel(), "auto-square label");

            // 7) Manual override
            FolderMosaicHelper.GridLayout manual = FolderMosaicHelper.buildManualLayout(plain5, 5, 1);
            assertEq(5, manual.cols(), "manual cols");
            assertEq(1, manual.rows(), "manual rows");
            assertEq(5, manual.placedTiles(), "manual placed");
            assertEq("manual", manual.sourceLabel(), "manual label");
            assertTrue(!manual.fromRcNames(), "manual fromRcNames false");

            // 8) Composite sizing caps
            FolderMosaicHelper.CompositeSize sz8 = FolderMosaicHelper.computeCompositeSize(8, 8, 128, 2048);
            assertEq(new FolderMosaicHelper.CompositeSize(128, 1024, 1024), sz8, "8x8 at 128px");
            FolderMosaicHelper.CompositeSize sz16x9 = FolderMosaicHelper.computeCompositeSize(16, 9, 128, 2048);
            assertEq(new FolderMosaicHelper.CompositeSize(128, 2048, 1152), sz16x9, "16x9 at 128px");
            FolderMosaicHelper.CompositeSize sz100 = FolderMosaicHelper.computeCompositeSize(100, 100, 128, 2048);
            assertEq(new FolderMosaicHelper.CompositeSize(20, 2000, 2000), sz100, "100x100 clamped to 20px");
        } catch (IOException e) {
            throw new AssertionError("IO error in testFolderMosaicHelper", e);
        } finally {
            if (tmpDir != null) {
                try (var stream = Files.walk(tmpDir)) {
                    stream.sorted(Comparator.reverseOrder()).forEach(p -> {
                        try {
                            Files.deleteIfExists(p);
                        } catch (IOException ignored) {
                        }
                    });
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static void applySimulatedOp(byte[] canvas, int res, TurboStrokePlanner.StrokeOp op) {
        boolean isPaintClick = op.kind == TurboStrokePlanner.StrokeOp.Kind.RIGHT_CLICK_START
                || op.kind == TurboStrokePlanner.StrokeOp.Kind.RIGHT_CLICK_FLOW
                || (op.kind == TurboStrokePlanner.StrokeOp.Kind.LEFT_CLICK && !op.isBreaker);
        if (!isPaintClick) {
            return;
        }
        if (op.coveredCoords != null && op.coveredCoords.length > 0) {
            for (int packed : op.coveredCoords) {
                int x = TurboStrokePlanner.unpackX(packed);
                int y = TurboStrokePlanner.unpackY(packed);
                canvas[TurboStrokePlanner.mapIndex(x, y, res)] = op.expectedByte;
            }
        } else {
            canvas[TurboStrokePlanner.mapIndex(op.x, op.y, res)] = op.expectedByte;
        }
    }

    private static ContainerTransferPlanner.SlotSnapshot slot(
            int idx, String itemId, int count, boolean isPlayer, boolean isBlank, boolean isFinished, int mapId
    ) {
        return new ContainerTransferPlanner.SlotSnapshot(idx, itemId, count, isPlayer, isBlank, isFinished, mapId);
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("Assertion failed: " + msg);
        }
    }

    private static void assertEq(Object expected, Object actual, String msg) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(msg + " — expected: " + expected + ", actual: " + actual);
        }
    }
}
