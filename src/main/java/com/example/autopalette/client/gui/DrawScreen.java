/* Port changes for Minecraft 26.2: Copyright (c) 2026 NeonDev.
   MIT terms: LICENSE-NeonDev-MIT; original work: Apache 2.0. */
package com.example.autopalette.client.gui;

import com.example.autopalette.client.config.AutoPaletteConfig;
import com.example.autopalette.client.painter.AutoPainter;
import com.example.autopalette.client.palette.DitherEngine;
import com.example.autopalette.client.state.ArtMapCache;
import com.example.autopalette.client.util.ImageFileHelper;
import com.example.autopalette.client.util.MaterialHighlighter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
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

    // Dynamic widgets
    private Button thumbToggleBtn;
    private Button settingsTabBtn;
    private Button materialsTabBtn;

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
    private Button maxColorsBtn;
    private Button dyesOnlyBtn;
    private Button delayMinusBtn;
    private Button delayPlusBtn;
    private Button smoothCamBtn;
    private Button verifyBtn;
    private Button autoSaveBtn;
    private EditBox autoSaveBox;

    // Materials tab widgets
    private Button matFilterBtn;
    private Button matHighlightBtn;
    private Button matExportBtn;

    // Right column & bottom bar widgets
    private Button previewToggleBtn;
    private Button drawBtn;
    private Button pauseBtn;
    private Button stopBtn;
    private Button clearCacheBtn;
    private Button webhookBtn;
    private Button globalHighlightBtn;
    private EditBox donateAmountBox;
    private Button donatePayBtn;

    // Cached filtered material list for current frame / click hit testing
    private final List<ArtMapCache.MaterialEntry> displayedMaterials = new ArrayList<>();
    private ArtMapCache.MaterialEntry hoveredMaterial = null;
    private int hoveredHaveCount = 0;

    private boolean lastPainterActive = false;
    private boolean lastPainterPaused = false;

    public DrawScreen() {
        super(Component.literal("AutoPalette v2.0.1"), PANEL_W, PANEL_H);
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

        // === Center Column: Tabs ===
        int cx = CENTER_X;
        this.settingsTabBtn = this.addRenderableWidget(Button.builder(Component.literal("Settings"), b -> {
            cfg.activeTab = 0;
            cfg.save();
            this.showDitherPicker = false;
            this.updateVisibility();
        }).bounds(cx, 22, 81, 17).build());

        this.materialsTabBtn = this.addRenderableWidget(Button.builder(Component.literal("Materials"), b -> {
            cfg.activeTab = 1;
            cfg.save();
            this.showDitherPicker = false;
            this.updateVisibility();
        }).bounds(cx + 85, 22, 81, 17).build());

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
        }).bounds(cx, 102, CENTER_W, 18).build());

        this.maxColorsBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.maxColorsIndex = (cfg.maxColorsIndex + 1) % ArtMapCache.COLOR_LIMITS.length;
            cfg.save();
            ArtMapCache.INSTANCE.reprocessCurrentImage();
            ArtMapCache.INSTANCE.setMaterialScrollOffset(0);
            this.updateAllLabels();
        }).bounds(cx, 122, 81, 18).build());

        this.dyesOnlyBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.dyesOnly = !cfg.dyesOnly;
            cfg.save();
            ArtMapCache.INSTANCE.reprocessCurrentImage();
            this.updateAllLabels();
        }).bounds(cx + 85, 122, 81, 18).build());

        this.delayMinusBtn = this.addRenderableWidget(Button.builder(Component.literal("-"), b -> {
            if (cfg.drawDelayTicks > 0) {
                cfg.drawDelayTicks--;
                cfg.save();
            }
        }).bounds(cx, 142, 16, 18).build());

        this.delayPlusBtn = this.addRenderableWidget(Button.builder(Component.literal("+"), b -> {
            if (cfg.drawDelayTicks < 20) {
                cfg.drawDelayTicks++;
                cfg.save();
            }
        }).bounds(cx + 44, 142, 16, 18).build());

        this.smoothCamBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.smoothCam = !cfg.smoothCam;
            cfg.save();
            this.updateAllLabels();
        }).bounds(cx + 64, 142, 49, 18).build());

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

        this.autoSaveBox = new EditBox(this.font, cx + 58, 162, 108, 18, Component.literal("Save Name"));
        this.autoSaveBox.setMaxLength(32);
        this.autoSaveBox.setHint(Component.literal("artmap name"));
        this.autoSaveBox.setValue(cfg.saveName);
        this.autoSaveBox.setResponder(val -> {
            cfg.saveName = val;
            cfg.save();
        });
        this.addRenderableWidget(this.autoSaveBox);

        // === Materials Tab ===
        this.matFilterBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            cfg.materialsMissingOnly = !cfg.materialsMissingOnly;
            cfg.save();
            ArtMapCache.INSTANCE.setMaterialScrollOffset(0);
            this.updateAllLabels();
        }).bounds(cx, 42, 56, 18).build());

        this.matHighlightBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> this.toggleGlobalHighlight())
                .bounds(cx + 59, 42, 56, 18).build());

        this.matExportBtn = this.addRenderableWidget(Button.builder(Component.literal("Export"), b -> this.exportMaterials())
                .bounds(cx + 118, 42, 48, 18).build());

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
                DitherEngine.DitheringMode mode = DitherEngine.DitheringMode.byId(cfg.ditheringModeId);
                AutoPainter.INSTANCE.startPainting(
                        ArtMapCache.INSTANCE.getMappedGrid(),
                        cfg.drawDelayTicks,
                        cfg.smoothCam,
                        cfg.rotationSpeed,
                        ArtMapCache.PAINT_ORDERS[cfg.paintOrderIndex],
                        cfg.autoVerify,
                        cfg.autoSave,
                        cfg.saveName,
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
            AutoPainter.INSTANCE.togglePause();
            this.updateAllLabels();
        }).bounds(RIGHT_X, 191, 66, 17).build());

        this.stopBtn = this.addRenderableWidget(Button.builder(Component.literal("Stop"), b -> {
            AutoPainter.INSTANCE.stopPaintingByUser();
            this.updateVisibility();
            this.updateAllLabels();
        }).bounds(RIGHT_X + 70, 191, 60, 17).build());

        this.clearCacheBtn = this.addRenderableWidget(Button.builder(Component.literal("Clear ArtMap"), b -> {
            ArtMapCache.INSTANCE.clearCache();
            this.updateAllLabels();
            this.updateVisibility();
        }).bounds(RIGHT_X, 210, RIGHT_W, 15).build());

        // === Bottom Action Bar ===
        int barY = 232;
        this.addRenderableWidget(Button.builder(Component.literal("Image Splitter"), b ->
                Minecraft.getInstance().gui.setScreen(new ImageSplitterScreen(this)))
                .bounds(8, barY, 96, 18).build());

        this.webhookBtn = this.addRenderableWidget(Button.builder(Component.empty(), b ->
                Minecraft.getInstance().gui.setScreen(new DiscordWebhookScreen(this)))
                .bounds(108, barY, 90, 18).build());

        this.globalHighlightBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> this.toggleGlobalHighlight())
                .bounds(202, barY, 128, 18).build());

        this.addRenderableWidget(Button.builder(Component.literal("Close (Cached)"), b -> this.onClose())
                .bounds(334, barY, 126, 18).build());

        this.lastPainterActive = AutoPainter.INSTANCE.isActive();
        this.lastPainterPaused = AutoPainter.INSTANCE.isPaused();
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
        this.orderBtn.setMessage(Component.literal("Order: " + ArtMapCache.PAINT_ORDERS[cfg.paintOrderIndex]));
        int limit = ArtMapCache.COLOR_LIMITS[cfg.maxColorsIndex];
        this.maxColorsBtn.setMessage(Component.literal("Colors: " + (limit == -1 ? "All" : String.valueOf(limit))));
        this.dyesOnlyBtn.setMessage(Component.literal("Dyes: " + (cfg.dyesOnly ? "§aON" : "§7OFF")));
        this.smoothCamBtn.setMessage(Component.literal("Cam:" + (cfg.smoothCam ? "§aON" : "§7OFF")));
        this.verifyBtn.setMessage(Component.literal("Vfy:" + (cfg.autoVerify ? "§aON" : "§7OFF")));
        this.autoSaveBtn.setMessage(Component.literal("Save:" + (cfg.autoSave ? "§aON" : "§7OFF")));

        this.matFilterBtn.setMessage(Component.literal(cfg.materialsMissingOnly ? "§eMissing" : "All"));
        String hlLabel;
        if (!MaterialHighlighter.isActive()) {
            hlLabel = "Highlight: §7OFF";
        } else if (MaterialHighlighter.isFocusMode()) {
            hlLabel = "Highlight: §61 Item";
        } else {
            hlLabel = "Highlight: §aALL";
        }
        this.matHighlightBtn.setMessage(Component.literal(MaterialHighlighter.isActive() ? (MaterialHighlighter.isFocusMode() ? "§61 Focus" : "§aHL: ON") : "HL: OFF"));
        this.globalHighlightBtn.setMessage(Component.literal(hlLabel));

        this.previewToggleBtn.setMessage(Component.literal(cfg.showMappedPreview ? "Preview: §bMapped" : "Preview: §eOriginal"));
        this.webhookBtn.setMessage(Component.literal("Webhook " + (cfg.isWebhookConfigured() ? "§a●" : "§7○")));

        if (this.pauseBtn != null) {
            this.pauseBtn.setMessage(Component.literal(AutoPainter.INSTANCE.isPaused() ? "§aResume" : "§ePause"));
        }

        int totalMats = ArtMapCache.INSTANCE.getMaterialsList().size();
        this.materialsTabBtn.setMessage(Component.literal(totalMats > 0 ? "Mats (" + totalMats + ")" : "Materials"));
    }

    private void updateVisibility() {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        boolean inSettings = cfg.activeTab == 0;
        boolean inMaterials = cfg.activeTab == 1;
        boolean enableSettingsWidgets = inSettings && !this.showDitherPicker;
        DitherEngine.DitheringMode mode = DitherEngine.DitheringMode.byId(cfg.ditheringModeId);

        this.settingsTabBtn.active = inMaterials;
        this.materialsTabBtn.active = inSettings;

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
        this.maxColorsBtn.visible = inSettings;
        this.maxColorsBtn.active = enableSettingsWidgets;
        this.dyesOnlyBtn.visible = inSettings;
        this.dyesOnlyBtn.active = enableSettingsWidgets;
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

        this.matFilterBtn.visible = inMaterials;
        this.matFilterBtn.active = inMaterials;
        this.matHighlightBtn.visible = inMaterials;
        this.matHighlightBtn.active = inMaterials;
        this.matExportBtn.visible = inMaterials;
        this.matExportBtn.active = inMaterials && !ArtMapCache.INSTANCE.getMaterialsList().isEmpty();

        boolean painting = AutoPainter.INSTANCE.isActive();
        this.drawBtn.visible = !painting;
        this.drawBtn.active = !painting && ArtMapCache.INSTANCE.hasActiveArtMap();
        this.pauseBtn.visible = painting;
        this.pauseBtn.active = painting;
        this.stopBtn.visible = painting;
        this.stopBtn.active = painting;
        this.clearCacheBtn.active = ArtMapCache.INSTANCE.hasActiveArtMap();
    }

    @Override
    public void tick() {
        super.tick();
        boolean active = AutoPainter.INSTANCE.isActive();
        boolean paused = AutoPainter.INSTANCE.isPaused();
        if (active != this.lastPainterActive || paused != this.lastPainterPaused) {
            this.lastPainterActive = active;
            this.lastPainterPaused = paused;
            this.updateAllLabels();
            this.updateVisibility();
        }
    }

    @Override
    protected void extractPanel(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();

        context.fill(0, 0, PANEL_W, PANEL_H, 0x70101012);
        context.outline(0, 0, PANEL_W, PANEL_H, 0x55FFFFFF);
        // Header bar
        context.fill(0, 0, PANEL_W, 19, 0x66000000);
        String titleText = "§f§lAutoPalette";
        context.text(this.font, titleText, 8, 6, 0xFFFFFFFF);
        int infoX = 8 + this.font.width(titleText) + 8;

        String plainDonateLabel = "Donate to Saori Ayers on DC:";
        int donateLabelX = 366 - this.font.width(plainDonateLabel);
        context.text(this.font, "§e" + plainDonateLabel, donateLabelX, 6, 0xFFFFDD55);

        int maxHeaderInfoW = donateLabelX - 8 - infoX;
        if (maxHeaderInfoW >= 24) {
            String notice = ArtMapCache.INSTANCE.getLastNotice();
            if (!notice.isEmpty()) {
                context.text(this.font, this.trimToWidth(notice, maxHeaderInfoW), infoX, 6, ArtMapCache.INSTANCE.getLastNoticeColor());
            } else {
                String rel = ImageFileHelper.toRelativeString(AutoPaletteConfig.getImagesDir(), this.currentFolder);
                String crumb = rel.isEmpty() ? "images/" : "images/" + rel + "/";
                context.text(this.font, this.trimToWidth(crumb, maxHeaderInfoW), infoX, 6, 0xFFCCCCCC);
            }
        }

        // Subtle dividers
        context.fill(152, 22, 153, 226, 0x28FFFFFF);
        context.fill(326, 22, 327, 226, 0x28FFFFFF);
        context.fill(6, 228, PANEL_W - 6, 229, 0x28FFFFFF);

        this.renderDirectoryBrowser(context, mouseX, mouseY);
        if (cfg.activeTab == 0) {
            this.renderSettingsInfo(context);
        } else {
            this.renderMaterialsGrid(context, mouseX, mouseY);
        }
        this.renderPreviewAndStatus(context);

        this.extractWidgets(context, mouseX, mouseY, delta);

        if (this.showDitherPicker && cfg.activeTab == 0) {
            this.renderDitherPickerOverlay(context, mouseX, mouseY);
        }
    }

    @Override
    protected void extractScreenOverlays(GuiGraphicsExtractor context, int screenMouseX, int screenMouseY) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        if (this.hoveredMaterial != null && cfg.activeTab == 1 && !this.showDitherPicker) {
            int stacks = this.hoveredMaterial.count / 64;
            int rem = this.hoveredMaterial.count % 64;
            boolean focused = MaterialHighlighter.isFocusedItem(this.hoveredMaterial.itemId);
            List<Component> tip = List.of(
                    Component.literal("§f" + this.hoveredMaterial.name),
                    Component.literal("§7Need: §f" + this.hoveredMaterial.count + " §8(" + stacks + "s+" + rem + ")"),
                    Component.literal((this.hoveredHaveCount >= this.hoveredMaterial.count ? "§a" : (this.hoveredHaveCount > 0 ? "§e" : "§c")) + "Have: " + this.hoveredHaveCount),
                    Component.literal(focused ? "§6Click to stop focusing" : "§8Click to highlight only this")
            );
            context.setComponentTooltipForNextFrame(this.font, tip, screenMouseX, screenMouseY);
        }
    }

    private void renderDirectoryBrowser(GuiGraphicsExtractor context, int mouseX, int mouseY) {
        int lx = LEFT_X;
        int ly = LIST_Y;
        context.fill(lx, ly, lx + LEFT_W, ly + LIST_H, 0x52000000);
        context.outline(lx, ly, LEFT_W, LIST_H, 0x38FFFFFF);

        boolean thumbs = AutoPaletteConfig.get().showDirectoryPreviews;
        int rowH = this.getRowHeight();
        int visible = this.getVisibleFileRows();
        int scroll = ArtMapCache.INSTANCE.getFileScrollOffset();
        Path selectedPath = ArtMapCache.INSTANCE.getSelectedImagePath();

        if (this.directoryEntries.isEmpty()) {
            context.centeredText(this.font, "No images yet", lx + LEFT_W / 2, ly + LIST_H / 2 - 10, 0xFFAAAAAA);
            context.centeredText(this.font, "Click Upload", lx + LEFT_W / 2, ly + LIST_H / 2 + 2, 0xFF888888);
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
                    context.outline(lx + 1, ry, LEFT_W - 6, rowH, 0xFF55FF88);
                }

                if (isParent) {
                    context.text(this.font, "§e.. (Up folder)", lx + 5, ry + (rowH - 8) / 2, 0xFFFFDD66);
                } else if (isDir) {
                    String label = this.trimToWidth(entry.getFileName().toString(), LEFT_W - 36);
                    context.text(this.font, "§6[D]", lx + 4, ry + (rowH - 8) / 2, 0xFFFFCC55);
                    context.text(this.font, label, lx + 23, ry + (rowH - 8) / 2, 0xFFFFE6A0);
                } else {
                    int textX = lx + 5;
                    if (thumbs) {
                        Identifier thumbId = ThumbnailCache.INSTANCE.getOrRequest(entry);
                        int tx = lx + 3;
                        int ty = ry + 1;
                        if (thumbId != null) {
                            context.blit(RenderPipelines.GUI_TEXTURED, thumbId, tx, ty, 0.0f, 0.0f, 20, 20, 20, 20);
                        } else {
                            context.fill(tx, ty, tx + 20, ty + 20, 0x30FFFFFF);
                        }
                        textX = lx + 26;
                    }
                    int maxLabelW = (lx + LEFT_W - 7) - textX;
                    String label = this.trimToWidth(entry.getFileName().toString(), maxLabelW);
                    context.text(this.font, label, textX, ry + (rowH - 8) / 2, isSelected ? 0xFF88FFAA : 0xFFF0F0F0);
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

        String footer = this.directoryEntries.size() + " items" + (thumbs ? " · thumbs" : "");
        context.text(this.font, footer, lx + 2, ly + LIST_H + 3, 0xFFBBBBBB);
    }

    private void renderSettingsInfo(GuiGraphicsExtractor context) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        int cx = CENTER_X;
        DitherEngine.DitheringMode mode = DitherEngine.DitheringMode.byId(cfg.ditheringModeId);

        // Strength readout box
        context.fill(cx + 18, 62, cx + 54, 80, 0x52000000);
        context.outline(cx + 18, 62, 36, 18, 0x38FFFFFF);
        String strLabel = mode.supportsStrength ? cfg.ditheringStrengthPercent + "%" : "—";
        context.centeredText(this.font, strLabel, cx + 36, 67, mode.supportsStrength ? 0xFFFFDD66 : 0xFF888888);

        // Delay readout box
        context.fill(cx + 18, 142, cx + 42, 160, 0x52000000);
        context.outline(cx + 18, 142, 24, 18, 0x38FFFFFF);
        context.centeredText(this.font, cfg.drawDelayTicks + "t", cx + 30, 147, 0xFF66FF88);

        // Active cached artmap info card
        int iy = 185;
        context.fill(cx, iy, cx + CENTER_W, iy + 39, 0x52000000);
        context.outline(cx, iy, CENTER_W, 39, 0x38FFFFFF);
        if (ArtMapCache.INSTANCE.hasActiveArtMap()) {
            String name = this.trimToWidth(ArtMapCache.INSTANCE.getSelectedImageName(), CENTER_W - 10);
            context.text(this.font, name, cx + 5, iy + 5, 0xFF88FFAA);
            String dims = ArtMapCache.INSTANCE.getCachedSourceWidth() + "x" + ArtMapCache.INSTANCE.getCachedSourceHeight()
                    + " · " + ArtMapCache.INSTANCE.getUniqueColorCount() + " shades";
            context.text(this.font, dims, cx + 5, iy + 16, 0xFFCCCCCC);
            context.text(this.font, mode.category.label + " · cached", cx + 5, iy + 27, 0xFFAAAAAA);
        } else {
            context.centeredText(this.font, "No image selected", cx + CENTER_W / 2, iy + 10, 0xFFBBBBBB);
            context.centeredText(this.font, "Pick or click Upload", cx + CENTER_W / 2, iy + 22, 0xFF888888);
        }
    }

    private void renderMaterialsGrid(GuiGraphicsExtractor context, int mouseX, int mouseY) {
        this.displayedMaterials.clear();
        this.hoveredMaterial = null;
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        List<ArtMapCache.MaterialEntry> all = ArtMapCache.INSTANCE.getMaterialsList();

        int readyCount = 0;
        for (ArtMapCache.MaterialEntry entry : all) {
            int have = ArtMapCache.countInPlayerInventory(entry.itemId);
            if (have >= entry.count) {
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
        context.outline(cx, gy, CENTER_W - 6, MAT_GRID_H, 0x38FFFFFF);

        if (all.isEmpty()) {
            context.centeredText(this.font, "No image loaded", cx + (CENTER_W - 6) / 2, gy + 64, 0xFFBBBBBB);
            context.centeredText(this.font, "Select an image first", cx + (CENTER_W - 6) / 2, gy + 76, 0xFF888888);
            return;
        }
        if (this.displayedMaterials.isEmpty()) {
            context.centeredText(this.font, "§aAll materials ready!", cx + (CENTER_W - 6) / 2, gy + 68, 0xFF66FF88);
            context.text(this.font, all.size() + " items · all ready!", cx + 2, gy + MAT_GRID_H + 4, 0xFF66FF88);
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
            boolean enough = have >= entry.count;
            boolean focused = MaterialHighlighter.isFocusedItem(entry.itemId);
            boolean highlighted = MaterialHighlighter.shouldHighlight(entry.itemId);
            boolean hover = mouseX >= cellX && mouseX < cellX + MAT_CELL_W && mouseY >= cellY && mouseY < cellY + MAT_CELL_H;

            int bg = focused ? 0x666E5610 : (enough ? 0x441E6B38 : (hover ? 0x38FFFFFF : 0x33000000));
            context.fill(cellX, cellY, cellX + MAT_CELL_W, cellY + MAT_CELL_H, bg);
            if (focused) {
                context.outline(cellX, cellY, MAT_CELL_W, MAT_CELL_H, 0xFFFFDD33);
            } else if (highlighted) {
                context.outline(cellX, cellY, MAT_CELL_W, MAT_CELL_H, 0xFF44CC66);
            } else if (hover) {
                context.outline(cellX, cellY, MAT_CELL_W, MAT_CELL_H, 0x66FFFFFF);
            }

            if (entry.itemId != null && !entry.itemId.isEmpty()) {
                Item item = BuiltInRegistries.ITEM.getValue(Identifier.parse(entry.itemId));
                if (item != Items.AIR) {
                    context.item(new ItemStack(item), cellX + 1, cellY + 1);
                }
            }

            String countStr = formatCompact(have) + "/" + formatCompact(entry.count);
            int textColor = enough ? 0xFF66FF88 : (have > 0 ? 0xFFFFDD55 : 0xFFFF7777);
            context.text(this.font, countStr, cellX + 19, cellY + 6, textColor);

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

        String summary = all.size() + " items · " + readyCount + " ok · click=focus";
        context.text(this.font, this.trimToWidth(summary, CENTER_W), cx + 1, gy + MAT_GRID_H + 4, 0xFFBBBBBB);
    }

    private void renderDitherPickerOverlay(GuiGraphicsExtractor context, int mouseX, int mouseY) {
        int ox = CENTER_X;
        int oy = DITHER_OVERLAY_Y;
        int ow = CENTER_W;
        int oh = DITHER_OVERLAY_H;
        context.fill(ox - 2, oy - 2, ox + ow + 2, oy + oh + 2, 0xD8121214);
        context.outline(ox - 2, oy - 2, ow + 4, oh + 4, 0x77FFFFFF);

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
            context.text(this.font, this.trimToWidth(m.displayName, ow - 22), ox + 4, ry + 4, selected ? 0xFFFFFFFF : 0xFFEEEEEE);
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

    private void renderPreviewAndStatus(GuiGraphicsExtractor context) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        int rx = RIGHT_X + 1;
        int ry = 42;
        context.outline(rx - 1, ry - 1, 130, 130, 0x55FFFFFF);
        Identifier texId = cfg.showMappedPreview
                ? ArtMapCache.INSTANCE.getMappedTextureId()
                : ArtMapCache.INSTANCE.getOriginalTextureId();
        if (texId != null) {
            context.blit(RenderPipelines.GUI_TEXTURED, texId, rx, ry, 0.0f, 0.0f, 128, 128, 128, 128);
        } else {
            context.fill(rx, ry, rx + 128, ry + 128, 0x52000000);
            context.centeredText(this.font, "No Preview", rx + 64, ry + 60, 0xFFAAAAAA);
        }

        String status = AutoPainter.INSTANCE.getStatusText();
        context.text(this.font, this.trimToWidth(status, RIGHT_W), RIGHT_X, 173, 0xFFF5F5F5);

        int barX = RIGHT_X;
        int barY = 183;
        int barW = RIGHT_W;
        int pct = AutoPainter.INSTANCE.isActive() ? AutoPainter.INSTANCE.getProgressPercent() : ("Finished".equals(status) ? 100 : 0);
        int fillW = (barW * Math.max(0, Math.min(100, pct))) / 100;
        context.fill(barX, barY, barX + barW, barY + 5, 0x52000000);
        context.outline(barX, barY, barW, 5, 0x40FFFFFF);
        if (fillW > 0) {
            int col = AutoPainter.INSTANCE.isPaused() ? 0xFFFFCC33 : 0xFF44EE66;
            context.fill(barX + 1, barY + 1, barX + Math.max(1, fillW - 1), barY + 4, col);
        }
    }

    @Override
    protected boolean onPanelMouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mouseX = event.x();
        double mouseY = event.y();
        int button = event.button();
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

        // Directory browser click handling
        if (button == InputConstants.MOUSE_BUTTON_LEFT && mouseX >= LEFT_X && mouseX <= LEFT_X + LEFT_W - 5 && mouseY >= LIST_Y && mouseY <= LIST_Y + LIST_H) {
            int rowH = this.getRowHeight();
            int row = (int) ((mouseY - (LIST_Y + 1)) / rowH);
            int entryIdx = ArtMapCache.INSTANCE.getFileScrollOffset() + row;
            if (row >= 0 && entryIdx >= 0 && entryIdx < this.directoryEntries.size()) {
                Path target = this.directoryEntries.get(entryIdx);
                if (this.isParentMarker(entryIdx) || Files.isDirectory(target)) {
                    String rel = ImageFileHelper.toRelativeString(AutoPaletteConfig.getImagesDir(), target);
                    this.navigateToSubfolder(rel);
                } else {
                    ArtMapCache.INSTANCE.selectImage(target);
                    this.updateAllLabels();
                    this.updateVisibility();
                }
                return true;
            }
        }

        // Materials grid click -> toggle single-item gold focus highlight
        if (button == InputConstants.MOUSE_BUTTON_LEFT && cfg.activeTab == 1 && !this.showDitherPicker) {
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

        return this.superMouseClickedLocal(event, doubleClick);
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

    private void exportMaterials() {
        List<ArtMapCache.MaterialEntry> list = ArtMapCache.INSTANCE.getMaterialsList();
        if (list.isEmpty()) {
            return;
        }
        String imageName = ArtMapCache.INSTANCE.getSelectedImageName();
        if (imageName.isBlank()) imageName = "painting";
        String baseName = imageName.replaceFirst("(?i)\\.(png|jpe?g|bmp|gif)$", "").replaceAll("[^a-zA-Z0-9._-]", "_");
        if (baseName.isBlank()) baseName = "painting";

        StringBuilder text = new StringBuilder("Materials for ").append(imageName).append('\n');
        StringBuilder csv = new StringBuilder("item_name,item_id,count,stacks,remainder\n");
        for (ArtMapCache.MaterialEntry entry : list) {
            int stacks = entry.count / 64;
            int rem = entry.count % 64;
            text.append(entry.name).append(": ").append(entry.count)
                    .append(" (").append(stacks).append(" stacks + ").append(rem).append(")\n");
            csv.append(csvCell(entry.name)).append(',').append(csvCell(entry.itemId)).append(',')
                    .append(entry.count).append(',').append(stacks).append(',').append(rem).append('\n');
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
