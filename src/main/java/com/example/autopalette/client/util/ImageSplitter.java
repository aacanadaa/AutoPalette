package com.example.autopalette.client.util;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import javax.imageio.ImageIO;

public final class ImageSplitter {
    public static final int MAX_GRID_DIM = 100;
    private static final long FULL_COMPOSE_PIXEL_LIMIT = 33_554_432L; // 32M px; stream tile-by-tile above this
    private static final long MAX_AUTO_TOTAL_PIXELS = 67_108_864L;    // 64M px cap for Full Original auto tile sizing

    public enum FitMode {
        FILL_CROP("Fill / Crop", "Fills all tiles; center-crops overflow"),
        FIT_PAD("Fit / Pad", "Keeps whole image; pads edges white"),
        STRETCH("Stretch", "Stretches to exact tile grid ratio");

        public final String label;
        public final String description;

        FitMode(String label, String description) {
            this.label = label;
            this.description = description;
        }

        public static FitMode byId(String id) {
            for (FitMode m : values()) {
                if (m.name().equalsIgnoreCase(id)) return m;
            }
            return FILL_CROP;
        }

        public FitMode next() {
            FitMode[] vals = values();
            return vals[(this.ordinal() + 1) % vals.length];
        }
    }

    public record SplitResult(Path outputFolder, List<Path> tiles, int tileWidth, int tileHeight) {
    }

    private ImageSplitter() {
    }

    /**
     * Scales an image using progressive multi-step downscaling + bicubic filtering
     * to prevent aliasing and pixelation on high-resolution photos.
     */
    private static BufferedImage scaleHighQuality(BufferedImage src, int targetW, int targetH) {
        int curW = src.getWidth();
        int curH = src.getHeight();
        BufferedImage current = src;

        // If already exact dimensions, return directly without resampling
        if (curW == targetW && curH == targetH) {
            return src;
        }

        // Progressively halve dimensions while more than 2x larger than target
        while (curW / 2 > targetW || curH / 2 > targetH) {
            int nextW = Math.max(targetW, curW / 2);
            int nextH = Math.max(targetH, curH / 2);
            BufferedImage step = new BufferedImage(nextW, nextH, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = step.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.drawImage(current, 0, 0, nextW, nextH, null);
            g.dispose();
            current = step;
            curW = nextW;
            curH = nextH;
        }

        BufferedImage result = new BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = result.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.drawImage(current, 0, 0, targetW, targetH, null);
        g.dispose();
        return result;
    }

    /**
     * Renders the source image onto a target canvas of exact pixel dimensions using
     * the chosen fit mode and smooth high-quality resampling.
     */
    public static BufferedImage composeToExactSize(BufferedImage src, int totalW, int totalH, FitMode fitMode) {
        int safeW = Math.max(1, totalW);
        int safeH = Math.max(1, totalH);
        BufferedImage canvas = new BufferedImage(safeW, safeH, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, safeW, safeH);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        if (fitMode == FitMode.STRETCH) {
            BufferedImage scaled = scaleHighQuality(src, safeW, safeH);
            g.drawImage(scaled, 0, 0, null);
        } else if (fitMode == FitMode.FIT_PAD) {
            double scale = Math.min((double) safeW / src.getWidth(), (double) safeH / src.getHeight());
            int drawW = Math.max(1, (int) Math.round(src.getWidth() * scale));
            int drawH = Math.max(1, (int) Math.round(src.getHeight() * scale));
            int drawX = (safeW - drawW) / 2;
            int drawY = (safeH - drawH) / 2;
            BufferedImage scaled = scaleHighQuality(src, drawW, drawH);
            g.drawImage(scaled, drawX, drawY, null);
        } else {
            // FILL_CROP: crop source region matching exact grid ratio FIRST, then scale cleanly
            BufferedImage cropped = cropForFill(src, safeW, safeH);
            BufferedImage scaled = scaleHighQuality(cropped, safeW, safeH);
            g.drawImage(scaled, 0, 0, null);
        }
        g.dispose();
        return canvas;
    }

    private static BufferedImage cropForFill(BufferedImage src, double targetW, double targetH) {
        double targetRatio = targetW / targetH;
        double srcRatio = (double) src.getWidth() / src.getHeight();
        int cropX = 0;
        int cropY = 0;
        int cropW = src.getWidth();
        int cropH = src.getHeight();
        if (srcRatio > targetRatio) {
            cropW = Math.max(1, (int) Math.round(src.getHeight() * targetRatio));
            cropX = (src.getWidth() - cropW) / 2;
        } else if (srcRatio < targetRatio) {
            cropH = Math.max(1, (int) Math.round(src.getWidth() / targetRatio));
            cropY = (src.getHeight() - cropH) / 2;
        }
        return src.getSubimage(cropX, cropY, cropW, cropH);
    }

    /**
     * Renders the source image onto a target canvas matching the cols x rows aspect ratio
     * using the chosen fit mode and smooth high-quality resampling.
     */
    public static BufferedImage composeForGrid(BufferedImage src, int cols, int rows, int tileWidth, int tileHeight, FitMode fitMode) {
        int totalW = Math.max(1, cols * tileWidth);
        int totalH = Math.max(1, rows * tileHeight);
        return composeToExactSize(src, totalW, totalH, fitMode);
    }

    public static int computeOutputTileSize(BufferedImage src, int cols, int rows, int requestedTileSize) {
        return computeOutputTileSize(src, cols, rows, requestedTileSize, FitMode.FILL_CROP);
    }

    /**
     * Computes exact full-resolution tile size when {@code requestedTileSize == 0}
     * with a safe total-pixel memory cap for huge multi-tile grids.
     */
    public static int computeOutputTileSize(BufferedImage src, int cols, int rows, int requestedTileSize, FitMode fitMode) {
        if (requestedTileSize == 32 || requestedTileSize == 64 || requestedTileSize == 128) {
            return requestedTileSize;
        }
        int c = Math.max(1, cols);
        int r = Math.max(1, rows);
        int est;
        if (fitMode == FitMode.FILL_CROP) {
            double targetRatio = (double) c / r;
            double srcRatio = (double) src.getWidth() / src.getHeight();
            if (srcRatio > targetRatio) {
                est = src.getHeight() / r;
            } else {
                est = src.getWidth() / c;
            }
        } else {
            est = Math.max(src.getWidth() / c, src.getHeight() / r);
        }
        long tileCount = (long) c * r;
        int maxTileFromMem = Math.max(1, (int) Math.floor(Math.sqrt((double) MAX_AUTO_TOTAL_PIXELS / tileCount)));
        est = Math.min(est, maxTileFromMem);
        return Math.max(1, Math.min(4096, est));
    }

    /**
     * Formats tile filenames with consistent zero-padding matching the largest grid dimension
     * so filenames stay naturally and lexicographically sorted (e.g. r01_c02.png, r001_c100.png).
     */
    public static String formatTileFileName(int rowOneBased, int colOneBased, int totalRows, int totalCols) {
        int digits = Math.max(
                String.valueOf(Math.max(1, totalCols)).length(),
                String.valueOf(Math.max(1, totalRows)).length()
        );
        if (digits <= 1) {
            return "r" + rowOneBased + "_c" + colOneBased + ".png";
        }
        return "r" + String.format("%0" + digits + "d", rowOneBased)
                + "_c" + String.format("%0" + digits + "d", colOneBased) + ".png";
    }

    public static String sanitizeFolderName(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String cleaned = raw.trim()
                .replaceAll("[^a-zA-Z0-9._ -]", "_")
                .replaceAll("\\s+", "_")
                .replaceAll("_+", "_");
        while (cleaned.startsWith(".") || cleaned.startsWith("_")) {
            cleaned = cleaned.substring(1);
        }
        return cleaned.isBlank() ? fallback : cleaned;
    }

    public static SplitResult splitAndSave(
            BufferedImage source,
            Path imagesRootDir,
            String desiredFolderName,
            int cols,
            int rows,
            FitMode fitMode,
            int requestedTileSize
    ) throws IOException {
        return splitAndSave(source, imagesRootDir, desiredFolderName, cols, rows, fitMode, requestedTileSize, null);
    }

    public static SplitResult splitAndSave(
            BufferedImage source,
            Path imagesRootDir,
            String desiredFolderName,
            int cols,
            int rows,
            FitMode fitMode,
            int requestedTileSize,
            BiConsumer<Integer, Integer> progressCallback
    ) throws IOException {
        cols = Math.max(1, Math.min(MAX_GRID_DIM, cols));
        rows = Math.max(1, Math.min(MAX_GRID_DIM, rows));
        int totalTiles = cols * rows;
        int tileSize = computeOutputTileSize(source, cols, rows, requestedTileSize, fitMode);

        long totalW = (long) cols * tileSize;
        long totalH = (long) rows * tileSize;
        long totalComposedPixels = totalW * totalH;

        String baseName = sanitizeFolderName(desiredFolderName, "split_" + cols + "x" + rows);
        Path outputDir = imagesRootDir.resolve(baseName);
        int suffix = 1;
        while (Files.exists(outputDir) && suffix < 1000) {
            outputDir = imagesRootDir.resolve(baseName + "_" + suffix);
            suffix++;
        }
        Files.createDirectories(outputDir);

        List<Path> savedTiles = new ArrayList<>(totalTiles);
        String sampleName = formatTileFileName(rows, cols, rows, cols);
        int cellPad = Math.max(14, sampleName.length() + 2);
        StringBuilder layout = new StringBuilder();
        layout.append("AutoPalette Multi-ArtMap Layout\n");
        layout.append("Grid: ").append(cols).append(" wide x ").append(rows).append(" tall (").append(totalTiles).append(" tiles)\n");
        layout.append("Fit Mode: ").append(fitMode.label).append('\n');
        layout.append("Tile Size: ").append(tileSize).append("x").append(tileSize).append(" px\n\n");
        layout.append("Placement Map (Row x Column):\n");

        if (totalComposedPixels <= FULL_COMPOSE_PIXEL_LIMIT) {
            BufferedImage composed = composeForGrid(source, cols, rows, tileSize, tileSize, fitMode);
            for (int r = 0; r < rows; r++) {
                for (int c = 0; c < cols; c++) {
                    BufferedImage tile = composed.getSubimage(c * tileSize, r * tileSize, tileSize, tileSize);
                    String fileName = formatTileFileName(r + 1, c + 1, rows, cols);
                    Path tilePath = outputDir.resolve(fileName);
                    ImageIO.write(tile, "png", tilePath.toFile());
                    savedTiles.add(tilePath);
                    layout.append(String.format("%-" + cellPad + "s", fileName));
                    if (progressCallback != null) {
                        progressCallback.accept(savedTiles.size(), totalTiles);
                    }
                }
                layout.append('\n');
            }
        } else {
            // Stream tile-by-tile without allocating a massive full-grid BufferedImage
            BufferedImage effectiveSrc = fitMode == FitMode.FILL_CROP
                    ? cropForFill(source, totalW, totalH)
                    : source;
            double effW = effectiveSrc.getWidth();
            double effH = effectiveSrc.getHeight();
            double imgX = 0.0;
            double imgY = 0.0;
            double imgW = totalW;
            double imgH = totalH;
            if (fitMode == FitMode.FIT_PAD) {
                double scale = Math.min((double) totalW / effW, (double) totalH / effH);
                imgW = Math.max(1.0, effW * scale);
                imgH = Math.max(1.0, effH * scale);
                imgX = (totalW - imgW) * 0.5;
                imgY = (totalH - imgH) * 0.5;
            }
            double scaleX = imgW / effW;
            double scaleY = imgH / effH;

            BufferedImage tileBuffer = new BufferedImage(tileSize, tileSize, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = tileBuffer.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            try {
                for (int r = 0; r < rows; r++) {
                    for (int c = 0; c < cols; c++) {
                        g.setTransform(new AffineTransform());
                        g.setColor(Color.WHITE);
                        g.fillRect(0, 0, tileSize, tileSize);
                        AffineTransform at = new AffineTransform();
                        at.translate(imgX - (double) c * tileSize, imgY - (double) r * tileSize);
                        at.scale(scaleX, scaleY);
                        g.drawImage(effectiveSrc, at, null);

                        String fileName = formatTileFileName(r + 1, c + 1, rows, cols);
                        Path tilePath = outputDir.resolve(fileName);
                        ImageIO.write(tileBuffer, "png", tilePath.toFile());
                        savedTiles.add(tilePath);
                        layout.append(String.format("%-" + cellPad + "s", fileName));
                        if (progressCallback != null) {
                            progressCallback.accept(savedTiles.size(), totalTiles);
                        }
                    }
                    layout.append('\n');
                }
            } finally {
                g.dispose();
            }
        }

        Files.writeString(outputDir.resolve("layout.txt"), layout.toString(), StandardCharsets.UTF_8);
        return new SplitResult(outputDir, savedTiles, tileSize, tileSize);
    }
}
