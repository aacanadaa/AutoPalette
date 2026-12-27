package com.example.autopalette.client.palette;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Pure, dependency-free palette material & shading filter logic shared by
 * {@link DitherEngine}, {@link com.example.autopalette.client.state.ArtMapCache},
 * and the Palette Filter GUI.
 */
public final class PaletteFilterHelper {
    public static final String MODE_ALL = "ALL";
    public static final String MODE_EXCLUDE = "EXCLUDE";
    public static final String MODE_ALLOW_ONLY = "ALLOW_ONLY";

    public static final Set<String> BASIC_DYE_IDS = Set.of(
            "minecraft:bone_meal",
            "minecraft:orange_dye",
            "minecraft:magenta_dye",
            "minecraft:light_blue_dye",
            "minecraft:yellow_dye",
            "minecraft:lime_dye",
            "minecraft:pink_dye",
            "minecraft:gray_dye",
            "minecraft:light_gray_dye",
            "minecraft:cyan_dye",
            "minecraft:purple_dye",
            "minecraft:lapis_lazuli",
            "minecraft:cocoa_beans",
            "minecraft:green_dye",
            "minecraft:red_dye",
            "minecraft:ink_sac"
    );

    private PaletteFilterHelper() {
    }

    public static String normalizeMode(String mode) {
        if (mode == null || mode.isBlank()) {
            return MODE_ALL;
        }
        String trimmed = mode.trim();
        if (MODE_EXCLUDE.equalsIgnoreCase(trimmed)) {
            return MODE_EXCLUDE;
        }
        if (MODE_ALLOW_ONLY.equalsIgnoreCase(trimmed)) {
            return MODE_ALLOW_ONLY;
        }
        return MODE_ALL;
    }

    public static String nextMode(String mode) {
        return switch (normalizeMode(mode)) {
            case MODE_ALL -> MODE_EXCLUDE;
            case MODE_EXCLUDE -> MODE_ALLOW_ONLY;
            default -> MODE_ALL;
        };
    }

    public static String modeDisplayName(String mode) {
        return switch (normalizeMode(mode)) {
            case MODE_EXCLUDE -> "Disable";
            case MODE_ALLOW_ONLY -> "Allowed Only";
            default -> "All";
        };
    }

    public static boolean isMaterialEnabled(
            String itemId,
            String mode,
            Set<String> disabledIds,
            Set<String> allowedIds
    ) {
        if (itemId == null || itemId.isBlank()) {
            return false;
        }
        String norm = normalizeMode(mode);
        if (MODE_EXCLUDE.equals(norm)) {
            return disabledIds == null || !disabledIds.contains(itemId);
        }
        if (MODE_ALLOW_ONLY.equals(norm)) {
            return allowedIds != null && allowedIds.contains(itemId);
        }
        return true;
    }

    public static boolean isEmptyAfterFilter(
            List<ArtMapPalette.PaletteEntry> allBaseEntries,
            String mode,
            Set<String> disabledIds,
            Set<String> allowedIds
    ) {
        if (allBaseEntries == null || allBaseEntries.isEmpty()) {
            return true;
        }
        for (ArtMapPalette.PaletteEntry entry : allBaseEntries) {
            if (entry != null && isMaterialEnabled(entry.itemId, mode, disabledIds, allowedIds)) {
                return false;
            }
        }
        return true;
    }

    public static Set<ArtMapPalette.PaletteEntry> filterBaseEntries(
            List<ArtMapPalette.PaletteEntry> allBaseEntries,
            String mode,
            Set<String> disabledIds,
            Set<String> allowedIds
    ) {
        Set<ArtMapPalette.PaletteEntry> result = new LinkedHashSet<>();
        if (allBaseEntries == null || allBaseEntries.isEmpty()) {
            return result;
        }
        for (ArtMapPalette.PaletteEntry entry : allBaseEntries) {
            if (entry != null && isMaterialEnabled(entry.itemId, mode, disabledIds, allowedIds)) {
                result.add(entry);
            }
        }
        if (result.isEmpty()) {
            result.addAll(allBaseEntries);
        }
        return result;
    }

    public static boolean isShadeAllowed(
            ArtMapPalette.ShadeLevel shade,
            boolean dyesOnly,
            boolean allowCoal,
            boolean allowFeather
    ) {
        if (shade == null) {
            return false;
        }
        return switch (shade) {
            case BASE -> true;
            case LIGHTENED -> !dyesOnly && allowFeather;
            case DARKENED_1, DARKENED_2 -> !dyesOnly && allowCoal;
        };
    }

    public static String shortBadge(
            String mode,
            Set<String> disabledIds,
            Set<String> allowedIds,
            boolean allowCoal,
            boolean allowFeather
    ) {
        String norm = normalizeMode(mode);
        if (MODE_EXCLUDE.equals(norm) && disabledIds != null && !disabledIds.isEmpty()) {
            return "§cDis:-" + disabledIds.size();
        }
        if (MODE_ALLOW_ONLY.equals(norm)) {
            return "§bAlw:" + (allowedIds == null ? 0 : allowedIds.size());
        }
        if (!allowCoal || !allowFeather) {
            return "§eShade";
        }
        return "Palette";
    }
}
