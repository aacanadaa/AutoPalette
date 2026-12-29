package com.example.autopalette.client.util;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java helper for inferring mural grid rows/columns from a folder of image tiles
 * (matching {@link ImageSplitter}'s {@code r<row>_c<col>} filenames and {@code layout.txt},
 * with folder-name, splitter-setting, and auto-square fallbacks) and computing safe
 * composite texture sizes.
 */
public final class FolderMosaicHelper {
    private static final Pattern RC_PATTERN = Pattern.compile(
            "(?i)(?:^|[^a-z0-9])r(?:ow)?[_-]?0*(\\d+)[_-]c(?:ol)?[_-]?0*(\\d+)(?:$|[^a-z0-9])"
    );
    private static final Pattern LAYOUT_GRID_PATTERN = Pattern.compile(
            "(?i)Grid:\\s*(\\d+)\\s*wide\\s*x\\s*(\\d+)\\s*tall"
    );
    private static final Pattern FOLDER_GRID_PATTERN = Pattern.compile(
            "(?i)(?:^|[^0-9])(\\d{1,3})x(\\d{1,3})(?:$|[^0-9])"
    );

    public record GridCoord(int row, int col) {
    }

    public record GridLayout(
            int cols,
            int rows,
            Path[][] cells,
            int placedTiles,
            int totalImages,
            int skippedNonGrid,
            String sourceLabel,
            boolean fromRcNames
    ) {
    }

    public record CompositeSize(int cellPx, int texWidth, int texHeight) {
    }

    private FolderMosaicHelper() {
    }

    /**
     * Extracts row/column coordinates from a tile filename such as {@code r1_c2.png},
     * {@code r01_c12.png}, {@code r001_c100.png}, {@code mural_r2_c3.jpg}, or {@code row3_col4.png}.
     * Returns {@code null} when the filename does not contain a valid grid coordinate within
     * {@code 0..ImageSplitter.MAX_GRID_DIM}.
     */
    public static GridCoord parseRowCol(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return null;
        }
        String stem = fileName;
        int dot = stem.lastIndexOf('.');
        if (dot > 0) {
            stem = stem.substring(0, dot);
        }
        Matcher m = RC_PATTERN.matcher(stem);
        if (!m.find()) {
            return null;
        }
        try {
            int row = Integer.parseInt(m.group(1));
            int col = Integer.parseInt(m.group(2));
            if (row < 0 || col < 0 || row > ImageSplitter.MAX_GRID_DIM || col > ImageSplitter.MAX_GRID_DIM) {
                return null;
            }
            return new GridCoord(row, col);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /**
     * Parses {@code Grid: <cols> wide x <rows> tall} from {@code layout.txt} inside {@code folder}.
     * Returns {@code new int[]{cols, rows}} or {@code null} if missing/invalid.
     */
    public static int[] parseLayoutTxt(Path folder) {
        if (folder == null) {
            return null;
        }
        Path layoutFile = folder.resolve("layout.txt");
        if (!Files.isRegularFile(layoutFile)) {
            return null;
        }
        try {
            String text = Files.readString(layoutFile, StandardCharsets.UTF_8);
            Matcher m = LAYOUT_GRID_PATTERN.matcher(text);
            if (!m.find()) {
                return null;
            }
            int cols = Integer.parseInt(m.group(1));
            int rows = Integer.parseInt(m.group(2));
            if (cols >= 1 && cols <= ImageSplitter.MAX_GRID_DIM
                    && rows >= 1 && rows <= ImageSplitter.MAX_GRID_DIM) {
                return new int[]{cols, rows};
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /**
     * Finds the last {@code <cols>x<rows>} token inside a folder name within
     * {@code 1..ImageSplitter.MAX_GRID_DIM}. Returns {@code new int[]{cols, rows}} or {@code null}.
     */
    public static int[] parseFolderNameGrid(String folderName) {
        if (folderName == null || folderName.isBlank()) {
            return null;
        }
        Matcher m = FOLDER_GRID_PATTERN.matcher(folderName);
        int[] lastValid = null;
        while (m.find()) {
            try {
                int cols = Integer.parseInt(m.group(1));
                int rows = Integer.parseInt(m.group(2));
                if (cols >= 1 && cols <= ImageSplitter.MAX_GRID_DIM
                        && rows >= 1 && rows <= ImageSplitter.MAX_GRID_DIM) {
                    lastValid = new int[]{cols, rows};
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return lastValid;
    }

    private record MatchedTile(Path path, int row, int col) {
    }

    /**
     * Infers the mural grid layout from {@code sortedImages} and optional {@code layout.txt},
     * folder name, and splitter fallback dimensions.
     */
    public static GridLayout detectLayout(
            Path folder,
            List<Path> sortedImages,
            int fallbackSplitterCols,
            int fallbackSplitterRows
    ) {
        if (sortedImages == null || sortedImages.isEmpty()) {
            return new GridLayout(1, 1, new Path[1][1], 0, 0, 0, "empty", false);
        }

        int total = sortedImages.size();
        int[] layoutDims = parseLayoutTxt(folder);

        List<MatchedTile> matched = new ArrayList<>();
        boolean anyZeroBased = false;
        int nonGridCount = 0;

        for (Path p : sortedImages) {
            if (p == null || p.getFileName() == null) {
                nonGridCount++;
                continue;
            }
            GridCoord coord = parseRowCol(p.getFileName().toString());
            if (coord == null) {
                nonGridCount++;
                continue;
            }
            if (coord.row() == 0 || coord.col() == 0) {
                anyZeroBased = true;
            }
            matched.add(new MatchedTile(p, coord.row(), coord.col()));
        }

        if (!matched.isEmpty()) {
            List<MatchedTile> normalized = new ArrayList<>(matched.size());
            int maxRow = 1;
            int maxCol = 1;
            for (MatchedTile mt : matched) {
                int r = anyZeroBased ? mt.row() + 1 : mt.row();
                int c = anyZeroBased ? mt.col() + 1 : mt.col();
                if (r < 1 || c < 1 || r > ImageSplitter.MAX_GRID_DIM || c > ImageSplitter.MAX_GRID_DIM) {
                    nonGridCount++;
                    continue;
                }
                normalized.add(new MatchedTile(mt.path(), r, c));
                if (r > maxRow) maxRow = r;
                if (c > maxCol) maxCol = c;
            }

            if (!normalized.isEmpty()) {
                int cols = Math.min(ImageSplitter.MAX_GRID_DIM, Math.max(maxCol, layoutDims != null ? layoutDims[0] : 1));
                int rows = Math.min(ImageSplitter.MAX_GRID_DIM, Math.max(maxRow, layoutDims != null ? layoutDims[1] : 1));
                Path[][] cells = new Path[rows][cols];
                int placed = 0;
                for (MatchedTile mt : normalized) {
                    int rIdx = mt.row() - 1;
                    int cIdx = mt.col() - 1;
                    if (rIdx >= 0 && rIdx < rows && cIdx >= 0 && cIdx < cols && cells[rIdx][cIdx] == null) {
                        cells[rIdx][cIdx] = mt.path();
                        placed++;
                    }
                }
                String label = layoutDims != null ? "r_c + layout.txt" : "auto r_c";
                return new GridLayout(cols, rows, cells, placed, total, nonGridCount, label, true);
            }
        }

        int cols;
        int rows;
        String label;
        String folderName = (folder != null && folder.getFileName() != null) ? folder.getFileName().toString() : "";
        int[] nameDims = parseFolderNameGrid(folderName);

        if (layoutDims != null) {
            cols = layoutDims[0];
            int neededRows = (int) Math.ceil((double) total / cols);
            rows = Math.min(ImageSplitter.MAX_GRID_DIM, Math.max(layoutDims[1], neededRows));
            label = "layout.txt";
        } else if (nameDims != null
                && (long) nameDims[0] * nameDims[1] >= total
                && (long) nameDims[0] * nameDims[1] <= Math.max(total * 2L, total + 4L)) {
            cols = nameDims[0];
            rows = nameDims[1];
            label = "folder name";
        } else if (fallbackSplitterCols >= 1 && fallbackSplitterCols <= ImageSplitter.MAX_GRID_DIM
                && fallbackSplitterRows >= 1 && fallbackSplitterRows <= ImageSplitter.MAX_GRID_DIM
                && (long) fallbackSplitterCols * fallbackSplitterRows == total) {
            cols = fallbackSplitterCols;
            rows = fallbackSplitterRows;
            label = "splitter grid";
        } else {
            cols = Math.max(1, (int) Math.ceil(Math.sqrt(total)));
            rows = Math.max(1, (int) Math.ceil((double) total / cols));
            cols = Math.min(ImageSplitter.MAX_GRID_DIM, cols);
            rows = Math.min(ImageSplitter.MAX_GRID_DIM, rows);
            label = "auto grid";
        }

        return placeRowMajor(sortedImages, cols, rows, label);
    }

    /**
     * Arranges {@code sortedImages} sequentially in row-major order into a fixed {@code cols x rows} grid.
     */
    public static GridLayout buildManualLayout(List<Path> sortedImages, int cols, int rows) {
        int safeCols = Math.max(1, Math.min(ImageSplitter.MAX_GRID_DIM, cols));
        int safeRows = Math.max(1, Math.min(ImageSplitter.MAX_GRID_DIM, rows));
        if (sortedImages == null || sortedImages.isEmpty()) {
            return new GridLayout(safeCols, safeRows, new Path[safeRows][safeCols], 0, 0, 0, "manual", false);
        }
        return placeRowMajor(sortedImages, safeCols, safeRows, "manual");
    }

    private static GridLayout placeRowMajor(List<Path> sortedImages, int cols, int rows, String label) {
        Path[][] cells = new Path[rows][cols];
        int total = sortedImages.size();
        long capacity = (long) cols * rows;
        int limit = (int) Math.min(total, capacity);
        int placed = 0;
        for (int i = 0; i < limit; i++) {
            int r = i / cols;
            int c = i % cols;
            cells[r][c] = sortedImages.get(i);
            placed++;
        }
        return new GridLayout(cols, rows, cells, placed, total, 0, label, false);
    }

    /**
     * Computes a safe composite texture dimension within {@code maxTextureDim} on both axes
     * while preserving crisp tile resolution (minimum 2px per cell).
     */
    public static CompositeSize computeCompositeSize(int cols, int rows, int preferredCellPx, int maxTextureDim) {
        int c = Math.max(1, cols);
        int r = Math.max(1, rows);
        int cap = Math.max(64, maxTextureDim);
        int pref = Math.max(2, preferredCellPx);
        int cellPx = Math.max(2, Math.min(pref, Math.min(cap / c, cap / r)));
        return new CompositeSize(cellPx, c * cellPx, r * cellPx);
    }
}
