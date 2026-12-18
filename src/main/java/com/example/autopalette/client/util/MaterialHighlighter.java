/* Port changes for Minecraft 26.2: Copyright (c) 2026 NeonDev.
   MIT terms: LICENSE-NeonDev-MIT; original work: Apache 2.0. */
package com.example.autopalette.client.util;

import com.example.autopalette.client.config.AutoPaletteConfig;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

public class MaterialHighlighter {
    private static boolean active = false;
    private static String focusItemId = "";
    private static final Set<String> neededItemIds = new HashSet<>();

    public static boolean isActive() {
        return active;
    }

    public static boolean isFocusMode() {
        return active && focusItemId != null && !focusItemId.isEmpty();
    }

    public static String getFocusItemId() {
        return focusItemId == null ? "" : focusItemId;
    }

    public static void setActive(boolean isActive) {
        active = isActive;
        if (!isActive) {
            focusItemId = "";
        }
        persist();
    }

    public static void setFocusItem(String itemId) {
        if (itemId == null || itemId.isEmpty()) {
            focusItemId = "";
        } else if (active && itemId.equals(focusItemId)) {
            // Clicking the already focused item returns to highlighting off
            focusItemId = "";
            active = false;
        } else {
            focusItemId = itemId;
            active = true;
        }
        persist();
    }

    public static void clearFocus() {
        focusItemId = "";
        persist();
    }

    public static void clear() {
        neededItemIds.clear();
        focusItemId = "";
        persist();
    }

    public static void replaceNeededItems(Collection<String> itemIds) {
        neededItemIds.clear();
        for (String id : itemIds) {
            addItemInternal(id);
        }
        if (focusItemId != null && !focusItemId.isEmpty() && !isNeeded(focusItemId)) {
            focusItemId = "";
        }
        persist();
    }

    public static void addNeededItem(String itemId) {
        addItemInternal(itemId);
        persist();
    }

    private static void addItemInternal(String itemId) {
        if (itemId == null || itemId.isEmpty()) return;
        neededItemIds.add(itemId);
        if (itemId.equals("minecraft:white_dye")) {
            neededItemIds.add("minecraft:bone_meal");
        } else if (itemId.equals("minecraft:bone_meal")) {
            neededItemIds.add("minecraft:white_dye");
        } else if (itemId.equals("minecraft:coal")) {
            neededItemIds.add("minecraft:charcoal");
        } else if (itemId.equals("minecraft:charcoal")) {
            neededItemIds.add("minecraft:coal");
        }
    }

    public static boolean matchesItem(String candidateId, String targetId) {
        if (candidateId == null || targetId == null || targetId.isEmpty()) return false;
        if (candidateId.equals(targetId)) return true;
        if ((targetId.equals("minecraft:white_dye") && candidateId.equals("minecraft:bone_meal"))
                || (targetId.equals("minecraft:bone_meal") && candidateId.equals("minecraft:white_dye"))) {
            return true;
        }
        return (targetId.equals("minecraft:coal") && candidateId.equals("minecraft:charcoal"))
                || (targetId.equals("minecraft:charcoal") && candidateId.equals("minecraft:coal"));
    }

    public static boolean isNeeded(String itemId) {
        if (itemId == null || itemId.isEmpty()) return false;
        return neededItemIds.contains(itemId);
    }

    public static boolean shouldHighlight(String itemId) {
        if (!active || itemId == null || itemId.isEmpty()) return false;
        if (focusItemId != null && !focusItemId.isEmpty()) {
            return matchesItem(itemId, focusItemId);
        }
        return neededItemIds.contains(itemId);
    }

    public static boolean isFocusedItem(String itemId) {
        return isFocusMode() && matchesItem(itemId, focusItemId);
    }

    public static void loadFromConfig() {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        active = cfg.highlightActive;
        focusItemId = cfg.highlightFocusItemId == null ? "" : cfg.highlightFocusItemId;
        neededItemIds.clear();
        if (cfg.cachedNeededItemIds != null) {
            for (String id : cfg.cachedNeededItemIds) {
                addItemInternal(id);
            }
        }
    }

    private static void persist() {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        cfg.highlightActive = active;
        cfg.highlightFocusItemId = focusItemId == null ? "" : focusItemId;
        cfg.cachedNeededItemIds = new HashSet<>(neededItemIds);
        cfg.save();
    }
}
