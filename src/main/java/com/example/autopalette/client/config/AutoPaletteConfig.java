package com.example.autopalette.client.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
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

    // Painting settings
    public int drawDelayTicks = 2;
    public boolean smoothCam = true;
    public float rotationSpeed = 30.0f;
    public int paintOrderIndex = 3; // Snake
    public boolean autoVerify = false;
    public boolean autoSave = false;
    public String saveName = "";

    // Image & Palette settings
    public String ditheringModeId = "FLOYD_STEINBERG";
    public int ditheringStrengthPercent = 100; // 25..150
    public boolean serpentineDithering = true;
    public String colorMetricId = "REDMEAN"; // RGB, REDMEAN, CIELAB
    public int canvasSizeIndex = 0; // 0=32, 1=64, 2=128
    public int imageFitIndex = 0; // 0=Fit, 1=Fill, 2=Stretch
    public boolean dyesOnly = false;
    public int maxColorsIndex = 0; // 0=Unlimited, 1=32, 2=16, 3=8

    // UI & Browser settings
    public int activeTab = 0; // 0=Settings, 1=Materials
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
    public boolean discordNotifyOnStop = false;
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
        this.rotationSpeed = Math.max(5.0f, Math.min(180.0f, this.rotationSpeed));
        this.paintOrderIndex = Math.max(0, Math.min(4, this.paintOrderIndex));
        this.ditheringStrengthPercent = Math.max(25, Math.min(150, this.ditheringStrengthPercent));
        this.canvasSizeIndex = Math.max(0, Math.min(2, this.canvasSizeIndex));
        this.imageFitIndex = Math.max(0, Math.min(2, this.imageFitIndex));
        this.maxColorsIndex = Math.max(0, Math.min(3, this.maxColorsIndex));
        this.activeTab = this.activeTab == 1 ? 1 : 0;
        if (this.ditheringModeId == null || this.ditheringModeId.isBlank()) this.ditheringModeId = "FLOYD_STEINBERG";
        if (this.colorMetricId == null || this.colorMetricId.isBlank()) this.colorMetricId = "REDMEAN";
        if (this.saveName == null) this.saveName = "";
        if (this.currentSubfolder == null) this.currentSubfolder = "";
        if (this.lastSelectedImagePath == null) this.lastSelectedImagePath = "";
        if (this.highlightFocusItemId == null) this.highlightFocusItemId = "";
        if (this.cachedNeededItemIds == null) this.cachedNeededItemIds = new HashSet<>();
        if (this.discordWebhookUrl == null) this.discordWebhookUrl = "";
        if (this.discordCustomUsername == null || this.discordCustomUsername.isBlank()) this.discordCustomUsername = "AutoPalette";
        if (this.discordMentionText == null) this.discordMentionText = "";
        this.splitterCols = Math.max(1, Math.min(10, this.splitterCols));
        this.splitterRows = Math.max(1, Math.min(10, this.splitterRows));
        if (this.splitterFitMode == null || this.splitterFitMode.isBlank()) this.splitterFitMode = "FILL_CROP";
        if (this.splitterTileSize != 0 && this.splitterTileSize != 32 && this.splitterTileSize != 64 && this.splitterTileSize != 128) {
            this.splitterTileSize = 128;
        }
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
