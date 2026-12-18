package com.example.autopalette.client.util;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;

public final class ImageSplitter {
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
     * Renders the source image onto a target canvas matching the cols x rows aspect ratio
     * using the chosen fit mode and smooth high-quality resampling.
     */
    public static BufferedImage composeForGrid(BufferedImage src, int cols, int rows, int tileWidth, int tileHeight, FitMode fitMode) {
        int totalW = Math.max(1, cols * tileWidth);
        int totalH = Math.max(1, rows * tileHeight);
        BufferedImage canvas = new BufferedImage(totalW, totalH, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, totalW, totalH);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        if (fitMode == FitMode.STRETCH) {
            BufferedImage scaled = scaleHighQuality(src, totalW, totalH);
            g.drawImage(scaled, 0, 0, null);
        } else if (fitMode == FitMode.FIT_PAD) {
            double scale = Math.min((double) totalW / src.getWidth(), (double) totalH / src.getHeight());
            int drawW = Math.max(1, (int) Math.round(src.getWidth() * scale));
            int drawH = Math.max(1, (int) Math.round(src.getHeight() * scale));
            int drawX = (totalW - drawW) / 2;
            int drawY = (totalH - drawH) / 2;
            BufferedImage scaled = scaleHighQuality(src, drawW, drawH);
            g.drawImage(scaled, drawX, drawY, null);
        } else {
            // FILL_CROP: crop source region matching exact grid ratio FIRST, then scale cleanly
            double targetRatio = (double) totalW / totalH;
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
            BufferedImage cropped = src.getSubimage(cropX, cropY, cropW, cropH);
            BufferedImage scaled = scaleHighQuality(cropped, totalW, totalH);
            g.drawImage(scaled, 0, 0, null);
        }
        g.dispose();
        return canvas;
    }

    public static int computeOutputTileSize(BufferedImage src, int cols, int rows, int requestedTileSize) {
        return computeOutputTileSize(src, cols, rows, requestedTileSize, FitMode.FILL_CROP);
    }

    /**
     * Computes exact full-resolution tile size when {@code requestedTileSize == 0}
     * (no artificial 512px cap, no unwanted pixelation/upscaling).
     */
    public static int computeOutputTileSize(BufferedImage src, int cols, int rows, int requestedTileSize, FitMode fitMode) {
        if (requestedTileSize == 32 || requestedTileSize == 64 || requestedTileSize == 128) {
            return requestedTileSize;
        }
        int c = Math.max(1, cols);
        int r = Math.max(1, rows);
        int est;
        if (fitMode == FitMode.FILL_CROP) {
            // Preserve exact native pixel density of the cropped region
            double targetRatio = (double) c / r;
            double srcRatio = (double) src.getWidth() / src.getHeight();
            if (srcRatio > targetRatio) {
                est = src.getHeight() / r;
            } else {
                est = src.getWidth() / c;
            }
        } else {
            // FIT_PAD / STRETCH: keep the full resolution of the largest axis
            est = Math.max(src.getWidth() / c, src.getHeight() / r);
        }
        return Math.max(1, Math.min(4096, est));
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
        cols = Math.max(1, Math.min(10, cols));
        rows = Math.max(1, Math.min(10, rows));
        int tileSize = computeOutputTileSize(source, cols, rows, requestedTileSize, fitMode);

        BufferedImage composed = composeForGrid(source, cols, rows, tileSize, tileSize, fitMode);

        String baseName = sanitizeFolderName(desiredFolderName, "split_" + cols + "x" + rows);
        Path outputDir = imagesRootDir.resolve(baseName);
        int suffix = 1;
        while (Files.exists(outputDir) && suffix < 1000) {
            outputDir = imagesRootDir.resolve(baseName + "_" + suffix);
            suffix++;
        }
        Files.createDirectories(outputDir);

        List<Path> savedTiles = new ArrayList<>();
        StringBuilder layout = new StringBuilder();
        layout.append("AutoPalette Multi-ArtMap Layout\n");
        layout.append("Grid: ").append(cols).append(" wide x ").append(rows).append(" tall (").append(cols * rows).append(" tiles)\n");
        layout.append("Fit Mode: ").append(fitMode.label).append('\n');
        layout.append("Tile Size: ").append(tileSize).append("x").append(tileSize).append(" px\n\n");
        layout.append("Placement Map (Row x Column):\n");

        boolean padDigits = cols >= 10 || rows >= 10;
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                BufferedImage tile = composed.getSubimage(c * tileSize, r * tileSize, tileSize, tileSize);
                String rLabel = padDigits ? String.format("%02d", r + 1) : String.valueOf(r + 1);
                String cLabel = padDigits ? String.format("%02d", c + 1) : String.valueOf(c + 1);
                String fileName = "r" + rLabel + "_c" + cLabel + ".png";
                Path tilePath = outputDir.resolve(fileName);
                ImageIO.write(tile, "png", tilePath.toFile());
                savedTiles.add(tilePath);
                layout.append(String.format("%-14s", fileName));
            }
            layout.append('\n');
        }
        Files.writeString(outputDir.resolve("layout.txt"), layout.toString(), StandardCharsets.UTF_8);
        return new SplitResult(outputDir, savedTiles, tileSize, tileSize);
    }
}
