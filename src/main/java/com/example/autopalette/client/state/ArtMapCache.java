package com.example.autopalette.client.state;

import com.example.autopalette.client.config.AutoPaletteConfig;
import com.example.autopalette.client.palette.ArtMapPalette;
import com.example.autopalette.client.palette.DitherEngine;
import com.example.autopalette.client.palette.PaletteFilterHelper;
import com.example.autopalette.client.util.ImageFileHelper;
import com.example.autopalette.client.util.MaterialHighlighter;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.blaze3d.platform.NativeImage;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/**
 * Persistent cache for the currently loaded ArtMap project, preview textures,
 * materials list, and UI navigation state.
 * <p>
 * Survives closing {@link com.example.autopalette.client.gui.DrawScreen} AND
 * restarting Minecraft until the user explicitly selects another image or clicks Clear.
 */
public final class ArtMapCache {
    public static final ArtMapCache INSTANCE = new ArtMapCache();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    public static final int[] CANVAS_SIZES = {32, 64, 128};
    public static final int[] COLOR_LIMITS = {-1, 32, 16, 8};
    public static final String[] IMAGE_FITS = {"Fit", "Fill", "Stretch"};
    public static final String[] PAINT_ORDERS = {
            "Row by Row (L to R)",
            "Row by Row (R to L)",
            "Column by Column",
            "Snake",
            "Color-Optimized",
            "Turbo-Optimized"
    };

    private static final ResourceLocation MAPPED_TEX_ID = ResourceLocation.fromNamespaceAndPath("autopalette", "preview_mapped");
    private static final ResourceLocation ORIGINAL_TEX_ID = ResourceLocation.fromNamespaceAndPath("autopalette", "preview_original");

    private static final Path META_FILE = AutoPaletteConfig.getCacheDir().resolve("active_artmap.json");
    private static final Path GRID_FILE = AutoPaletteConfig.getCacheDir().resolve("active_grid.bin");

    private static final class CacheMeta {
        String imageRelativePath = "";
        String imageName = "";
        int resolution = 32;
        int originalWidth = 0;
        int originalHeight = 0;
        int uniqueColors = 0;
    }

    public static final class MaterialEntry {
        public final String name;
        public final String itemId;
        public final int count;
        public final int color;

        public MaterialEntry(String name, String itemId, int count, int color) {
            this.name = name;
            this.itemId = itemId;
            this.count = count;
            this.color = color;
        }

        public int requiredCount(boolean infinitePaint) {
            return infinitePaint ? 1 : this.count;
        }
    }

    // Persistent in-memory project state
    private Path selectedImagePath = null;
    private String selectedImageName = "";
    private BufferedImage cachedSourceImage = null;
    private int cachedSourceWidth = 0;
    private int cachedSourceHeight = 0;
    private ArtMapPalette.MappedColor[][] mappedGrid = null;
    private int mappedResolution = 32;
    private int uniqueColorCount = 0;
    private final List<MaterialEntry> materialsList = new ArrayList<>();

    // Preview pixel buffers kept in RAM so closing the screen never discards them
    private BufferedImage mappedPreviewImage = null;
    private BufferedImage originalPreviewImage = null;
    private DynamicTexture mappedTexture = null;
    private DynamicTexture originalTexture = null;
    private boolean mappedTextureDirty = false;
    private boolean originalTextureDirty = false;

    // UI navigation state preserved across closes
    private int fileScrollOffset = 0;
    private int materialScrollOffset = 0;
    private String lastNotice = "";
    private int lastNoticeColor = 0xFFAAAAAA;
    private long lastNoticeExpiresAtMs = 0L;
    private boolean initializedFromDisk = false;

    private ArtMapCache() {
    }

    public Path getSelectedImagePath() {
        return this.selectedImagePath;
    }

    public String getSelectedImageName() {
        return this.selectedImageName;
    }

    public int getCachedSourceWidth() {
        return this.cachedSourceWidth;
    }

    public int getCachedSourceHeight() {
        return this.cachedSourceHeight;
    }

    public int getUniqueColorCount() {
        return this.uniqueColorCount;
    }

    public int getMappedResolution() {
        return this.mappedResolution;
    }

    public ArtMapPalette.MappedColor[][] getMappedGrid() {
        return this.mappedGrid;
    }

    public List<MaterialEntry> getMaterialsList() {
        return this.materialsList;
    }

    public int getFileScrollOffset() {
        return this.fileScrollOffset;
    }

    public void setFileScrollOffset(int offset) {
        this.fileScrollOffset = Math.max(0, offset);
    }

    public int getMaterialScrollOffset() {
        return this.materialScrollOffset;
    }

    public void setMaterialScrollOffset(int offset) {
        this.materialScrollOffset = Math.max(0, offset);
    }

    public String getLastNotice() {
        if (!this.lastNotice.isEmpty() && this.lastNoticeExpiresAtMs > 0L && System.currentTimeMillis() >= this.lastNoticeExpiresAtMs) {
            this.lastNotice = "";
            this.lastNoticeExpiresAtMs = 0L;
        }
        return this.lastNotice;
    }

    public int getLastNoticeColor() {
        return this.lastNoticeColor;
    }

    public void setNotice(String message, int argbColor) {
        this.lastNotice = message == null ? "" : message;
        this.lastNoticeColor = argbColor;
        this.lastNoticeExpiresAtMs = this.lastNotice.isEmpty() ? 0L : System.currentTimeMillis() + 5000L;
    }

    public boolean hasActiveArtMap() {
        return this.mappedGrid != null && this.mappedGrid.length > 0;
    }

    public void ensureLoadedFromDisk() {
        if (this.initializedFromDisk) {
            return;
        }
        this.initializedFromDisk = true;
        MaterialHighlighter.loadFromConfig();
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        if (!Files.isRegularFile(META_FILE)) {
            return;
        }
        try (Reader reader = Files.newBufferedReader(META_FILE, StandardCharsets.UTF_8)) {
            CacheMeta meta = GSON.fromJson(reader, CacheMeta.class);
            if (meta == null) return;
            this.selectedImageName = meta.imageName == null ? "" : meta.imageName;
            this.cachedSourceWidth = meta.originalWidth;
            this.cachedSourceHeight = meta.originalHeight;
            this.uniqueColorCount = meta.uniqueColors;

            Path imagesRoot = AutoPaletteConfig.getImagesDir();
            if (meta.imageRelativePath != null && !meta.imageRelativePath.isBlank()) {
                Path candidate = imagesRoot.resolve(meta.imageRelativePath).normalize();
                if (candidate.startsWith(imagesRoot.toAbsolutePath().normalize()) && Files.isRegularFile(candidate)) {
                    this.selectedImagePath = candidate;
                    this.selectedImageName = candidate.getFileName().toString();
                }
            }

            // First try restoring exact mapped grid from compact binary cache
            if (Files.isRegularFile(GRID_FILE) && (meta.resolution == 32 || meta.resolution == 64 || meta.resolution == 128)) {
                byte[] data = Files.readAllBytes(GRID_FILE);
                int expected = meta.resolution * meta.resolution;
                if (data.length == expected) {
                    ArtMapPalette palette = ArtMapPalette.getInstance();
                    ArtMapPalette.MappedColor[][] restored = new ArtMapPalette.MappedColor[meta.resolution][meta.resolution];
                    int idx = 0;
                    for (int y = 0; y < meta.resolution; y++) {
                        for (int x = 0; x < meta.resolution; x++) {
                            restored[x][y] = palette.getByByte(data[idx++]);
                        }
                    }
                    this.mappedGrid = restored;
                    this.mappedResolution = meta.resolution;
                    this.rebuildMappedPreviewBuffer();
                    this.recalculateMaterials(false);
                }
            }

            // Also reload original source image so settings tweaks work immediately
            if (this.selectedImagePath != null && Files.isRegularFile(this.selectedImagePath)) {
                BufferedImage img = ImageIO.read(this.selectedImagePath.toFile());
                if (img != null) {
                    this.cachedSourceImage = img;
                    this.cachedSourceWidth = img.getWidth();
                    this.cachedSourceHeight = img.getHeight();
                    this.rebuildOriginalPreviewBuffer();
                    if (this.mappedGrid == null) {
                        this.reprocessCurrentImage();
                    }
                }
            } else if (!cfg.lastSelectedImagePath.isBlank()) {
                Path fallback = imagesRoot.resolve(cfg.lastSelectedImagePath).normalize();
                if (fallback.startsWith(imagesRoot.toAbsolutePath().normalize()) && Files.isRegularFile(fallback)) {
                    this.selectImage(fallback);
                }
            }
        } catch (Exception e) {
            System.err.println("[AutoPalette] Failed to restore cached ArtMap: " + e.getMessage());
        }
    }

    public boolean selectImage(Path file) {
        if (file == null || !Files.isRegularFile(file)) {
            this.setNotice("File not found.", 0xFFFF6666);
            return false;
        }
        try {
            BufferedImage img = ImageIO.read(file.toFile());
            if (img == null) {
                this.setNotice("Unsupported image format.", 0xFFFF6666);
                return false;
            }
            this.selectedImagePath = file.toAbsolutePath().normalize();
            this.selectedImageName = file.getFileName().toString();
            this.cachedSourceImage = img;
            this.cachedSourceWidth = img.getWidth();
            this.cachedSourceHeight = img.getHeight();

            AutoPaletteConfig cfg = AutoPaletteConfig.get();
            cfg.lastSelectedImagePath = ImageFileHelper.toRelativeString(AutoPaletteConfig.getImagesDir(), this.selectedImagePath);
            cfg.save();

            this.rebuildOriginalPreviewBuffer();
            this.reprocessCurrentImage();
            this.materialScrollOffset = 0;
            this.setNotice("Loaded " + this.selectedImageName, 0xFF66FF88);
            return true;
        } catch (Exception e) {
            System.err.println("[AutoPalette] Error loading image " + file + ": " + e);
            e.printStackTrace();
            this.setNotice("Error: " + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()), 0xFFFF6666);
            return false;
        }
    }

    public record QuantizeSettings(
            int resolution,
            int imageFitIndex,
            DitherEngine.DitheringMode ditherMode,
            int ditheringStrengthPercent,
            boolean serpentineDithering,
            DitherEngine.ColorMetric colorMetric,
            int colorLimit,
            boolean dyesOnly,
            boolean allowCoalShading,
            boolean allowFeatherShading,
            String materialFilterMode,
            Set<String> disabledMaterialIds,
            Set<String> allowedMaterialIds
    ) {
    }

    public static QuantizeSettings snapshotSettings(AutoPaletteConfig cfg) {
        Set<String> disabled = cfg.disabledMaterialIds == null ? Set.of() : Set.copyOf(cfg.disabledMaterialIds);
        Set<String> allowed = cfg.allowedMaterialIds == null ? Set.of() : Set.copyOf(cfg.allowedMaterialIds);
        return new QuantizeSettings(
                CANVAS_SIZES[cfg.canvasSizeIndex],
                cfg.imageFitIndex,
                DitherEngine.DitheringMode.byId(cfg.ditheringModeId),
                cfg.ditheringStrengthPercent,
                cfg.serpentineDithering,
                DitherEngine.ColorMetric.byId(cfg.colorMetricId),
                COLOR_LIMITS[cfg.maxColorsIndex],
                cfg.dyesOnly,
                cfg.allowCoalShading,
                cfg.allowFeatherShading,
                cfg.materialFilterMode,
                disabled,
                allowed
        );
    }

    public static ArtMapPalette.MappedColor[][] quantizeImage(BufferedImage source, QuantizeSettings settings) {
        ArtMapPalette palette = ArtMapPalette.getInstance();
        int resolution = settings.resolution();
        BufferedImage resized = DitherEngine.fitImage(source, resolution, settings.imageFitIndex());
        int limit = settings.colorLimit();

        Set<ArtMapPalette.PaletteEntry> eligibleEntries = PaletteFilterHelper.filterBaseEntries(
                palette.getBaseEntries(),
                settings.materialFilterMode(),
                settings.disabledMaterialIds(),
                settings.allowedMaterialIds()
        );

        Set<ArtMapPalette.PaletteEntry> allowedBaseEntries = new HashSet<>();
        if (limit == -1) {
            allowedBaseEntries.addAll(eligibleEntries);
        } else {
            List<ArtMapPalette.MappedColor> pool = palette.getMappedColors().stream()
                    .filter(c -> eligibleEntries.contains(c.baseEntry))
                    .filter(c -> PaletteFilterHelper.isShadeAllowed(
                            c.shade, settings.dyesOnly(), settings.allowCoalShading(), settings.allowFeatherShading()))
                    .toList();
            if (pool.isEmpty()) {
                pool = palette.getMappedColors().stream()
                        .filter(c -> eligibleEntries.contains(c.baseEntry))
                        .toList();
            }
            Map<ArtMapPalette.PaletteEntry, Integer> freq = new HashMap<>();
            for (int y = 0; y < resolution; y++) {
                for (int x = 0; x < resolution; x++) {
                    int rgb = resized.getRGB(x, y);
                    ArtMapPalette.MappedColor closest = DitherEngine.findClosest(
                            (rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF,
                            pool, null, DitherEngine.ColorMetric.REDMEAN
                    );
                    if (closest != null && closest.baseEntry != null) {
                        freq.put(closest.baseEntry, freq.getOrDefault(closest.baseEntry, 0) + 1);
                    }
                }
            }
            List<Map.Entry<ArtMapPalette.PaletteEntry, Integer>> sorted = new ArrayList<>(freq.entrySet());
            sorted.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
            for (int i = 0; i < Math.min(limit, sorted.size()); i++) {
                allowedBaseEntries.add(sorted.get(i).getKey());
            }
            if (allowedBaseEntries.isEmpty() && !eligibleEntries.isEmpty()) {
                allowedBaseEntries.add(eligibleEntries.iterator().next());
            }
        }

        return DitherEngine.quantize(
                resized, palette, allowedBaseEntries, settings.dyesOnly(),
                settings.allowCoalShading(), settings.allowFeatherShading(),
                settings.ditherMode(), settings.ditheringStrengthPercent(),
                settings.serpentineDithering(), settings.colorMetric()
        );
    }

    public void reprocessCurrentImage() {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        if (this.cachedSourceImage == null) {
            if (this.selectedImagePath != null && Files.isRegularFile(this.selectedImagePath)) {
                try {
                    BufferedImage img = ImageIO.read(this.selectedImagePath.toFile());
                    if (img != null) {
                        this.cachedSourceImage = img;
                        this.cachedSourceWidth = img.getWidth();
                        this.cachedSourceHeight = img.getHeight();
                        this.rebuildOriginalPreviewBuffer();
                    }
                } catch (IOException ignored) {
                }
            }
        }
        if (this.cachedSourceImage == null) {
            return;
        }

        QuantizeSettings settings = snapshotSettings(cfg);
        this.rebuildOriginalPreviewBuffer();
        this.mappedGrid = quantizeImage(this.cachedSourceImage, settings);
        this.mappedResolution = settings.resolution();
        this.rebuildMappedPreviewBuffer();
        this.recalculateMaterials(true);
        this.saveCacheToDisk();
    }

    public void clearCache() {
        this.selectedImagePath = null;
        this.selectedImageName = "";
        this.cachedSourceImage = null;
        this.cachedSourceWidth = 0;
        this.cachedSourceHeight = 0;
        this.mappedGrid = null;
        this.uniqueColorCount = 0;
        this.materialsList.clear();
        this.mappedPreviewImage = null;
        this.originalPreviewImage = null;
        this.mappedTextureDirty = true;
        this.originalTextureDirty = true;
        this.materialScrollOffset = 0;

        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        cfg.lastSelectedImagePath = "";
        cfg.save();
        MaterialHighlighter.clear();

        try {
            Files.deleteIfExists(META_FILE);
            Files.deleteIfExists(GRID_FILE);
        } catch (IOException ignored) {
        }
        this.setNotice("Cleared cached artmap.", 0xFFFFCC66);
    }

    private void rebuildOriginalPreviewBuffer() {
        if (this.cachedSourceImage == null) {
            this.originalPreviewImage = null;
            this.originalTextureDirty = true;
            return;
        }
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        this.originalPreviewImage = DitherEngine.fitImage(this.cachedSourceImage, 128, cfg.imageFitIndex);
        this.originalTextureDirty = true;
    }

    private void rebuildMappedPreviewBuffer() {
        if (this.mappedGrid == null || this.mappedGrid.length == 0) {
            this.mappedPreviewImage = null;
            this.mappedTextureDirty = true;
            return;
        }
        int res = this.mappedGrid.length;
        int scale = Math.max(1, 128 / res);
        BufferedImage img = new BufferedImage(128, 128, BufferedImage.TYPE_INT_RGB);
        Set<Integer> seenBytes = new HashSet<>();
        for (int py = 0; py < 128; py++) {
            int gy = Math.min(res - 1, py / scale);
            for (int px = 0; px < 128; px++) {
                int gx = Math.min(res - 1, px / scale);
                ArtMapPalette.MappedColor c = this.mappedGrid[gx][gy];
                if (c != null) {
                    img.setRGB(px, py, (c.r << 16) | (c.g << 8) | c.b);
                    if (c.baseEntry != null && c.shade != null) {
                        seenBytes.add(c.baseEntry.colorId * 4 + c.shade.jsonIndex);
                    }
                } else {
                    img.setRGB(px, py, 0xFFFFFF);
                }
            }
        }
        this.uniqueColorCount = seenBytes.size();
        this.mappedPreviewImage = img;
        this.mappedTextureDirty = true;
    }

    private void recalculateMaterials(boolean syncHighlighter) {
        this.materialsList.clear();
        if (this.mappedGrid == null) {
            return;
        }
        Map<String, Integer> itemCounts = new HashMap<>();
        Map<String, String> itemNames = new HashMap<>();
        int feathersTotal = 0;
        int coalTotal = 0;
        int res = this.mappedGrid.length;
        for (int y = 0; y < res; y++) {
            for (int x = 0; x < res; x++) {
                ArtMapPalette.MappedColor color = this.mappedGrid[x][y];
                if (color == null || color.baseEntry == null) continue;
                String id = color.baseEntry.itemId;
                itemCounts.put(id, itemCounts.getOrDefault(id, 0) + 1);
                itemNames.putIfAbsent(id, color.baseEntry.displayName);
                if (color.shade == ArtMapPalette.ShadeLevel.LIGHTENED) {
                    feathersTotal++;
                } else if (color.shade == ArtMapPalette.ShadeLevel.DARKENED_1) {
                    coalTotal++;
                } else if (color.shade == ArtMapPalette.ShadeLevel.DARKENED_2) {
                    coalTotal += 2;
                }
            }
        }
        List<Map.Entry<String, Integer>> sorted = new ArrayList<>(itemCounts.entrySet());
        sorted.sort(Comparator.<Map.Entry<String, Integer>>comparingInt(Map.Entry::getValue).reversed());
        for (Map.Entry<String, Integer> e : sorted) {
            String itemId = e.getKey();
            String name = itemNames.getOrDefault(itemId, itemId);
            this.materialsList.add(new MaterialEntry(name, itemId, e.getValue(), 0xFFFFFFFF));
        }
        if (feathersTotal > 0) {
            this.materialsList.add(new MaterialEntry("Feather", "minecraft:feather", feathersTotal, 0xFF77EEFF));
        }
        if (coalTotal > 0) {
            this.materialsList.add(new MaterialEntry("Coal", "minecraft:coal", coalTotal, 0xFFCCCCCC));
        }
        if (syncHighlighter) {
            List<String> ids = new ArrayList<>();
            for (MaterialEntry entry : this.materialsList) {
                if (entry.itemId != null && !entry.itemId.isEmpty()) {
                    ids.add(entry.itemId);
                }
            }
            MaterialHighlighter.replaceNeededItems(ids);
        }
    }

    private void saveCacheToDisk() {
        if (this.mappedGrid == null) return;
        try {
            Path cacheDir = AutoPaletteConfig.getCacheDir();
            CacheMeta meta = new CacheMeta();
            meta.imageRelativePath = this.selectedImagePath != null
                    ? ImageFileHelper.toRelativeString(AutoPaletteConfig.getImagesDir(), this.selectedImagePath)
                    : "";
            meta.imageName = this.selectedImageName;
            meta.resolution = this.mappedResolution;
            meta.originalWidth = this.cachedSourceWidth;
            meta.originalHeight = this.cachedSourceHeight;
            meta.uniqueColors = this.uniqueColorCount;

            byte[] gridBytes = new byte[this.mappedResolution * this.mappedResolution];
            int idx = 0;
            for (int y = 0; y < this.mappedResolution; y++) {
                for (int x = 0; x < this.mappedResolution; x++) {
                    ArtMapPalette.MappedColor c = this.mappedGrid[x][y];
                    int b = (c != null && c.baseEntry != null && c.shade != null)
                            ? (c.baseEntry.colorId * 4 + c.shade.jsonIndex)
                            : 0;
                    gridBytes[idx++] = (byte) b;
                }
            }
            Path tmpGrid = cacheDir.resolve("active_grid.bin.tmp");
            Files.write(tmpGrid, gridBytes);
            moveReplace(tmpGrid, GRID_FILE);

            Path tmpMeta = cacheDir.resolve("active_artmap.json.tmp");
            Files.writeString(tmpMeta, GSON.toJson(meta), StandardCharsets.UTF_8);
            moveReplace(tmpMeta, META_FILE);
        } catch (IOException e) {
            System.err.println("[AutoPalette] Failed to persist cache: " + e.getMessage());
        }
    }

    private static void moveReplace(Path src, Path dst) throws IOException {
        try {
            Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ignored) {
            Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * Returns the GPU texture ID for the mapped preview (lazily uploading/updating as needed).
     * Textures persist across screen open/close!
     */
    public ResourceLocation getMappedTextureId() {
        if (this.mappedPreviewImage == null) {
            return null;
        }
        if (this.mappedTextureDirty || this.mappedTexture == null) {
            this.mappedTexture = uploadBufferedImage(this.mappedPreviewImage, this.mappedTexture, MAPPED_TEX_ID, "autopalette_mapped");
            this.mappedTextureDirty = false;
        }
        return MAPPED_TEX_ID;
    }

    public ResourceLocation getOriginalTextureId() {
        if (this.originalPreviewImage == null) {
            return null;
        }
        if (this.originalTextureDirty || this.originalTexture == null) {
            this.originalTexture = uploadBufferedImage(this.originalPreviewImage, this.originalTexture, ORIGINAL_TEX_ID, "autopalette_original");
            this.originalTextureDirty = false;
        }
        return ORIGINAL_TEX_ID;
    }

    private static DynamicTexture uploadBufferedImage(BufferedImage img, DynamicTexture oldTex, ResourceLocation texId, String label) {
        NativeImage ni = new NativeImage(img.getWidth(), img.getHeight(), false);
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                int rgb = img.getRGB(x, y);
                int r = (rgb >> 16) & 0xFF;
                int g = (rgb >> 8) & 0xFF;
                int b = rgb & 0xFF;
                ni.setPixelABGR(x, y, 0xFF000000 | (b << 16) | (g << 8) | r);
            }
        }
        Minecraft mc = Minecraft.getInstance();
        if (oldTex != null) {
            mc.getTextureManager().release(texId);
        }
        DynamicTexture next = new DynamicTexture(() -> label, ni);
        mc.getTextureManager().register(texId, next);
        return next;
    }

    public static int countInPlayerInventory(String itemId) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || itemId == null || itemId.isEmpty()) {
            return 0;
        }
        int total = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.isEmpty()) continue;
            String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            if (MaterialHighlighter.matchesItem(id, itemId)) {
                total += stack.getCount();
            }
        }
        return total;
    }
}
