package com.example.autopalette.client.automation;

import com.example.autopalette.client.painter.TurboStrokePlanner;
import com.example.autopalette.client.palette.ArtMapPalette;
import com.example.autopalette.client.util.ImageFileHelper;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Standalone unit test suite for AutoPalette Turbo v2.0.4 automation logic:
 * ArtTitleFormatter, natural sorting, ContainerTransferPlanner, and partial-inventory
 * multi-trip TurboStrokePlanner convergence.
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

        System.out.println("\nALL " + passed + "/6 AUTOMATION LOGIC TESTS PASSED!");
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
