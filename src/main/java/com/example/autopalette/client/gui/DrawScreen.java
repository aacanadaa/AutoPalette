/* Port changes for Minecraft 26.2: Copyright (c) 2026 NeonDev.
   MIT terms: LICENSE-NeonDev-MIT; original work: Apache 2.0. */
package com.example.autopalette.client.gui;

import com.example.autopalette.client.automation.ArtTitleFormatter;
import com.example.autopalette.client.automation.BatchAutomationManager;
import com.example.autopalette.client.automation.BatchQueueHelper;
import com.example.autopalette.client.automation.ContainerPicker;
import com.example.autopalette.client.automation.EtaPredictor;
import com.example.autopalette.client.config.AutoPaletteConfig;
import com.example.autopalette.client.painter.AutoPainter;
import com.example.autopalette.client.palette.DitherEngine;
import com.example.autopalette.client.palette.PaletteFilterHelper;
import com.example.autopalette.client.state.ArtMapCache;
import com.example.autopalette.client.util.FolderMosaicHelper;
import com.example.autopalette.client.util.ImageFileHelper;
import com.example.autopalette.client.util.MaterialHighlighter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public class DrawScreen extends ScaledPanelScreen {
    // 468x256 fits natively at 1.0x on 1920x1080 Default/Auto GUI scale (480x270)
    // and smoothly scales down via ScaledPanelScreen on 427x240 / smaller windows.
    private static final int PANEL_W = 468;
    private static final int PANEL_H = 256;

    // Column anchors (in local 0..PANEL_W, 0..PANEL_H coordinates)
    private static final int LEFT_X = 8;
    private static final int LEFT_W = 140;
    private static final int LIST_Y = 42;
    private static final int LIST_H = 172;

    private static final int CENTER_X = 156;
    private static final int CENTER_W = 166;
    private static final int MAT_GRID_Y = 63;
    private static final int MAT_GRID_H = 149;
    private static final int MAT_CELL_W = 77;
    private static final int MAT_CELL_H = 19;
    private static final int MAT_CELL_GAP_X = 4;
    private static final int MAT_CELL_GAP_Y = 2;
    private static final int MAT_COLS = 2;
    private static final int MAT_ROWS = 7;
    private static final int MAT_PAGE_SIZE = MAT_COLS * MAT_ROWS;

    private static final int AUTO_BOX_Y = 115;
    private static final int AUTO_BOX_H = 49;
    private static final int AUTO_ROW_H = 15;
    private static final int AUTO_VISIBLE_ROWS = 3;

    private static final int RIGHT_X = 330;
    private static final int RIGHT_W = 130;

    private static final int DITHER_OVERLAY_Y = 62;
    private static final int DITHER_OVERLAY_H = 162;

    private static final int[] STRENGTH_STEPS = {25, 50, 75, 100, 125, 150};

    // Directory browser state
    private final List<Path> directoryEntries = new ArrayList<>();
    private Path currentFolder;
    private boolean showDitherPicker = false;
    private int ditherPickerScroll = 0;
    private int autoContainerScroll = 0;

    // Dynamic widgets
    private Button thumbToggleBtn;
    private Button settingsTabBtn;
    private Button materialsTabBtn;
    private Button autoTabBtn;

    // Settings tab widgets
    private Button ditherPrevBtn;
    private Button ditherModeBtn;
    private Button ditherNextBtn;
    private Button strengthMinusBtn;
    private Button strengthPlusBtn;
    private Button secondaryDitherBtn;
    private Button canvasSizeBtn;
    private Button imageFitBtn;
    private Button orderBtn;
    private Button flowBtn;
    private Button maxColorsBtn;
    private Button dyesOnlyBtn;
    private Button settingsPaletteBtn;
    private Button delayMinusBtn;
    private Button delayPlusBtn;
    private Button smoothCamBtn;
    private Button verifyBtn;
    private Button autoSaveBtn;
    private EditBox autoSaveBox;
    private Button soundAlertsBtn;

    // Materials tab widgets
    private Button matFilterBtn;
    private Button matPaletteBtn;
    private Button matInfBtn;
    private Button matHighlightBtn;
    private Button matExportBtn;

    // Auto tab widgets
    private Button autoInfBtn;
    private Button autoOffhandBtn;
    private Button autoTitleBtn;
    private EditBox autoTitleCustomBox;
    private Button pickSupplyBtn;
    private Button pickOutputBtn;
    private Button noLookBtn;
    private Button useFolderBtn;
    private Button batchIdxPrevBtn;
    private Button resetBatchBtn;
    private Button batchIdxNextBtn;
    private Button clearContainersBtn;
    private Button pickBatchBtn;
    private Button startBatchBtn;

    // Right column & bottom bar widgets
    private Button previewToggleBtn;
    private Button drawBtn;
    private Button pauseBtn;
    private Button stopBtn;
    private Button folderPreviewBtn;
    private Button clearCacheBtn;
    private Button webhookBtn;
    private Button globalHighlightBtn;
    private EditBox donateAmountBox;
    private Button donatePayBtn;

    // Cached filtered material list for current frame / click hit testing
    private final List<ArtMapCache.MaterialEntry> displayedMaterials = new ArrayList<>();
    private final List<Path> cachedBatchImages = new ArrayList<>();
    private ArtMapCache.MaterialEntry hoveredMaterial = null;
    private int hoveredHaveCount = 0;

    private boolean lastBusy = false;
    private boolean lastPaused = false;

    public DrawScreen() {
        super(Component.literal("AutoPalette Turbo v2.0.9"), PANEL_W, PANEL_H);
        ArtMapCache.INSTANCE.ensureLoadedFromDisk();
    }

    public void navigateToSubfolder(String relativeSubfolder) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        cfg.currentSubfolder = relativeSubfolder == null ? "" : relativeSubfolder;
        cfg.save();
        this.currentFolder = ImageFileHelper.resolveSafeSubfolder(AutoPaletteConfig.getImagesDir(), cfg.currentSubfolder);
        ArtMapCache.INSTANCE.setFileScrollOffset(0);
        this.refreshDirectory();
    }

    @Override
    protected void initPanel() {
        ArtMapCache.INSTANCE.ensureLoadedFromDisk();
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        this.currentFolder = ImageFileHelper.resolveSafeSubfolder(AutoPaletteConfig.getImagesDir(), cfg.currentSubfolder);
        this.refreshDirectory();
        this.refreshBatchImagesCache();

        // === Top Header Bar: Donate to Saori Ayers on DC ===
        this.donateAmountBox = new EditBox(this.font, 370, 2, 54, 15, Component.literal("Donate Amount"));
        this.donateAmountBox.setMaxLength(12);
        this.donateAmountBox.setHint(Component.literal("amount"));
        this.addRenderableWidget(this.donateAmountBox);

        this.donatePayBtn = this.addRenderableWidget(Button.builder(Component.literal("Pay"), b -> this.sendDonateCommand())
                .bounds(427, 2, 33, 15).build());

        // === Left Column: Directory Browser ===
        this.addRenderableWidget(Button.builder(Component.literal("Upload"), b -> this.openUploadDialog())
                .bounds(LEFT_X, 22, 45, 17).build());
        this.thumbToggleBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.showDirectoryPreviews = !cfg.showDirectoryPreviews;
            cfg.save();
            this.clampFileScroll();
            this.updateAllLabels();
        }).bounds(LEFT_X + 48, 22, 50, 17).build());
        this.addRenderableWidget(Button.builder(Component.literal("Open"), b ->
                ImageFileHelper.openFolderInOs(this.currentFolder))
                .bounds(LEFT_X + 101, 22, 39, 17).build());

        // === Center Column: Tabs (Settings | Mats | Auto) ===
        int cx = CENTER_X;
        this.settingsTabBtn = this.addRenderableWidget(Button.builder(Component.literal("Settings"), b -> {
            cfg.activeTab = 0;
            cfg.save();
            this.showDitherPicker = false;
            this.updateVisibility();
        }).bounds(cx, 22, 53, 17).build());

        this.materialsTabBtn = this.addRenderableWidget(Button.builder(Component.literal("Mats"), b -> {
            cfg.activeTab = 1;
            cfg.save();
            this.showDitherPicker = false;
            this.updateVisibility();
        }).bounds(cx + 56, 22, 55, 17).build());

        this.autoTabBtn = this.addRenderableWidget(Button.builder(Component.literal("Auto"), b -> {
            cfg.activeTab = 2;
            cfg.save();
            this.showDitherPicker = false;
            this.refreshBatchImagesCache();
            this.updateAllLabels();
            this.updateVisibility();
        }).bounds(cx + 114, 22, 52, 17).build());

        // === Settings Tab ===
        this.ditherPrevBtn = this.addRenderableWidget(Button.builder(Component.literal("<"), b -> {
            DitherEngine.DitheringMode mode = DitherEngine.DitheringMode.byId(cfg.ditheringModeId).prev();
            cfg.ditheringModeId = mode.name();
            cfg.save();
            ArtMapCache.INSTANCE.reprocessCurrentImage();
            this.updateAllLabels();
            this.updateVisibility();
        }).bounds(cx, 42, 16, 18).build());

        this.ditherModeBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            this.showDitherPicker = !this.showDitherPicker;
            this.updateVisibility();
        }).bounds(cx + 18, 42, 130, 18).build());

        this.ditherNextBtn = this.addRenderableWidget(Button.builder(Component.literal(">"), b -> {
            DitherEngine.DitheringMode mode = DitherEngine.DitheringMode.byId(cfg.ditheringModeId).next();
            cfg.ditheringModeId = mode.name();
            cfg.save();
            ArtMapCache.INSTANCE.reprocessCurrentImage();
            this.updateAllLabels();
            this.updateVisibility();
        }).bounds(cx + 150, 42, 16, 18).build());

        this.strengthMinusBtn = this.addRenderableWidget(Button.builder(Component.literal("-"), b -> this.stepStrength(-1))
                .bounds(cx, 62, 16, 18).build());
        this.strengthPlusBtn = this.addRenderableWidget(Button.builder(Component.literal("+"), b -> this.stepStrength(1))
                .bounds(cx + 56, 62, 16, 18).build());

        this.secondaryDitherBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            DitherEngine.DitheringMode mode = DitherEngine.DitheringMode.byId(cfg.ditheringModeId);
            if (mode.supportsSerpentine) {
                cfg.serpentineDithering = !cfg.serpentineDithering;
            } else {
                cfg.colorMetricId = DitherEngine.ColorMetric.byId(cfg.colorMetricId).next().name();
            }
            cfg.save();
            ArtMapCache.INSTANCE.reprocessCurrentImage();
            this.updateAllLabels();
        }).bounds(cx + 76, 62, 90, 18).build());

        this.canvasSizeBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.canvasSizeIndex = (cfg.canvasSizeIndex + 1) % ArtMapCache.CANVAS_SIZES.length;
            cfg.save();
            ArtMapCache.INSTANCE.reprocessCurrentImage();
            this.updateAllLabels();
        }).bounds(cx, 82, 81, 18).build());

        this.imageFitBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.imageFitIndex = (cfg.imageFitIndex + 1) % ArtMapCache.IMAGE_FITS.length;
            cfg.save();
            ArtMapCache.INSTANCE.reprocessCurrentImage();
            this.updateAllLabels();
        }).bounds(cx + 85, 82, 81, 18).build());

        this.orderBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.paintOrderIndex = (cfg.paintOrderIndex + 1) % ArtMapCache.PAINT_ORDERS.length;
            cfg.save();
            this.updateAllLabels();
        }).bounds(cx, 102, 96, 18).build());

        this.flowBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.turboFlowLines = !cfg.turboFlowLines;
            cfg.save();
            this.updateAllLabels();
        }).bounds(cx + 99, 102, 67, 18).build());

        this.maxColorsBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.maxColorsIndex = (cfg.maxColorsIndex + 1) % ArtMapCache.COLOR_LIMITS.length;
            cfg.save();
            ArtMapCache.INSTANCE.reprocessCurrentImage();
            ArtMapCache.INSTANCE.setMaterialScrollOffset(0);
            this.updateAllLabels();
        }).bounds(cx, 122, 56, 18).build());

        this.dyesOnlyBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.dyesOnly = !cfg.dyesOnly;
            cfg.save();
            ArtMapCache.INSTANCE.reprocessCurrentImage();
            this.updateAllLabels();
        }).bounds(cx + 58, 122, 52, 18).build());

        this.settingsPaletteBtn = this.addRenderableWidget(Button.builder(Component.empty(), b ->
                Minecraft.getInstance().setScreen(new PaletteFilterScreen(this)))
                .bounds(cx + 112, 122, 54, 18).build());

        this.delayMinusBtn = this.addRenderableWidget(Button.builder(Component.literal("-"), b -> {
            cfg.stepSpeedFaster();
            this.updateAllLabels();
            this.updateVisibility();
        }).bounds(cx, 142, 14, 18).build());

        this.delayPlusBtn = this.addRenderableWidget(Button.builder(Component.literal("+"), b -> {
            cfg.stepSpeedSlower();
            this.updateAllLabels();
            this.updateVisibility();
        }).bounds(cx + 50, 142, 14, 18).build());

        this.smoothCamBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            if (cfg.isTurboMode()) {
                cfg.turboBucketFill = !cfg.turboBucketFill;
            } else {
                cfg.smoothCam = !cfg.smoothCam;
            }
            cfg.save();
            this.updateAllLabels();
        }).bounds(cx + 66, 142, 48, 18).build());

        this.verifyBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.autoVerify = !cfg.autoVerify;
            cfg.save();
            this.updateAllLabels();
        }).bounds(cx + 117, 142, 49, 18).build());

        this.autoSaveBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.autoSave = !cfg.autoSave;
            cfg.save();
            this.updateAllLabels();
        }).bounds(cx, 162, 54, 18).build());

        this.autoSaveBox = new EditBox(this.font, cx + 58, 162, 88, 18, Component.literal("Save Name"));
        this.autoSaveBox.setMaxLength(32);
        this.autoSaveBox.setHint(Component.literal(cfg.autoTitleEnabled ? "auto-title ON" : "artmap name"));
        this.autoSaveBox.setValue(cfg.saveName);
        this.autoSaveBox.setResponder(val -> {
            cfg.saveName = val;
            cfg.save();
        });
        this.addRenderableWidget(this.autoSaveBox);

        this.soundAlertsBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.soundAlerts = !cfg.soundAlerts;
            cfg.save();
            ArtMapCache.INSTANCE.setNotice("Sound alerts: " + (cfg.soundAlerts ? "ON" : "OFF"), cfg.soundAlerts ? 0xFF66FF88 : 0xFFFFCC66);
            this.updateAllLabels();
        }).bounds(cx + 148, 162, 18, 18).build());

        // === Materials Tab ===
        this.matFilterBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.materialsMissingOnly = !cfg.materialsMissingOnly;
            cfg.save();
            ArtMapCache.INSTANCE.setMaterialScrollOffset(0);
            this.updateAllLabels();
        }).bounds(cx, 42, 30, 18).build());

        this.matPaletteBtn = this.addRenderableWidget(Button.builder(Component.empty(), b ->
                Minecraft.getInstance().setScreen(new PaletteFilterScreen(this)))
                .bounds(cx + 32, 42, 52, 18).build());

        this.matInfBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.infinitePaint = !cfg.infinitePaint;
            cfg.save();
            ArtMapCache.INSTANCE.setMaterialScrollOffset(0);
            this.updateAllLabels();
        }).bounds(cx + 86, 42, 30, 18).build());

        this.matHighlightBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> this.toggleGlobalHighlight())
                .bounds(cx + 118, 42, 23, 18).build());

        this.matExportBtn = this.addRenderableWidget(Button.builder(Component.literal("Ex"), b -> this.exportMaterials())
                .bounds(cx + 143, 42, 23, 18).build());

        // === Auto Tab ===
        this.autoInfBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.infinitePaint = !cfg.infinitePaint;
            cfg.save();
            this.updateAllLabels();
        }).bounds(cx, 42, 81, 18).build());

        this.autoOffhandBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.autoOffhandCanvas = !cfg.autoOffhandCanvas;
            cfg.save();
            this.updateAllLabels();
        }).bounds(cx + 85, 42, 81, 18).build());

        this.autoTitleBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.autoTitleEnabled = !cfg.autoTitleEnabled;
            cfg.save();
            this.autoSaveBox.setHint(Component.literal(cfg.autoTitleEnabled ? "auto-title ON" : "artmap name"));
            this.updateAllLabels();
        }).bounds(cx, 62, 62, 18).build());

        this.autoTitleCustomBox = new EditBox(this.font, cx + 65, 62, 101, 18, Component.literal("Custom Word"));
        this.autoTitleCustomBox.setMaxLength(20);
        this.autoTitleCustomBox.setHint(Component.literal("customword"));
        this.autoTitleCustomBox.setValue(cfg.autoTitleCustomWord);
        this.autoTitleCustomBox.setResponder(val -> {
            cfg.autoTitleCustomWord = val;
            cfg.save();
        });
        this.addRenderableWidget(this.autoTitleCustomBox);

        this.pickSupplyBtn = this.addRenderableWidget(Button.builder(Component.literal("+Supply"), b -> {
            cfg.save();
            ContainerPicker.INSTANCE.startPicking(ContainerPicker.PickMode.SUPPLY);
            this.onClose();
        }).bounds(cx, 94, 54, 18).build());

        this.pickOutputBtn = this.addRenderableWidget(Button.builder(Component.literal("SetOut"), b -> {
            cfg.save();
            ContainerPicker.INSTANCE.startPicking(ContainerPicker.PickMode.OUTPUT);
            this.onClose();
        }).bounds(cx + 57, 94, 50, 18).build());

        this.noLookBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.openContainersNoLook = !cfg.openContainersNoLook;
            cfg.save();
            this.updateAllLabels();
        }).bounds(cx + 110, 94, 56, 18).build());

        this.useFolderBtn = this.addRenderableWidget(Button.builder(Component.literal("Use Folder"), b -> {
            String rel = ImageFileHelper.toRelativeString(AutoPaletteConfig.getImagesDir(), this.currentFolder);
            cfg.batchFolderRelative = rel;
            cfg.batchCustomSelectionActive = false;
            cfg.batchSelectedFiles.clear();
            this.refreshBatchImagesCache();
            int startIdx = 0;
            Path selected = ArtMapCache.INSTANCE.getSelectedImagePath();
            if (selected != null) {
                Path selNorm = selected.toAbsolutePath().normalize();
                for (int i = 0; i < this.cachedBatchImages.size(); i++) {
                    if (this.cachedBatchImages.get(i).equals(selNorm)) {
                        startIdx = i;
                        break;
                    }
                }
            }
            cfg.batchStartIndex = startIdx;
            cfg.save();
            int count = this.cachedBatchImages.size();
            String msg = count > 0
                    ? "Batch folder: " + count + " images (start #" + (startIdx + 1) + ")"
                    : "Batch folder: 0 images";
            ArtMapCache.INSTANCE.setNotice(msg, 0xFF66FF88);
            this.updateAllLabels();
            this.updateVisibility();
        }).bounds(cx, 167, 68, 18).build());

        this.batchIdxPrevBtn = this.addRenderableWidget(Button.builder(Component.literal("-"), b -> this.stepBatchStartIndex(-1))
                .bounds(cx + 70, 167, 14, 18).build());

        this.resetBatchBtn = this.addRenderableWidget(Button.builder(Component.literal("#1"), b -> {
            cfg.batchCustomSelectionActive = false;
            cfg.batchSelectedFiles.clear();
            cfg.batchStartIndex = 0;
            cfg.save();
            String first = this.cachedBatchImages.isEmpty() ? "" : ": " + this.cachedBatchImages.get(0).getFileName();
            ArtMapCache.INSTANCE.setNotice("Batch reset to all (start #1)" + first, 0xFFFFDD66);
            this.updateAllLabels();
            this.updateVisibility();
        }).bounds(cx + 85, 167, 38, 18).build());

        this.batchIdxNextBtn = this.addRenderableWidget(Button.builder(Component.literal("+"), b -> this.stepBatchStartIndex(1))
                .bounds(cx + 124, 167, 14, 18).build());

        this.clearContainersBtn = this.addRenderableWidget(Button.builder(Component.literal("Clr"), b -> {
            cfg.supplyContainers.clear();
            cfg.outputContainer = null;
            cfg.save();
            this.autoContainerScroll = 0;
            ArtMapCache.INSTANCE.setNotice("Cleared bound containers.", 0xFFFFCC66);
            this.updateAllLabels();
        }).bounds(cx + 140, 167, 26, 18).build());

        this.pickBatchBtn = this.addRenderableWidget(Button.builder(Component.literal("Pick"), b -> {
            cfg.save();
            Path batchFolder = ImageFileHelper.resolveSafeSubfolder(AutoPaletteConfig.getImagesDir(), cfg.batchFolderRelative);
            this.refreshBatchImagesCache();
            Minecraft.getInstance().setScreen(new BatchSelectionScreen(this, batchFolder, this.cachedBatchImages));
        }).bounds(cx, 202, 34, 19).build());

        this.startBatchBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            Path folder = ImageFileHelper.resolveSafeSubfolder(AutoPaletteConfig.getImagesDir(), cfg.batchFolderRelative);
            cfg.save();
            if (BatchAutomationManager.INSTANCE.startFolderBatch(folder)) {
                this.onClose();
            }
        }).bounds(cx + 36, 202, 130, 19).build());

        // === Right Column: Preview & Controls ===
        this.previewToggleBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.showMappedPreview = !cfg.showMappedPreview;
            cfg.save();
            this.updateAllLabels();
        }).bounds(RIGHT_X, 22, RIGHT_W, 17).build());

        this.drawBtn = this.addRenderableWidget(Button.builder(Component.literal("START DRAWING"), b -> {
            if (ArtMapCache.INSTANCE.hasActiveArtMap()) {
                cfg.saveName = this.autoSaveBox.getValue();
                cfg.save();
                boolean useAutoFlow = cfg.autoOffhandCanvas
                        || !cfg.supplyContainers.isEmpty()
                        || cfg.outputContainer != null;
                if (useAutoFlow && ArtMapCache.INSTANCE.getSelectedImagePath() != null) {
                    if (BatchAutomationManager.INSTANCE.startSingleAutomated(ArtMapCache.INSTANCE.getSelectedImagePath())) {
                        this.onClose();
                    }
                    return;
                }
                DitherEngine.DitheringMode mode = DitherEngine.DitheringMode.byId(cfg.ditheringModeId);
                String saveTitle = cfg.autoTitleEnabled
                        ? ArtTitleFormatter.buildTitle(ArtMapCache.INSTANCE.getSelectedImageName(), cfg.autoTitleCustomWord, null)
                        : cfg.saveName;
                AutoPainter.INSTANCE.startPainting(
                        ArtMapCache.INSTANCE.getMappedGrid(),
                        cfg.speedMode,
                        cfg.drawDelayTicks,
                        cfg.turboClicksPerTick,
                        cfg.turboFlowLines,
                        cfg.turboBucketFill,
                        cfg.smoothCam,
                        cfg.rotationSpeed,
                        ArtMapCache.PAINT_ORDERS[cfg.paintOrderIndex],
                        cfg.autoVerify,
                        cfg.autoSave,
                        saveTitle,
                        ArtMapCache.INSTANCE.getSelectedImageName(),
                        mode.displayName
                );
                if (AutoPainter.INSTANCE.isActive()) {
                    this.onClose();
                }
            } else {
                ArtMapCache.INSTANCE.setNotice("Select an image first!", 0xFFFF6666);
            }
        }).bounds(RIGHT_X, 191, RIGHT_W, 17).build());

        this.pauseBtn = this.addRenderableWidget(Button.builder(Component.literal("Pause"), b -> {
            if (BatchAutomationManager.INSTANCE.isActive()) {
                BatchAutomationManager.INSTANCE.togglePause();
            } else {
                AutoPainter.INSTANCE.togglePause();
            }
            this.updateAllLabels();
        }).bounds(RIGHT_X, 191, 66, 17).build());

        this.stopBtn = this.addRenderableWidget(Button.builder(Component.literal("Stop"), b -> {
            if (BatchAutomationManager.INSTANCE.isActive()) {
                BatchAutomationManager.INSTANCE.stopByUser();
            } else {
                AutoPainter.INSTANCE.stopPaintingByUser();
            }
            this.updateVisibility();
            this.updateAllLabels();
        }).bounds(RIGHT_X + 70, 191, 60, 17).build());

        this.folderPreviewBtn = this.addRenderableWidget(Button.builder(Component.literal("Folder View"), b -> {
            Path target = this.resolvePreviewFolder();
            if (target == null) {
                ArtMapCache.INSTANCE.setNotice("Open a folder with images first!", 0xFFFFAA55);
                return;
            }
            Minecraft.getInstance().setScreen(new FolderPreviewScreen(this, target));
        }).bounds(RIGHT_X, 210, 82, 15).build());

        this.clearCacheBtn = this.addRenderableWidget(Button.builder(Component.literal("Clear"), b -> {
            ArtMapCache.INSTANCE.clearCache();
            this.updateAllLabels();
            this.updateVisibility();
        }).bounds(RIGHT_X + 85, 210, 45, 15).build());

        // === Bottom Action Bar ===
        int barY = 232;
        this.addRenderableWidget(Button.builder(Component.literal("Image Splitter"), b ->
                Minecraft.getInstance().setScreen(new ImageSplitterScreen(this)))
                .bounds(8, barY, 96, 18).build());

        this.webhookBtn = this.addRenderableWidget(Button.builder(Component.empty(), b ->
                Minecraft.getInstance().setScreen(new DiscordWebhookScreen(this)))
                .bounds(108, barY, 90, 18).build());

        this.globalHighlightBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> this.toggleGlobalHighlight())
                .bounds(202, barY, 128, 18).build());

        this.addRenderableWidget(Button.builder(Component.literal("Close (Cached)"), b -> this.onClose())
                .bounds(334, barY, 126, 18).build());

        this.lastBusy = BatchAutomationManager.INSTANCE.isActive() || AutoPainter.INSTANCE.isActive();
        this.lastPaused = BatchAutomationManager.INSTANCE.isActive()
                ? BatchAutomationManager.INSTANCE.isPaused()
                : AutoPainter.INSTANCE.isPaused();
        this.updateAllLabels();
        this.updateVisibility();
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
        cfg.ditheringStrengthPercent = STRENGTH_STEPS[nextIdx];
        cfg.save();
        ArtMapCache.INSTANCE.reprocessCurrentImage();
        this.updateAllLabels();
    }

    private void toggleGlobalHighlight() {
        if (MaterialHighlighter.isActive()) {
            MaterialHighlighter.setActive(false);
            ArtMapCache.INSTANCE.setNotice("Material highlighting OFF.", 0xFFFF9966);
        } else {
            MaterialHighlighter.clearFocus();
            List<String> needed = new ArrayList<>();
            for (ArtMapCache.MaterialEntry entry : ArtMapCache.INSTANCE.getMaterialsList()) {
                if (entry.itemId != null && !entry.itemId.isEmpty()) {
                    needed.add(entry.itemId);
                }
            }
            if (needed.isEmpty()) {
                ArtMapCache.INSTANCE.setNotice("No materials to highlight yet.", 0xFFFFAA55);
            } else {
                MaterialHighlighter.replaceNeededItems(needed);
                MaterialHighlighter.setActive(true);
                ArtMapCache.INSTANCE.setNotice("Highlighting " + needed.size() + " needed items!", 0xFF66FF88);
            }
        }
        this.updateAllLabels();
    }

    private void openUploadDialog() {
        ArtMapCache.INSTANCE.setNotice("Opening file picker...", 0xFFFFDD66);
        ImageFileHelper.chooseImageAsync(
                "Upload Image to AutoPalette",
                sourcePath -> {
                    if (sourcePath == null) {
                        ArtMapCache.INSTANCE.setNotice("Upload cancelled.", 0xFFAAAAAA);
                        return;
                    }
                    try {
                        Path copied = ImageFileHelper.copyImageIntoDirectory(sourcePath, this.currentFolder);
                        ThumbnailCache.INSTANCE.clearFailed();
                        this.refreshDirectory();
                        ArtMapCache.INSTANCE.selectImage(copied);
                        this.updateAllLabels();
                        this.updateVisibility();
                    } catch (IOException e) {
                        ArtMapCache.INSTANCE.setNotice("Upload failed: " + e.getMessage(), 0xFFFF6666);
                    }
                },
                err -> ArtMapCache.INSTANCE.setNotice(err, 0xFFFF6666)
        );
    }

    private void refreshDirectory() {
        this.directoryEntries.clear();
        if (this.currentFolder == null) {
            this.currentFolder = AutoPaletteConfig.getImagesDir();
        }
        Path root = AutoPaletteConfig.getImagesDir().toAbsolutePath().normalize();
        Path cur = this.currentFolder.toAbsolutePath().normalize();
        if (!cur.equals(root)) {
            this.directoryEntries.add(cur.getParent());
        }
        this.directoryEntries.addAll(ImageFileHelper.listDirectory(cur));
        this.clampFileScroll();
        this.refreshBatchImagesCache();
    }

    private int getRowHeight() {
        return AutoPaletteConfig.get().showDirectoryPreviews ? 22 : 16;
    }

    private int getVisibleFileRows() {
        return LIST_H / this.getRowHeight();
    }

    private void clampFileScroll() {
        int maxScroll = Math.max(0, this.directoryEntries.size() - this.getVisibleFileRows());
        int cur = ArtMapCache.INSTANCE.getFileScrollOffset();
        if (cur > maxScroll) {
            ArtMapCache.INSTANCE.setFileScrollOffset(maxScroll);
        }
    }

    private boolean isParentMarker(int entryIndex) {
        if (entryIndex != 0 || this.directoryEntries.isEmpty()) return false;
        Path root = AutoPaletteConfig.getImagesDir().toAbsolutePath().normalize();
        return !this.currentFolder.toAbsolutePath().normalize().equals(root);
    }

    private void updateAllLabels() {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        DitherEngine.DitheringMode mode = DitherEngine.DitheringMode.byId(cfg.ditheringModeId);

        this.thumbToggleBtn.setMessage(Component.literal("Img:" + (cfg.showDirectoryPreviews ? "§aON" : "§7OFF")));

        String shortDither = mode.displayName;
        if (this.font.width(shortDither + " ▼") > 120) {
            while (shortDither.length() > 4 && this.font.width(shortDither + ".. ▼") > 120) {
                shortDither = shortDither.substring(0, shortDither.length() - 1);
            }
            shortDither = shortDither + "..";
        }
        this.ditherModeBtn.setMessage(Component.literal(shortDither + " ▼"));

        if (mode.supportsSerpentine) {
            this.secondaryDitherBtn.setMessage(Component.literal("Serp: " + (cfg.serpentineDithering ? "§aON" : "§7OFF")));
            this.secondaryDitherBtn.active = !this.showDitherPicker && cfg.activeTab == 0;
        } else {
            DitherEngine.ColorMetric metric = DitherEngine.ColorMetric.byId(cfg.colorMetricId);
            boolean fixedMetric = mode == DitherEngine.DitheringMode.NONE_NEAREST
                    || mode == DitherEngine.DitheringMode.NONE_PERCEPTUAL
                    || mode == DitherEngine.DitheringMode.NONE_CIELAB;
            this.secondaryDitherBtn.setMessage(Component.literal(fixedMetric ? "Metric: Auto" : "Metric: " + metric.label));
            this.secondaryDitherBtn.active = !fixedMetric && !this.showDitherPicker && cfg.activeTab == 0;
        }

        int sz = ArtMapCache.CANVAS_SIZES[cfg.canvasSizeIndex];
        this.canvasSizeBtn.setMessage(Component.literal("Size: " + sz + "x" + sz));
        this.imageFitBtn.setMessage(Component.literal("Fit: " + ArtMapCache.IMAGE_FITS[cfg.imageFitIndex]));
        String orderName = ArtMapCache.PAINT_ORDERS[cfg.paintOrderIndex];
        String shortOrder = switch (orderName) {
            case "Turbo-Optimized" -> "Turbo";
            case "Color-Optimized" -> "Color";
            case "Snake" -> "Snake";
            case "Row by Row (L to R)" -> "Row L→R";
            case "Row by Row (R to L)" -> "Row R→L";
            case "Column by Column" -> "Cols";
            default -> orderName;
        };
        this.orderBtn.setMessage(Component.literal("Order: " + shortOrder));
        this.flowBtn.setMessage(Component.literal("Flow: " + (cfg.turboFlowLines ? "§aON" : "§7OFF")));
        int limit = ArtMapCache.COLOR_LIMITS[cfg.maxColorsIndex];
        this.maxColorsBtn.setMessage(Component.literal("Col:" + (limit == -1 ? "All" : String.valueOf(limit))));
        this.dyesOnlyBtn.setMessage(Component.literal("Dyes:" + (cfg.dyesOnly ? "§aON" : "§7OFF")));
        String paletteBadge = PaletteFilterHelper.shortBadge(
                cfg.materialFilterMode,
                cfg.disabledMaterialIds,
                cfg.allowedMaterialIds,
                cfg.allowCoalShading,
                cfg.allowFeatherShading
        );
        this.settingsPaletteBtn.setMessage(Component.literal(paletteBadge));
        if (cfg.isTurboMode()) {
            this.smoothCamBtn.setMessage(Component.literal("Bkt:" + (cfg.turboBucketFill ? "§aON" : "§7OFF")));
        } else {
            this.smoothCamBtn.setMessage(Component.literal("Cam:" + (cfg.smoothCam ? "§aON" : "§7OFF")));
        }
        this.verifyBtn.setMessage(Component.literal("Vfy:" + (cfg.autoVerify ? "§aON" : "§7OFF")));
        this.autoSaveBtn.setMessage(Component.literal("Save:" + (cfg.autoSave ? "§aON" : "§7OFF")));
        this.soundAlertsBtn.setMessage(Component.literal(cfg.soundAlerts ? "§a♪" : "§7♪"));

        this.matFilterBtn.setMessage(Component.literal(cfg.materialsMissingOnly ? "§eMis" : "All"));
        this.matPaletteBtn.setMessage(Component.literal(paletteBadge));
        this.matInfBtn.setMessage(Component.literal(cfg.infinitePaint ? "§a1x" : "§7Nx"));
        String hlLabel;
        if (!MaterialHighlighter.isActive()) {
            hlLabel = "Highlight: §7OFF";
        } else if (MaterialHighlighter.isFocusMode()) {
            hlLabel = "Highlight: §61 Item";
        } else {
            hlLabel = "Highlight: §aALL";
        }
        this.matHighlightBtn.setMessage(Component.literal(MaterialHighlighter.isActive() ? (MaterialHighlighter.isFocusMode() ? "§61F" : "§aHL") : "HL"));
        this.globalHighlightBtn.setMessage(Component.literal(hlLabel));

        this.autoInfBtn.setMessage(Component.literal("Inf 1x: " + (cfg.infinitePaint ? "§aON" : "§7OFF")));
        this.autoOffhandBtn.setMessage(Component.literal("Offhand: " + (cfg.autoOffhandCanvas ? "§aON" : "§7OFF")));
        this.autoTitleBtn.setMessage(Component.literal("Title: " + (cfg.autoTitleEnabled ? "§aON" : "§7OFF")));
        this.noLookBtn.setMessage(Component.literal(cfg.openContainersNoLook ? "§aNoLook" : "§7Look"));
        int folderCount = this.cachedBatchImages.size();
        int startIdx = BatchAutomationManager.clampBatchStartIndex(cfg.batchStartIndex, folderCount);
        int selectedCount = this.getEffectiveSelectedBatchNames(cfg).size();
        if (cfg.batchCustomSelectionActive) {
            this.resetBatchBtn.setMessage(Component.literal(selectedCount + "/" + folderCount));
            this.startBatchBtn.setMessage(Component.literal("START SEL (" + selectedCount + "/" + folderCount + ")"));
        } else if (folderCount == 0) {
            this.startBatchBtn.setMessage(Component.literal("START BATCH (0)"));
            this.resetBatchBtn.setMessage(Component.literal("#0"));
        } else if (startIdx == 0) {
            this.startBatchBtn.setMessage(Component.literal("START BATCH (" + folderCount + ")"));
            this.resetBatchBtn.setMessage(Component.literal("#1/" + folderCount));
        } else {
            this.startBatchBtn.setMessage(Component.literal(
                    "START #" + (startIdx + 1) + "-" + folderCount + " (" + (folderCount - startIdx) + ")"
            ));
            this.resetBatchBtn.setMessage(Component.literal("#" + (startIdx + 1) + "/" + folderCount));
        }

        this.previewToggleBtn.setMessage(Component.literal(cfg.showMappedPreview ? "Preview: §bMapped" : "Preview: §eOriginal"));
        this.webhookBtn.setMessage(Component.literal("Webhook " + (cfg.isWebhookConfigured() ? "§a●" : "§7○")));

        if (this.pauseBtn != null) {
            boolean paused = BatchAutomationManager.INSTANCE.isActive()
                    ? BatchAutomationManager.INSTANCE.isPaused()
                    : AutoPainter.INSTANCE.isPaused();
            this.pauseBtn.setMessage(Component.literal(paused ? "§aResume" : "§ePause"));
        }

        int totalMats = ArtMapCache.INSTANCE.getMaterialsList().size();
        this.materialsTabBtn.setMessage(Component.literal(totalMats > 0 ? "Mats(" + totalMats + ")" : "Mats"));
    }

    private void updateVisibility() {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        boolean inSettings = cfg.activeTab == 0;
        boolean inMaterials = cfg.activeTab == 1;
        boolean inAuto = cfg.activeTab == 2;
        boolean enableSettingsWidgets = inSettings && !this.showDitherPicker;
        DitherEngine.DitheringMode mode = DitherEngine.DitheringMode.byId(cfg.ditheringModeId);

        this.settingsTabBtn.active = !inSettings;
        this.materialsTabBtn.active = !inMaterials;
        this.autoTabBtn.active = !inAuto;

        this.ditherPrevBtn.visible = inSettings;
        this.ditherPrevBtn.active = enableSettingsWidgets;
        this.ditherModeBtn.visible = inSettings;
        this.ditherModeBtn.active = inSettings;
        this.ditherNextBtn.visible = inSettings;
        this.ditherNextBtn.active = enableSettingsWidgets;

        this.strengthMinusBtn.visible = inSettings;
        this.strengthMinusBtn.active = enableSettingsWidgets && mode.supportsStrength;
        this.strengthPlusBtn.visible = inSettings;
        this.strengthPlusBtn.active = enableSettingsWidgets && mode.supportsStrength;

        boolean fixedMetric = mode == DitherEngine.DitheringMode.NONE_NEAREST
                || mode == DitherEngine.DitheringMode.NONE_PERCEPTUAL
                || mode == DitherEngine.DitheringMode.NONE_CIELAB;
        this.secondaryDitherBtn.visible = inSettings;
        this.secondaryDitherBtn.active = enableSettingsWidgets && (mode.supportsSerpentine || !fixedMetric);

        this.canvasSizeBtn.visible = inSettings;
        this.canvasSizeBtn.active = enableSettingsWidgets;
        this.imageFitBtn.visible = inSettings;
        this.imageFitBtn.active = enableSettingsWidgets;
        this.orderBtn.visible = inSettings;
        this.orderBtn.active = enableSettingsWidgets;
        this.flowBtn.visible = inSettings;
        this.flowBtn.active = enableSettingsWidgets && cfg.isTurboMode();
        this.maxColorsBtn.visible = inSettings;
        this.maxColorsBtn.active = enableSettingsWidgets;
        this.dyesOnlyBtn.visible = inSettings;
        this.dyesOnlyBtn.active = enableSettingsWidgets;
        this.settingsPaletteBtn.visible = inSettings;
        this.settingsPaletteBtn.active = enableSettingsWidgets;
        this.delayMinusBtn.visible = inSettings;
        this.delayMinusBtn.active = enableSettingsWidgets;
        this.delayPlusBtn.visible = inSettings;
        this.delayPlusBtn.active = enableSettingsWidgets;
        this.smoothCamBtn.visible = inSettings;
        this.smoothCamBtn.active = enableSettingsWidgets;
        this.verifyBtn.visible = inSettings;
        this.verifyBtn.active = enableSettingsWidgets;
        this.autoSaveBtn.visible = inSettings;
        this.autoSaveBtn.active = enableSettingsWidgets;
        this.autoSaveBox.visible = inSettings && !this.showDitherPicker;
        this.autoSaveBox.setEditable(enableSettingsWidgets);
        this.soundAlertsBtn.visible = inSettings;
        this.soundAlertsBtn.active = enableSettingsWidgets;

        this.matFilterBtn.visible = inMaterials;
        this.matFilterBtn.active = inMaterials;
        this.matPaletteBtn.visible = inMaterials;
        this.matPaletteBtn.active = inMaterials;
        this.matInfBtn.visible = inMaterials;
        this.matInfBtn.active = inMaterials;
        this.matHighlightBtn.visible = inMaterials;
        this.matHighlightBtn.active = inMaterials;
        this.matExportBtn.visible = inMaterials;
        this.matExportBtn.active = inMaterials && !ArtMapCache.INSTANCE.getMaterialsList().isEmpty();

        boolean busy = BatchAutomationManager.INSTANCE.isActive() || AutoPainter.INSTANCE.isActive();
        int folderCount = this.cachedBatchImages.size();
        int startIdx = BatchAutomationManager.clampBatchStartIndex(cfg.batchStartIndex, folderCount);
        int selectedCount = this.getEffectiveSelectedBatchNames(cfg).size();

        this.autoInfBtn.visible = inAuto;
        this.autoInfBtn.active = inAuto;
        this.autoOffhandBtn.visible = inAuto;
        this.autoOffhandBtn.active = inAuto;
        this.autoTitleBtn.visible = inAuto;
        this.autoTitleBtn.active = inAuto;
        this.autoTitleCustomBox.visible = inAuto;
        this.autoTitleCustomBox.setEditable(inAuto);
        this.pickSupplyBtn.visible = inAuto;
        this.pickSupplyBtn.active = inAuto;
        this.pickOutputBtn.visible = inAuto;
        this.pickOutputBtn.active = inAuto;
        this.noLookBtn.visible = inAuto;
        this.noLookBtn.active = inAuto;
        this.useFolderBtn.visible = inAuto;
        this.useFolderBtn.active = inAuto;
        this.batchIdxPrevBtn.visible = inAuto;
        this.batchIdxPrevBtn.active = inAuto && folderCount > 1 && (cfg.batchCustomSelectionActive || startIdx > 0);
        this.resetBatchBtn.visible = inAuto;
        this.resetBatchBtn.active = inAuto && folderCount > 0 && (cfg.batchCustomSelectionActive || startIdx > 0);
        this.batchIdxNextBtn.visible = inAuto;
        this.batchIdxNextBtn.active = inAuto && folderCount > 1 && (cfg.batchCustomSelectionActive || startIdx < folderCount - 1);
        this.clearContainersBtn.visible = inAuto;
        this.clearContainersBtn.active = inAuto;
        this.pickBatchBtn.visible = inAuto;
        this.pickBatchBtn.active = inAuto && folderCount > 0;
        this.startBatchBtn.visible = inAuto;
        this.startBatchBtn.active = inAuto && !busy && selectedCount > 0;

        this.drawBtn.visible = !busy;
        this.drawBtn.active = !busy && ArtMapCache.INSTANCE.hasActiveArtMap();
        this.pauseBtn.visible = busy;
        this.pauseBtn.active = busy;
        this.stopBtn.visible = busy;
        this.stopBtn.active = busy;
        this.folderPreviewBtn.active = this.resolvePreviewFolder() != null;
        this.clearCacheBtn.active = ArtMapCache.INSTANCE.hasActiveArtMap();
    }

    private Path resolvePreviewFolder() {
        if (this.currentFolder != null && !ImageFileHelper.listImagesInFolder(this.currentFolder).isEmpty()) {
            return this.currentFolder;
        }
        Path sel = ArtMapCache.INSTANCE.getSelectedImagePath();
        if (sel != null && sel.getParent() != null && !ImageFileHelper.listImagesInFolder(sel.getParent()).isEmpty()) {
            return sel.getParent();
        }
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        Path batchFolder = ImageFileHelper.resolveSafeSubfolder(AutoPaletteConfig.getImagesDir(), cfg.batchFolderRelative);
        if (!ImageFileHelper.listImagesInFolder(batchFolder).isEmpty()) {
            return batchFolder;
        }
        return null;
    }

    @Override
    public void tick() {
        super.tick();
        boolean busy = BatchAutomationManager.INSTANCE.isActive() || AutoPainter.INSTANCE.isActive();
        boolean paused = BatchAutomationManager.INSTANCE.isActive()
                ? BatchAutomationManager.INSTANCE.isPaused()
                : AutoPainter.INSTANCE.isPaused();
        if (busy != this.lastBusy || paused != this.lastPaused) {
            this.lastBusy = busy;
            this.lastPaused = paused;
            this.updateAllLabels();
            this.updateVisibility();
        }
    }

    @Override
    protected void extractPanel(GuiGraphics context, int mouseX, int mouseY, float delta) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();

        context.fill(0, 0, PANEL_W, PANEL_H, 0x70101012);
        drawOutline(context, 0, 0, PANEL_W, PANEL_H, 0x55FFFFFF);
        // Header bar
        context.fill(0, 0, PANEL_W, 19, 0x66000000);
        String titleText = "§f§lAutoPalette §dTurbo";
        context.drawString(this.font, titleText, 8, 6, 0xFFFFFFFF);
        int infoX = 8 + this.font.width(titleText) + 8;

        String plainDonateLabel = "Donate to Saori Ayers on DC:";
        int donateLabelX = 366 - this.font.width(plainDonateLabel);
        context.drawString(this.font, "§e" + plainDonateLabel, donateLabelX, 6, 0xFFFFDD55);

        int maxHeaderInfoW = donateLabelX - 8 - infoX;
        if (maxHeaderInfoW >= 24) {
            String notice = ArtMapCache.INSTANCE.getLastNotice();
            if (!notice.isEmpty()) {
                context.drawString(this.font, this.trimToWidth(notice, maxHeaderInfoW), infoX, 6, ArtMapCache.INSTANCE.getLastNoticeColor());
            } else {
                String rel = ImageFileHelper.toRelativeString(AutoPaletteConfig.getImagesDir(), this.currentFolder);
                String crumb = rel.isEmpty() ? "images/" : "images/" + rel + "/";
                context.drawString(this.font, this.trimToWidth(crumb, maxHeaderInfoW), infoX, 6, 0xFFCCCCCC);
            }
        }

        // Subtle dividers
        context.fill(152, 22, 153, 226, 0x28FFFFFF);
        context.fill(326, 22, 327, 226, 0x28FFFFFF);
        context.fill(6, 228, PANEL_W - 6, 229, 0x28FFFFFF);

        this.renderDirectoryBrowser(context, mouseX, mouseY);
        if (cfg.activeTab == 0) {
            this.renderSettingsInfo(context);
        } else if (cfg.activeTab == 1) {
            this.renderMaterialsGrid(context, mouseX, mouseY);
        } else {
            this.renderAutoTab(context, mouseX, mouseY);
        }
        this.renderPreviewAndStatus(context);

        this.extractWidgets(context, mouseX, mouseY, delta);

        if (this.showDitherPicker && cfg.activeTab == 0) {
            this.renderDitherPickerOverlay(context, mouseX, mouseY);
        }
    }

    @Override
    protected void extractScreenOverlays(GuiGraphics context, int screenMouseX, int screenMouseY) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        if (this.hoveredMaterial != null && cfg.activeTab == 1 && !this.showDitherPicker) {
            int req = this.hoveredMaterial.requiredCount(cfg.infinitePaint);
            int stacks = this.hoveredMaterial.count / 64;
            int rem = this.hoveredMaterial.count % 64;
            boolean focused = MaterialHighlighter.isFocusedItem(this.hoveredMaterial.itemId);
            List<Component> tip = new ArrayList<>();
            tip.add(Component.literal("§f" + this.hoveredMaterial.name));
            if (cfg.infinitePaint) {
                tip.add(Component.literal("§7Need: §a" + req + " §8(Infinite Paint 1x)"));
                tip.add(Component.literal("§7Pixels: §f" + this.hoveredMaterial.count));
            } else {
                tip.add(Component.literal("§7Need: §f" + req + " §8(" + stacks + "s+" + rem + ")"));
            }
            tip.add(Component.literal((this.hoveredHaveCount >= req ? "§a" : (this.hoveredHaveCount > 0 ? "§e" : "§c")) + "Have: " + this.hoveredHaveCount));
            tip.add(Component.literal(focused ? "§6L-click: stop focus §8· §cR-click: disable" : "§8L-click: highlight · R-click: disable"));
            context.setComponentTooltipForNextFrame(this.font, tip, screenMouseX, screenMouseY);
            return;
        }
        int localX = this.toLocalMouseX(screenMouseX);
        int localY = this.toLocalMouseY(screenMouseY);
        int cx = CENTER_X;
        if (cfg.activeTab == 0 && !this.showDitherPicker) {
            if (localX >= cx + 112 && localX <= cx + 166 && localY >= 122 && localY <= 140) {
                List<Component> tip = List.of(
                        Component.literal("§dPalette & Material Filter"),
                        Component.literal("§7Mode: §f" + PaletteFilterHelper.modeDisplayName(cfg.materialFilterMode)),
                        Component.literal("§7Coal: " + (cfg.allowCoalShading ? "§aON" : "§cOFF") + " §8· §7Feather: " + (cfg.allowFeatherShading ? "§aON" : "§cOFF")),
                        Component.literal("§8Click to disable or whitelist materials.")
                );
                context.setComponentTooltipForNextFrame(this.font, tip, screenMouseX, screenMouseY);
            } else if (localX >= cx + 148 && localX <= cx + 166 && localY >= 162 && localY <= 180) {
                context.setComponentTooltipForNextFrame(this.font, List.of(
                        Component.literal("§bSound Alerts: " + (cfg.soundAlerts ? "§aON" : "§7OFF")),
                        Component.literal("§7Plays subtle sounds on finish, stop,"),
                        Component.literal("§7missing material, or stall warning.")
                ), screenMouseX, screenMouseY);
            } else if (localX >= cx + 15 && localX <= cx + 49 && localY >= 142 && localY <= 160) {
                List<Component> tip = List.of(
                        Component.literal("§dSpeed: §f" + cfg.getSpeedLabel() + " §8(- faster / + slower)"),
                        Component.literal("§7AUTO: §fProbes server cooldown + flowBrush"),
                        Component.literal("§7Nx/t: §fMulti-click burst w/ drop guard"),
                        Component.literal("§7Nt: §fClassic safe tick delay")
                );
                context.setComponentTooltipForNextFrame(this.font, tip, screenMouseX, screenMouseY);
            } else if (localX >= cx + 99 && localX <= cx + 166 && localY >= 102 && localY <= 120) {
                List<Component> tip = List.of(
                        Component.literal("§dFlow Lines: " + (cfg.turboFlowLines ? "§aON" : "§7OFF")),
                        Component.literal("§7Chains 3–128 px per ArtMap right-click"),
                        Component.literal("§7with zero-stray-line LEFT_CLICK breakers.")
                );
                context.setComponentTooltipForNextFrame(this.font, tip, screenMouseX, screenMouseY);
            } else if (localX >= cx + 66 && localX <= cx + 114 && localY >= 142 && localY <= 160) {
                if (cfg.isTurboMode()) {
                    List<Component> tip = List.of(
                            Component.literal("§dBucket Pre-Fill: " + (cfg.turboBucketFill ? "§aON" : "§7OFF")),
                            Component.literal("§7Fills largest blank/uniform region in"),
                            Component.literal("§71 click if you carry a bucket."),
                            Component.literal("§8Safely restores your offhand item.")
                    );
                    context.setComponentTooltipForNextFrame(this.font, tip, screenMouseX, screenMouseY);
                } else {
                    List<Component> tip = List.of(
                            Component.literal("§fSmooth Camera: " + (cfg.smoothCam ? "§aON" : "§7OFF")),
                            Component.literal("§7Gradually turns camera in Delay mode.")
                    );
                    context.setComponentTooltipForNextFrame(this.font, tip, screenMouseX, screenMouseY);
                }
            }
            return;
        }
        if (cfg.activeTab == 1 && localX >= cx + 32 && localX <= cx + 84 && localY >= 42 && localY <= 60) {
            context.setComponentTooltipForNextFrame(this.font, List.of(
                    Component.literal("§dPalette & Material Filter"),
                    Component.literal("§7Mode: §f" + PaletteFilterHelper.modeDisplayName(cfg.materialFilterMode)),
                    Component.literal("§8Disable dyes or switch to Allowed Only.")
            ), screenMouseX, screenMouseY);
            return;
        }
        if (cfg.activeTab == 2) {
            if (localX >= cx && localX <= cx + 81 && localY >= 42 && localY <= 60) {
                context.setComponentTooltipForNextFrame(this.font, List.of(
                        Component.literal("§dInfinite Paint (1x): " + (cfg.infinitePaint ? "§aON" : "§7OFF")),
                        Component.literal("§7Only pulls & requires 1 item per color"),
                        Component.literal("§7(splits 1 item out of full stacks).")
                ), screenMouseX, screenMouseY);
            } else if (localX >= cx + 85 && localX <= cx + 166 && localY >= 42 && localY <= 60) {
                context.setComponentTooltipForNextFrame(this.font, List.of(
                        Component.literal("§dOffhand Blank Canvas: " + (cfg.autoOffhandCanvas ? "§aON" : "§7OFF")),
                        Component.literal("§7Swaps blank canvas from offhand to"),
                        Component.literal("§7place on empty easel (non-shift click)."),
                        Component.literal("§8Returns remaining stack to offhand.")
                ), screenMouseX, screenMouseY);
            } else if (localX >= cx && localX <= cx + 62 && localY >= 62 && localY <= 80) {
                context.setComponentTooltipForNextFrame(this.font, List.of(
                        Component.literal("§dAuto Title: " + (cfg.autoTitleEnabled ? "§aON" : "§7OFF")),
                        Component.literal("§7Saves as <file>_<customword>, keeping"),
                        Component.literal("§7r1_c2 prefixes (ArtMap 3–16 chars).")
                ), screenMouseX, screenMouseY);
            } else if (localX >= cx && localX <= cx + 54 && localY >= 94 && localY <= 112) {
                context.setComponentTooltipForNextFrame(this.font, List.of(
                        Component.literal("§aBind Supply Containers"),
                        Component.literal("§7Right-click chests/barrels/shulkers"),
                        Component.literal("§7in-world to toggle. Press §fH §7when done.")
                ), screenMouseX, screenMouseY);
            } else if (localX >= cx + 57 && localX <= cx + 107 && localY >= 94 && localY <= 112) {
                context.setComponentTooltipForNextFrame(this.font, List.of(
                        Component.literal("§eSet Output Container"),
                        Component.literal("§7Deposits newly finished map art"),
                        Component.literal("§7after each saved painting.")
                ), screenMouseX, screenMouseY);
            } else if (localX >= cx + 110 && localX <= cx + 166 && localY >= 94 && localY <= 112) {
                context.setComponentTooltipForNextFrame(this.font, List.of(
                        Component.literal("§dNo-Look Open: " + (cfg.openContainersNoLook ? "§aON" : "§7OFF")),
                        Component.literal("§7ON: opens containers without rotating."),
                        Component.literal("§8OFF: rotates to look (strict anti-cheat).")
                ), screenMouseX, screenMouseY);
            } else if (localX >= cx && localX <= cx + 68 && localY >= 167 && localY <= 185) {
                context.setComponentTooltipForNextFrame(this.font, List.of(
                        Component.literal("§fUse Current Folder"),
                        Component.literal("§7Binds the folder shown on the left"),
                        Component.literal("§7and sorts tiles naturally (r1_c2 < r1_c10)."),
                        Component.literal("§8Starts on selected image if inside folder.")
                ), screenMouseX, screenMouseY);
            } else if (localX >= cx + 70 && localX <= cx + 138 && localY >= 167 && localY <= 185) {
                int count = this.cachedBatchImages.size();
                if (cfg.batchCustomSelectionActive) {
                    int sel = this.getEffectiveSelectedBatchNames(cfg).size();
                    context.setComponentTooltipForNextFrame(this.font, List.of(
                            Component.literal("§aCustom Selection: §f" + sel + "/" + count),
                            Component.literal("§7Use §fPick§7, checkboxes, or right-click files."),
                            Component.literal("§8Click §f-/+/#§8 to switch back to range mode.")
                    ), screenMouseX, screenMouseY);
                } else {
                    int startIdx = BatchAutomationManager.clampBatchStartIndex(cfg.batchStartIndex, count);
                    String startName = count > 0 ? this.cachedBatchImages.get(startIdx).getFileName().toString() : "none";
                    context.setComponentTooltipForNextFrame(this.font, List.of(
                            Component.literal("§aBatch Start Image: §f" + (count > 0 ? "#" + (startIdx + 1) + "/" + count : "#0")),
                            Component.literal("§7File: §f" + startName),
                            Component.literal("§7Use §f-/+§7, scroll, or click a file on left"),
                            Component.literal("§8Click §f#§8 to reset to #1.")
                    ), screenMouseX, screenMouseY);
                }
            } else if (localX >= cx + 140 && localX <= cx + 166 && localY >= 167 && localY <= 185) {
                context.setComponentTooltipForNextFrame(this.font, List.of(
                        Component.literal("§eClear Containers"),
                        Component.literal("§7Removes all bound Supply & Output boxes.")
                ), screenMouseX, screenMouseY);
            } else if (localX >= cx && localX <= cx + 34 && localY >= 202 && localY <= 221) {
                context.setComponentTooltipForNextFrame(this.font, List.of(
                        Component.literal("§aPick Specific Artmaps"),
                        Component.literal("§7Open checklist to choose exact tiles."),
                        Component.literal("§8Or click checkboxes / right-click files on left.")
                ), screenMouseX, screenMouseY);
            } else if (localX >= cx + 36 && localX <= cx + 166 && localY >= 202 && localY <= 221) {
                int count = this.cachedBatchImages.size();
                int startIdx = BatchAutomationManager.clampBatchStartIndex(cfg.batchStartIndex, count);
                int toRun = this.getEffectiveSelectedBatchNames(cfg).size();
                long estTotalMs = toRun > 0 ? this.estimateBatchTotalMillis(cfg, toRun) : -1L;
                List<Component> tip = new ArrayList<>();
                if (cfg.batchCustomSelectionActive) {
                    tip.add(Component.literal("§dCustom Batch: §f" + toRun + "/" + count + " selected"));
                } else {
                    tip.add(Component.literal("§dFolder Batch: §f" + (toRun > 0 ? "#" + (startIdx + 1) + "–#" + count + " (" + toRun + " images)" : "empty")));
                }
                if (estTotalMs > 0L) {
                    tip.add(Component.literal("§7Est. Total Time: §b~" + EtaPredictor.formatEtaShort(estTotalMs)));
                }
                tip.add(Component.literal("§8Uses shared settings & auto-saves each tile."));
                context.setComponentTooltipForNextFrame(this.font, tip, screenMouseX, screenMouseY);
            }
        }

        // Right-column progress bar / status ETA tooltip (all tabs)
        if (localX >= RIGHT_X && localX <= RIGHT_X + RIGHT_W && localY >= 172 && localY <= 189) {
            boolean batchActive = BatchAutomationManager.INSTANCE.isActive();
            boolean painterActive = AutoPainter.INSTANCE.isActive();
            if (batchActive || painterActive) {
                List<Component> tip = new ArrayList<>();
                long pEta = batchActive
                        ? BatchAutomationManager.INSTANCE.getCurrentPaintingEtaMillis()
                        : AutoPainter.INSTANCE.getEstimatedRemainingMillis();
                tip.add(Component.literal("§bLive Time Prediction"));
                tip.add(Component.literal("§7Painting ETA: §f" + (pEta >= 0L ? "~" + EtaPredictor.formatEtaShort(pEta) : "calibrating...")));
                if (batchActive && BatchAutomationManager.INSTANCE.isBatchMode()) {
                    long bEta = BatchAutomationManager.INSTANCE.getBatchRemainingEtaMillis();
                    tip.add(Component.literal("§7Batch ETA: §f" + (bEta >= 0L ? "~" + EtaPredictor.formatEtaShort(bEta) : "calibrating...")));
                }
                context.setComponentTooltipForNextFrame(this.font, tip, screenMouseX, screenMouseY);
            } else if (ArtMapCache.INSTANCE.hasActiveArtMap()) {
                long staticMs = this.estimateSinglePaintingMillis(cfg);
                if (staticMs > 0L) {
                    context.setComponentTooltipForNextFrame(this.font, List.of(
                            Component.literal("§bEstimated Paint Time: §f~" + EtaPredictor.formatEtaShort(staticMs)),
                            Component.literal("§8Updates live once painting begins.")
                    ), screenMouseX, screenMouseY);
                }
            }
        }

        // Folder View & Clear buttons under preview
        if (localX >= RIGHT_X && localX <= RIGHT_X + 82 && localY >= 210 && localY <= 225) {
            Path target = this.resolvePreviewFolder();
            List<Component> tip = new ArrayList<>();
            tip.add(Component.literal("§bFull Folder Preview"));
            if (target != null) {
                List<Path> imgs = ImageFileHelper.listImagesInFolder(target);
                FolderMosaicHelper.GridLayout det = FolderMosaicHelper.detectLayout(
                        target, imgs, cfg.splitterCols, cfg.splitterRows
                );
                String name = target.getFileName() != null ? target.getFileName().toString() : "images";
                tip.add(Component.literal("§7Folder: §f" + name + " §7(" + imgs.size() + " imgs)"));
                tip.add(Component.literal("§7Layout: §a" + det.cols() + "x" + det.rows() + " §8(" + det.sourceLabel() + ")"));
                tip.add(Component.literal("§8Click to open large interactive mosaic."));
            } else {
                tip.add(Component.literal("§eNo images in current folder."));
            }
            context.setComponentTooltipForNextFrame(this.font, tip, screenMouseX, screenMouseY);
        } else if (localX >= RIGHT_X + 85 && localX <= RIGHT_X + RIGHT_W && localY >= 210 && localY <= 225) {
            context.setComponentTooltipForNextFrame(this.font, List.of(
                    Component.literal("§eClear ArtMap"),
                    Component.literal("§7Clears cached image & preview.")
            ), screenMouseX, screenMouseY);
        }
    }

    private void renderDirectoryBrowser(GuiGraphics context, int mouseX, int mouseY) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        int lx = LEFT_X;
        int ly = LIST_Y;
        context.fill(lx, ly, lx + LEFT_W, ly + LIST_H, 0x52000000);
        drawOutline(context, lx, ly, LEFT_W, LIST_H, 0x38FFFFFF);

        boolean thumbs = cfg.showDirectoryPreviews;
        boolean showBatchCheckboxes = cfg.activeTab == 2 && this.isViewingBoundBatchFolder(cfg);
        Set<String> effectiveSelected = showBatchCheckboxes ? this.getEffectiveSelectedBatchNames(cfg) : Set.of();
        int rowH = this.getRowHeight();
        int visible = this.getVisibleFileRows();
        int scroll = ArtMapCache.INSTANCE.getFileScrollOffset();
        Path selectedPath = ArtMapCache.INSTANCE.getSelectedImagePath();

        if (this.directoryEntries.isEmpty()) {
            context.drawCenteredString(this.font, "No images yet", lx + LEFT_W / 2, ly + LIST_H / 2 - 10, 0xFFAAAAAA);
            context.drawCenteredString(this.font, "Click Upload", lx + LEFT_W / 2, ly + LIST_H / 2 + 2, 0xFF888888);
        } else {
            int maxDraw = Math.min(visible, this.directoryEntries.size() - scroll);
            for (int i = 0; i < maxDraw; i++) {
                int entryIdx = scroll + i;
                Path entry = this.directoryEntries.get(entryIdx);
                int ry = ly + 1 + i * rowH;
                boolean hovered = mouseX >= lx + 1 && mouseX <= lx + LEFT_W - 6 && mouseY >= ry && mouseY < ry + rowH;
                boolean isParent = this.isParentMarker(entryIdx);
                boolean isDir = !isParent && Files.isDirectory(entry);
                boolean isSelected = !isParent && !isDir && selectedPath != null && entry.toAbsolutePath().normalize().equals(selectedPath);

                int bg = isSelected ? 0x5522AA55 : (hovered ? 0x38FFFFFF : (i % 2 == 0 ? 0x18FFFFFF : 0x52000000));
                context.fill(lx + 1, ry, lx + LEFT_W - 5, ry + rowH, bg);
                if (isSelected) {
                    drawOutline(context, lx + 1, ry, LEFT_W - 6, rowH, 0xFF55FF88);
                }

                if (isParent) {
                    context.drawString(this.font, "§e.. (Up folder)", lx + 5, ry + (rowH - 8) / 2, 0xFFFFDD66);
                } else if (isDir) {
                    String label = this.trimToWidth(entry.getFileName().toString(), LEFT_W - 36);
                    context.drawString(this.font, "§6[D]", lx + 4, ry + (rowH - 8) / 2, 0xFFFFCC55);
                    context.drawString(this.font, label, lx + 23, ry + (rowH - 8) / 2, 0xFFFFE6A0);
                } else {
                    int textX = lx + 5;
                    if (thumbs) {
                        ResourceLocation thumbId = ThumbnailCache.INSTANCE.getOrRequest(entry);
                        int tx = lx + 3;
                        int ty = ry + 1;
                        if (thumbId != null) {
                            context.blit(RenderPipelines.GUI_TEXTURED, thumbId, tx, ty, 0.0f, 0.0f, 20, 20, 20, 20);
                        } else {
                            context.fill(tx, ty, tx + 20, ty + 20, 0x30FFFFFF);
                        }
                        textX = lx + 26;
                    }
                    String fileName = entry.getFileName().toString();
                    boolean batchIncluded = !showBatchCheckboxes || effectiveSelected.contains(fileName);
                    int rightEdge = lx + LEFT_W - 7;
                    if (showBatchCheckboxes) {
                        int cbX = lx + LEFT_W - 18;
                        int cbY = ry + (rowH - 11) / 2;
                        context.fill(cbX, cbY, cbX + 11, cbY + 11, batchIncluded ? 0xCC1E6B38 : 0xAA000000);
                        drawOutline(context, cbX, cbY, 11, 11, batchIncluded ? 0xFF55FF88 : 0x88FFFFFF);
                        if (batchIncluded) {
                            context.drawString(this.font, "§a✓", cbX + 2, cbY + 1, 0xFF66FF88);
                        }
                        rightEdge = cbX - 3;
                    }
                    int maxLabelW = rightEdge - textX;
                    String label = this.trimToWidth(fileName, maxLabelW);
                    int color = isSelected ? 0xFF88FFAA : (batchIncluded ? 0xFFF0F0F0 : 0xFF888888);
                    context.drawString(this.font, label, textX, ry + (rowH - 8) / 2, color);
                }
            }
        }

        if (this.directoryEntries.size() > visible) {
            int barX = lx + LEFT_W - 4;
            int trackH = LIST_H - 2;
            int thumbH = Math.max(14, (trackH * visible) / this.directoryEntries.size());
            int maxScroll = Math.max(1, this.directoryEntries.size() - visible);
            int thumbY = ly + 1 + ((trackH - thumbH) * scroll) / maxScroll;
            context.fill(barX, ly + 1, barX + 3, ly + LIST_H - 1, 0x30000000);
            context.fill(barX, thumbY, barX + 3, thumbY + thumbH, 0x88FFFFFF);
        }

        String footer = showBatchCheckboxes
                ? "§a✓ " + effectiveSelected.size() + "/" + this.cachedBatchImages.size() + " §7· box/R-click"
                : this.directoryEntries.size() + " items" + (thumbs ? " · thumbs" : "");
        context.drawString(this.font, this.trimToWidth(footer, LEFT_W - 4), lx + 2, ly + LIST_H + 3, 0xFFBBBBBB);
    }

    private void renderSettingsInfo(GuiGraphics context) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        int cx = CENTER_X;
        DitherEngine.DitheringMode mode = DitherEngine.DitheringMode.byId(cfg.ditheringModeId);

        // Strength readout box
        context.fill(cx + 18, 62, cx + 54, 80, 0x52000000);
        drawOutline(context, cx + 18, 62, 36, 18, 0x38FFFFFF);
        String strLabel = mode.supportsStrength ? cfg.ditheringStrengthPercent + "%" : "—";
        context.drawCenteredString(this.font, strLabel, cx + 36, 67, mode.supportsStrength ? 0xFFFFDD66 : 0xFF888888);

        // Speed / Delay readout box
        context.fill(cx + 15, 142, cx + 49, 160, 0x52000000);
        drawOutline(context, cx + 15, 142, 34, 18, 0x38FFFFFF);
        context.drawCenteredString(this.font, cfg.getSpeedLabel(), cx + 32, 147, cfg.isTurboMode() ? 0xFFEE77FF : 0xFF66FF88);

        // Active cached artmap info card
        int iy = 185;
        context.fill(cx, iy, cx + CENTER_W, iy + 39, 0x52000000);
        drawOutline(context, cx, iy, CENTER_W, 39, 0x38FFFFFF);
        if (ArtMapCache.INSTANCE.hasActiveArtMap()) {
            String name = this.trimToWidth(ArtMapCache.INSTANCE.getSelectedImageName(), CENTER_W - 10);
            context.drawString(this.font, name, cx + 5, iy + 5, 0xFF88FFAA);
            String dims = ArtMapCache.INSTANCE.getCachedSourceWidth() + "x" + ArtMapCache.INSTANCE.getCachedSourceHeight()
                    + " · " + ArtMapCache.INSTANCE.getUniqueColorCount() + "sh";
            long estMs = this.estimateSinglePaintingMillis(cfg);
            if (estMs > 0L) {
                dims += " · ~" + EtaPredictor.formatEtaShort(estMs);
            }
            context.drawString(this.font, this.trimToWidth(dims, CENTER_W - 10), cx + 5, iy + 16, 0xFFCCCCCC);
            if (cfg.autoTitleEnabled) {
                String sampleName = ArtMapCache.INSTANCE.getSelectedImageName();
                String titlePreview = ArtTitleFormatter.buildTitle(sampleName, cfg.autoTitleCustomWord, null);
                context.drawString(this.font, this.trimToWidth("Title: §a" + titlePreview, CENTER_W - 10), cx + 5, iy + 27, 0xFF88FFAA);
            } else {
                String badge = PaletteFilterHelper.shortBadge(
                        cfg.materialFilterMode,
                        cfg.disabledMaterialIds,
                        cfg.allowedMaterialIds,
                        cfg.allowCoalShading,
                        cfg.allowFeatherShading
                );
                String line3 = "Palette".equals(badge)
                        ? mode.category.label + " · cached"
                        : mode.category.label + " · " + badge;
                context.drawString(this.font, this.trimToWidth(line3, CENTER_W - 10), cx + 5, iy + 27, 0xFFAAAAAA);
            }
        } else {
            context.drawCenteredString(this.font, "No image selected", cx + CENTER_W / 2, iy + 10, 0xFFBBBBBB);
            context.drawCenteredString(this.font, "Pick or click Upload", cx + CENTER_W / 2, iy + 22, 0xFF888888);
        }
    }

    private void renderMaterialsGrid(GuiGraphics context, int mouseX, int mouseY) {
        this.displayedMaterials.clear();
        this.hoveredMaterial = null;
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        List<ArtMapCache.MaterialEntry> all = ArtMapCache.INSTANCE.getMaterialsList();

        int readyCount = 0;
        for (ArtMapCache.MaterialEntry entry : all) {
            int have = ArtMapCache.countInPlayerInventory(entry.itemId);
            int req = entry.requiredCount(cfg.infinitePaint);
            if (have >= req) {
                readyCount++;
            } else if (cfg.materialsMissingOnly) {
                this.displayedMaterials.add(entry);
                continue;
            }
            if (!cfg.materialsMissingOnly) {
                this.displayedMaterials.add(entry);
            }
        }

        int cx = CENTER_X;
        int gy = MAT_GRID_Y;
        context.fill(cx, gy, cx + CENTER_W - 6, gy + MAT_GRID_H, 0x52000000);
        drawOutline(context, cx, gy, CENTER_W - 6, MAT_GRID_H, 0x38FFFFFF);

        if (all.isEmpty()) {
            context.drawCenteredString(this.font, "No image loaded", cx + (CENTER_W - 6) / 2, gy + 64, 0xFFBBBBBB);
            context.drawCenteredString(this.font, "Select an image first", cx + (CENTER_W - 6) / 2, gy + 76, 0xFF888888);
            return;
        }
        if (this.displayedMaterials.isEmpty()) {
            context.drawCenteredString(this.font, "§aAll materials ready!", cx + (CENTER_W - 6) / 2, gy + 68, 0xFF66FF88);
            String doneSummary = all.size() + " items · all ready!" + (cfg.infinitePaint ? " · 1x" : "");
            context.drawString(this.font, this.trimToWidth(doneSummary, CENTER_W), cx + 2, gy + MAT_GRID_H + 4, 0xFF66FF88);
            return;
        }

        int maxScrollRows = Math.max(0, ((this.displayedMaterials.size() + MAT_COLS - 1) / MAT_COLS) - MAT_ROWS);
        int scrollRow = Math.min(ArtMapCache.INSTANCE.getMaterialScrollOffset(), maxScrollRows);
        ArtMapCache.INSTANCE.setMaterialScrollOffset(scrollRow);
        int startIndex = scrollRow * MAT_COLS;
        int endIndex = Math.min(this.displayedMaterials.size(), startIndex + MAT_PAGE_SIZE);

        for (int idx = startIndex; idx < endIndex; idx++) {
            int local = idx - startIndex;
            int col = local % MAT_COLS;
            int row = local / MAT_COLS;
            int cellX = cx + 1 + col * (MAT_CELL_W + MAT_CELL_GAP_X);
            int cellY = gy + 1 + row * (MAT_CELL_H + MAT_CELL_GAP_Y);

            ArtMapCache.MaterialEntry entry = this.displayedMaterials.get(idx);
            int have = ArtMapCache.countInPlayerInventory(entry.itemId);
            int req = entry.requiredCount(cfg.infinitePaint);
            boolean enough = have >= req;
            boolean focused = MaterialHighlighter.isFocusedItem(entry.itemId);
            boolean highlighted = MaterialHighlighter.shouldHighlight(entry.itemId);
            boolean hover = mouseX >= cellX && mouseX < cellX + MAT_CELL_W && mouseY >= cellY && mouseY < cellY + MAT_CELL_H;

            int bg = focused ? 0x666E5610 : (enough ? 0x441E6B38 : (hover ? 0x38FFFFFF : 0x33000000));
            context.fill(cellX, cellY, cellX + MAT_CELL_W, cellY + MAT_CELL_H, bg);
            if (focused) {
                drawOutline(context, cellX, cellY, MAT_CELL_W, MAT_CELL_H, 0xFFFFDD33);
            } else if (highlighted) {
                drawOutline(context, cellX, cellY, MAT_CELL_W, MAT_CELL_H, 0xFF44CC66);
            } else if (hover) {
                drawOutline(context, cellX, cellY, MAT_CELL_W, MAT_CELL_H, 0x66FFFFFF);
            }

            if (entry.itemId != null && !entry.itemId.isEmpty()) {
                Item item = BuiltInRegistries.ITEM.getValue(ResourceLocation.parse(entry.itemId));
                if (item != Items.AIR) {
                    context.renderItem(new ItemStack(item), cellX + 1, cellY + 1);
                }
            }

            String countStr = formatCompact(have) + "/" + formatCompact(req);
            int textColor = enough ? 0xFF66FF88 : (have > 0 ? 0xFFFFDD55 : 0xFFFF7777);
            context.drawString(this.font, countStr, cellX + 19, cellY + 6, textColor);

            if (hover) {
                this.hoveredMaterial = entry;
                this.hoveredHaveCount = have;
            }
        }

        if (maxScrollRows > 0) {
            int totalRows = (this.displayedMaterials.size() + MAT_COLS - 1) / MAT_COLS;
            int barX = cx + CENTER_W - 4;
            int trackH = MAT_GRID_H;
            int thumbH = Math.max(14, (trackH * MAT_ROWS) / totalRows);
            int thumbY = gy + ((trackH - thumbH) * scrollRow) / maxScrollRows;
            context.fill(barX, gy, barX + 3, gy + trackH, 0x30000000);
            context.fill(barX, thumbY, barX + 3, thumbY + thumbH, 0x88FFFFFF);
        }

        String summary = all.size() + " items · " + readyCount + " ok" + (cfg.infinitePaint ? " · 1x" : " · click=focus");
        context.drawString(this.font, this.trimToWidth(summary, CENTER_W), cx + 1, gy + MAT_GRID_H + 4, 0xFFBBBBBB);
    }

    private void refreshBatchImagesCache() {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        Path folder = ImageFileHelper.resolveSafeSubfolder(AutoPaletteConfig.getImagesDir(), cfg.batchFolderRelative);
        this.cachedBatchImages.clear();
        this.cachedBatchImages.addAll(ImageFileHelper.listImagesInFolder(folder));
        int clamped = BatchAutomationManager.clampBatchStartIndex(cfg.batchStartIndex, this.cachedBatchImages.size());
        if (clamped != cfg.batchStartIndex) {
            cfg.batchStartIndex = clamped;
        }
    }

    private void stepBatchStartIndex(int delta) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        int count = this.cachedBatchImages.size();
        if (count <= 0) {
            return;
        }
        int next = BatchAutomationManager.clampBatchStartIndex(cfg.batchStartIndex + delta, count);
        cfg.batchCustomSelectionActive = false;
        cfg.batchSelectedFiles.clear();
        cfg.batchStartIndex = next;
        cfg.save();
        ArtMapCache.INSTANCE.setNotice(
                "Batch start #" + (next + 1) + "/" + count + ": " + this.cachedBatchImages.get(next).getFileName(),
                0xFF66FF88
        );
        this.updateAllLabels();
        this.updateVisibility();
    }

    private boolean isViewingBoundBatchFolder(AutoPaletteConfig cfg) {
        if (this.currentFolder == null) {
            return false;
        }
        Path bound = ImageFileHelper.resolveSafeSubfolder(AutoPaletteConfig.getImagesDir(), cfg.batchFolderRelative);
        return this.currentFolder.toAbsolutePath().normalize().equals(bound.toAbsolutePath().normalize());
    }

    private Set<String> getEffectiveSelectedBatchNames(AutoPaletteConfig cfg) {
        return BatchQueueHelper.computeEffectiveSelectedNames(
                this.cachedBatchImages,
                cfg.batchCustomSelectionActive,
                cfg.batchSelectedFiles,
                cfg.batchStartIndex
        );
    }

    private void toggleBatchFile(AutoPaletteConfig cfg, Path file) {
        if (file == null || file.getFileName() == null) {
            return;
        }
        String name = file.getFileName().toString();
        List<String> updated = BatchQueueHelper.toggleFileSelection(
                this.cachedBatchImages,
                cfg.batchCustomSelectionActive,
                cfg.batchSelectedFiles,
                cfg.batchStartIndex,
                name
        );
        if (updated.size() == this.cachedBatchImages.size() && !this.cachedBatchImages.isEmpty()) {
            cfg.batchCustomSelectionActive = false;
            cfg.batchSelectedFiles.clear();
            cfg.batchStartIndex = 0;
        } else {
            cfg.batchCustomSelectionActive = true;
            cfg.batchSelectedFiles = updated;
        }
        cfg.save();
        boolean nowIn = updated.stream().anyMatch(s -> s.equalsIgnoreCase(name));
        ArtMapCache.INSTANCE.setNotice(
                (nowIn ? "Included: " : "Skipped: ") + name + " (" + updated.size() + "/" + this.cachedBatchImages.size() + ")",
                nowIn ? 0xFF66FF88 : 0xFFFFCC66
        );
        this.updateAllLabels();
        this.updateVisibility();
    }

    private long estimateSinglePaintingMillis(AutoPaletteConfig cfg) {
        int res = ArtMapCache.CANVAS_SIZES[cfg.canvasSizeIndex];
        int shades = Math.max(1, ArtMapCache.INSTANCE.getUniqueColorCount());
        return EtaPredictor.estimateStaticPaintingMillis(
                res, shades, cfg.speedMode, cfg.drawDelayTicks, cfg.turboClicksPerTick, cfg.turboFlowLines
        );
    }

    private long estimateBatchTotalMillis(AutoPaletteConfig cfg, int count) {
        if (count <= 0) {
            return -1L;
        }
        return EtaPredictor.estimateBatchRemainingMillis(0L, count, List.of(), this.estimateSinglePaintingMillis(cfg), 8_000L);
    }

    private int getBoundContainerRowCount(AutoPaletteConfig cfg) {
        return (cfg.outputContainer != null ? 1 : 0) + cfg.supplyContainers.size();
    }

    private void renderAutoTab(GuiGraphics context, int mouseX, int mouseY) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        int cx = CENTER_X;

        // Live auto-title preview
        String selectedName = ArtMapCache.INSTANCE.getSelectedImageName();
        String sampleFile = (selectedName == null || selectedName.isBlank()) ? "r1_c2.png" : selectedName;
        String previewTitle = ArtTitleFormatter.buildTitle(sampleFile, cfg.autoTitleCustomWord, null);
        String titleLine = cfg.autoTitleEnabled
                ? "§7→ §a" + previewTitle
                : "§8→ " + previewTitle + " (title off)";
        context.drawString(this.font, this.trimToWidth(titleLine, CENTER_W - 4), cx + 2, 82, 0xFFCCCCCC);

        // Bound containers box
        int by = AUTO_BOX_Y;
        context.fill(cx, by, cx + CENTER_W, by + AUTO_BOX_H, 0x52000000);
        drawOutline(context, cx, by, CENTER_W, AUTO_BOX_H, 0x38FFFFFF);

        int totalRows = this.getBoundContainerRowCount(cfg);
        if (totalRows == 0) {
            context.drawCenteredString(this.font, "No containers bound", cx + CENTER_W / 2, by + 15, 0xFFAAAAAA);
            context.drawCenteredString(this.font, "Click +Supply or SetOut", cx + CENTER_W / 2, by + 26, 0xFF777777);
        } else {
            int maxScroll = Math.max(0, totalRows - AUTO_VISIBLE_ROWS);
            this.autoContainerScroll = Math.max(0, Math.min(maxScroll, this.autoContainerScroll));
            Minecraft mc = Minecraft.getInstance();
            int supplyOffset = cfg.outputContainer != null ? 1 : 0;
            int drawCount = Math.min(AUTO_VISIBLE_ROWS, totalRows - this.autoContainerScroll);

            for (int i = 0; i < drawCount; i++) {
                int rowIdx = this.autoContainerScroll + i;
                int ry = by + 2 + i * AUTO_ROW_H;
                boolean isOutput = cfg.outputContainer != null && rowIdx == 0;
                AutoPaletteConfig.ContainerPos pos = isOutput
                        ? cfg.outputContainer
                        : cfg.supplyContainers.get(rowIdx - supplyOffset);

                boolean rowHover = mouseX >= cx + 2 && mouseX <= cx + CENTER_W - 6 && mouseY >= ry && mouseY < ry + AUTO_ROW_H;
                context.fill(cx + 2, ry, cx + CENTER_W - 5, ry + AUTO_ROW_H - 1, rowHover ? 0x30FFFFFF : (i % 2 == 0 ? 0x16FFFFFF : 0x22000000));

                String tag = isOutput ? "§eOUT" : "§aS" + (rowIdx - supplyOffset + 1);
                String distStr = "";
                if (mc.player != null) {
                    double dist = ContainerPicker.distanceTo(mc.player, pos);
                    boolean inReach = ContainerPicker.isWithinReach(mc.player, pos);
                    distStr = Double.isFinite(dist)
                            ? (inReach ? String.format("§a%.1fm", dist) : String.format("§c%.1fm", dist))
                            : "§c?";
                }

                // Remove button [x]
                int rmX = cx + CENTER_W - 18;
                boolean rmHover = mouseX >= rmX && mouseX <= rmX + 12 && mouseY >= ry && mouseY < ry + AUTO_ROW_H;
                context.drawString(this.font, rmHover ? "§c×" : "§7×", rmX + 2, ry + 3, 0xFFFF7777);

                int rightReserve = 20 + (distStr.isEmpty() ? 0 : this.font.width(distStr) + 4);
                if (!distStr.isEmpty()) {
                    context.drawString(this.font, distStr, rmX - this.font.width(distStr) - 3, ry + 3, 0xFFFFFFFF);
                }

                String coords = pos.shortCoords();
                String text = tag + " §f" + (pos.label == null || pos.label.isBlank() ? "Box" : pos.label) + " §7" + coords;
                context.drawString(this.font, this.trimToWidth(text, CENTER_W - rightReserve - 6), cx + 4, ry + 3, 0xFFEAEAEA);
            }

            if (maxScroll > 0) {
                int barX = cx + CENTER_W - 4;
                int trackH = AUTO_BOX_H - 2;
                int thumbH = Math.max(10, (trackH * AUTO_VISIBLE_ROWS) / totalRows);
                int thumbY = by + 1 + ((trackH - thumbH) * this.autoContainerScroll) / maxScroll;
                context.fill(barX, by + 1, barX + 3, by + AUTO_BOX_H - 1, 0x30000000);
                context.fill(barX, thumbY, barX + 3, thumbY + thumbH, 0x88FFFFFF);
            }
        }

        // Batch start file / custom pick summary line
        int count = this.cachedBatchImages.size();
        String rel = cfg.batchFolderRelative == null || cfg.batchFolderRelative.isBlank()
                ? "images/"
                : "images/" + cfg.batchFolderRelative;
        String folderLine;
        if (cfg.batchCustomSelectionActive) {
            Set<String> sel = this.getEffectiveSelectedBatchNames(cfg);
            if (sel.isEmpty()) {
                folderLine = "§cNo artmaps selected §8(" + rel + ")";
            } else {
                String firstName = sel.iterator().next();
                folderLine = "§7Picked §a" + sel.size() + "/" + count + "§7: §f" + firstName
                        + (sel.size() > 1 ? " §8+" + (sel.size() - 1) : "");
            }
        } else if (count > 0) {
            int startIdx = BatchAutomationManager.clampBatchStartIndex(cfg.batchStartIndex, count);
            String startFileName = this.cachedBatchImages.get(startIdx).getFileName().toString();
            folderLine = "§7Start §a#" + (startIdx + 1) + "§7: §f" + startFileName + " §8(" + rel + ")";
        } else {
            folderLine = "§7Folder: §f" + rel + " §8(0 images)";
        }
        context.drawString(this.font, this.trimToWidth(folderLine, CENTER_W - 4), cx + 2, 188, 0xFFDDDDDD);
    }

    private void renderDitherPickerOverlay(GuiGraphics context, int mouseX, int mouseY) {
        int ox = CENTER_X;
        int oy = DITHER_OVERLAY_Y;
        int ow = CENTER_W;
        int oh = DITHER_OVERLAY_H;
        context.fill(ox - 2, oy - 2, ox + ow + 2, oy + oh + 2, 0xD8121214);
        drawOutline(context, ox - 2, oy - 2, ow + 4, oh + 4, 0x77FFFFFF);

        DitherEngine.DitheringMode[] modes = DitherEngine.DitheringMode.values();
        String currentId = AutoPaletteConfig.get().ditheringModeId;
        int rowH = 15;
        int visibleRows = (oh - 4) / rowH;
        int maxScroll = Math.max(0, modes.length - visibleRows);
        this.ditherPickerScroll = Math.max(0, Math.min(maxScroll, this.ditherPickerScroll));

        for (int i = 0; i < Math.min(visibleRows, modes.length - this.ditherPickerScroll); i++) {
            DitherEngine.DitheringMode m = modes[this.ditherPickerScroll + i];
            int ry = oy + 2 + i * rowH;
            boolean hovered = mouseX >= ox && mouseX <= ox + ow - 5 && mouseY >= ry && mouseY < ry + rowH;
            boolean selected = m.name().equalsIgnoreCase(currentId);
            int bg = selected ? 0x7722AA55 : (hovered ? 0x40FFFFFF : 0x33000000);
            context.fill(ox, ry, ox + ow - 5, ry + rowH, bg);
            int catColor = switch (m.category) {
                case NONE -> 0xFF88CCFF;
                case DIFFUSION -> 0xFF88FFAA;
                case ORDERED -> 0xFFFFDD66;
                case NOISE -> 0xFFDD99FF;
            };
            context.drawString(this.font, this.trimToWidth(m.displayName, ow - 22), ox + 4, ry + 4, selected ? 0xFFFFFFFF : 0xFFEEEEEE);
            context.drawString(this.font, m.category.label.substring(0, 1), ox + ow - 13, ry + 4, catColor);
        }

        if (maxScroll > 0) {
            int barX = ox + ow - 3;
            int thumbH = Math.max(16, ((oh - 4) * visibleRows) / modes.length);
            int thumbY = oy + 2 + (((oh - 4) - thumbH) * this.ditherPickerScroll) / maxScroll;
            context.fill(barX, oy + 2, barX + 3, oy + oh - 2, 0x30000000);
            context.fill(barX, thumbY, barX + 3, thumbY + thumbH, 0x88FFFFFF);
        }
    }

    private void renderPreviewAndStatus(GuiGraphics context) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        int rx = RIGHT_X + 1;
        int ry = 42;
        drawOutline(context, rx - 1, ry - 1, 130, 130, 0x55FFFFFF);
        ResourceLocation texId = cfg.showMappedPreview
                ? ArtMapCache.INSTANCE.getMappedTextureId()
                : ArtMapCache.INSTANCE.getOriginalTextureId();
        if (texId != null) {
            context.blit(RenderPipelines.GUI_TEXTURED, texId, rx, ry, 0.0f, 0.0f, 128, 128, 128, 128);
        } else {
            context.fill(rx, ry, rx + 128, ry + 128, 0x52000000);
            context.drawCenteredString(this.font, "No Preview", rx + 64, ry + 60, 0xFFAAAAAA);
        }

        if (AutoPainter.INSTANCE.isActive()) {
            String engine = this.trimToWidth(AutoPainter.INSTANCE.getActiveEngineSummary(), 120);
            int badgeW = Math.min(124, this.font.width(engine) + 6);
            context.fill(rx + 2, ry + 115, rx + 2 + badgeW, ry + 126, 0xAA000000);
            context.drawString(this.font, engine, rx + 5, ry + 117, 0xFFEE88FF);
        }

        boolean batchActive = BatchAutomationManager.INSTANCE.isActive();
        String status = batchActive
                ? BatchAutomationManager.INSTANCE.getStatusText()
                : AutoPainter.INSTANCE.getStatusText();
        if (AutoPainter.INSTANCE.isActive()) {
            long etaMs = AutoPainter.INSTANCE.getEstimatedRemainingMillis();
            if (etaMs >= 0L) {
                status = status + " · ~" + EtaPredictor.formatEtaShort(etaMs);
            }
        }
        context.drawString(this.font, this.trimToWidth(status, RIGHT_W), RIGHT_X, 173, 0xFFF5F5F5);

        int barX = RIGHT_X;
        int barY = 183;
        int barW = RIGHT_W;
        int pct;
        if (batchActive) {
            pct = BatchAutomationManager.INSTANCE.getOverallProgressPercent();
        } else if (AutoPainter.INSTANCE.isActive()) {
            pct = AutoPainter.INSTANCE.getProgressPercent();
        } else {
            pct = "Finished".equals(status) ? 100 : 0;
        }
        int fillW = (barW * Math.max(0, Math.min(100, pct))) / 100;
        context.fill(barX, barY, barX + barW, barY + 5, 0x52000000);
        drawOutline(context, barX, barY, barW, 5, 0x40FFFFFF);
        if (fillW > 0) {
            boolean paused = batchActive ? BatchAutomationManager.INSTANCE.isPaused() : AutoPainter.INSTANCE.isPaused();
            int col = paused ? 0xFFFFCC33 : 0xFF44EE66;
            context.fill(barX + 1, barY + 1, barX + Math.max(1, fillW - 1), barY + 4, col);
        }
    }

    @Override
    protected boolean onPanelMouseClicked(double mouseX, double mouseY, int button) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();

        if (this.showDitherPicker && cfg.activeTab == 0 && button == InputConstants.MOUSE_BUTTON_LEFT) {
            int ox = CENTER_X;
            int oy = DITHER_OVERLAY_Y;
            if (mouseX >= ox && mouseX <= ox + CENTER_W && mouseY >= oy && mouseY <= oy + DITHER_OVERLAY_H) {
                int rowH = 15;
                int row = (int) ((mouseY - (oy + 2)) / rowH);
                int idx = this.ditherPickerScroll + row;
                DitherEngine.DitheringMode[] modes = DitherEngine.DitheringMode.values();
                if (row >= 0 && idx >= 0 && idx < modes.length) {
                    cfg.ditheringModeId = modes[idx].name();
                    cfg.save();
                    this.showDitherPicker = false;
                    ArtMapCache.INSTANCE.reprocessCurrentImage();
                    this.updateAllLabels();
                    this.updateVisibility();
                }
                return true;
            }
            if (!this.ditherModeBtn.isMouseOver(mouseX, mouseY)) {
                this.showDitherPicker = false;
                this.updateVisibility();
            }
        }

        // Directory browser click handling (supports inline batch checkboxes & right-click toggle in Auto tab)
        if ((button == InputConstants.MOUSE_BUTTON_LEFT || button == InputConstants.MOUSE_BUTTON_RIGHT)
                && mouseX >= LEFT_X && mouseX <= LEFT_X + LEFT_W - 5 && mouseY >= LIST_Y && mouseY <= LIST_Y + LIST_H) {
            int rowH = this.getRowHeight();
            int row = (int) ((mouseY - (LIST_Y + 1)) / rowH);
            int entryIdx = ArtMapCache.INSTANCE.getFileScrollOffset() + row;
            if (row >= 0 && entryIdx >= 0 && entryIdx < this.directoryEntries.size()) {
                Path target = this.directoryEntries.get(entryIdx);
                if (this.isParentMarker(entryIdx) || Files.isDirectory(target)) {
                    if (button == InputConstants.MOUSE_BUTTON_LEFT) {
                        String rel = ImageFileHelper.toRelativeString(AutoPaletteConfig.getImagesDir(), target);
                        this.navigateToSubfolder(rel);
                        return true;
                    }
                } else {
                    boolean inBoundAuto = cfg.activeTab == 2 && this.isViewingBoundBatchFolder(cfg);
                    if (inBoundAuto && (button == InputConstants.MOUSE_BUTTON_RIGHT || mouseX >= LEFT_X + LEFT_W - 20)) {
                        this.toggleBatchFile(cfg, target);
                        return true;
                    }
                    if (button == InputConstants.MOUSE_BUTTON_LEFT) {
                        ArtMapCache.INSTANCE.selectImage(target);
                        if (inBoundAuto && !cfg.batchCustomSelectionActive && !this.cachedBatchImages.isEmpty()) {
                            Path norm = target.toAbsolutePath().normalize();
                            for (int i = 0; i < this.cachedBatchImages.size(); i++) {
                                if (this.cachedBatchImages.get(i).equals(norm)) {
                                    cfg.batchStartIndex = i;
                                    cfg.save();
                                    ArtMapCache.INSTANCE.setNotice("Batch start set to #" + (i + 1) + ": " + target.getFileName(), 0xFF66FF88);
                                    break;
                                }
                            }
                        }
                        this.updateAllLabels();
                        this.updateVisibility();
                        return true;
                    }
                }
            }
        }

        // Materials grid click -> L-click: single-item gold focus highlight, R-click: quick-disable dye or coal/feather shading
        if ((button == InputConstants.MOUSE_BUTTON_LEFT || button == InputConstants.MOUSE_BUTTON_RIGHT)
                && cfg.activeTab == 1 && !this.showDitherPicker) {
            int cx = CENTER_X;
            int gy = MAT_GRID_Y;
            if (mouseX >= cx && mouseX < cx + CENTER_W - 6 && mouseY >= gy && mouseY < gy + MAT_GRID_H) {
                int scrollRow = ArtMapCache.INSTANCE.getMaterialScrollOffset();
                int startIndex = scrollRow * MAT_COLS;
                int endIndex = Math.min(this.displayedMaterials.size(), startIndex + MAT_PAGE_SIZE);
                for (int idx = startIndex; idx < endIndex; idx++) {
                    int local = idx - startIndex;
                    int col = local % MAT_COLS;
                    int row = local / MAT_COLS;
                    int cellX = cx + 1 + col * (MAT_CELL_W + MAT_CELL_GAP_X);
                    int cellY = gy + 1 + row * (MAT_CELL_H + MAT_CELL_GAP_Y);
                    if (mouseX >= cellX && mouseX < cellX + MAT_CELL_W && mouseY >= cellY && mouseY < cellY + MAT_CELL_H) {
                        ArtMapCache.MaterialEntry entry = this.displayedMaterials.get(idx);
                        if (entry.itemId != null && !entry.itemId.isEmpty()) {
                            if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
                                if ("minecraft:coal".equals(entry.itemId)) {
                                    cfg.allowCoalShading = false;
                                    cfg.save();
                                    ArtMapCache.INSTANCE.reprocessCurrentImage();
                                    ArtMapCache.INSTANCE.setNotice("Disabled Coal shading!", 0xFFFFAA55);
                                } else if ("minecraft:feather".equals(entry.itemId)) {
                                    cfg.allowFeatherShading = false;
                                    cfg.save();
                                    ArtMapCache.INSTANCE.reprocessCurrentImage();
                                    ArtMapCache.INSTANCE.setNotice("Disabled Feather shading!", 0xFFFFAA55);
                                } else {
                                    if (PaletteFilterHelper.MODE_ALLOW_ONLY.equals(cfg.materialFilterMode)) {
                                        cfg.allowedMaterialIds.remove(entry.itemId);
                                    } else {
                                        cfg.materialFilterMode = PaletteFilterHelper.MODE_EXCLUDE;
                                        cfg.disabledMaterialIds.add(entry.itemId);
                                    }
                                    cfg.save();
                                    ArtMapCache.INSTANCE.reprocessCurrentImage();
                                    ArtMapCache.INSTANCE.setNotice("Disabled: " + entry.name, 0xFFFFAA55);
                                }
                                ArtMapCache.INSTANCE.setMaterialScrollOffset(0);
                                this.updateAllLabels();
                                this.updateVisibility();
                                return true;
                            }
                            MaterialHighlighter.setFocusItem(entry.itemId);
                            if (MaterialHighlighter.isFocusedItem(entry.itemId)) {
                                ArtMapCache.INSTANCE.setNotice("Focusing: " + entry.name + " (gold border)", 0xFFFFDD33);
                            } else {
                                ArtMapCache.INSTANCE.setNotice("Focus cleared.", 0xFFAAAAAA);
                            }
                            this.updateAllLabels();
                        }
                        return true;
                    }
                }
            }
        }

        // Auto tab bound containers [x] click -> remove Output or Supply entry
        if (button == InputConstants.MOUSE_BUTTON_LEFT && cfg.activeTab == 2) {
            int cx = CENTER_X;
            int by = AUTO_BOX_Y;
            if (mouseX >= cx && mouseX <= cx + CENTER_W && mouseY >= by && mouseY <= by + AUTO_BOX_H) {
                int totalRows = this.getBoundContainerRowCount(cfg);
                int supplyOffset = cfg.outputContainer != null ? 1 : 0;
                int drawCount = Math.min(AUTO_VISIBLE_ROWS, Math.max(0, totalRows - this.autoContainerScroll));
                int rmX = cx + CENTER_W - 18;
                for (int i = 0; i < drawCount; i++) {
                    int rowIdx = this.autoContainerScroll + i;
                    int ry = by + 2 + i * AUTO_ROW_H;
                    if (mouseX >= rmX && mouseX <= rmX + 12 && mouseY >= ry && mouseY < ry + AUTO_ROW_H) {
                        if (cfg.outputContainer != null && rowIdx == 0) {
                            cfg.outputContainer = null;
                            ArtMapCache.INSTANCE.setNotice("Removed Output container.", 0xFFFFCC66);
                        } else {
                            int supplyIdx = rowIdx - supplyOffset;
                            if (supplyIdx >= 0 && supplyIdx < cfg.supplyContainers.size()) {
                                cfg.supplyContainers.remove(supplyIdx);
                                ArtMapCache.INSTANCE.setNotice("Removed Supply container.", 0xFFFFCC66);
                            }
                        }
                        cfg.save();
                        int maxScroll = Math.max(0, this.getBoundContainerRowCount(cfg) - AUTO_VISIBLE_ROWS);
                        this.autoContainerScroll = Math.min(this.autoContainerScroll, maxScroll);
                        this.updateAllLabels();
                        return true;
                    }
                }
            }
        }

        return this.superMouseClickedLocal(mouseX, mouseY, button);
    }

    @Override
    protected boolean onPanelMouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();

        if (this.showDitherPicker && cfg.activeTab == 0) {
            if (mouseX >= CENTER_X && mouseX <= CENTER_X + CENTER_W && mouseY >= DITHER_OVERLAY_Y && mouseY <= DITHER_OVERLAY_Y + DITHER_OVERLAY_H) {
                int visibleRows = (DITHER_OVERLAY_H - 4) / 15;
                int maxScroll = Math.max(0, DitherEngine.DitheringMode.values().length - visibleRows);
                this.ditherPickerScroll = Math.max(0, Math.min(maxScroll, this.ditherPickerScroll + (verticalAmount > 0 ? -1 : 1)));
                return true;
            }
        }

        if (mouseX >= LEFT_X && mouseX <= LEFT_X + LEFT_W && mouseY >= LIST_Y && mouseY <= LIST_Y + LIST_H) {
            int maxScroll = Math.max(0, this.directoryEntries.size() - this.getVisibleFileRows());
            int cur = ArtMapCache.INSTANCE.getFileScrollOffset();
            ArtMapCache.INSTANCE.setFileScrollOffset(Math.max(0, Math.min(maxScroll, cur + (verticalAmount > 0 ? -1 : 1))));
            return true;
        }

        if (cfg.activeTab == 1) {
            if (mouseX >= CENTER_X && mouseX <= CENTER_X + CENTER_W && mouseY >= MAT_GRID_Y && mouseY <= MAT_GRID_Y + MAT_GRID_H) {
                int maxScrollRows = Math.max(0, ((this.displayedMaterials.size() + MAT_COLS - 1) / MAT_COLS) - MAT_ROWS);
                int cur = ArtMapCache.INSTANCE.getMaterialScrollOffset();
                ArtMapCache.INSTANCE.setMaterialScrollOffset(Math.max(0, Math.min(maxScrollRows, cur + (verticalAmount > 0 ? -1 : 1))));
                return true;
            }
        }

        if (cfg.activeTab == 2) {
            if (mouseX >= CENTER_X && mouseX <= CENTER_X + CENTER_W && mouseY >= AUTO_BOX_Y && mouseY <= AUTO_BOX_Y + AUTO_BOX_H) {
                int maxScroll = Math.max(0, this.getBoundContainerRowCount(cfg) - AUTO_VISIBLE_ROWS);
                this.autoContainerScroll = Math.max(0, Math.min(maxScroll, this.autoContainerScroll + (verticalAmount > 0 ? -1 : 1)));
                return true;
            }
            if (mouseX >= CENTER_X + 70 && mouseX <= CENTER_X + 138 && mouseY >= 167 && mouseY <= 185) {
                this.stepBatchStartIndex(verticalAmount > 0 ? -1 : 1);
                return true;
            }
        }

        return this.superMouseScrolledLocal(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (this.showDitherPicker && keyCode == InputConstants.KEY_ESCAPE) {
            this.showDitherPicker = false;
            this.updateVisibility();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void exportMaterials() {
        List<ArtMapCache.MaterialEntry> list = ArtMapCache.INSTANCE.getMaterialsList();
        if (list.isEmpty()) {
            return;
        }
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        String imageName = ArtMapCache.INSTANCE.getSelectedImageName();
        if (imageName.isBlank()) imageName = "painting";
        String baseName = imageName.replaceFirst("(?i)\\.(png|jpe?g|bmp|gif)$", "").replaceAll("[^a-zA-Z0-9._-]", "_");
        if (baseName.isBlank()) baseName = "painting";

        StringBuilder text = new StringBuilder("Materials for ").append(imageName)
                .append(" (Infinite Paint: ").append(cfg.infinitePaint ? "ON" : "OFF").append(")\n");
        StringBuilder csv = new StringBuilder("item_name,item_id,count,required,stacks,remainder\n");
        for (ArtMapCache.MaterialEntry entry : list) {
            int req = entry.requiredCount(cfg.infinitePaint);
            int stacks = entry.count / 64;
            int rem = entry.count % 64;
            text.append(entry.name).append(": need ").append(req);
            if (cfg.infinitePaint) {
                text.append(" (1x; ").append(entry.count).append(" px)\n");
            } else {
                text.append(" (").append(stacks).append(" stacks + ").append(rem).append(")\n");
            }
            csv.append(csvCell(entry.name)).append(',').append(csvCell(entry.itemId)).append(',')
                    .append(entry.count).append(',').append(req).append(',').append(stacks).append(',').append(rem).append('\n');
        }
        try {
            Path dir = AutoPaletteConfig.getExportsDir();
            Files.writeString(dir.resolve(baseName + "-materials.txt"), text, StandardCharsets.UTF_8);
            Files.writeString(dir.resolve(baseName + "-materials.csv"), csv, StandardCharsets.UTF_8);
            Minecraft.getInstance().keyboardHandler.setClipboard(text.toString());
            ArtMapCache.INSTANCE.setNotice("Exported TXT/CSV & copied!", 0xFF66FF88);
        } catch (IOException e) {
            ArtMapCache.INSTANCE.setNotice("Export failed: " + e.getMessage(), 0xFFFF6666);
        }
    }

    private static String csvCell(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    private static String formatCompact(int n) {
        if (n >= 10000) return (n / 1000) + "k";
        if (n >= 1000) return String.format("%.1fk", n / 1000.0);
        return String.valueOf(n);
    }

    private void sendDonateCommand() {
        String raw = this.donateAmountBox != null ? this.donateAmountBox.getValue().trim() : "";
        if (raw.isEmpty() || !raw.matches("\\d+(\\.\\d+)?")) {
            ArtMapCache.INSTANCE.setNotice("Enter a valid amount!", 0xFFFF6666);
            return;
        }
        try {
            double val = Double.parseDouble(raw);
            if (!(val > 0.0) || !Double.isFinite(val)) {
                ArtMapCache.INSTANCE.setNotice("Amount must be > 0!", 0xFFFF6666);
                return;
            }
        } catch (NumberFormatException e) {
            ArtMapCache.INSTANCE.setNotice("Invalid number!", 0xFFFF6666);
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.player.connection == null) {
            ArtMapCache.INSTANCE.setNotice("Not connected to a server.", 0xFFFF6666);
            return;
        }
        mc.player.connection.sendCommand("pay onlywoodpecker " + raw);
        ArtMapCache.INSTANCE.setNotice("Sent /pay " + raw + "!", 0xFF66FF88);
        this.donateAmountBox.setValue("");
    }

    @Override
    public void onClose() {
        AutoPaletteConfig.get().save();
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
