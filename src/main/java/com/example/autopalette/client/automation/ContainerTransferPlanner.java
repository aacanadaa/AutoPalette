package com.example.autopalette.client.automation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure, unit-testable container transfer planner supporting:
 * <ul>
 *     <li>Infinite Paint (exact 1-item withdrawal via 3-click {@code SPLIT_ONE} or {@code QUICK_MOVE})</li>
 *     <li>Finite Paint (multi-stack withdrawal)</li>
 *     <li>Safe unneeded-dye offloading (never touches personal non-palette items, tools, canvases, or artworks)</li>
 *     <li>Output container deposit for newly created finished {@code FILLED_MAP} artworks</li>
 * </ul>
 */
public final class ContainerTransferPlanner {
    private static final Set<String> PROTECTED_TOOLS = Set.of(
            "minecraft:coal",
            "minecraft:feather",
            "minecraft:bucket"
    );

    public record SlotSnapshot(
            int menuSlotIndex,
            String itemId,
            int count,
            boolean isPlayerSlot,
            boolean isBlankCanvas,
            boolean isFinishedArtwork,
            int mapId
    ) {
        public boolean isEmpty() {
            return this.count <= 0 || this.itemId == null || this.itemId.isEmpty() || "minecraft:air".equals(this.itemId);
        }
    }

    public record TransferStep(Kind kind, int menuSlot, int secondarySlot, int button) {
        public enum Kind {
            QUICK_MOVE,
            SPLIT_ONE,
            DEPOSIT_QUICK_MOVE
        }

        public static TransferStep quickMove(int containerSlot) {
            return new TransferStep(Kind.QUICK_MOVE, containerSlot, -1, 0);
        }

        public static TransferStep splitOne(int containerSlot, int emptyPlayerSlot) {
            return new TransferStep(Kind.SPLIT_ONE, containerSlot, emptyPlayerSlot, 0);
        }

        public static TransferStep depositQuickMove(int playerSlot) {
            return new TransferStep(Kind.DEPOSIT_QUICK_MOVE, playerSlot, -1, 0);
        }
    }

    private ContainerTransferPlanner() {
    }

    public static Map<String, Integer> computeRequiredItems(
            Map<String, Integer> pixelCounts,
            boolean infinitePaint,
            boolean includeBucketIfAvailable
    ) {
        Map<String, Integer> req = new LinkedHashMap<>();
        if (pixelCounts != null) {
            for (Map.Entry<String, Integer> e : pixelCounts.entrySet()) {
                String id = e.getKey();
                int count = e.getValue() == null ? 0 : e.getValue();
                if (id == null || id.isEmpty() || count <= 0) {
                    continue;
                }
                req.put(id, infinitePaint ? 1 : count);
            }
        }
        if (includeBucketIfAvailable) {
            req.putIfAbsent("minecraft:bucket", 1);
        }
        return req;
    }

    public static Map<String, Integer> computeDeficits(
            Map<String, Integer> required,
            Map<String, Integer> currentInventoryCounts
    ) {
        List<Map.Entry<String, Integer>> entries = new ArrayList<>();
        if (required != null) {
            for (Map.Entry<String, Integer> e : required.entrySet()) {
                String id = e.getKey();
                int need = e.getValue() == null ? 0 : e.getValue();
                if (id == null || id.isEmpty() || need <= 0) {
                    continue;
                }
                int have = (currentInventoryCounts == null) ? 0 : currentInventoryCounts.getOrDefault(id, 0);
                int deficit = need - have;
                if (deficit > 0) {
                    entries.add(Map.entry(id, deficit));
                }
            }
        }
        entries.sort(Comparator.<Map.Entry<String, Integer>>comparingInt(Map.Entry::getValue).reversed()
                .thenComparing(Map.Entry::getKey));
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : entries) {
            out.put(e.getKey(), e.getValue());
        }
        return out;
    }

    public static List<TransferStep> planSupplyTransfer(
            List<SlotSnapshot> menuSlots,
            Map<String, Integer> requiredForPainting,
            Set<String> allPaletteItemIds,
            boolean infinitePaint,
            boolean needBlankCanvas,
            Set<String> preferredDepositItems
    ) {
        return planSupplyTransfer(menuSlots, requiredForPainting, allPaletteItemIds, infinitePaint, needBlankCanvas, preferredDepositItems, 0);
    }

    public static List<TransferStep> planSupplyTransfer(
            List<SlotSnapshot> menuSlots,
            Map<String, Integer> requiredForPainting,
            Set<String> allPaletteItemIds,
            boolean infinitePaint,
            boolean needBlankCanvas,
            Set<String> preferredDepositItems,
            int reserveEmptyPlayerSlots
    ) {
        List<TransferStep> steps = new ArrayList<>();
        if (menuSlots == null || menuSlots.isEmpty()) {
            return steps;
        }
        int reserve = Math.max(0, reserveEmptyPlayerSlots);
        Map<String, Integer> required = requiredForPainting == null ? Map.of() : requiredForPainting;
        Set<String> paletteIds = allPaletteItemIds == null ? Set.of() : allPaletteItemIds;
        Set<String> preferredDeposit = preferredDepositItems == null ? Set.of() : preferredDepositItems;

        List<SlotSnapshot> containerSlots = new ArrayList<>();
        List<SlotSnapshot> playerSlots = new ArrayList<>();
        Deque<Integer> emptyPlayerSlots = new ArrayDeque<>();
        int emptyContainerSlots = 0;

        Map<String, Integer> playerCounts = new HashMap<>();
        Map<String, Integer> partialPlayerSpace = new HashMap<>();
        Set<String> containerItemIds = new HashSet<>();
        Map<String, Integer> partialContainerSpace = new HashMap<>();
        boolean containerHasCanvas = false;

        for (SlotSnapshot s : menuSlots) {
            if (s.isPlayerSlot()) {
                playerSlots.add(s);
                if (s.isEmpty()) {
                    emptyPlayerSlots.addLast(s.menuSlotIndex());
                } else {
                    playerCounts.merge(s.itemId(), s.count(), Integer::sum);
                    if (s.count() < 64) {
                        partialPlayerSpace.merge(s.itemId(), 64 - s.count(), Integer::sum);
                    }
                }
            } else {
                containerSlots.add(s);
                if (s.isEmpty()) {
                    emptyContainerSlots++;
                } else {
                    containerItemIds.add(s.itemId());
                    if (s.count() < 64) {
                        partialContainerSpace.merge(s.itemId(), 64 - s.count(), Integer::sum);
                    }
                    if (s.isBlankCanvas()) {
                        containerHasCanvas = true;
                    }
                }
            }
        }

        Map<String, Integer> deficits = computeDeficits(required, playerCounts);

        // Estimate how many empty player slots are needed to pull matching deficits from THIS container
        int slotsNeededForWithdraw = reserve;
        if (needBlankCanvas && containerHasCanvas) {
            slotsNeededForWithdraw++;
        }
        for (Map.Entry<String, Integer> e : deficits.entrySet()) {
            String id = e.getKey();
            if (!containerItemIds.contains(id)) {
                continue;
            }
            if (infinitePaint || e.getValue() == 1) {
                slotsNeededForWithdraw++;
            } else {
                int availInContainer = 0;
                for (SlotSnapshot cs : containerSlots) {
                    if (!cs.isEmpty() && id.equals(cs.itemId())) {
                        availInContainer += cs.count();
                    }
                }
                int pullAmt = Math.min(e.getValue(), availInContainer);
                int stackable = partialPlayerSpace.getOrDefault(id, 0);
                int overflow = Math.max(0, pullAmt - stackable);
                slotsNeededForWithdraw += (overflow + 63) / 64;
            }
        }

        // Phase A: safely deposit unneeded palette dyes (never touches personal items, tools, canvases, maps, or needed dyes)
        for (SlotSnapshot ps : playerSlots) {
            if (ps.isEmpty()) continue;
            if (ps.isBlankCanvas() || ps.isFinishedArtwork()) continue;
            String id = ps.itemId();
            if (!paletteIds.contains(id)) continue;
            if (PROTECTED_TOOLS.contains(id)) continue;
            if (required.containsKey(id)) continue;

            boolean matchesThisContainer = containerItemIds.contains(id) || preferredDeposit.contains(id);
            boolean needSpace = emptyPlayerSlots.size() < slotsNeededForWithdraw;
            if (!matchesThisContainer && !needSpace) {
                continue;
            }

            int stackableInBox = partialContainerSpace.getOrDefault(id, 0);
            if (stackableInBox >= ps.count()) {
                steps.add(TransferStep.depositQuickMove(ps.menuSlotIndex()));
                partialContainerSpace.put(id, stackableInBox - ps.count());
                emptyPlayerSlots.addLast(ps.menuSlotIndex());
            } else if (emptyContainerSlots > 0) {
                int overflow = ps.count() - stackableInBox;
                int slotsUsed = (overflow + 63) / 64;
                if (slotsUsed <= emptyContainerSlots) {
                    steps.add(TransferStep.depositQuickMove(ps.menuSlotIndex()));
                    partialContainerSpace.put(id, Math.max(0, slotsUsed * 64 - overflow));
                    emptyContainerSlots -= slotsUsed;
                    emptyPlayerSlots.addLast(ps.menuSlotIndex());
                }
            }
        }

        // Keep reserve slots open whenever enough free slots exist; if only <= reserve exist,
        // still allow pulling 1 item so the player can paint and offload before /artmap save.
        int minEmptyToKeep = (reserve > 0 && emptyPlayerSlots.size() > reserve) ? reserve : 0;

        // Phase B: withdraw blank canvas (1 piece) if needed
        if (needBlankCanvas) {
            for (SlotSnapshot cs : containerSlots) {
                if (cs.isEmpty() || !cs.isBlankCanvas()) continue;
                if (emptyPlayerSlots.size() <= minEmptyToKeep) break;
                if (cs.count() == 1) {
                    emptyPlayerSlots.pollFirst();
                    steps.add(TransferStep.quickMove(cs.menuSlotIndex()));
                } else {
                    int dst = emptyPlayerSlots.pollFirst();
                    steps.add(TransferStep.splitOne(cs.menuSlotIndex(), dst));
                }
                break;
            }
        }

        // Phase B: withdraw needed painting materials (prioritize tools first, then largest deficits)
        List<Map.Entry<String, Integer>> orderedDeficits = new ArrayList<>(deficits.entrySet());
        orderedDeficits.sort((a, b) -> {
            boolean ta = PROTECTED_TOOLS.contains(a.getKey());
            boolean tb = PROTECTED_TOOLS.contains(b.getKey());
            if (ta != tb) return ta ? -1 : 1;
            int cmp = Integer.compare(b.getValue(), a.getValue());
            return cmp != 0 ? cmp : a.getKey().compareTo(b.getKey());
        });

        for (Map.Entry<String, Integer> e : orderedDeficits) {
            String itemId = e.getKey();
            int stillNeeded = e.getValue();
            if (stillNeeded <= 0) continue;

            for (SlotSnapshot cs : containerSlots) {
                if (stillNeeded <= 0) break;
                if (cs.isEmpty() || !itemId.equals(cs.itemId())) continue;

                if (infinitePaint || stillNeeded == 1) {
                    if (emptyPlayerSlots.size() <= minEmptyToKeep) {
                        break;
                    }
                    if (cs.count() == 1) {
                        emptyPlayerSlots.pollFirst();
                        steps.add(TransferStep.quickMove(cs.menuSlotIndex()));
                    } else {
                        int dst = emptyPlayerSlots.pollFirst();
                        steps.add(TransferStep.splitOne(cs.menuSlotIndex(), dst));
                    }
                    stillNeeded = 0;
                    break;
                } else {
                    int stackable = partialPlayerSpace.getOrDefault(itemId, 0);
                    int moved = cs.count();
                    int overflow = Math.max(0, moved - stackable);
                    int newSlots = (overflow + 63) / 64;
                    if (newSlots > 0 && emptyPlayerSlots.size() - newSlots < minEmptyToKeep) {
                        continue;
                    }
                    steps.add(TransferStep.quickMove(cs.menuSlotIndex()));
                    stillNeeded -= moved;
                    if (moved <= stackable) {
                        partialPlayerSpace.put(itemId, stackable - moved);
                    } else {
                        partialPlayerSpace.put(itemId, 0);
                        for (int k = 0; k < newSlots && !emptyPlayerSlots.isEmpty(); k++) {
                            emptyPlayerSlots.pollFirst();
                        }
                        if (newSlots * 64 > overflow) {
                            partialPlayerSpace.put(itemId, newSlots * 64 - overflow);
                        }
                    }
                }
            }
        }

        return steps;
    }

    /**
     * Plans minimal deposits to free up to {@code slotsToFree} empty main-inventory slots
     * (for example before {@code /artmap save}). Never touches personal non-palette items,
     * blank canvases, or finished artworks.
     */
    public static List<TransferStep> planFreeSlotDeposit(
            List<SlotSnapshot> menuSlots,
            Set<String> allPaletteItemIds,
            int slotsToFree
    ) {
        List<TransferStep> steps = new ArrayList<>();
        if (menuSlots == null || menuSlots.isEmpty() || slotsToFree <= 0) {
            return steps;
        }
        Set<String> paletteIds = allPaletteItemIds == null ? Set.of() : allPaletteItemIds;

        int currentEmpty = 0;
        int emptyContainerSlots = 0;
        Set<String> containerItemIds = new HashSet<>();
        Map<String, Integer> partialContainerSpace = new HashMap<>();
        List<SlotSnapshot> playerSlots = new ArrayList<>();

        for (SlotSnapshot s : menuSlots) {
            if (s.isPlayerSlot()) {
                playerSlots.add(s);
                if (s.isEmpty()) {
                    currentEmpty++;
                }
            } else {
                if (s.isEmpty()) {
                    emptyContainerSlots++;
                } else {
                    containerItemIds.add(s.itemId());
                    if (s.count() < 64) {
                        partialContainerSpace.merge(s.itemId(), 64 - s.count(), Integer::sum);
                    }
                }
            }
        }

        int needed = slotsToFree - currentEmpty;
        if (needed <= 0) {
            return steps;
        }

        Set<Integer> usedPlayerSlots = new HashSet<>();
        int[] boxState = {emptyContainerSlots};

        // Pass 1: palette dyes already present in this container
        for (SlotSnapshot ps : playerSlots) {
            if (needed <= 0) break;
            if (!isDepositableForRoom(ps, paletteIds, false)) continue;
            if (!containerItemIds.contains(ps.itemId())) continue;
            if (tryDepositOneStack(ps, partialContainerSpace, boxState, steps, usedPlayerSlots)) {
                needed--;
            }
        }

        // Pass 2: any other palette dye
        for (SlotSnapshot ps : playerSlots) {
            if (needed <= 0) break;
            if (usedPlayerSlots.contains(ps.menuSlotIndex())) continue;
            if (!isDepositableForRoom(ps, paletteIds, false)) continue;
            if (tryDepositOneStack(ps, partialContainerSpace, boxState, steps, usedPlayerSlots)) {
                needed--;
            }
        }

        // Pass 3 (last resort): protected shading/bucket tools
        for (SlotSnapshot ps : playerSlots) {
            if (needed <= 0) break;
            if (usedPlayerSlots.contains(ps.menuSlotIndex())) continue;
            if (!isDepositableForRoom(ps, paletteIds, true)) continue;
            if (tryDepositOneStack(ps, partialContainerSpace, boxState, steps, usedPlayerSlots)) {
                needed--;
            }
        }

        return steps;
    }

    private static boolean isDepositableForRoom(SlotSnapshot ps, Set<String> paletteIds, boolean allowProtectedTools) {
        if (ps.isEmpty() || ps.isBlankCanvas() || ps.isFinishedArtwork()) {
            return false;
        }
        String id = ps.itemId();
        boolean isTool = PROTECTED_TOOLS.contains(id);
        if (allowProtectedTools) {
            return isTool;
        }
        return paletteIds.contains(id) && !isTool;
    }

    private static boolean tryDepositOneStack(
            SlotSnapshot ps,
            Map<String, Integer> partialContainerSpace,
            int[] boxState,
            List<TransferStep> steps,
            Set<Integer> usedPlayerSlots
    ) {
        String id = ps.itemId();
        int stackableInBox = partialContainerSpace.getOrDefault(id, 0);
        if (stackableInBox >= ps.count()) {
            steps.add(TransferStep.depositQuickMove(ps.menuSlotIndex()));
            partialContainerSpace.put(id, stackableInBox - ps.count());
            usedPlayerSlots.add(ps.menuSlotIndex());
            return true;
        }
        if (boxState[0] > 0) {
            int overflow = ps.count() - stackableInBox;
            int slotsUsed = (overflow + 63) / 64;
            if (slotsUsed <= boxState[0]) {
                steps.add(TransferStep.depositQuickMove(ps.menuSlotIndex()));
                partialContainerSpace.put(id, Math.max(0, slotsUsed * 64 - overflow));
                boxState[0] -= slotsUsed;
                usedPlayerSlots.add(ps.menuSlotIndex());
                return true;
            }
        }
        return false;
    }

    public static List<TransferStep> planOutputDeposit(
            List<SlotSnapshot> menuSlots,
            Set<Integer> preExistingMapIds
    ) {
        List<TransferStep> steps = new ArrayList<>();
        if (menuSlots == null || menuSlots.isEmpty()) {
            return steps;
        }
        Set<Integer> preExisting = preExistingMapIds == null ? Set.of() : preExistingMapIds;
        int emptyContainerSlots = 0;
        for (SlotSnapshot s : menuSlots) {
            if (!s.isPlayerSlot() && s.isEmpty()) {
                emptyContainerSlots++;
            }
        }
        if (emptyContainerSlots <= 0) {
            return steps;
        }
        for (SlotSnapshot s : menuSlots) {
            if (emptyContainerSlots <= 0) break;
            if (!s.isPlayerSlot() || s.isEmpty() || s.isBlankCanvas()) continue;
            boolean isNewFinishedMap = s.isFinishedArtwork()
                    || ("minecraft:filled_map".equals(s.itemId()) && s.mapId() >= 0 && !preExisting.contains(s.mapId()));
            if (isNewFinishedMap && !preExisting.contains(s.mapId())) {
                steps.add(TransferStep.depositQuickMove(s.menuSlotIndex()));
                emptyContainerSlots--;
            }
        }
        return steps;
    }

    public static boolean hasAnyPaintableWork(
            Map<String, Integer> remainingBaseCounts,
            Set<String> inventoryItemIds
    ) {
        if (remainingBaseCounts == null || inventoryItemIds == null) {
            return false;
        }
        for (Map.Entry<String, Integer> e : remainingBaseCounts.entrySet()) {
            if (e.getValue() != null && e.getValue() > 0 && inventoryItemIds.contains(e.getKey())) {
                return true;
            }
        }
        return false;
    }
}
