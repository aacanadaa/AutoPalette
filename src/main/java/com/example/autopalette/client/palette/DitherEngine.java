package com.example.autopalette.client.palette;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Set;

public final class DitherEngine {
    public enum ColorMetric {
        RGB("RGB"),
        REDMEAN("Redmean"),
        CIELAB("CIELAB");

        public final String label;

        ColorMetric(String label) {
            this.label = label;
        }

        public static ColorMetric byId(String id) {
            for (ColorMetric m : values()) {
                if (m.name().equalsIgnoreCase(id)) return m;
            }
            return REDMEAN;
        }

        public ColorMetric next() {
            ColorMetric[] vals = values();
            return vals[(this.ordinal() + 1) % vals.length];
        }
    }

    public enum Category {
        NONE("None"),
        DIFFUSION("Diffusion"),
        ORDERED("Ordered"),
        NOISE("Noise");

        public final String label;

        Category(String label) {
            this.label = label;
        }
    }

    public enum DitheringMode {
        // No-dithering modes
        NONE_NEAREST("None: RGB Nearest", Category.NONE, false, false),
        NONE_PERCEPTUAL("None: Perceptual", Category.NONE, false, false),
        NONE_CIELAB("None: CIELAB", Category.NONE, false, false),
        NONE_POSTERIZE("None: Posterized", Category.NONE, false, true),

        // Error-diffusion modes
        FLOYD_STEINBERG("Floyd-Steinberg", Category.DIFFUSION, true, true),
        ATKINSON("Atkinson", Category.DIFFUSION, true, true),
        JARVIS_JUDICE_NINKE("Jarvis-Judice-Ninke", Category.DIFFUSION, true, true),
        STUCKI("Stucki", Category.DIFFUSION, true, true),
        BURKES("Burkes", Category.DIFFUSION, true, true),
        SIERRA("Sierra (3-Row)", Category.DIFFUSION, true, true),
        SIERRA_TWO_ROW("Sierra Two-Row", Category.DIFFUSION, true, true),
        SIERRA_LITE("Sierra Lite", Category.DIFFUSION, true, true),

        // Ordered / pattern modes
        BAYER_2X2("Bayer 2x2", Category.ORDERED, false, true),
        BAYER_4X4("Bayer 4x4", Category.ORDERED, false, true),
        BAYER_8X8("Bayer 8x8", Category.ORDERED, false, true),
        BAYER_16X16("Bayer 16x16", Category.ORDERED, false, true),
        CLUSTERED_DOT_4X4("Halftone Dot 4x4", Category.ORDERED, false, true),

        // Noise / stochastic modes
        IGN_NOISE("Interleaved Noise", Category.NOISE, false, true),
        WHITE_NOISE("Random Noise", Category.NOISE, false, true);

        public final String displayName;
        public final Category category;
        public final boolean supportsSerpentine;
        public final boolean supportsStrength;

        DitheringMode(String displayName, Category category, boolean supportsSerpentine, boolean supportsStrength) {
            this.displayName = displayName;
            this.category = category;
            this.supportsSerpentine = supportsSerpentine;
            this.supportsStrength = supportsStrength;
        }

        public static DitheringMode byId(String id) {
            for (DitheringMode m : values()) {
                if (m.name().equalsIgnoreCase(id)) return m;
            }
            return FLOYD_STEINBERG;
        }

        public DitheringMode next() {
            DitheringMode[] vals = values();
            return vals[(this.ordinal() + 1) % vals.length];
        }

        public DitheringMode prev() {
            DitheringMode[] vals = values();
            return vals[(this.ordinal() - 1 + vals.length) % vals.length];
        }
    }

    private static final int[][] BAYER_2X2 = {
            {0, 2},
            {3, 1}
    };

    private static final int[][] BAYER_4X4 = generateBayer(4);
    private static final int[][] BAYER_8X8 = generateBayer(8);
    private static final int[][] BAYER_16X16 = generateBayer(16);

    private static final int[][] CLUSTERED_DOT_4X4 = {
            {12, 5, 6, 13},
            {4, 0, 1, 7},
            {11, 3, 2, 8},
            {15, 10, 9, 14}
    };

    // Error diffusion kernels: {dx, dy, weight}
    private static final int[][] KERNEL_FLOYD_STEINBERG = {
            {1, 0, 7},
            {-1, 1, 3}, {0, 1, 5}, {1, 1, 1}
    };
    private static final int[][] KERNEL_ATKINSON = {
            {1, 0, 1}, {2, 0, 1},
            {-1, 1, 1}, {0, 1, 1}, {1, 1, 1},
            {0, 2, 1}
    };
    private static final int[][] KERNEL_JJN = {
            {1, 0, 7}, {2, 0, 5},
            {-2, 1, 3}, {-1, 1, 5}, {0, 1, 7}, {1, 1, 5}, {2, 1, 3},
            {-2, 2, 1}, {-1, 2, 3}, {0, 2, 5}, {1, 2, 3}, {2, 2, 1}
    };
    private static final int[][] KERNEL_STUCKI = {
            {1, 0, 8}, {2, 0, 4},
            {-2, 1, 2}, {-1, 1, 4}, {0, 1, 8}, {1, 1, 4}, {2, 1, 2},
            {-2, 2, 1}, {-1, 2, 2}, {0, 2, 4}, {1, 2, 2}, {2, 2, 1}
    };
    private static final int[][] KERNEL_BURKES = {
            {1, 0, 8}, {2, 0, 4},
            {-2, 1, 2}, {-1, 1, 4}, {0, 1, 8}, {1, 1, 4}, {2, 1, 2}
    };
    private static final int[][] KERNEL_SIERRA = {
            {1, 0, 5}, {2, 0, 3},
            {-2, 1, 2}, {-1, 1, 4}, {0, 1, 5}, {1, 1, 4}, {2, 1, 2},
            {-1, 2, 2}, {0, 2, 3}, {1, 2, 2}
    };
    private static final int[][] KERNEL_SIERRA_TWO_ROW = {
            {1, 0, 4}, {2, 0, 3},
            {-2, 1, 1}, {-1, 1, 2}, {0, 1, 3}, {1, 1, 2}, {2, 1, 1}
    };
    private static final int[][] KERNEL_SIERRA_LITE = {
            {1, 0, 2},
            {-1, 1, 1}, {0, 1, 1}
    };

    private DitherEngine() {
    }

    private static int[][] generateBayer(int size) {
        if (size == 2) {
            return BAYER_2X2;
        }
        int half = size / 2;
        int[][] prev = generateBayer(half);
        int[][] matrix = new int[size][size];
        for (int y = 0; y < half; y++) {
            for (int x = 0; x < half; x++) {
                int v = prev[y][x] * 4;
                matrix[y][x] = v;
                matrix[y][x + half] = v + 2;
                matrix[y + half][x] = v + 3;
                matrix[y + half][x + half] = v + 1;
            }
        }
        return matrix;
    }

    public static BufferedImage fitImage(BufferedImage src, int targetSize, int fitModeIndex) {
        BufferedImage resized = new BufferedImage(targetSize, targetSize, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = resized.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, targetSize, targetSize);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        if (fitModeIndex == 2) {
            // Stretch
            g.drawImage(src, 0, 0, targetSize, targetSize, null);
        } else {
            double scale = fitModeIndex == 0
                    ? Math.min((double) targetSize / src.getWidth(), (double) targetSize / src.getHeight())
                    : Math.max((double) targetSize / src.getWidth(), (double) targetSize / src.getHeight());
            int w = Math.max(1, (int) Math.round(src.getWidth() * scale));
            int h = Math.max(1, (int) Math.round(src.getHeight() * scale));
            g.drawImage(src, (targetSize - w) / 2, (targetSize - h) / 2, w, h, null);
        }
        g.dispose();
        return resized;
    }

    public static ArtMapPalette.MappedColor[][] quantize(
            BufferedImage image,
            ArtMapPalette palette,
            Set<ArtMapPalette.PaletteEntry> allowedEntries,
            boolean dyesOnly,
            DitheringMode mode,
            int strengthPercent,
            boolean serpentine,
            ColorMetric metric
    ) {
        return quantize(image, palette, allowedEntries, dyesOnly, true, true, mode, strengthPercent, serpentine, metric);
    }

    public static ArtMapPalette.MappedColor[][] quantize(
            BufferedImage image,
            ArtMapPalette palette,
            Set<ArtMapPalette.PaletteEntry> allowedEntries,
            boolean dyesOnly,
            boolean allowCoal,
            boolean allowFeather,
            DitheringMode mode,
            int strengthPercent,
            boolean serpentine,
            ColorMetric metric
    ) {
        return quantizeFromColors(
                image,
                palette.getMappedColors(),
                allowedEntries,
                dyesOnly,
                allowCoal,
                allowFeather,
                mode,
                strengthPercent,
                serpentine,
                metric
        );
    }

    public static ArtMapPalette.MappedColor[][] quantizeFromColors(
            BufferedImage image,
            List<ArtMapPalette.MappedColor> allMappedColors,
            Set<ArtMapPalette.PaletteEntry> allowedEntries,
            boolean dyesOnly,
            boolean allowCoal,
            boolean allowFeather,
            DitheringMode mode,
            int strengthPercent,
            boolean serpentine,
            ColorMetric metric
    ) {
        int size = image.getWidth();
        ArtMapPalette.MappedColor[][] result = new ArtMapPalette.MappedColor[size][size];
        ColorMetric effectiveMetric = switch (mode) {
            case NONE_NEAREST -> ColorMetric.RGB;
            case NONE_PERCEPTUAL -> ColorMetric.REDMEAN;
            case NONE_CIELAB -> ColorMetric.CIELAB;
            default -> metric;
        };

        List<ArtMapPalette.MappedColor> candidates = allMappedColors.stream()
                .filter(c -> allowedEntries.contains(c.baseEntry))
                .filter(c -> PaletteFilterHelper.isShadeAllowed(c.shade, dyesOnly, allowCoal, allowFeather))
                .toList();
        if (candidates.isEmpty()) {
            candidates = allMappedColors.stream()
                    .filter(c -> PaletteFilterHelper.isShadeAllowed(c.shade, dyesOnly, allowCoal, allowFeather))
                    .toList();
        }
        if (candidates.isEmpty()) {
            candidates = allMappedColors;
        }
        double[][] candidateLabs = null;
        if (effectiveMetric == ColorMetric.CIELAB) {
            candidateLabs = new double[candidates.size()][3];
            for (int i = 0; i < candidates.size(); i++) {
                ArtMapPalette.MappedColor mc = candidates.get(i);
                candidateLabs[i] = rgbToLab(mc.r, mc.g, mc.b);
            }
        }

        double strength = Math.max(0.25, Math.min(1.5, strengthPercent / 100.0));

        switch (mode) {
            case NONE_NEAREST, NONE_PERCEPTUAL, NONE_CIELAB -> {
                for (int y = 0; y < size; y++) {
                    for (int x = 0; x < size; x++) {
                        int rgb = image.getRGB(x, y);
                        result[x][y] = findClosest(
                                (rgb >> 16) & 0xFF,
                                (rgb >> 8) & 0xFF,
                                rgb & 0xFF,
                                candidates, candidateLabs, effectiveMetric
                        );
                    }
                }
            }
            case NONE_POSTERIZE -> {
                // Strength controls posterization level count (higher strength = fewer/bolder levels)
                int levels = Math.max(3, Math.min(12, (int) Math.round(11.0 - strength * 5.0)));
                double step = 255.0 / (levels - 1);
                for (int y = 0; y < size; y++) {
                    for (int x = 0; x < size; x++) {
                        int rgb = image.getRGB(x, y);
                        int r = clampByte((int) Math.round(Math.round(((rgb >> 16) & 0xFF) / step) * step));
                        int g = clampByte((int) Math.round(Math.round(((rgb >> 8) & 0xFF) / step) * step));
                        int b = clampByte((int) Math.round(Math.round((rgb & 0xFF) / step) * step));
                        result[x][y] = findClosest(r, g, b, candidates, candidateLabs, effectiveMetric);
                    }
                }
            }
            case FLOYD_STEINBERG -> applyErrorDiffusion(image, result, candidates, candidateLabs, effectiveMetric, KERNEL_FLOYD_STEINBERG, 16.0, strength, serpentine);
            case ATKINSON -> applyErrorDiffusion(image, result, candidates, candidateLabs, effectiveMetric, KERNEL_ATKINSON, 8.0, strength, serpentine);
            case JARVIS_JUDICE_NINKE -> applyErrorDiffusion(image, result, candidates, candidateLabs, effectiveMetric, KERNEL_JJN, 48.0, strength, serpentine);
            case STUCKI -> applyErrorDiffusion(image, result, candidates, candidateLabs, effectiveMetric, KERNEL_STUCKI, 42.0, strength, serpentine);
            case BURKES -> applyErrorDiffusion(image, result, candidates, candidateLabs, effectiveMetric, KERNEL_BURKES, 32.0, strength, serpentine);
            case SIERRA -> applyErrorDiffusion(image, result, candidates, candidateLabs, effectiveMetric, KERNEL_SIERRA, 32.0, strength, serpentine);
            case SIERRA_TWO_ROW -> applyErrorDiffusion(image, result, candidates, candidateLabs, effectiveMetric, KERNEL_SIERRA_TWO_ROW, 16.0, strength, serpentine);
            case SIERRA_LITE -> applyErrorDiffusion(image, result, candidates, candidateLabs, effectiveMetric, KERNEL_SIERRA_LITE, 4.0, strength, serpentine);
            case BAYER_2X2 -> applyOrderedDither(image, result, candidates, candidateLabs, effectiveMetric, BAYER_2X2, 36.0 * strength);
            case BAYER_4X4 -> applyOrderedDither(image, result, candidates, candidateLabs, effectiveMetric, BAYER_4X4, 42.0 * strength);
            case BAYER_8X8 -> applyOrderedDither(image, result, candidates, candidateLabs, effectiveMetric, BAYER_8X8, 46.0 * strength);
            case BAYER_16X16 -> applyOrderedDither(image, result, candidates, candidateLabs, effectiveMetric, BAYER_16X16, 48.0 * strength);
            case CLUSTERED_DOT_4X4 -> applyOrderedDither(image, result, candidates, candidateLabs, effectiveMetric, CLUSTERED_DOT_4X4, 48.0 * strength);
            case IGN_NOISE -> applyIgnNoise(image, result, candidates, candidateLabs, effectiveMetric, 40.0 * strength);
            case WHITE_NOISE -> applyWhiteNoise(image, result, candidates, candidateLabs, effectiveMetric, 38.0 * strength);
        }
        return result;
    }

    private static void applyErrorDiffusion(
            BufferedImage image,
            ArtMapPalette.MappedColor[][] result,
            List<ArtMapPalette.MappedColor> candidates,
            double[][] candidateLabs,
            ColorMetric metric,
            int[][] kernel,
            double divisor,
            double strength,
            boolean serpentine
    ) {
        int size = image.getWidth();
        double[][][] grid = new double[size][size][3];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int rgb = image.getRGB(x, y);
                grid[x][y][0] = (rgb >> 16) & 0xFF;
                grid[x][y][1] = (rgb >> 8) & 0xFF;
                grid[x][y][2] = rgb & 0xFF;
            }
        }
        for (int y = 0; y < size; y++) {
            boolean reverse = serpentine && (y % 2 == 1);
            int startX = reverse ? size - 1 : 0;
            int endX = reverse ? -1 : size;
            int stepX = reverse ? -1 : 1;
            for (int x = startX; x != endX; x += stepX) {
                int r = clampByte((int) Math.round(grid[x][y][0]));
                int g = clampByte((int) Math.round(grid[x][y][1]));
                int b = clampByte((int) Math.round(grid[x][y][2]));
                ArtMapPalette.MappedColor closest = findClosest(r, g, b, candidates, candidateLabs, metric);
                result[x][y] = closest;
                double errR = (grid[x][y][0] - closest.r) * strength;
                double errG = (grid[x][y][1] - closest.g) * strength;
                double errB = (grid[x][y][2] - closest.b) * strength;
                for (int[] k : kernel) {
                    int nx = x + (reverse ? -k[0] : k[0]);
                    int ny = y + k[1];
                    if (nx >= 0 && nx < size && ny >= 0 && ny < size) {
                        double factor = k[2] / divisor;
                        grid[nx][ny][0] = Math.max(-64.0, Math.min(319.0, grid[nx][ny][0] + errR * factor));
                        grid[nx][ny][1] = Math.max(-64.0, Math.min(319.0, grid[nx][ny][1] + errG * factor));
                        grid[nx][ny][2] = Math.max(-64.0, Math.min(319.0, grid[nx][ny][2] + errB * factor));
                    }
                }
            }
        }
    }

    private static void applyOrderedDither(
            BufferedImage image,
            ArtMapPalette.MappedColor[][] result,
            List<ArtMapPalette.MappedColor> candidates,
            double[][] candidateLabs,
            ColorMetric metric,
            int[][] matrix,
            double spread
    ) {
        int size = image.getWidth();
        int mSize = matrix.length;
        double denom = mSize * mSize;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int rgb = image.getRGB(x, y);
                double factor = ((matrix[y % mSize][x % mSize] + 0.5) / denom) - 0.5;
                int offset = (int) Math.round(factor * spread);
                int r = clampByte(((rgb >> 16) & 0xFF) + offset);
                int g = clampByte(((rgb >> 8) & 0xFF) + offset);
                int b = clampByte((rgb & 0xFF) + offset);
                result[x][y] = findClosest(r, g, b, candidates, candidateLabs, metric);
            }
        }
    }

    private static void applyIgnNoise(
            BufferedImage image,
            ArtMapPalette.MappedColor[][] result,
            List<ArtMapPalette.MappedColor> candidates,
            double[][] candidateLabs,
            ColorMetric metric,
            double spread
    ) {
        int size = image.getWidth();
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int rgb = image.getRGB(x, y);
                double t = (52.9829189 * frac(0.06711056 * x + 0.00583715 * y));
                double noise = frac(t) - 0.5;
                int offset = (int) Math.round(noise * spread);
                int r = clampByte(((rgb >> 16) & 0xFF) + offset);
                int g = clampByte(((rgb >> 8) & 0xFF) + offset);
                int b = clampByte((rgb & 0xFF) + offset);
                result[x][y] = findClosest(r, g, b, candidates, candidateLabs, metric);
            }
        }
    }

    private static void applyWhiteNoise(
            BufferedImage image,
            ArtMapPalette.MappedColor[][] result,
            List<ArtMapPalette.MappedColor> candidates,
            double[][] candidateLabs,
            ColorMetric metric,
            double spread
    ) {
        int size = image.getWidth();
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int rgb = image.getRGB(x, y);
                // Deterministic hash noise so previews are reproducible and never flicker
                long h = (x * 374761393L + y * 668265263L) ^ 0x5DEECE66DL;
                h = (h ^ (h >> 13)) * 1274126177L;
                double noise = (((h ^ (h >> 16)) & 0xFFFF) / 65535.0) - 0.5;
                int offset = (int) Math.round(noise * spread);
                int r = clampByte(((rgb >> 16) & 0xFF) + offset);
                int g = clampByte(((rgb >> 8) & 0xFF) + offset);
                int b = clampByte((rgb & 0xFF) + offset);
                result[x][y] = findClosest(r, g, b, candidates, candidateLabs, metric);
            }
        }
    }

    public static ArtMapPalette.MappedColor findClosest(
            int r, int g, int b,
            List<ArtMapPalette.MappedColor> candidates,
            double[][] candidateLabs,
            ColorMetric metric
    ) {
        if (candidates.isEmpty()) {
            return null;
        }
        ArtMapPalette.MappedColor best = candidates.get(0);
        double minDist = Double.MAX_VALUE;
        if (metric == ColorMetric.CIELAB && candidateLabs != null) {
            double[] lab = rgbToLab(r, g, b);
            for (int i = 0; i < candidates.size(); i++) {
                double dl = lab[0] - candidateLabs[i][0];
                double da = lab[1] - candidateLabs[i][1];
                double db = lab[2] - candidateLabs[i][2];
                double dist = dl * dl + da * da + db * db;
                if (dist < minDist) {
                    minDist = dist;
                    best = candidates.get(i);
                }
            }
        } else if (metric == ColorMetric.REDMEAN) {
            for (ArtMapPalette.MappedColor c : candidates) {
                double rMean = (r + c.r) * 0.5;
                double dr = r - c.r;
                double dg = g - c.g;
                double db = b - c.b;
                double dist = (2.0 + rMean / 256.0) * dr * dr + 4.0 * dg * dg + (2.0 + (255.0 - rMean) / 256.0) * db * db;
                if (dist < minDist) {
                    minDist = dist;
                    best = c;
                }
            }
        } else {
            for (ArtMapPalette.MappedColor c : candidates) {
                double dr = r - c.r;
                double dg = g - c.g;
                double db = b - c.b;
                double dist = dr * dr + dg * dg + db * db;
                if (dist < minDist) {
                    minDist = dist;
                    best = c;
                }
            }
        }
        return best;
    }

    private static double[] rgbToLab(int r, int g, int b) {
        double rl = srgbToLinear(r / 255.0);
        double gl = srgbToLinear(g / 255.0);
        double bl = srgbToLinear(b / 255.0);

        double x = (rl * 0.4124564 + gl * 0.3575761 + bl * 0.1804375) / 0.95047;
        double y = (rl * 0.2126729 + gl * 0.7151522 + bl * 0.0721750);
        double z = (rl * 0.0193339 + gl * 0.1191920 + bl * 0.9503041) / 1.08883;

        double fx = labF(x);
        double fy = labF(y);
        double fz = labF(z);
        return new double[]{116.0 * fy - 16.0, 500.0 * (fx - fy), 200.0 * (fy - fz)};
    }

    private static double srgbToLinear(double c) {
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    private static double labF(double t) {
        return t > 0.008856 ? Math.cbrt(t) : (7.787 * t) + (16.0 / 116.0);
    }

    private static double frac(double v) {
        return v - Math.floor(v);
    }

    private static int clampByte(int v) {
        return v < 0 ? 0 : Math.min(255, v);
    }
}
