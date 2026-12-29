package com.example.autopalette.client.gui;

import com.example.autopalette.client.automation.EtaPredictor;
import com.example.autopalette.client.config.AutoPaletteConfig;
import com.example.autopalette.client.palette.ArtMapPalette;
import com.example.autopalette.client.palette.DitherEngine;
import com.example.autopalette.client.palette.PaletteFilterHelper;
import com.example.autopalette.client.state.ArtMapCache;
import com.example.autopalette.client.util.FolderMosaicHelper;
import com.example.autopalette.client.util.ImageFileHelper;
import com.example.autopalette.client.util.ImageSplitter;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * Large interactive modal that stitches all image tiles in a folder into one mosaic
 * preview using {@link FolderMosaicHelper}, with a collapsible live dithering/settings
 * sidebar and instant A/B blink comparison (Pin A vs. Live).
 */
public class FolderPreviewScreen extends ScaledPanelScreen {
    private static final int PANEL_W = 468;
    private static final int PANEL_H = 256;

    private static final int SIDE_X = 8;
    private static final int SIDE_Y = 42;
    private static final int SIDE_W = 136;
    private static final int SIDE_H = 192;

    private static final int VP_Y = 42;
    private static final int VP_H = 192;

    private static final int PICKER_X = 11;
    private static final int PICKER_Y = 63;
    private static final int PICKER_W = 130;
    private static final int PICKER_H = 168;
    private static final int PICKER_ROW_H = 15;

    private static final int[] STRENGTH_STEPS = {25, 50, 75, 100, 125, 150};

    private static final int MAX_TEX_DIM = 2048;
    private static final int CHECK_DARK_ABGR = 0xFF1A1D22;
    private static final int CHECK_LIGHT_ABGR = 0xFF23272F;
    private static final Identifier MOSAIC_TEX_ID = Identifier.fromNamespaceAndPath("autopalette", "folder_mosaic_preview");
    private static final Identifier PIN_A_TEX_ID = Identifier.fromNamespaceAndPath("autopalette", "folder_mosaic_pin_a");

    private final DrawScreen parent;
    private final Path folder;
    private final List<Path> sortedImages;

    private FolderMosaicHelper.GridLayout layout;
    private boolean manualGrid = false;
    private boolean showMapped;
    private boolean showGrid = true;
    private boolean showSettingsPanel = true;
    private boolean showDitherPicker = false;
    private int ditherPickerScroll = 0;
    private boolean settingsChanged = false;
    private boolean pendingRerender = false;

    private double zoom = 1.0;
    private double panX = 0.0;
    private double panY = 0.0;
    private boolean dragging = false;
    private boolean dragMoved = false;
    private double dragStartX = 0.0;
    private double dragStartY = 0.0;
    private double dragStartPanX = 0.0;
    private double dragStartPanY = 0.0;

    private final AtomicInteger renderGen = new AtomicInteger(0);
    private final Object pinLock = new Object();
    private volatile boolean closed = false;
    private volatile boolean rendering = false;
    private volatile int renderedTiles = 0;
    private volatile int totalRenderTiles = 0;
    private volatile int cellPxUsed = 0;
    private volatile int uniqueDyeCount = 0;
    private volatile long estimatedTotalMs = -1L;
    private volatile String renderError = "";

    private DynamicTexture mosaicTexture = null;
    private int texW = 0;
    private int texH = 0;
    private boolean hasTexture = false;

    private int[] latestAbgr = null;
    private int latestW = 0;
    private int latestH = 0;
    private String latestLabel = "";

    private DynamicTexture pinATexture = null;
    private int pinnedW = 0;
    private int pinnedH = 0;
    private boolean hasPinA = false;
    private boolean viewingPinA = false;
    private String pinnedLabel = "";

    private int hoveredRow = -1;
    private int hoveredCol = -1;

    // Toolbar widgets
    private Button optsBtn;
    private Button viewModeBtn;
    private Button gridBtn;
    private Button colsMinusBtn;
    private Button colsPlusBtn;
    private Button rowsMinusBtn;
    private Button rowsPlusBtn;
    private Button autoGridBtn;
    private Button zoomOutBtn;
    private Button zoomInBtn;
    private Button resetViewBtn;

    // Sidebar settings widgets
    private Button ditherPrevBtn;
    private Button ditherModeBtn;
    private Button ditherNextBtn;
    private Button strengthMinusBtn;
    private Button strengthPlusBtn;
    private Button secondaryDitherBtn;
    private Button canvasSizeBtn;
    private Button imageFitBtn;
    private Button maxColorsBtn;
    private Button dyesOnlyBtn;
    private Button coalBtn;
    private Button featherBtn;
    private Button paletteBtn;
    private Button pinABtn;
    private Button compareABtn;

    private record TileJob(int row, int col, Path path) {
    }

    public FolderPreviewScreen(DrawScreen parent, Path folder) {
        super(Component.literal("Folder Mosaic Preview"), PANEL_W, PANEL_H);
        this.parent = parent;
        this.folder = folder;
        this.sortedImages = ImageFileHelper.listImagesInFolder(folder);
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        this.showMapped = cfg.showMappedPreview;
        this.layout = FolderMosaicHelper.detectLayout(this.folder, this.sortedImages, cfg.splitterCols, cfg.splitterRows);
    }

    private int vpX() {
        return this.showSettingsPanel ? 148 : 8;
    }

    private int vpW() {
        return this.showSettingsPanel ? 312 : 452;
    }

    public void onExternalSettingsChanged() {
        this.settingsChanged = true;
        this.showMapped = true;
        this.viewingPinA = false;
        this.pendingRerender = true;
    }

    @Override
    protected void initPanel() {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        int y = 22;
        int h = 17;

        // Compact Top Toolbar (x=8..460)
        this.optsBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            this.showSettingsPanel = !this.showSettingsPanel;
            if (!this.showSettingsPanel) {
                this.showDitherPicker = false;
            }
            this.computeDrawRect();
            this.updateLabels();
            this.updateVisibility();
        }).bounds(8, y, 48, h).build());

        this.viewModeBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            this.showMapped = !this.showMapped;
            this.viewingPinA = false;
            this.updateLabels();
            this.updateVisibility();
            this.startAsyncRender();
        }).bounds(58, y, 78, h).build());

        this.gridBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            this.showGrid = !this.showGrid;
            this.updateLabels();
        }).bounds(138, y, 48, h).build());

        this.colsMinusBtn = this.addRenderableWidget(Button.builder(Component.literal("-"), b ->
                this.adjustManualGrid(-(Minecraft.getInstance().hasShiftDown() ? 5 : 1), 0))
                .bounds(189, y, 13, h).build());

        this.colsPlusBtn = this.addRenderableWidget(Button.builder(Component.literal("+"), b ->
                this.adjustManualGrid(Minecraft.getInstance().hasShiftDown() ? 5 : 1, 0))
                .bounds(221, y, 13, h).build());

        this.rowsMinusBtn = this.addRenderableWidget(Button.builder(Component.literal("-"), b ->
                this.adjustManualGrid(0, -(Minecraft.getInstance().hasShiftDown() ? 5 : 1)))
                .bounds(243, y, 13, h).build());

        this.rowsPlusBtn = this.addRenderableWidget(Button.builder(Component.literal("+"), b ->
                this.adjustManualGrid(0, Minecraft.getInstance().hasShiftDown() ? 5 : 1))
                .bounds(275, y, 13, h).build());

        this.autoGridBtn = this.addRenderableWidget(Button.builder(Component.literal("Auto"), b -> {
            AutoPaletteConfig cur = AutoPaletteConfig.get();
            this.manualGrid = false;
            this.viewingPinA = false;
            this.layout = FolderMosaicHelper.detectLayout(this.folder, this.sortedImages, cur.splitterCols, cur.splitterRows);
            this.resetView();
            this.updateLabels();
            this.startAsyncRender();
        }).bounds(290, y, 32, h).build());

        this.zoomOutBtn = this.addRenderableWidget(Button.builder(Component.literal("-"), b ->
                this.zoomBy(1.0 / 1.25, this.vpX() + this.vpW() * 0.5, VP_Y + VP_H * 0.5))
                .bounds(325, y, 14, h).build());

        this.zoomInBtn = this.addRenderableWidget(Button.builder(Component.literal("+"), b ->
                this.zoomBy(1.25, this.vpX() + this.vpW() * 0.5, VP_Y + VP_H * 0.5))
                .bounds(369, y, 14, h).build());

        this.resetViewBtn = this.addRenderableWidget(Button.builder(Component.literal("Reset"), b -> this.resetView())
                .bounds(385, y, 36, h).build());

        this.addRenderableWidget(Button.builder(Component.literal("Back"), b -> this.onClose())
                .bounds(423, y, 37, h).build());

        // Settings Sidebar (x=11..141, y=45..171)
        this.ditherPrevBtn = this.addRenderableWidget(Button.builder(Component.literal("<"), b -> {
            DitherEngine.DitheringMode mode = DitherEngine.DitheringMode.byId(cfg.ditheringModeId).prev();
            cfg.ditheringModeId = mode.name();
            this.onSettingModified();
        }).bounds(11, 45, 14, 16).build());

        this.ditherModeBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            this.showDitherPicker = !this.showDitherPicker;
            this.updateVisibility();
        }).bounds(26, 45, 100, 16).build());

        this.ditherNextBtn = this.addRenderableWidget(Button.builder(Component.literal(">"), b -> {
            DitherEngine.DitheringMode mode = DitherEngine.DitheringMode.byId(cfg.ditheringModeId).next();
            cfg.ditheringModeId = mode.name();
            this.onSettingModified();
        }).bounds(127, 45, 14, 16).build());

        this.strengthMinusBtn = this.addRenderableWidget(Button.builder(Component.literal("-"), b -> this.stepStrength(-1))
                .bounds(11, 63, 13, 16).build());

        this.strengthPlusBtn = this.addRenderableWidget(Button.builder(Component.literal("+"), b -> this.stepStrength(1))
                .bounds(56, 63, 13, 16).build());

        this.secondaryDitherBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            DitherEngine.DitheringMode mode = DitherEngine.DitheringMode.byId(cfg.ditheringModeId);
            if (mode.supportsSerpentine) {
                cfg.serpentineDithering = !cfg.serpentineDithering;
            } else {
                cfg.colorMetricId = DitherEngine.ColorMetric.byId(cfg.colorMetricId).next().name();
            }
            this.onSettingModified();
        }).bounds(71, 63, 70, 16).build());

        this.canvasSizeBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.canvasSizeIndex = (cfg.canvasSizeIndex + 1) % ArtMapCache.CANVAS_SIZES.length;
            this.onSettingModified();
        }).bounds(11, 81, 64, 16).build());

        this.imageFitBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.imageFitIndex = (cfg.imageFitIndex + 1) % ArtMapCache.IMAGE_FITS.length;
            this.onSettingModified();
        }).bounds(77, 81, 64, 16).build());

        this.maxColorsBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.maxColorsIndex = (cfg.maxColorsIndex + 1) % ArtMapCache.COLOR_LIMITS.length;
            this.onSettingModified();
        }).bounds(11, 99, 64, 16).build());

        this.dyesOnlyBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.dyesOnly = !cfg.dyesOnly;
            this.onSettingModified();
        }).bounds(77, 99, 64, 16).build());

        this.coalBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.allowCoalShading = !cfg.allowCoalShading;
            this.onSettingModified();
        }).bounds(11, 117, 64, 16).build());

        this.featherBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.allowFeatherShading = !cfg.allowFeatherShading;
            this.onSettingModified();
        }).bounds(77, 117, 64, 16).build());

        this.paletteBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            this.showDitherPicker = false;
            Minecraft.getInstance().gui.setScreen(new PaletteFilterScreen(this));
        }).bounds(11, 135, 130, 16).build());

        this.pinABtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> this.pinCurrentAsA())
                .bounds(11, 155, 64, 16).build());

        this.compareABtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            if (this.hasPinA) {
                this.viewingPinA = !this.viewingPinA;
                this.updateLabels();
            }
        }).bounds(77, 155, 64, 16).build());

        this.updateLabels();
        this.updateVisibility();
        if (this.pendingRerender || (!this.hasTexture && !this.rendering)) {
            this.pendingRerender = false;
            this.startAsyncRender();
        }
    }

    private void stepStrength(int delta) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        int idx = 3;
        for (int i = 0; i < STRENGTH_STEPS.length; i++) {
            if (STRENGTH_STEPS[i] >= cfg.ditheringStrengthPercent) {
                idx = i;
                break;
            }
        }
        int nextIdx = Math.max(0, Math.min(STRENGTH_STEPS.length - 1, idx + delta));
        if (STRENGTH_STEPS[nextIdx] != cfg.ditheringStrengthPercent) {
            cfg.ditheringStrengthPercent = STRENGTH_STEPS[nextIdx];
            this.onSettingModified();
        }
    }

    private void onSettingModified() {
        AutoPaletteConfig.get().save();
        this.settingsChanged = true;
        this.showMapped = true;
        this.viewingPinA = false;
        this.updateLabels();
        this.updateVisibility();
        this.startAsyncRender();
    }

    private void pinCurrentAsA() {
        int[] snap;
        int w;
        int h;
        String label;
        synchronized (this.pinLock) {
            if (this.latestAbgr == null || this.latestW <= 0 || this.latestH <= 0) {
                return;
            }
            snap = this.latestAbgr.clone();
            w = this.latestW;
            h = this.latestH;
            label = this.latestLabel;
        }
        NativeImage ni = new NativeImage(w, h, false);
        for (int y = 0; y < h; y++) {
            int rowBase = y * w;
            for (int x = 0; x < w; x++) {
                ni.setPixelABGR(x, y, snap[rowBase + x]);
            }
        }
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (this.closed) {
                ni.close();
                return;
            }
            if (this.pinATexture != null) {
                mc.getTextureManager().release(PIN_A_TEX_ID);
                this.pinATexture = null;
            }
            this.pinATexture = new DynamicTexture(() -> "autopalette_folder_mosaic_pin_a", ni);
            mc.getTextureManager().register(PIN_A_TEX_ID, this.pinATexture);
            this.pinnedW = w;
            this.pinnedH = h;
            this.pinnedLabel = label;
            this.hasPinA = true;
            this.viewingPinA = false;
            this.updateLabels();
            this.updateVisibility();
        });
    }

    private static String buildShortLabel(boolean mapped, ArtMapCache.QuantizeSettings settings) {
        if (!mapped) {
            return "Original";
        }
        DitherEngine.DitheringMode mode = settings.ditherMode();
        String name = mode.displayName;
        int space = name.indexOf(' ');
        String shortName = (name.length() > 10 && space > 2) ? name.substring(0, space) : name;
        if (shortName.length() > 10) {
            shortName = shortName.substring(0, 10);
        }
        if (mode.supportsStrength) {
            return shortName + " " + settings.ditheringStrengthPercent() + "%";
        }
        return shortName;
    }

    private void adjustManualGrid(int dCols, int dRows) {
        int nextCols = Math.max(1, Math.min(ImageSplitter.MAX_GRID_DIM, this.layout.cols() + dCols));
        int nextRows = Math.max(1, Math.min(ImageSplitter.MAX_GRID_DIM, this.layout.rows() + dRows));
        if (nextCols == this.layout.cols() && nextRows == this.layout.rows() && this.manualGrid) {
            return;
        }
        this.manualGrid = true;
        this.viewingPinA = false;
        this.layout = FolderMosaicHelper.buildManualLayout(this.sortedImages, nextCols, nextRows);
        this.resetView();
        this.updateLabels();
        this.startAsyncRender();
    }

    private void resetView() {
        this.zoom = 1.0;
        this.panX = 0.0;
        this.panY = 0.0;
    }

    private void updateLabels() {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        DitherEngine.DitheringMode mode = DitherEngine.DitheringMode.byId(cfg.ditheringModeId);

        if (this.optsBtn != null) {
            this.optsBtn.setMessage(Component.literal("Opts:" + (this.showSettingsPanel ? "§aY" : "§7N")));
        }
        if (this.viewModeBtn != null) {
            this.viewModeBtn.setMessage(Component.literal(this.showMapped ? "§bMapped" : "§eOriginal"));
        }
        if (this.gridBtn != null) {
            this.gridBtn.setMessage(Component.literal("Grid:" + (this.showGrid ? "§aY" : "§7N")));
        }
        if (this.autoGridBtn != null) {
            this.autoGridBtn.active = this.manualGrid;
        }
        if (this.colsMinusBtn != null) {
            this.colsMinusBtn.active = this.layout.cols() > 1;
        }
        if (this.colsPlusBtn != null) {
            this.colsPlusBtn.active = this.layout.cols() < ImageSplitter.MAX_GRID_DIM;
        }
        if (this.rowsMinusBtn != null) {
            this.rowsMinusBtn.active = this.layout.rows() > 1;
        }
        if (this.rowsPlusBtn != null) {
            this.rowsPlusBtn.active = this.layout.rows() < ImageSplitter.MAX_GRID_DIM;
        }

        if (this.ditherModeBtn != null) {
            String shortDither = mode.displayName;
            if (this.font.width(shortDither + " ▼") > 92) {
                while (shortDither.length() > 4 && this.font.width(shortDither + ".. ▼") > 92) {
                    shortDither = shortDither.substring(0, shortDither.length() - 1);
                }
                shortDither = shortDither + "..";
            }
            this.ditherModeBtn.setMessage(Component.literal(shortDither + " ▼"));
        }
        if (this.secondaryDitherBtn != null) {
            if (mode.supportsSerpentine) {
                this.secondaryDitherBtn.setMessage(Component.literal("Serp:" + (cfg.serpentineDithering ? "§aON" : "§7OFF")));
            } else {
                boolean fixedMetric = mode == DitherEngine.DitheringMode.NONE_NEAREST
                        || mode == DitherEngine.DitheringMode.NONE_PERCEPTUAL
                        || mode == DitherEngine.DitheringMode.NONE_CIELAB;
                DitherEngine.ColorMetric metric = DitherEngine.ColorMetric.byId(cfg.colorMetricId);
                this.secondaryDitherBtn.setMessage(Component.literal(fixedMetric ? "Auto" : metric.label));
            }
        }
        if (this.canvasSizeBtn != null) {
            this.canvasSizeBtn.setMessage(Component.literal("Res:" + ArtMapCache.CANVAS_SIZES[cfg.canvasSizeIndex]));
        }
        if (this.imageFitBtn != null) {
            this.imageFitBtn.setMessage(Component.literal("Fit:" + ArtMapCache.IMAGE_FITS[cfg.imageFitIndex]));
        }
        if (this.maxColorsBtn != null) {
            int limit = ArtMapCache.COLOR_LIMITS[cfg.maxColorsIndex];
            this.maxColorsBtn.setMessage(Component.literal("Max:" + (limit == -1 ? "All" : String.valueOf(limit))));
        }
        if (this.dyesOnlyBtn != null) {
            this.dyesOnlyBtn.setMessage(Component.literal("Dyes:" + (cfg.dyesOnly ? "§aON" : "§7OFF")));
        }
        if (this.coalBtn != null) {
            this.coalBtn.setMessage(Component.literal("Coal:" + (cfg.allowCoalShading ? "§aON" : "§cOFF")));
        }
        if (this.featherBtn != null) {
            this.featherBtn.setMessage(Component.literal("Fthr:" + (cfg.allowFeatherShading ? "§aON" : "§cOFF")));
        }
        if (this.paletteBtn != null) {
            String badge = PaletteFilterHelper.shortBadge(
                    cfg.materialFilterMode, cfg.disabledMaterialIds, cfg.allowedMaterialIds,
                    cfg.allowCoalShading, cfg.allowFeatherShading
            );
            this.paletteBtn.setMessage(Component.literal("Palette".equals(badge) ? "Palette Filter..." : "Palette: " + badge));
        }
        if (this.pinABtn != null) {
            this.pinABtn.setMessage(Component.literal(this.hasPinA ? "Re-Pin A" : "Pin A"));
        }
        if (this.compareABtn != null) {
            if (!this.hasPinA) {
                this.compareABtn.setMessage(Component.literal("§7View A/B"));
            } else {
                this.compareABtn.setMessage(Component.literal(this.viewingPinA ? "View:§ePinA" : "View:§aLive"));
            }
        }
    }

    private void updateVisibility() {
        boolean side = this.showSettingsPanel;
        boolean sideControls = side && !this.showDitherPicker;
        DitherEngine.DitheringMode mode = DitherEngine.DitheringMode.byId(AutoPaletteConfig.get().ditheringModeId);
        boolean fixedMetric = mode == DitherEngine.DitheringMode.NONE_NEAREST
                || mode == DitherEngine.DitheringMode.NONE_PERCEPTUAL
                || mode == DitherEngine.DitheringMode.NONE_CIELAB;

        this.ditherPrevBtn.visible = side;
        this.ditherPrevBtn.active = sideControls;
        this.ditherModeBtn.visible = side;
        this.ditherModeBtn.active = side;
        this.ditherNextBtn.visible = side;
        this.ditherNextBtn.active = sideControls;

        this.strengthMinusBtn.visible = sideControls;
        this.strengthMinusBtn.active = sideControls && mode.supportsStrength;
        this.strengthPlusBtn.visible = sideControls;
        this.strengthPlusBtn.active = sideControls && mode.supportsStrength;
        this.secondaryDitherBtn.visible = sideControls;
        this.secondaryDitherBtn.active = sideControls && (mode.supportsSerpentine || !fixedMetric);

        this.canvasSizeBtn.visible = sideControls;
        this.canvasSizeBtn.active = sideControls;
        this.imageFitBtn.visible = sideControls;
        this.imageFitBtn.active = sideControls;
        this.maxColorsBtn.visible = sideControls;
        this.maxColorsBtn.active = sideControls;
        this.dyesOnlyBtn.visible = sideControls;
        this.dyesOnlyBtn.active = sideControls;
        this.coalBtn.visible = sideControls;
        this.coalBtn.active = sideControls;
        this.featherBtn.visible = sideControls;
        this.featherBtn.active = sideControls;
        this.paletteBtn.visible = sideControls;
        this.paletteBtn.active = sideControls;

        this.pinABtn.visible = sideControls;
        this.pinABtn.active = sideControls && this.hasTexture;
        this.compareABtn.visible = sideControls;
        this.compareABtn.active = sideControls && this.hasPinA;
    }

    private void startAsyncRender() {
        ArtMapPalette.getInstance();

        final AutoPaletteConfig cfg = AutoPaletteConfig.get();
        final ArtMapCache.QuantizeSettings settings = ArtMapCache.snapshotSettings(cfg);
        final boolean mapped = this.showMapped;
        final FolderMosaicHelper.GridLayout snapLayout = this.layout;
        final String speedMode = cfg.speedMode;
        final int delayTicks = cfg.drawDelayTicks;
        final int turboClicksPerTick = cfg.turboClicksPerTick;
        final boolean turboFlowLines = cfg.turboFlowLines;
        final String runLabel = buildShortLabel(mapped, settings);

        int preferredCellPx = mapped ? settings.resolution() : Math.min(128, Math.max(64, settings.resolution()));
        final FolderMosaicHelper.CompositeSize comp = FolderMosaicHelper.computeCompositeSize(
                snapLayout.cols(), snapLayout.rows(), preferredCellPx, MAX_TEX_DIM
        );
        final int cellPx = comp.cellPx();
        final int outW = comp.texWidth();
        final int outH = comp.texHeight();

        final List<TileJob> jobs = new ArrayList<>();
        Path[][] cells = snapLayout.cells();
        for (int r = 0; r < snapLayout.rows(); r++) {
            for (int c = 0; c < snapLayout.cols(); c++) {
                Path p = cells[r][c];
                if (p != null) {
                    jobs.add(new TileJob(r, c, p));
                }
            }
        }

        final int myGen = this.renderGen.incrementAndGet();
        this.cellPxUsed = cellPx;
        this.totalRenderTiles = jobs.size();
        this.renderedTiles = 0;
        this.uniqueDyeCount = 0;
        this.estimatedTotalMs = -1L;
        this.renderError = "";
        this.rendering = true;

        Thread coordinator = new Thread(() -> {
            ExecutorService pool = null;
            try {
                final int[] abgr = new int[outW * outH];
                for (int y = 0; y < outH; y++) {
                    int rowBase = y * outW;
                    int by = y >> 3;
                    for (int x = 0; x < outW; x++) {
                        abgr[rowBase + x] = (((x >> 3) + by) & 1) == 0 ? CHECK_DARK_ABGR : CHECK_LIGHT_ABGR;
                    }
                }

                if (jobs.isEmpty()) {
                    this.flushBuffer(abgr, outW, outH, runLabel, myGen);
                    if (this.renderGen.get() == myGen && !this.closed) {
                        this.rendering = false;
                    }
                    return;
                }

                final Set<String> dyeIds = ConcurrentHashMap.newKeySet();
                final AtomicLong shadeSum = new AtomicLong(0L);
                final AtomicInteger shadeCount = new AtomicInteger(0);
                final AtomicInteger done = new AtomicInteger(0);
                final Object flushLock = new Object();
                final AtomicLong lastFlushMs = new AtomicLong(System.currentTimeMillis());

                Runnable processSequential = () -> {
                    for (TileJob job : jobs) {
                        if (this.renderGen.get() != myGen || this.closed) {
                            return;
                        }
                        this.renderSingleTile(job, abgr, outW, cellPx, mapped, settings, dyeIds, shadeSum, shadeCount);
                        int countNow = done.incrementAndGet();
                        this.renderedTiles = countNow;
                        if (mapped) {
                            this.uniqueDyeCount = dyeIds.size();
                        }
                        long now = System.currentTimeMillis();
                        if (countNow == jobs.size() || now - lastFlushMs.get() >= 250L) {
                            synchronized (flushLock) {
                                if (countNow == jobs.size() || System.currentTimeMillis() - lastFlushMs.get() >= 250L) {
                                    lastFlushMs.set(System.currentTimeMillis());
                                    this.flushBuffer(abgr, outW, outH, runLabel, myGen);
                                }
                            }
                        }
                    }
                };

                if (jobs.size() <= 4) {
                    processSequential.run();
                } else {
                    int threads = Math.min(4, Math.max(1, Runtime.getRuntime().availableProcessors()));
                    pool = Executors.newFixedThreadPool(threads, r -> {
                        Thread t = new Thread(r, "AutoPalette-MosaicWorker");
                        t.setDaemon(true);
                        return t;
                    });
                    List<Future<?>> futures = new ArrayList<>(jobs.size());
                    for (TileJob job : jobs) {
                        futures.add(pool.submit(() -> {
                            if (this.renderGen.get() != myGen || this.closed) {
                                return;
                            }
                            this.renderSingleTile(job, abgr, outW, cellPx, mapped, settings, dyeIds, shadeSum, shadeCount);
                            int countNow = done.incrementAndGet();
                            this.renderedTiles = countNow;
                            if (mapped) {
                                this.uniqueDyeCount = dyeIds.size();
                            }
                            long now = System.currentTimeMillis();
                            if (countNow == jobs.size() || now - lastFlushMs.get() >= 250L) {
                                synchronized (flushLock) {
                                    if (countNow == jobs.size() || System.currentTimeMillis() - lastFlushMs.get() >= 250L) {
                                        lastFlushMs.set(System.currentTimeMillis());
                                        this.flushBuffer(abgr, outW, outH, runLabel, myGen);
                                    }
                                }
                            }
                        }));
                    }
                    for (Future<?> f : futures) {
                        f.get();
                    }
                }

                if (this.renderGen.get() == myGen && !this.closed) {
                    if (mapped) {
                        int avgShades = shadeCount.get() > 0
                                ? Math.max(1, (int) Math.round((double) shadeSum.get() / shadeCount.get()))
                                : 1;
                        long singleMs = EtaPredictor.estimateStaticPaintingMillis(
                                settings.resolution(), avgShades, speedMode, delayTicks, turboClicksPerTick, turboFlowLines
                        );
                        this.estimatedTotalMs = EtaPredictor.estimateBatchRemainingMillis(
                                0L, jobs.size(), List.of(), singleMs, 8_000L
                        );
                        this.uniqueDyeCount = dyeIds.size();
                    } else {
                        this.estimatedTotalMs = -1L;
                        this.uniqueDyeCount = 0;
                    }
                    this.flushBuffer(abgr, outW, outH, runLabel, myGen);
                    this.rendering = false;
                }
            } catch (Exception e) {
                if (this.renderGen.get() == myGen && !this.closed) {
                    this.renderError = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                    this.rendering = false;
                }
            } finally {
                if (pool != null) {
                    pool.shutdownNow();
                }
            }
        }, "AutoPalette-FolderPreview");
        coordinator.setDaemon(true);
        coordinator.start();
    }

    private void renderSingleTile(
            TileJob job,
            int[] abgr,
            int outW,
            int cellPx,
            boolean mapped,
            ArtMapCache.QuantizeSettings settings,
            Set<String> dyeIds,
            AtomicLong shadeSum,
            AtomicInteger shadeCount
    ) {
        try {
            BufferedImage src = ImageIO.read(job.path().toFile());
            if (src == null) {
                return;
            }
            int dstX = job.col() * cellPx;
            int dstY = job.row() * cellPx;

            if (mapped) {
                ArtMapPalette.MappedColor[][] grid = ArtMapCache.quantizeImage(src, settings);
                int res = grid.length;
                if (res <= 0) {
                    return;
                }
                Set<Integer> localShades = ConcurrentHashMap.newKeySet();
                for (int py = 0; py < cellPx; py++) {
                    int gy = Math.min(res - 1, (py * res) / cellPx);
                    int rowBase = (dstY + py) * outW + dstX;
                    for (int px = 0; px < cellPx; px++) {
                        int gx = Math.min(res - 1, (px * res) / cellPx);
                        ArtMapPalette.MappedColor c = grid[gx][gy];
                        if (c != null) {
                            abgr[rowBase + px] = 0xFF000000 | ((c.b & 0xFF) << 16) | ((c.g & 0xFF) << 8) | (c.r & 0xFF);
                            if (c.baseEntry != null && c.baseEntry.itemId != null) {
                                dyeIds.add(c.baseEntry.itemId);
                                if (c.shade != null) {
                                    localShades.add(c.baseEntry.colorId * 4 + c.shade.jsonIndex);
                                }
                            }
                        } else {
                            abgr[rowBase + px] = 0xFFFFFFFF;
                        }
                    }
                }
                shadeSum.addAndGet(localShades.size());
                shadeCount.incrementAndGet();
            } else {
                BufferedImage fitted = DitherEngine.fitImage(src, cellPx, settings.imageFitIndex());
                for (int py = 0; py < cellPx; py++) {
                    int rowBase = (dstY + py) * outW + dstX;
                    for (int px = 0; px < cellPx; px++) {
                        int rgb = fitted.getRGB(px, py);
                        int r = (rgb >> 16) & 0xFF;
                        int g = (rgb >> 8) & 0xFF;
                        int b = rgb & 0xFF;
                        abgr[rowBase + px] = 0xFF000000 | (b << 16) | (g << 8) | r;
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void flushBuffer(int[] abgr, int outW, int outH, String runLabel, int myGen) {
        if (this.renderGen.get() != myGen || this.closed) {
            return;
        }
        synchronized (this.pinLock) {
            if (this.renderGen.get() != myGen || this.closed) {
                return;
            }
            this.latestAbgr = abgr.clone();
            this.latestW = outW;
            this.latestH = outH;
            this.latestLabel = runLabel;
        }
        NativeImage ni = new NativeImage(outW, outH, false);
        for (int y = 0; y < outH; y++) {
            int rowBase = y * outW;
            for (int x = 0; x < outW; x++) {
                ni.setPixelABGR(x, y, abgr[rowBase + x]);
            }
        }
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (this.renderGen.get() != myGen || this.closed) {
                ni.close();
                return;
            }
            if (this.mosaicTexture != null) {
                mc.getTextureManager().release(MOSAIC_TEX_ID);
                this.mosaicTexture = null;
            }
            this.mosaicTexture = new DynamicTexture(() -> "autopalette_folder_mosaic", ni);
            mc.getTextureManager().register(MOSAIC_TEX_ID, this.mosaicTexture);
            this.texW = outW;
            this.texH = outH;
            this.hasTexture = true;
            this.updateVisibility();
        });
    }

    private double[] computeDrawRect() {
        int vpx = this.vpX();
        int vpw = this.vpW();
        int innerW = vpw - 4;
        int innerH = VP_H - 4;
        int cols = Math.max(1, this.layout.cols());
        int rows = Math.max(1, this.layout.rows());
        double scaleFit = Math.min((double) innerW / cols, (double) innerH / rows);
        double baseW = Math.max(1.0, cols * scaleFit);
        double baseH = Math.max(1.0, rows * scaleFit);
        double drawW = baseW * this.zoom;
        double drawH = baseH * this.zoom;

        double maxPanX = Math.max(0.0, (drawW - innerW) * 0.5);
        double maxPanY = Math.max(0.0, (drawH - innerH) * 0.5);
        this.panX = Math.max(-maxPanX, Math.min(maxPanX, this.panX));
        this.panY = Math.max(-maxPanY, Math.min(maxPanY, this.panY));

        double drawX = vpx + vpw * 0.5 - drawW * 0.5 + this.panX;
        double drawY = VP_Y + VP_H * 0.5 - drawH * 0.5 + this.panY;
        return new double[]{drawX, drawY, drawW, drawH};
    }

    private void zoomBy(double factor, double anchorX, double anchorY) {
        double oldZoom = this.zoom;
        double nextZoom = Math.max(1.0, Math.min(8.0, oldZoom * factor));
        if (Math.abs(nextZoom - oldZoom) < 1e-4) {
            return;
        }
        double cx = this.vpX() + this.vpW() * 0.5;
        double cy = VP_Y + VP_H * 0.5;
        double ratio = nextZoom / oldZoom;
        this.panX = (anchorX - cx) - ((anchorX - cx) - this.panX) * ratio;
        this.panY = (anchorY - cy) - ((anchorY - cy) - this.panY) * ratio;
        this.zoom = nextZoom;
        this.computeDrawRect();
    }

    @Override
    protected void extractPanel(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta) {
        this.hoveredRow = -1;
        this.hoveredCol = -1;

        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        DitherEngine.DitheringMode mode = DitherEngine.DitheringMode.byId(cfg.ditheringModeId);

        context.fill(0, 0, PANEL_W, PANEL_H, 0x70101012);
        context.outline(0, 0, PANEL_W, PANEL_H, 0x55FFFFFF);
        context.fill(0, 0, PANEL_W, 20, 0x66000000);

        String folderName = (this.folder != null && this.folder.getFileName() != null)
                ? this.folder.getFileName().toString()
                : "images";
        String titleStr = "Folder Preview — " + folderName + " (" + this.layout.cols() + "x" + this.layout.rows() + ")";
        context.centeredText(this.font, this.trimToWidth(titleStr, PANEL_W - 20), PANEL_W / 2, 6, 0xFFFFFFFF);

        // Toolbar inline readouts (cols, x, rows, zoom)
        context.fill(203, 22, 220, 39, 0x52000000);
        context.outline(203, 22, 17, 17, 0x38FFFFFF);
        context.centeredText(this.font, String.valueOf(this.layout.cols()), 211, 27, this.manualGrid ? 0xFFFFDD66 : 0xFF88FFAA);

        context.centeredText(this.font, "×", 238, 27, 0xFFBBBBBB);

        context.fill(257, 22, 274, 39, 0x52000000);
        context.outline(257, 22, 17, 17, 0x38FFFFFF);
        context.centeredText(this.font, String.valueOf(this.layout.rows()), 265, 27, this.manualGrid ? 0xFFFFDD66 : 0xFF88FFAA);

        context.fill(340, 22, 368, 39, 0x52000000);
        context.outline(340, 22, 28, 17, 0x38FFFFFF);
        String zoomLabel = (Math.abs(this.zoom - Math.rint(this.zoom)) < 0.05)
                ? ((int) Math.rint(this.zoom)) + ".0x"
                : String.format("%.1fx", this.zoom);
        context.centeredText(this.font, zoomLabel, 354, 27, 0xFFDDDDDD);

        // Left settings sidebar backdrop & info card
        if (this.showSettingsPanel) {
            context.fill(SIDE_X, SIDE_Y, SIDE_X + SIDE_W, SIDE_Y + SIDE_H, 0x52000000);
            context.outline(SIDE_X, SIDE_Y, SIDE_W, SIDE_H, 0x38FFFFFF);

            if (!this.showDitherPicker) {
                context.fill(25, 63, 55, 79, 0x52000000);
                context.outline(25, 63, 30, 16, 0x38FFFFFF);
                String strLabel = mode.supportsStrength ? cfg.ditheringStrengthPercent + "%" : "—";
                context.centeredText(this.font, strLabel, 40, 67, mode.supportsStrength ? 0xFFFFDD66 : 0xFF888888);

                context.fill(11, 175, 141, 231, 0x48000000);
                context.outline(11, 175, 130, 56, 0x2EFFFFFF);
                context.text(this.font, this.trimToWidth("§f" + mode.displayName, 122), 15, 179, 0xFFFFFFFF);
                String line2 = (mode.supportsStrength ? cfg.ditheringStrengthPercent + "% · " : "")
                        + (mode.supportsSerpentine ? (cfg.serpentineDithering ? "Serp · " : "Scan · ") : DitherEngine.ColorMetric.byId(cfg.colorMetricId).label + " · ")
                        + ArtMapCache.CANVAS_SIZES[cfg.canvasSizeIndex] + "px";
                context.text(this.font, this.trimToWidth(line2, 122), 15, 190, 0xFFBBBBBB);

                String line3 = this.hasPinA
                        ? "§eA: §f" + this.pinnedLabel
                        : "§8Click Pin A to compare";
                context.text(this.font, this.trimToWidth(line3, 122), 15, 201, 0xFFE8E8E8);

                String line4;
                if (this.rendering) {
                    line4 = "§eRendering " + this.renderedTiles + "/" + this.totalRenderTiles + "...";
                } else if (this.showMapped && this.uniqueDyeCount > 0) {
                    line4 = "§a" + this.uniqueDyeCount + " dyes"
                            + (this.estimatedTotalMs > 0L ? " §7· ~" + EtaPredictor.formatEtaShort(this.estimatedTotalMs) : "");
                } else if (!this.showMapped) {
                    line4 = "§7Original unmapped tiles";
                } else {
                    line4 = "§7Ready";
                }
                context.text(this.font, this.trimToWidth(line4, 122), 15, 212, 0xFFDDDDDD);

                String line5 = (this.viewingPinA && this.hasPinA)
                        ? "§eViewing: Pin A"
                        : (this.showMapped ? (this.hasPinA ? "§aViewing: Live (B)" : "§bViewing: Mapped") : "§eViewing: Original");
                context.text(this.font, this.trimToWidth(line5, 122), 15, 222, 0xFFFFFFFF);
            }
        }

        // Main mosaic viewport
        int vpx = this.vpX();
        int vpw = this.vpW();
        context.fill(vpx, VP_Y, vpx + vpw, VP_Y + VP_H, 0x62000000);
        context.outline(vpx, VP_Y, vpw, VP_H, 0x38FFFFFF);

        int ix0 = vpx + 1;
        int iy0 = VP_Y + 1;
        int ix1 = vpx + vpw - 1;
        int iy1 = VP_Y + VP_H - 1;

        double[] rect = this.computeDrawRect();
        double drawX = rect[0];
        double drawY = rect[1];
        double drawW = rect[2];
        double drawH = rect[3];
        int cols = Math.max(1, this.layout.cols());
        int rows = Math.max(1, this.layout.rows());
        double cellDrawW = drawW / cols;
        double cellDrawH = drawH / rows;

        int cx0 = Math.max(ix0, (int) Math.floor(drawX));
        int cy0 = Math.max(iy0, (int) Math.floor(drawY));
        int cx1 = Math.min(ix1, (int) Math.ceil(drawX + drawW));
        int cy1 = Math.min(iy1, (int) Math.ceil(drawY + drawH));

        boolean showPin = this.viewingPinA && this.hasPinA && this.pinnedW > 0 && this.pinnedH > 0;
        Identifier activeTex = showPin ? PIN_A_TEX_ID : MOSAIC_TEX_ID;
        int activeW = showPin ? this.pinnedW : this.texW;
        int activeH = showPin ? this.pinnedH : this.texH;
        boolean canDrawTex = showPin || (this.hasTexture && this.texW > 0 && this.texH > 0);

        if (canDrawTex && activeW > 0 && activeH > 0 && cx1 > cx0 && cy1 > cy0) {
            float u0 = (float) Math.max(0.0, Math.min(activeW, ((cx0 - drawX) / drawW) * activeW));
            float v0 = (float) Math.max(0.0, Math.min(activeH, ((cy0 - drawY) / drawH) * activeH));
            float u1 = (float) Math.max(u0, Math.min(activeW, ((cx1 - drawX) / drawW) * activeW));
            float v1 = (float) Math.max(v0, Math.min(activeH, ((cy1 - drawY) / drawH) * activeH));
            int regW = Math.max(1, Math.min(activeW - (int) Math.floor(u0), Math.round(u1 - u0)));
            int regH = Math.max(1, Math.min(activeH - (int) Math.floor(v0), Math.round(v1 - v0)));

            context.blit(
                    RenderPipelines.GUI_TEXTURED,
                    activeTex,
                    cx0, cy0,
                    u0, v0,
                    cx1 - cx0, cy1 - cy0,
                    regW, regH,
                    activeW, activeH
            );
        } else if (this.sortedImages.isEmpty()) {
            context.centeredText(this.font, "No images in folder", vpx + vpw / 2, VP_Y + VP_H / 2 - 4, 0xFFAAAAAA);
        } else {
            context.centeredText(this.font, "Rendering mosaic...", vpx + vpw / 2, VP_Y + VP_H / 2 - 4, 0xFFDDDDDD);
        }

        if (this.showGrid && cx1 > cx0 && cy1 > cy0) {
            int stepC = cellDrawW >= 4.0 ? 1 : (cellDrawW >= 1.5 ? 5 : 10);
            int stepR = cellDrawH >= 4.0 ? 1 : (cellDrawH >= 1.5 ? 5 : 10);
            int lineColC = (stepC == 1 && cellDrawW >= 8.0) ? 0xAA00FFFF : 0x6000FFFF;
            int lineColR = (stepR == 1 && cellDrawH >= 8.0) ? 0xAA00FFFF : 0x6000FFFF;

            for (int c = stepC; c < cols; c += stepC) {
                int lx = (int) Math.round(drawX + c * cellDrawW);
                if (lx >= ix0 && lx < ix1) {
                    context.fill(lx, cy0, lx + 1, cy1, lineColC);
                }
            }
            for (int r = stepR; r < rows; r += stepR) {
                int ly = (int) Math.round(drawY + r * cellDrawH);
                if (ly >= iy0 && ly < iy1) {
                    context.fill(cx0, ly, cx1, ly + 1, lineColR);
                }
            }
            int outerCol = 0xCC00FFFF;
            int ox0 = (int) Math.floor(drawX);
            int oy0 = (int) Math.floor(drawY);
            int ox1 = (int) Math.ceil(drawX + drawW);
            int oy1 = (int) Math.ceil(drawY + drawH);
            if (oy0 >= iy0 && oy0 < iy1) context.fill(cx0, oy0, cx1, oy0 + 1, outerCol);
            if (oy1 - 1 >= iy0 && oy1 - 1 < iy1) context.fill(cx0, oy1 - 1, cx1, oy1, outerCol);
            if (ox0 >= ix0 && ox0 < ix1) context.fill(ox0, cy0, ox0 + 1, cy1, outerCol);
            if (ox1 - 1 >= ix0 && ox1 - 1 < ix1) context.fill(ox1 - 1, cy0, ox1, cy1, outerCol);

            if (cellDrawW >= 26 && cellDrawH >= 14) {
                int firstC = Math.max(0, (int) Math.floor((ix0 - drawX) / cellDrawW));
                int lastC = Math.min(cols - 1, (int) Math.floor((ix1 - 1 - drawX) / cellDrawW));
                int firstR = Math.max(0, (int) Math.floor((iy0 - drawY) / cellDrawH));
                int lastR = Math.min(rows - 1, (int) Math.floor((iy1 - 1 - drawY) / cellDrawH));
                for (int r = firstR; r <= lastR; r++) {
                    for (int c = firstC; c <= lastC; c++) {
                        int tx = (int) Math.round(drawX + (c + 0.5) * cellDrawW);
                        int ty = (int) Math.round(drawY + (r + 0.5) * cellDrawH) - 4;
                        if (tx >= ix0 + 8 && tx <= ix1 - 8 && ty >= iy0 + 2 && ty <= iy1 - 9) {
                            boolean missing = this.layout.cells()[r][c] == null;
                            context.centeredText(this.font, (r + 1) + "," + (c + 1), tx, ty, missing ? 0x88FF7777 : 0xDDFFFFFF);
                        }
                    }
                }
            }
        }

        // Viewport frame badge for instant A/B compare clarity
        String vpBadge = null;
        int vpBadgeColor = 0xFFFFFFFF;
        if (showPin) {
            vpBadge = "PIN A: " + this.pinnedLabel;
            vpBadgeColor = 0xFFFFDD55;
        } else if (!this.showMapped) {
            vpBadge = "ORIGINAL";
            vpBadgeColor = 0xFFFFEE88;
        } else if (this.hasPinA) {
            vpBadge = "LIVE (B): " + (this.latestLabel.isEmpty() ? mode.displayName : this.latestLabel);
            vpBadgeColor = 0xFF66EEFF;
        }
        if (vpBadge != null) {
            String trimmed = this.trimToWidth(vpBadge, vpw - 16);
            int bw = this.font.width(trimmed) + 8;
            context.fill(ix0 + 3, iy0 + 3, ix0 + 3 + bw, iy0 + 15, 0xB8000000);
            context.outline(ix0 + 3, iy0 + 3, bw, 12, (vpBadgeColor & 0x00FFFFFF) | 0x88000000);
            context.text(this.font, trimmed, ix0 + 7, iy0 + 5, vpBadgeColor);
        }

        // Hover hit-test + clipped gold border
        if (mouseX >= cx0 && mouseX < cx1 && mouseY >= cy0 && mouseY < cy1 && cellDrawW > 0 && cellDrawH > 0) {
            int col = Math.max(0, Math.min(cols - 1, (int) ((mouseX - drawX) / cellDrawW)));
            int row = Math.max(0, Math.min(rows - 1, (int) ((mouseY - drawY) / cellDrawH)));
            this.hoveredCol = col;
            this.hoveredRow = row;

            int hx0 = Math.max(ix0, (int) Math.floor(drawX + col * cellDrawW));
            int hy0 = Math.max(iy0, (int) Math.floor(drawY + row * cellDrawH));
            int hx1 = Math.min(ix1, (int) Math.ceil(drawX + (col + 1) * cellDrawW));
            int hy1 = Math.min(iy1, (int) Math.ceil(drawY + (row + 1) * cellDrawH));
            if (hx1 > hx0 && hy1 > hy0) {
                int gold = 0xFFFFDD33;
                context.fill(hx0, hy0, hx1, Math.min(hy1, hy0 + 1), gold);
                context.fill(hx0, Math.max(hy0, hy1 - 1), hx1, hy1, gold);
                context.fill(hx0, hy0, Math.min(hx1, hx0 + 1), hy1, gold);
                context.fill(Math.max(hx0, hx1 - 1), hy0, hx1, hy1, gold);
            }
        }

        // Bottom viewport progress bar while rendering
        if (this.rendering && this.totalRenderTiles > 0) {
            int pct = Math.min(100, (this.renderedTiles * 100) / Math.max(1, this.totalRenderTiles));
            int fillW = ((vpw - 2) * pct) / 100;
            context.fill(ix0, VP_Y + VP_H - 3, ix1, iy1, 0x88000000);
            if (fillW > 0) {
                context.fill(ix0, VP_Y + VP_H - 3, ix0 + fillW, iy1, 0xFF44EE66);
            }
        }

        // Footer summary + controls hint
        String hint = "Scroll:Zoom · Drag:Pan · Click:Open";
        int hintW = this.font.width(hint);
        context.text(this.font, hint, PANEL_W - 8 - hintW, 240, 0xFF8892A6);

        String summary;
        int summaryColor = 0xFFDDDDDD;
        if (!this.renderError.isEmpty()) {
            summary = "Error: " + this.renderError;
            summaryColor = 0xFFFF6666;
        } else if (this.rendering) {
            summary = "Rendering " + this.renderedTiles + "/" + this.totalRenderTiles + " tiles...";
            summaryColor = 0xFFFFDD66;
        } else {
            StringBuilder sb = new StringBuilder();
            sb.append(this.layout.cols()).append('x').append(this.layout.rows());
            sb.append(" (").append(this.layout.placedTiles()).append(" tiles, ").append(this.layout.sourceLabel()).append(')');
            if (this.cellPxUsed > 0) {
                sb.append(" · ").append(this.cellPxUsed).append("px");
            }
            if (this.showMapped && this.uniqueDyeCount > 0) {
                sb.append(" · ").append(this.uniqueDyeCount).append(" dyes");
            }
            if (this.showMapped && this.estimatedTotalMs > 0L) {
                sb.append(" · ~").append(EtaPredictor.formatEtaShort(this.estimatedTotalMs));
            }
            if (this.layout.skippedNonGrid() > 0) {
                sb.append(" · ").append(this.layout.skippedNonGrid()).append(" skipped");
            }
            summary = sb.toString();
        }
        context.text(this.font, this.trimToWidth(summary, PANEL_W - 22 - hintW), 8, 240, summaryColor);

        this.extractWidgets(context, mouseX, mouseY, delta);

        if (this.showSettingsPanel && this.showDitherPicker) {
            this.renderDitherPickerOverlay(context, mouseX, mouseY);
        }
    }

    private void renderDitherPickerOverlay(GuiGraphicsExtractor context, int mouseX, int mouseY) {
        int ox = PICKER_X;
        int oy = PICKER_Y;
        int ow = PICKER_W;
        int oh = PICKER_H;
        context.fill(ox - 1, oy - 1, ox + ow + 1, oy + oh + 1, 0xE6121214);
        context.outline(ox - 1, oy - 1, ow + 2, oh + 2, 0x88FFFFFF);

        DitherEngine.DitheringMode[] modes = DitherEngine.DitheringMode.values();
        String currentId = AutoPaletteConfig.get().ditheringModeId;
        int visibleRows = (oh - 4) / PICKER_ROW_H;
        int maxScroll = Math.max(0, modes.length - visibleRows);
        this.ditherPickerScroll = Math.max(0, Math.min(maxScroll, this.ditherPickerScroll));

        for (int i = 0; i < Math.min(visibleRows, modes.length - this.ditherPickerScroll); i++) {
            DitherEngine.DitheringMode m = modes[this.ditherPickerScroll + i];
            int ry = oy + 2 + i * PICKER_ROW_H;
            boolean hovered = mouseX >= ox && mouseX <= ox + ow - 5 && mouseY >= ry && mouseY < ry + PICKER_ROW_H;
            boolean selected = m.name().equalsIgnoreCase(currentId);
            int bg = selected ? 0x7722AA55 : (hovered ? 0x40FFFFFF : 0x33000000);
            context.fill(ox, ry, ox + ow - 5, ry + PICKER_ROW_H, bg);
            int catColor = switch (m.category) {
                case NONE -> 0xFF88CCFF;
                case DIFFUSION -> 0xFF88FFAA;
                case ORDERED -> 0xFFFFDD66;
                case NOISE -> 0xFFDD99FF;
            };
            context.text(this.font, this.trimToWidth(m.displayName, ow - 21), ox + 3, ry + 4, selected ? 0xFFFFFFFF : 0xFFEEEEEE);
            context.text(this.font, m.category.label.substring(0, 1), ox + ow - 13, ry + 4, catColor);
        }

        if (maxScroll > 0) {
            int barX = ox + ow - 3;
            int thumbH = Math.max(16, ((oh - 4) * visibleRows) / modes.length);
            int thumbY = oy + 2 + (((oh - 4) - thumbH) * this.ditherPickerScroll) / maxScroll;
            context.fill(barX, oy + 2, barX + 3, oy + oh - 2, 0x30000000);
            context.fill(barX, thumbY, barX + 3, thumbY + thumbH, 0x88FFFFFF);
        }
    }

    @Override
    protected void extractScreenOverlays(GuiGraphicsExtractor context, int screenMouseX, int screenMouseY) {
        if (this.hoveredRow >= 0 && this.hoveredCol >= 0
                && this.hoveredRow < this.layout.rows() && this.hoveredCol < this.layout.cols()) {
            Path tile = this.layout.cells()[this.hoveredRow][this.hoveredCol];
            List<Component> tip = new ArrayList<>();
            tip.add(Component.literal("§bTile r" + (this.hoveredRow + 1) + "_c" + (this.hoveredCol + 1)));
            if (tile != null) {
                tip.add(Component.literal("§f" + tile.getFileName()));
                tip.add(Component.literal("§8Click to open in AutoPalette."));
            } else {
                tip.add(Component.literal("§cMissing tile"));
            }
            context.setComponentTooltipForNextFrame(this.font, tip, screenMouseX, screenMouseY);
            return;
        }

        int lx = this.toLocalMouseX(screenMouseX);
        int ly = this.toLocalMouseY(screenMouseY);
        if (lx >= 189 && lx <= 288 && ly >= 22 && ly <= 39) {
            context.setComponentTooltipForNextFrame(this.font, List.of(
                    Component.literal("§bGrid Override: §fCols × Rows"),
                    Component.literal("§7Shift-click §f-/+§7 to step by 5."),
                    Component.literal("§8Detected: §f" + this.layout.sourceLabel())
            ), screenMouseX, screenMouseY);
        } else if (this.showSettingsPanel && !this.showDitherPicker && lx >= 11 && lx <= 75 && ly >= 155 && ly <= 171) {
            context.setComponentTooltipForNextFrame(this.font, List.of(
                    Component.literal("§ePin A Snapshot"),
                    Component.literal("§7Freezes the current mosaic so you can"),
                    Component.literal("§7tweak dithering/settings and compare.")
            ), screenMouseX, screenMouseY);
        } else if (this.showSettingsPanel && !this.showDitherPicker && lx >= 77 && lx <= 141 && ly >= 155 && ly <= 171) {
            context.setComponentTooltipForNextFrame(this.font, List.of(
                    Component.literal("§bBlink Compare A ↔ Live"),
                    Component.literal("§7Flips instantly between Pin A and your"),
                    Component.literal("§7current settings at the same zoom/pan.")
            ), screenMouseX, screenMouseY);
        }
    }

    @Override
    protected boolean onPanelMouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x();
        double my = event.y();
        int button = event.button();

        if (this.showSettingsPanel && this.showDitherPicker && button == InputConstants.MOUSE_BUTTON_LEFT) {
            if (mx >= PICKER_X && mx <= PICKER_X + PICKER_W && my >= PICKER_Y && my <= PICKER_Y + PICKER_H) {
                int row = (int) ((my - (PICKER_Y + 2)) / PICKER_ROW_H);
                int idx = this.ditherPickerScroll + row;
                DitherEngine.DitheringMode[] modes = DitherEngine.DitheringMode.values();
                if (row >= 0 && idx >= 0 && idx < modes.length) {
                    AutoPaletteConfig.get().ditheringModeId = modes[idx].name();
                    this.showDitherPicker = false;
                    this.onSettingModified();
                }
                return true;
            }
            if (!this.ditherModeBtn.isMouseOver(mx, my)) {
                this.showDitherPicker = false;
                this.updateVisibility();
            }
        }

        if (button == InputConstants.MOUSE_BUTTON_LEFT) {
            int vpx = this.vpX();
            int vpw = this.vpW();
            if (mx >= vpx && mx <= vpx + vpw && my >= VP_Y && my <= VP_Y + VP_H) {
                this.dragging = true;
                this.dragMoved = false;
                this.dragStartX = mx;
                this.dragStartY = my;
                this.dragStartPanX = this.panX;
                this.dragStartPanY = this.panY;
                return true;
            }
        }
        return this.superMouseClickedLocal(event, doubleClick);
    }

    @Override
    protected boolean onPanelMouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (this.dragging && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            double dx = event.x() - this.dragStartX;
            double dy = event.y() - this.dragStartY;
            if (!this.dragMoved && (dx * dx + dy * dy) > 16.0) {
                this.dragMoved = true;
            }
            if (this.dragMoved) {
                this.panX = this.dragStartPanX + dx;
                this.panY = this.dragStartPanY + dy;
                this.computeDrawRect();
            }
            return true;
        }
        return this.superMouseDraggedLocal(event, dragX, dragY);
    }

    @Override
    protected boolean onPanelMouseReleased(MouseButtonEvent event) {
        if (this.dragging && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            boolean wasClick = !this.dragMoved;
            this.dragging = false;
            this.dragMoved = false;
            if (wasClick && this.hoveredRow >= 0 && this.hoveredCol >= 0
                    && this.hoveredRow < this.layout.rows() && this.hoveredCol < this.layout.cols()) {
                Path tile = this.layout.cells()[this.hoveredRow][this.hoveredCol];
                if (tile != null) {
                    ArtMapCache.INSTANCE.selectImage(tile);
                    ArtMapCache.INSTANCE.setNotice("Selected " + tile.getFileName(), 0xFF66FF88);
                    this.closeScreen(false);
                    return true;
                }
            }
            return true;
        }
        return this.superMouseReleasedLocal(event);
    }

    @Override
    protected boolean onPanelMouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (this.showSettingsPanel && this.showDitherPicker
                && mouseX >= PICKER_X && mouseX <= PICKER_X + PICKER_W
                && mouseY >= PICKER_Y && mouseY <= PICKER_Y + PICKER_H) {
            int visibleRows = (PICKER_H - 4) / PICKER_ROW_H;
            int maxScroll = Math.max(0, DitherEngine.DitheringMode.values().length - visibleRows);
            this.ditherPickerScroll = Math.max(0, Math.min(maxScroll, this.ditherPickerScroll + (verticalAmount > 0 ? -1 : 1)));
            return true;
        }

        int vpx = this.vpX();
        int vpw = this.vpW();
        if (mouseX >= vpx && mouseX <= vpx + vpw && mouseY >= VP_Y && mouseY <= VP_Y + VP_H) {
            double factor = verticalAmount > 0 ? 1.25 : (1.0 / 1.25);
            this.zoomBy(factor, mouseX, mouseY);
            return true;
        }
        return this.superMouseScrolledLocal(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (this.showDitherPicker && event.key() == InputConstants.KEY_ESCAPE) {
            this.showDitherPicker = false;
            this.updateVisibility();
            return true;
        }
        return super.keyPressed(event);
    }

    private void closeScreen(boolean reprocessActiveIfChanged) {
        this.closed = true;
        this.renderGen.incrementAndGet();
        Minecraft mc = Minecraft.getInstance();
        if (this.mosaicTexture != null) {
            mc.getTextureManager().release(MOSAIC_TEX_ID);
            this.mosaicTexture = null;
            this.hasTexture = false;
        }
        if (this.pinATexture != null) {
            mc.getTextureManager().release(PIN_A_TEX_ID);
            this.pinATexture = null;
            this.hasPinA = false;
        }
        synchronized (this.pinLock) {
            this.latestAbgr = null;
        }
        if (reprocessActiveIfChanged && this.settingsChanged) {
            ArtMapCache.INSTANCE.reprocessCurrentImage();
        }
        mc.gui.setScreen(this.parent);
    }

    @Override
    public void onClose() {
        this.closeScreen(true);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
