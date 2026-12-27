package com.example.autopalette.client.config;

import com.example.autopalette.client.palette.PaletteFilterHelper;
import com.example.autopalette.client.util.ImageSplitter;
import com.example.autopalette.client.util.ProgressMilestoneTracker;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;

public final class AutoPaletteConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_DIR = FabricLoader.getInstance().getConfigDir().resolve("autopalette");
    private static final Path IMAGES_DIR = CONFIG_DIR.resolve("images");
    private static final Path EXPORTS_DIR = CONFIG_DIR.resolve("exports");
    private static final Path CACHE_DIR = CONFIG_DIR.resolve("cache");
    private static final Path CONFIG_FILE = CONFIG_DIR.resolve("config.json");

    private static AutoPaletteConfig instance;

    public static final int[] TURBO_BURST_PRESETS = {2, 3, 4, 6, 8, 12, 16};

    public static final class ContainerPos {
        public int x;
        public int y;
        public int z;
        public String dimension = "minecraft:overworld";
        public String label = "";

        public ContainerPos() {
        }

        public ContainerPos(int x, int y, int z, String dimension, String label) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.dimension = (dimension == null || dimension.isBlank()) ? "minecraft:overworld" : dimension;
            this.label = label == null ? "" : label;
        }

        public boolean sameBlock(int ox, int oy, int oz, String dim) {
            String d1 = (this.dimension == null || this.dimension.isBlank()) ? "minecraft:overworld" : this.dimension;
            String d2 = (dim == null || dim.isBlank()) ? "minecraft:overworld" : dim;
            return this.x == ox && this.y == oy && this.z == oz && d1.equals(d2);
        }

        public String shortCoords() {
            return "(" + this.x + "," + this.y + "," + this.z + ")";
        }
    }

    // Painting settings
    public String speedMode = "TURBO_AUTO"; // DELAY, TURBO_AUTO, TURBO_BURST
    public int drawDelayTicks = 0;
    public int turboClicksPerTick = 4;
    public boolean turboFlowLines = true;
    public boolean turboBucketFill = true;
    public boolean smoothCam = false;
    public float rotationSpeed = 30.0f;
    public int paintOrderIndex = 5; // Turbo-Optimized
    public boolean autoVerify = true;
    public boolean autoSave = false;
    public String saveName = "";

    // Automation settings
    public boolean infinitePaint = true;
    public boolean autoOffhandCanvas = true;
    public boolean autoTitleEnabled = false;
    public String autoTitleCustomWord = "";
    public boolean openContainersNoLook = true;
    public List<ContainerPos> supplyContainers = new ArrayList<>();
    public ContainerPos outputContainer = null;
    public String batchFolderRelative = "";
    public int batchStartIndex = 0;
    public boolean batchCustomSelectionActive = false;
    public List<String> batchSelectedFiles = new ArrayList<>();

    // Image & Palette settings
    public String ditheringModeId = "FLOYD_STEINBERG";
    public int ditheringStrengthPercent = 100; // 25..150
    public boolean serpentineDithering = true;
    public String colorMetricId = "REDMEAN"; // RGB, REDMEAN, CIELAB
    public int canvasSizeIndex = 0; // 0=32, 1=64, 2=128
    public int imageFitIndex = 0; // 0=Fit, 1=Fill, 2=Stretch
    public boolean dyesOnly = false;
    public int maxColorsIndex = 0; // 0=Unlimited, 1=32, 2=16, 3=8
    public String materialFilterMode = "ALL"; // ALL, EXCLUDE, ALLOW_ONLY
    public Set<String> disabledMaterialIds = new HashSet<>();
    public Set<String> allowedMaterialIds = new HashSet<>();
    public boolean allowCoalShading = true;
    public boolean allowFeatherShading = true;
    public boolean soundAlerts = true;

    // UI & Browser settings
    public int activeTab = 0; // 0=Settings, 1=Materials, 2=Auto
    public boolean showDirectoryPreviews = true;
    public boolean showMappedPreview = true;
    public boolean materialsMissingOnly = false;
    public String currentSubfolder = "";
    public String lastSelectedImagePath = "";

    // Material Highlighting persistence
    public boolean highlightActive = false;
    public String highlightFocusItemId = ""; // empty = highlight all needed
    public Set<String> cachedNeededItemIds = new HashSet<>();

    // Discord Webhook settings
    public String discordWebhookUrl = "";
    public boolean discordWebhookEnabled = false;
    public boolean discordNotifyOnFinish = true;
    public boolean discordNotifyOnMissingItem = true;
    public boolean discordNotifyOnStop = true;
    public boolean discordNotifyOnDisconnect = true;
    public boolean discordNotifyOnStartNext = true;
    public boolean discordNotifyBatchEvents = true;
    public int discordProgressIntervalPercent = 50; // 0=Off, 50, 25, 20, 10
    public int discordTimeIntervalMinutes = 0; // 0=Off, 5, 10, 15, 30, 60
    public boolean discordPingOnProgress = false;
    public boolean discordIncludeStats = true;
    public String discordCustomUsername = "AutoPalette";
    public String discordMentionText = "";

    // Image Splitter settings
    public int splitterCols = 2;
    public int splitterRows = 2;
    public String splitterFitMode = "FILL_CROP"; // FILL_CROP, FIT_PAD, STRETCH
    public int splitterTileSize = 0; // 0=Full Original, or 32, 64, 128

    public static AutoPaletteConfig get() {
        if (instance == null) {
            instance = load();
        }
        return instance;
    }

    public static Path getConfigDir() {
        return ensureDir(CONFIG_DIR);
    }

    public static Path getImagesDir() {
        return ensureDir(IMAGES_DIR);
    }

    public static Path getExportsDir() {
        return ensureDir(EXPORTS_DIR);
    }

    public static Path getCacheDir() {
        return ensureDir(CACHE_DIR);
    }

    private static Path ensureDir(Path dir) {
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            System.err.println("[AutoPalette] Failed to create directory " + dir + ": " + e.getMessage());
        }
        return dir;
    }

    private static AutoPaletteConfig load() {
        ensureDir(CONFIG_DIR);
        ensureDir(IMAGES_DIR);
        ensureDir(CACHE_DIR);
        if (Files.isRegularFile(CONFIG_FILE)) {
            try (Reader reader = Files.newBufferedReader(CONFIG_FILE, StandardCharsets.UTF_8)) {
                AutoPaletteConfig loaded = GSON.fromJson(reader, AutoPaletteConfig.class);
                if (loaded != null) {
                    loaded.sanitize();
                    return loaded;
                }
            } catch (Exception e) {
                System.err.println("[AutoPalette] Failed to load config.json, using defaults: " + e.getMessage());
            }
        }
        AutoPaletteConfig defaults = new AutoPaletteConfig();
        defaults.save();
        return defaults;
    }

    public void sanitize() {
        this.drawDelayTicks = Math.max(0, Math.min(20, this.drawDelayTicks));
        if (this.speedMode == null || this.speedMode.isBlank()) {
            this.speedMode = "TURBO_AUTO";
        } else if ("DELAY".equalsIgnoreCase(this.speedMode)) {
            this.speedMode = "DELAY";
        } else if ("TURBO_BURST".equalsIgnoreCase(this.speedMode)) {
            this.speedMode = "TURBO_BURST";
        } else {
            this.speedMode = "TURBO_AUTO";
        }
        this.turboClicksPerTick = snapTurboPreset(this.turboClicksPerTick);
        this.rotationSpeed = Math.max(5.0f, Math.min(180.0f, this.rotationSpeed));
        this.paintOrderIndex = Math.max(0, Math.min(5, this.paintOrderIndex));
        this.ditheringStrengthPercent = Math.max(25, Math.min(150, this.ditheringStrengthPercent));
        this.canvasSizeIndex = Math.max(0, Math.min(2, this.canvasSizeIndex));
        this.imageFitIndex = Math.max(0, Math.min(2, this.imageFitIndex));
        this.maxColorsIndex = Math.max(0, Math.min(3, this.maxColorsIndex));
        this.materialFilterMode = PaletteFilterHelper.normalizeMode(this.materialFilterMode);
        this.disabledMaterialIds = sanitizeItemIdSet(this.disabledMaterialIds);
        this.allowedMaterialIds = sanitizeItemIdSet(this.allowedMaterialIds);
        this.activeTab = Math.max(0, Math.min(2, this.activeTab));
        if (this.ditheringModeId == null || this.ditheringModeId.isBlank()) this.ditheringModeId = "FLOYD_STEINBERG";
        if (this.colorMetricId == null || this.colorMetricId.isBlank()) this.colorMetricId = "REDMEAN";
        if (this.saveName == null) this.saveName = "";
        if (this.autoTitleCustomWord == null) this.autoTitleCustomWord = "";
        if (this.batchFolderRelative == null) this.batchFolderRelative = "";
        this.batchStartIndex = Math.max(0, this.batchStartIndex);
        if (this.batchSelectedFiles == null) {
            this.batchSelectedFiles = new ArrayList<>();
        } else {
            List<String> cleanedFiles = new ArrayList<>();
            Set<String> seenLower = new HashSet<>();
            for (String f : this.batchSelectedFiles) {
                if (f == null || f.isBlank()) continue;
                String trimmed = f.trim();
                String lower = trimmed.toLowerCase(java.util.Locale.ROOT);
                if (seenLower.add(lower)) {
                    cleanedFiles.add(trimmed);
                }
            }
            this.batchSelectedFiles = cleanedFiles;
        }
        if (this.supplyContainers == null) {
            this.supplyContainers = new ArrayList<>();
        } else {
            List<ContainerPos> cleaned = new ArrayList<>();
            for (ContainerPos cp : this.supplyContainers) {
                if (cp == null) continue;
                if (cp.dimension == null || cp.dimension.isBlank()) cp.dimension = "minecraft:overworld";
                if (cp.label == null) cp.label = "";
                cleaned.add(cp);
            }
            this.supplyContainers = cleaned;
        }
        if (this.outputContainer != null) {
            if (this.outputContainer.dimension == null || this.outputContainer.dimension.isBlank()) {
                this.outputContainer.dimension = "minecraft:overworld";
            }
            if (this.outputContainer.label == null) {
                this.outputContainer.label = "";
            }
        }
        if (this.currentSubfolder == null) this.currentSubfolder = "";
        if (this.lastSelectedImagePath == null) this.lastSelectedImagePath = "";
        if (this.highlightFocusItemId == null) this.highlightFocusItemId = "";
        if (this.cachedNeededItemIds == null) this.cachedNeededItemIds = new HashSet<>();
        if ("minecraft:white_dye".equals(this.highlightFocusItemId)) {
            this.highlightFocusItemId = "minecraft:bone_meal";
        }
        if (this.cachedNeededItemIds.remove("minecraft:white_dye")) {
            this.cachedNeededItemIds.add("minecraft:bone_meal");
        }
        if (this.discordWebhookUrl == null) this.discordWebhookUrl = "";
        this.discordProgressIntervalPercent = ProgressMilestoneTracker.snapProgressInterval(this.discordProgressIntervalPercent);
        this.discordTimeIntervalMinutes = ProgressMilestoneTracker.snapTimeInterval(this.discordTimeIntervalMinutes);
        if (this.discordCustomUsername == null || this.discordCustomUsername.isBlank()) this.discordCustomUsername = "AutoPalette";
        if (this.discordMentionText == null) this.discordMentionText = "";
        this.splitterCols = Math.max(1, Math.min(ImageSplitter.MAX_GRID_DIM, this.splitterCols));
        this.splitterRows = Math.max(1, Math.min(ImageSplitter.MAX_GRID_DIM, this.splitterRows));
        if (this.splitterFitMode == null || this.splitterFitMode.isBlank()) this.splitterFitMode = "FILL_CROP";
        if (this.splitterTileSize != 0 && this.splitterTileSize != 32 && this.splitterTileSize != 64 && this.splitterTileSize != 128) {
            this.splitterTileSize = 128;
        }
    }

    private static Set<String> sanitizeItemIdSet(Set<String> raw) {
        Set<String> cleaned = new HashSet<>();
        if (raw == null) {
            return cleaned;
        }
        for (String id : raw) {
            if (id == null || id.isBlank()) continue;
            String trimmed = id.trim();
            if ("minecraft:white_dye".equals(trimmed)) {
                trimmed = "minecraft:bone_meal";
            }
            cleaned.add(trimmed);
        }
        return cleaned;
    }

    private static int snapTurboPreset(int value) {
        int best = TURBO_BURST_PRESETS[0];
        int bestDiff = Math.abs(value - best);
        for (int preset : TURBO_BURST_PRESETS) {
            int diff = Math.abs(value - preset);
            if (diff < bestDiff) {
                best = preset;
                bestDiff = diff;
            }
        }
        return best;
    }

    public boolean isTurboMode() {
        return !"DELAY".equalsIgnoreCase(this.speedMode);
    }

    public String getSpeedLabel() {
        if ("TURBO_AUTO".equalsIgnoreCase(this.speedMode)) {
            return "AUTO";
        }
        if ("TURBO_BURST".equalsIgnoreCase(this.speedMode)) {
            return this.turboClicksPerTick + "x/t";
        }
        return this.drawDelayTicks + "t";
    }

    public void stepSpeedFaster() {
        if ("DELAY".equalsIgnoreCase(this.speedMode)) {
            if (this.drawDelayTicks > 0) {
                this.drawDelayTicks--;
            } else {
                this.speedMode = "TURBO_AUTO";
            }
        } else if ("TURBO_AUTO".equalsIgnoreCase(this.speedMode)) {
            this.speedMode = "TURBO_BURST";
            this.turboClicksPerTick = TURBO_BURST_PRESETS[0];
        } else {
            int cur = snapTurboPreset(this.turboClicksPerTick);
            for (int preset : TURBO_BURST_PRESETS) {
                if (preset > cur) {
                    this.turboClicksPerTick = preset;
                    break;
                }
            }
        }
        this.save();
    }

    public void stepSpeedSlower() {
        if ("TURBO_BURST".equalsIgnoreCase(this.speedMode)) {
            int cur = snapTurboPreset(this.turboClicksPerTick);
            if (cur <= TURBO_BURST_PRESETS[0]) {
                this.speedMode = "TURBO_AUTO";
            } else {
                int prev = TURBO_BURST_PRESETS[0];
                for (int preset : TURBO_BURST_PRESETS) {
                    if (preset >= cur) {
                        break;
                    }
                    prev = preset;
                }
                this.turboClicksPerTick = prev;
            }
        } else if ("TURBO_AUTO".equalsIgnoreCase(this.speedMode)) {
            this.speedMode = "DELAY";
            this.drawDelayTicks = 0;
        } else {
            if (this.drawDelayTicks < 20) {
                this.drawDelayTicks++;
            }
        }
        this.save();
    }

    public synchronized void save() {
        this.sanitize();
        ensureDir(CONFIG_DIR);
        Path tempFile = CONFIG_DIR.resolve("config.json.tmp");
        try {
            Files.writeString(tempFile, GSON.toJson(this), StandardCharsets.UTF_8);
            try {
                Files.move(tempFile, CONFIG_FILE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicFallback) {
                Files.move(tempFile, CONFIG_FILE, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            System.err.println("[AutoPalette] Failed to save config.json: " + e.getMessage());
        }
    }

    public boolean isWebhookConfigured() {
        return this.discordWebhookEnabled && this.discordWebhookUrl != null && !this.discordWebhookUrl.trim().isEmpty();
    }
}
