package com.example.autopalette.client.automation;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pure, dependency-free queue index, selection, and error formatting helpers for batch automation.
 */
public final class BatchQueueHelper {
    private BatchQueueHelper() {
    }

    public static int clampBatchStartIndex(int requested, int totalCount) {
        if (totalCount <= 0) {
            return 0;
        }
        return Math.max(0, Math.min(totalCount - 1, requested));
    }

    /**
     * Returns the exact disk filenames currently included in the batch (in natural folder order).
     * When {@code customSelectionActive} is false, returns the range starting at {@code batchStartIndex}.
     */
    public static Set<String> computeEffectiveSelectedNames(
            List<Path> sortedFolderImages,
            boolean customSelectionActive,
            Collection<String> selectedFileNames,
            int batchStartIndex
    ) {
        Set<String> result = new LinkedHashSet<>();
        if (sortedFolderImages == null || sortedFolderImages.isEmpty()) {
            return result;
        }
        if (customSelectionActive) {
            Set<String> wantedLower = new HashSet<>();
            if (selectedFileNames != null) {
                for (String name : selectedFileNames) {
                    if (name != null && !name.isBlank()) {
                        wantedLower.add(name.trim().toLowerCase(Locale.ROOT));
                    }
                }
            }
            for (Path p : sortedFolderImages) {
                if (p == null || p.getFileName() == null) continue;
                String fileName = p.getFileName().toString();
                if (wantedLower.contains(fileName.toLowerCase(Locale.ROOT))) {
                    result.add(fileName);
                }
            }
            return result;
        }
        int start = clampBatchStartIndex(batchStartIndex, sortedFolderImages.size());
        for (int i = start; i < sortedFolderImages.size(); i++) {
            Path p = sortedFolderImages.get(i);
            if (p != null && p.getFileName() != null) {
                result.add(p.getFileName().toString());
            }
        }
        return result;
    }

    /**
     * Returns the ordered list of paths to paint for the batch based on either custom selection or start index.
     */
    public static List<Path> resolveBatchQueue(
            List<Path> sortedFolderImages,
            boolean customSelectionActive,
            Collection<String> selectedFileNames,
            int batchStartIndex
    ) {
        List<Path> out = new ArrayList<>();
        if (sortedFolderImages == null || sortedFolderImages.isEmpty()) {
            return out;
        }
        if (customSelectionActive) {
            Set<String> wantedLower = new HashSet<>();
            if (selectedFileNames != null) {
                for (String name : selectedFileNames) {
                    if (name != null && !name.isBlank()) {
                        wantedLower.add(name.trim().toLowerCase(Locale.ROOT));
                    }
                }
            }
            for (Path p : sortedFolderImages) {
                if (p == null || p.getFileName() == null) continue;
                if (wantedLower.contains(p.getFileName().toString().toLowerCase(Locale.ROOT))) {
                    out.add(p);
                }
            }
            return out;
        }
        int start = clampBatchStartIndex(batchStartIndex, sortedFolderImages.size());
        for (int i = start; i < sortedFolderImages.size(); i++) {
            if (sortedFolderImages.get(i) != null) {
                out.add(sortedFolderImages.get(i));
            }
        }
        return out;
    }

    /**
     * Toggles {@code fileNameToToggle} against the current effective selection and returns
     * the resulting ordered list of disk filenames.
     */
    public static List<String> toggleFileSelection(
            List<Path> sortedFolderImages,
            boolean customSelectionActive,
            Collection<String> currentSelectedNames,
            int batchStartIndex,
            String fileNameToToggle
    ) {
        Set<String> effective = computeEffectiveSelectedNames(
                sortedFolderImages, customSelectionActive, currentSelectedNames, batchStartIndex
        );
        if (fileNameToToggle != null && !fileNameToToggle.isBlank()) {
            String targetLower = fileNameToToggle.trim().toLowerCase(Locale.ROOT);
            String existingMatch = null;
            for (String s : effective) {
                if (s.toLowerCase(Locale.ROOT).equals(targetLower)) {
                    existingMatch = s;
                    break;
                }
            }
            if (existingMatch != null) {
                effective.remove(existingMatch);
            } else {
                // Match exact casing from folder list when available
                String canonical = fileNameToToggle.trim();
                if (sortedFolderImages != null) {
                    for (Path p : sortedFolderImages) {
                        if (p != null && p.getFileName() != null) {
                            String n = p.getFileName().toString();
                            if (n.toLowerCase(Locale.ROOT).equals(targetLower)) {
                                canonical = n;
                                break;
                            }
                        }
                    }
                }
                effective.add(canonical);
            }
        }
        // Re-order according to sortedFolderImages
        List<String> ordered = new ArrayList<>();
        if (sortedFolderImages != null) {
            Set<String> lower = new HashSet<>();
            for (String s : effective) {
                lower.add(s.toLowerCase(Locale.ROOT));
            }
            for (Path p : sortedFolderImages) {
                if (p == null || p.getFileName() == null) continue;
                String n = p.getFileName().toString();
                if (lower.contains(n.toLowerCase(Locale.ROOT))) {
                    ordered.add(n);
                }
            }
        } else {
            ordered.addAll(effective);
        }
        return ordered;
    }

    public static String formatUnmatchedErrorEntry(
            int oneBasedIndex,
            String fileName,
            String title,
            int remainingPixels,
            Map<String, Integer> remainingMaterials
    ) {
        String safeFile = (fileName == null || fileName.isBlank()) ? "image" : fileName;
        String safeTitle = (title == null || title.isBlank()) ? "?" : title;
        String base = "#" + Math.max(1, oneBasedIndex) + " " + safeFile + " ('" + safeTitle + "'): "
                + remainingPixels + " unmatched px";
        String mats = formatTopMaterialIds(remainingMaterials, 3);
        return mats.isEmpty() ? base : base + " [" + mats + "]";
    }

    public static String formatTopMaterialIds(Map<String, Integer> materials, int limit) {
        if (materials == null || materials.isEmpty() || limit <= 0) {
            return "";
        }
        List<Map.Entry<String, Integer>> sorted = new ArrayList<>(materials.entrySet());
        sorted.sort((a, b) -> Integer.compare(
                b.getValue() == null ? 0 : b.getValue(),
                a.getValue() == null ? 0 : a.getValue()
        ));
        StringBuilder sb = new StringBuilder();
        int added = 0;
        for (Map.Entry<String, Integer> e : sorted) {
            if (added >= limit) break;
            String id = e.getKey();
            if (id == null || id.isBlank()) continue;
            if (id.startsWith("minecraft:")) {
                id = id.substring("minecraft:".length());
            }
            if (sb.length() > 0) sb.append(", ");
            sb.append(id);
            added++;
        }
        return sb.toString();
    }
}
