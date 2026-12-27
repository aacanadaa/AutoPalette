package com.example.autopalette.client.gui;

import com.example.autopalette.client.automation.BatchQueueHelper;
import com.example.autopalette.client.automation.EtaPredictor;
import com.example.autopalette.client.config.AutoPaletteConfig;
import com.example.autopalette.client.state.ArtMapCache;
import com.mojang.blaze3d.platform.InputConstants;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * Modal checklist screen allowing the user to pick exact artmaps inside the bound batch folder.
 */
public class BatchSelectionScreen extends ScaledPanelScreen {
    private static final int PANEL_W = 360;
    private static final int PANEL_H = 240;

    private static final int GRID_X = 10;
    private static final int GRID_Y = 46;
    private static final int GRID_W = 340;
    private static final int GRID_H = 156;
    private static final int COLS = 2;
    private static final int VISIBLE_ROWS = 7;
    private static final int CELL_W = 162;
    private static final int CELL_H = 21;
    private static final int GAP_X = 4;
    private static final int GAP_Y = 1;

    private final Screen parent;
    private final Path folder;
    private final List<Path> sortedImages;
    private final Set<String> selectedNames = new LinkedHashSet<>();
    private int scrollRow = 0;

    public BatchSelectionScreen(Screen parent, Path folder, List<Path> sortedImages) {
        super(Component.literal("Select Artmaps for Batch"), PANEL_W, PANEL_H);
        this.parent = parent;
        this.folder = folder;
        this.sortedImages = sortedImages == null ? List.of() : List.copyOf(sortedImages);
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        this.selectedNames.addAll(BatchQueueHelper.computeEffectiveSelectedNames(
                this.sortedImages,
                cfg.batchCustomSelectionActive,
                cfg.batchSelectedFiles,
                cfg.batchStartIndex
        ));
    }

    @Override
    protected void initPanel() {
        this.addRenderableWidget(Button.builder(Component.literal("Select All"), b -> {
            this.selectedNames.clear();
            for (Path p : this.sortedImages) {
                if (p.getFileName() != null) {
                    this.selectedNames.add(p.getFileName().toString());
                }
            }
        }).bounds(10, 24, 62, 17).build());

        this.addRenderableWidget(Button.builder(Component.literal("Clear All"), b ->
                this.selectedNames.clear()
        ).bounds(75, 24, 58, 17).build());

        this.addRenderableWidget(Button.builder(Component.literal("Invert"), b -> {
            Set<String> existingLower = new LinkedHashSet<>();
            for (String s : this.selectedNames) {
                existingLower.add(s.toLowerCase(Locale.ROOT));
            }
            this.selectedNames.clear();
            for (Path p : this.sortedImages) {
                if (p.getFileName() == null) continue;
                String name = p.getFileName().toString();
                if (!existingLower.contains(name.toLowerCase(Locale.ROOT))) {
                    this.selectedNames.add(name);
                }
            }
        }).bounds(136, 24, 48, 17).build());

        this.addRenderableWidget(Button.builder(Component.literal("Save Selection"), b -> this.saveAndReturn())
                .bounds(10, 210, 120, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("Cancel"), b ->
                Minecraft.getInstance().gui.setScreen(this.parent)
        ).bounds(272, 210, 78, 20).build());
    }

    private void saveAndReturn() {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        List<String> ordered = new ArrayList<>();
        Set<String> chosenLower = new LinkedHashSet<>();
        for (String s : this.selectedNames) {
            chosenLower.add(s.toLowerCase(Locale.ROOT));
        }
        for (Path p : this.sortedImages) {
            if (p.getFileName() == null) continue;
            String name = p.getFileName().toString();
            if (chosenLower.contains(name.toLowerCase(Locale.ROOT))) {
                ordered.add(name);
            }
        }
        if (ordered.size() == this.sortedImages.size() && !this.sortedImages.isEmpty()) {
            cfg.batchCustomSelectionActive = false;
            cfg.batchSelectedFiles.clear();
            cfg.batchStartIndex = 0;
            ArtMapCache.INSTANCE.setNotice("Batch: all " + ordered.size() + " artmaps selected.", 0xFF66FF88);
        } else {
            cfg.batchCustomSelectionActive = true;
            cfg.batchSelectedFiles = ordered;
            ArtMapCache.INSTANCE.setNotice("Batch: " + ordered.size() + "/" + this.sortedImages.size() + " selected.", 0xFF66FF88);
        }
        cfg.activeTab = 2;
        cfg.save();
        Minecraft.getInstance().gui.setScreen(new DrawScreen());
    }

    private boolean isNameSelected(String fileName) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        for (String s : this.selectedNames) {
            if (s.toLowerCase(Locale.ROOT).equals(lower)) {
                return true;
            }
        }
        return false;
    }

    private void toggleName(String fileName) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        String match = null;
        for (String s : this.selectedNames) {
            if (s.toLowerCase(Locale.ROOT).equals(lower)) {
                match = s;
                break;
            }
        }
        if (match != null) {
            this.selectedNames.remove(match);
        } else {
            this.selectedNames.add(fileName);
        }
    }

    private long estimateSelectedTotalMillis(int count) {
        if (count <= 0) {
            return -1L;
        }
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        int res = ArtMapCache.CANVAS_SIZES[cfg.canvasSizeIndex];
        int shades = Math.max(1, ArtMapCache.INSTANCE.getUniqueColorCount());
        long singleMs = EtaPredictor.estimateStaticPaintingMillis(
                res, shades, cfg.speedMode, cfg.drawDelayTicks, cfg.turboClicksPerTick, cfg.turboFlowLines
        );
        return EtaPredictor.estimateBatchRemainingMillis(0L, count, List.of(), singleMs, 8_000L);
    }

    @Override
    protected void extractPanel(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta) {
        context.fill(0, 0, PANEL_W, PANEL_H, 0x70101012);
        context.outline(0, 0, PANEL_W, PANEL_H, 0x55FFFFFF);
        context.fill(0, 0, PANEL_W, 20, 0x66000000);
        String folderLabel = (this.folder != null && this.folder.getFileName() != null)
                ? " — " + this.folder.getFileName()
                : "";
        context.centeredText(this.font, this.trimToWidth("Select Artmaps" + folderLabel, PANEL_W - 20), PANEL_W / 2, 6, 0xFFFFFFFF);

        int selCount = this.selectedNames.size();
        int total = this.sortedImages.size();
        long etaMs = this.estimateSelectedTotalMillis(selCount);
        String summary = (selCount > 0 ? "§a" : "§c") + selCount + "/" + total + " selected"
                + (etaMs > 0L ? " §7· ~" + EtaPredictor.formatEtaShort(etaMs) : "");
        context.text(this.font, this.trimToWidth(summary, PANEL_W - 198), 190, 29, 0xFFDDDDDD);

        context.fill(GRID_X, GRID_Y, GRID_X + GRID_W, GRID_Y + GRID_H, 0x52000000);
        context.outline(GRID_X, GRID_Y, GRID_W, GRID_H, 0x38FFFFFF);

        int totalRows = (total + COLS - 1) / COLS;
        int maxScroll = Math.max(0, totalRows - VISIBLE_ROWS);
        this.scrollRow = Math.max(0, Math.min(maxScroll, this.scrollRow));

        if (total == 0) {
            context.centeredText(this.font, "No images in folder", GRID_X + GRID_W / 2, GRID_Y + GRID_H / 2 - 4, 0xFFAAAAAA);
        } else {
            int startIdx = this.scrollRow * COLS;
            int endIdx = Math.min(total, startIdx + COLS * VISIBLE_ROWS);
            for (int idx = startIdx; idx < endIdx; idx++) {
                int local = idx - startIdx;
                int col = local % COLS;
                int row = local / COLS;
                int cellX = GRID_X + 2 + col * (CELL_W + GAP_X);
                int cellY = GRID_Y + 2 + row * (CELL_H + GAP_Y);

                Path p = this.sortedImages.get(idx);
                String name = p.getFileName() == null ? p.toString() : p.getFileName().toString();
                boolean selected = this.isNameSelected(name);
                boolean hover = mouseX >= cellX && mouseX < cellX + CELL_W && mouseY >= cellY && mouseY < cellY + CELL_H;

                int bg = selected ? (hover ? 0x5529B85B : 0x441E6B38) : (hover ? 0x38FFFFFF : 0x26000000);
                context.fill(cellX, cellY, cellX + CELL_W, cellY + CELL_H, bg);
                context.outline(cellX, cellY, CELL_W, CELL_H, selected ? 0xFF55FF88 : (hover ? 0x66FFFFFF : 0x28FFFFFF));

                Identifier thumb = ThumbnailCache.INSTANCE.getOrRequest(p);
                int tx = cellX + 2;
                int ty = cellY + 1;
                if (thumb != null) {
                    context.blit(RenderPipelines.GUI_TEXTURED, thumb, tx, ty, 0.0f, 0.0f, 18, 18, 18, 18);
                } else {
                    context.fill(tx, ty, tx + 18, ty + 18, 0x30FFFFFF);
                }

                // Right-aligned 11x11 checkbox
                int cbX = cellX + CELL_W - 14;
                int cbY = cellY + 5;
                context.fill(cbX, cbY, cbX + 11, cbY + 11, selected ? 0xCC1E6B38 : 0xAA000000);
                context.outline(cbX, cbY, 11, 11, selected ? 0xFF55FF88 : 0x88FFFFFF);
                if (selected) {
                    context.text(this.font, "§a✓", cbX + 2, cbY + 1, 0xFF66FF88);
                }

                String label = "#" + (idx + 1) + " " + name;
                int maxW = (cbX - 3) - (tx + 21);
                context.text(this.font, this.trimToWidth(label, maxW), tx + 21, cellY + 6, selected ? 0xFFE8FFEE : 0xFF999999);
            }

            if (maxScroll > 0) {
                int barX = GRID_X + GRID_W - 4;
                int trackH = GRID_H - 2;
                int thumbH = Math.max(14, (trackH * VISIBLE_ROWS) / totalRows);
                int thumbY = GRID_Y + 1 + ((trackH - thumbH) * this.scrollRow) / maxScroll;
                context.fill(barX, GRID_Y + 1, barX + 3, GRID_Y + GRID_H - 1, 0x30000000);
                context.fill(barX, thumbY, barX + 3, thumbY + thumbH, 0x88FFFFFF);
            }
        }

        this.extractWidgets(context, mouseX, mouseY, delta);
    }

    @Override
    protected boolean onPanelMouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            double mouseX = event.x();
            double mouseY = event.y();
            if (mouseX >= GRID_X && mouseX <= GRID_X + GRID_W && mouseY >= GRID_Y && mouseY <= GRID_Y + GRID_H) {
                int total = this.sortedImages.size();
                int startIdx = this.scrollRow * COLS;
                int endIdx = Math.min(total, startIdx + COLS * VISIBLE_ROWS);
                for (int idx = startIdx; idx < endIdx; idx++) {
                    int local = idx - startIdx;
                    int col = local % COLS;
                    int row = local / COLS;
                    int cellX = GRID_X + 2 + col * (CELL_W + GAP_X);
                    int cellY = GRID_Y + 2 + row * (CELL_H + GAP_Y);
                    if (mouseX >= cellX && mouseX < cellX + CELL_W && mouseY >= cellY && mouseY < cellY + CELL_H) {
                        Path p = this.sortedImages.get(idx);
                        if (p.getFileName() != null) {
                            this.toggleName(p.getFileName().toString());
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
        if (mouseX >= GRID_X && mouseX <= GRID_X + GRID_W && mouseY >= GRID_Y && mouseY <= GRID_Y + GRID_H) {
            int totalRows = (this.sortedImages.size() + COLS - 1) / COLS;
            int maxScroll = Math.max(0, totalRows - VISIBLE_ROWS);
            this.scrollRow = Math.max(0, Math.min(maxScroll, this.scrollRow + (verticalAmount > 0 ? -1 : 1)));
            return true;
        }
        return this.superMouseScrolledLocal(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().gui.setScreen(this.parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
