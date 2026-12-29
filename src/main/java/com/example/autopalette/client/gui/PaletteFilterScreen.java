package com.example.autopalette.client.gui;

import com.example.autopalette.client.config.AutoPaletteConfig;
import com.example.autopalette.client.palette.ArtMapPalette;
import com.example.autopalette.client.palette.PaletteFilterHelper;
import com.example.autopalette.client.state.ArtMapCache;
import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Modal palette filter screen allowing the user to switch between All, Disable (blacklist),
 * and Allowed Only (whitelist) modes, filter by search/inventory/Basic 16, and toggle
 * Coal/Feather shading modifiers.
 */
public class PaletteFilterScreen extends ScaledPanelScreen {
    private static final int PANEL_W = 410;
    private static final int PANEL_H = 252;

    private static final int GRID_X = 10;
    private static final int GRID_Y = 64;
    private static final int GRID_W = 390;
    private static final int GRID_H = 150;
    private static final int COLS = 3;
    private static final int VISIBLE_ROWS = 7;
    private static final int CELL_W = 125;
    private static final int CELL_H = 20;
    private static final int GAP_X = 3;
    private static final int GAP_Y = 1;

    private final Screen parent;
    private final List<ArtMapPalette.PaletteEntry> allEntries;
    private final List<ArtMapPalette.PaletteEntry> filteredEntries = new ArrayList<>();

    private String mode;
    private final Set<String> disabledIds = new HashSet<>();
    private final Set<String> allowedIds = new HashSet<>();
    private boolean allowCoal;
    private boolean allowFeather;
    private String searchQuery = "";
    private int scrollRow = 0;

    private Button modeBtn;
    private EditBox searchBox;
    private Button coalBtn;
    private Button featherBtn;
    private ArtMapPalette.PaletteEntry hoveredEntry = null;

    public PaletteFilterScreen(Screen parent) {
        super(Component.literal("Palette & Material Filter"), PANEL_W, PANEL_H);
        this.parent = parent;
        this.allEntries = List.copyOf(ArtMapPalette.getInstance().getBaseEntries());
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        this.mode = PaletteFilterHelper.normalizeMode(cfg.materialFilterMode);
        if (cfg.disabledMaterialIds != null) {
            this.disabledIds.addAll(cfg.disabledMaterialIds);
        }
        if (cfg.allowedMaterialIds != null) {
            this.allowedIds.addAll(cfg.allowedMaterialIds);
        }
        this.allowCoal = cfg.allowCoalShading;
        this.allowFeather = cfg.allowFeatherShading;
        this.rebuildFilteredList();
    }

    @Override
    protected void initPanel() {
        this.modeBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            this.mode = PaletteFilterHelper.nextMode(this.mode);
            this.updateLabels();
        }).bounds(10, 24, 112, 17).build());

        this.searchBox = new EditBox(this.font, 126, 24, 122, 17, Component.literal("Search"));
        this.searchBox.setMaxLength(48);
        this.searchBox.setHint(Component.literal("search dye..."));
        this.searchBox.setValue(this.searchQuery);
        this.searchBox.setResponder(val -> {
            this.searchQuery = val == null ? "" : val;
            this.scrollRow = 0;
            this.rebuildFilteredList();
        });
        this.addRenderableWidget(this.searchBox);

        this.coalBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            this.allowCoal = !this.allowCoal;
            this.updateLabels();
        }).bounds(252, 24, 68, 17).build());

        this.featherBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            this.allowFeather = !this.allowFeather;
            this.updateLabels();
        }).bounds(324, 24, 76, 17).build());

        this.addRenderableWidget(Button.builder(Component.literal("All On"), b -> {
            if (PaletteFilterHelper.MODE_ALLOW_ONLY.equals(this.mode)) {
                this.allowedIds.clear();
                for (ArtMapPalette.PaletteEntry e : this.allEntries) {
                    this.allowedIds.add(e.itemId);
                }
            } else {
                this.disabledIds.clear();
                this.mode = PaletteFilterHelper.MODE_ALL;
            }
            this.updateLabels();
        }).bounds(10, 44, 46, 16).build());

        this.addRenderableWidget(Button.builder(Component.literal("Clear"), b -> {
            if (PaletteFilterHelper.MODE_ALLOW_ONLY.equals(this.mode)) {
                this.allowedIds.clear();
            } else {
                this.mode = PaletteFilterHelper.MODE_EXCLUDE;
                this.disabledIds.clear();
                for (ArtMapPalette.PaletteEntry e : this.allEntries) {
                    this.disabledIds.add(e.itemId);
                }
            }
            this.updateLabels();
        }).bounds(59, 44, 42, 16).build());

        this.addRenderableWidget(Button.builder(Component.literal("Invert"), b -> {
            if (PaletteFilterHelper.MODE_ALLOW_ONLY.equals(this.mode)) {
                Set<String> next = new HashSet<>();
                for (ArtMapPalette.PaletteEntry e : this.allEntries) {
                    if (!this.allowedIds.contains(e.itemId)) {
                        next.add(e.itemId);
                    }
                }
                this.allowedIds.clear();
                this.allowedIds.addAll(next);
            } else {
                this.mode = PaletteFilterHelper.MODE_EXCLUDE;
                Set<String> next = new HashSet<>();
                for (ArtMapPalette.PaletteEntry e : this.allEntries) {
                    if (!this.disabledIds.contains(e.itemId)) {
                        next.add(e.itemId);
                    }
                }
                this.disabledIds.clear();
                this.disabledIds.addAll(next);
            }
            this.updateLabels();
        }).bounds(104, 44, 44, 16).build());

        this.addRenderableWidget(Button.builder(Component.literal("From Inv"), b -> {
            this.mode = PaletteFilterHelper.MODE_ALLOW_ONLY;
            this.allowedIds.clear();
            for (ArtMapPalette.PaletteEntry e : this.allEntries) {
                if (ArtMapCache.countInPlayerInventory(e.itemId) > 0) {
                    this.allowedIds.add(e.itemId);
                }
            }
            this.allowCoal = ArtMapCache.countInPlayerInventory("minecraft:coal") > 0;
            this.allowFeather = ArtMapCache.countInPlayerInventory("minecraft:feather") > 0;
            this.updateLabels();
        }).bounds(151, 44, 60, 16).build());

        this.addRenderableWidget(Button.builder(Component.literal("Basic 16"), b -> {
            this.mode = PaletteFilterHelper.MODE_ALLOW_ONLY;
            this.allowedIds.clear();
            for (ArtMapPalette.PaletteEntry e : this.allEntries) {
                if (PaletteFilterHelper.BASIC_DYE_IDS.contains(e.itemId)) {
                    this.allowedIds.add(e.itemId);
                }
            }
            this.updateLabels();
        }).bounds(214, 44, 56, 16).build());

        this.addRenderableWidget(Button.builder(Component.literal("Apply & Remap"), b -> this.applyAndClose())
                .bounds(10, 222, 128, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("Reset All"), b -> {
            this.mode = PaletteFilterHelper.MODE_ALL;
            this.disabledIds.clear();
            this.allowedIds.clear();
            this.allowCoal = true;
            this.allowFeather = true;
            this.updateLabels();
        }).bounds(146, 222, 82, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("Cancel"), b ->
                Minecraft.getInstance().gui.setScreen(this.parent))
                .bounds(322, 222, 78, 20).build());

        this.updateLabels();
    }

    private void rebuildFilteredList() {
        this.filteredEntries.clear();
        String q = this.searchQuery == null ? "" : this.searchQuery.trim().toLowerCase(Locale.ROOT);
        for (ArtMapPalette.PaletteEntry e : this.allEntries) {
            if (q.isEmpty()
                    || (e.displayName != null && e.displayName.toLowerCase(Locale.ROOT).contains(q))
                    || (e.itemId != null && e.itemId.toLowerCase(Locale.ROOT).contains(q))) {
                this.filteredEntries.add(e);
            }
        }
    }

    private void updateLabels() {
        String modeTag = switch (PaletteFilterHelper.normalizeMode(this.mode)) {
            case PaletteFilterHelper.MODE_EXCLUDE -> "§cDisable";
            case PaletteFilterHelper.MODE_ALLOW_ONLY -> "§bAllowed Only";
            default -> "§aAll";
        };
        this.modeBtn.setMessage(Component.literal("Mode: " + modeTag));
        this.coalBtn.setMessage(Component.literal("Coal: " + (this.allowCoal ? "§aON" : "§cOFF")));
        this.featherBtn.setMessage(Component.literal("Feather: " + (this.allowFeather ? "§aON" : "§cOFF")));
    }

    private void toggleEntry(ArtMapPalette.PaletteEntry entry) {
        if (entry == null || entry.itemId == null || entry.itemId.isBlank()) {
            return;
        }
        String norm = PaletteFilterHelper.normalizeMode(this.mode);
        if (PaletteFilterHelper.MODE_ALL.equals(norm)) {
            this.mode = PaletteFilterHelper.MODE_EXCLUDE;
            this.disabledIds.add(entry.itemId);
        } else if (PaletteFilterHelper.MODE_EXCLUDE.equals(norm)) {
            if (!this.disabledIds.remove(entry.itemId)) {
                this.disabledIds.add(entry.itemId);
            }
        } else {
            if (!this.allowedIds.remove(entry.itemId)) {
                this.allowedIds.add(entry.itemId);
            }
        }
        this.updateLabels();
    }

    private int countEnabledEntries() {
        int count = 0;
        for (ArtMapPalette.PaletteEntry e : this.allEntries) {
            if (PaletteFilterHelper.isMaterialEnabled(e.itemId, this.mode, this.disabledIds, this.allowedIds)) {
                count++;
            }
        }
        return count;
    }

    private void applyAndClose() {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        cfg.materialFilterMode = PaletteFilterHelper.normalizeMode(this.mode);
        cfg.disabledMaterialIds = new HashSet<>(this.disabledIds);
        cfg.allowedMaterialIds = new HashSet<>(this.allowedIds);
        cfg.allowCoalShading = this.allowCoal;
        cfg.allowFeatherShading = this.allowFeather;
        cfg.save();

        boolean fellBack = PaletteFilterHelper.isEmptyAfterFilter(
                this.allEntries, cfg.materialFilterMode, cfg.disabledMaterialIds, cfg.allowedMaterialIds
        );
        ArtMapCache.INSTANCE.reprocessCurrentImage();
        if (fellBack) {
            ArtMapCache.INSTANCE.setNotice("0 materials enabled — using All as fallback!", 0xFFFFAA55);
        } else {
            int enabled = this.countEnabledEntries();
            ArtMapCache.INSTANCE.setNotice(
                    "Palette: " + PaletteFilterHelper.modeDisplayName(cfg.materialFilterMode)
                            + " (" + enabled + "/" + this.allEntries.size() + ")",
                    0xFF66FF88
            );
        }
        if (this.parent instanceof FolderPreviewScreen fp) {
            fp.onExternalSettingsChanged();
            Minecraft.getInstance().gui.setScreen(this.parent);
        } else {
            Minecraft.getInstance().gui.setScreen(new DrawScreen());
        }
    }

    @Override
    protected void extractPanel(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta) {
        this.hoveredEntry = null;
        context.fill(0, 0, PANEL_W, PANEL_H, 0x70101012);
        context.outline(0, 0, PANEL_W, PANEL_H, 0x55FFFFFF);
        context.fill(0, 0, PANEL_W, 20, 0x66000000);
        context.centeredText(this.font, this.title, PANEL_W / 2, 6, 0xFFFFFFFF);

        int enabledCount = this.countEnabledEntries();
        boolean emptyWarn = enabledCount == 0;
        String counter = (emptyWarn ? "§c0/" : "§a" + enabledCount + "/") + this.allEntries.size() + " enabled";
        if (emptyWarn) {
            counter += " §e(fallback: All)";
        }
        context.text(this.font, this.trimToWidth(counter, PANEL_W - 284), 276, 48, 0xFFDDDDDD);

        context.fill(GRID_X, GRID_Y, GRID_X + GRID_W, GRID_Y + GRID_H, 0x52000000);
        context.outline(GRID_X, GRID_Y, GRID_W, GRID_H, 0x38FFFFFF);

        int total = this.filteredEntries.size();
        int totalRows = (total + COLS - 1) / COLS;
        int maxScroll = Math.max(0, totalRows - VISIBLE_ROWS);
        this.scrollRow = Math.max(0, Math.min(maxScroll, this.scrollRow));

        if (total == 0) {
            context.centeredText(this.font, "No matching palette items", GRID_X + GRID_W / 2, GRID_Y + GRID_H / 2 - 4, 0xFFAAAAAA);
        } else {
            int startIdx = this.scrollRow * COLS;
            int endIdx = Math.min(total, startIdx + COLS * VISIBLE_ROWS);
            for (int idx = startIdx; idx < endIdx; idx++) {
                int local = idx - startIdx;
                int col = local % COLS;
                int row = local / COLS;
                int cellX = GRID_X + 2 + col * (CELL_W + GAP_X);
                int cellY = GRID_Y + 2 + row * (CELL_H + GAP_Y);

                ArtMapPalette.PaletteEntry entry = this.filteredEntries.get(idx);
                boolean enabled = PaletteFilterHelper.isMaterialEnabled(entry.itemId, this.mode, this.disabledIds, this.allowedIds);
                boolean hover = mouseX >= cellX && mouseX < cellX + CELL_W && mouseY >= cellY && mouseY < cellY + CELL_H;

                int bg = enabled ? (hover ? 0x5529B85B : 0x3A1E6B38) : (hover ? 0x55882222 : 0x3A441414);
                context.fill(cellX, cellY, cellX + CELL_W, cellY + CELL_H, bg);
                context.outline(cellX, cellY, CELL_W, CELL_H, enabled ? (hover ? 0xFF88FFAA : 0x6644CC66) : (hover ? 0xFFFF7777 : 0x55CC4444));

                // 4px RGB swatch strip
                int swatchColor = 0xFF000000 | ((entry.r & 0xFF) << 16) | ((entry.g & 0xFF) << 8) | (entry.b & 0xFF);
                context.fill(cellX + 1, cellY + 1, cellX + 5, cellY + CELL_H - 1, swatchColor);

                // Item icon
                if (entry.itemId != null && !entry.itemId.isEmpty()) {
                    Item item = BuiltInRegistries.ITEM.getValue(Identifier.parse(entry.itemId));
                    if (item != Items.AIR) {
                        context.item(new ItemStack(item), cellX + 7, cellY + 2);
                    }
                }

                // Right-aligned 11x11 check / x badge
                int cbX = cellX + CELL_W - 14;
                int cbY = cellY + 4;
                context.fill(cbX, cbY, cbX + 11, cbY + 11, enabled ? 0xCC1E6B38 : 0xCC661A1A);
                context.outline(cbX, cbY, 11, 11, enabled ? 0xFF55FF88 : 0xFFFF6666);
                context.text(this.font, enabled ? "§a✓" : "§c×", cbX + 2, cbY + 1, enabled ? 0xFF66FF88 : 0xFFFF7777);

                int textX = cellX + 25;
                int maxW = (cbX - 2) - textX;
                String name = entry.displayName != null ? entry.displayName : entry.itemId;
                context.text(this.font, this.trimToWidth(name, maxW), textX, cellY + 6, enabled ? 0xFFF0FFF4 : 0xFF999999);

                if (hover) {
                    this.hoveredEntry = entry;
                }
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
    protected void extractScreenOverlays(GuiGraphicsExtractor context, int screenMouseX, int screenMouseY) {
        if (this.hoveredEntry == null) {
            return;
        }
        boolean enabled = PaletteFilterHelper.isMaterialEnabled(this.hoveredEntry.itemId, this.mode, this.disabledIds, this.allowedIds);
        int have = ArtMapCache.countInPlayerInventory(this.hoveredEntry.itemId);
        String hex = String.format("#%02X%02X%02X", this.hoveredEntry.r & 0xFF, this.hoveredEntry.g & 0xFF, this.hoveredEntry.b & 0xFF);
        List<Component> tip = List.of(
                Component.literal("§f" + (this.hoveredEntry.displayName != null ? this.hoveredEntry.displayName : this.hoveredEntry.itemId)),
                Component.literal("§8" + this.hoveredEntry.itemId),
                Component.literal("§7Base RGB: §f" + hex),
                Component.literal("§7In Inventory: " + (have > 0 ? "§a" + have : "§70")),
                Component.literal(enabled ? "§aEnabled §8(click to disable)" : "§cDisabled §8(click to enable)")
        );
        context.setComponentTooltipForNextFrame(this.font, tip, screenMouseX, screenMouseY);
    }

    @Override
    protected boolean onPanelMouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            double mouseX = event.x();
            double mouseY = event.y();
            if (mouseX >= GRID_X && mouseX <= GRID_X + GRID_W && mouseY >= GRID_Y && mouseY <= GRID_Y + GRID_H) {
                int total = this.filteredEntries.size();
                int startIdx = this.scrollRow * COLS;
                int endIdx = Math.min(total, startIdx + COLS * VISIBLE_ROWS);
                for (int idx = startIdx; idx < endIdx; idx++) {
                    int local = idx - startIdx;
                    int col = local % COLS;
                    int row = local / COLS;
                    int cellX = GRID_X + 2 + col * (CELL_W + GAP_X);
                    int cellY = GRID_Y + 2 + row * (CELL_H + GAP_Y);
                    if (mouseX >= cellX && mouseX < cellX + CELL_W && mouseY >= cellY && mouseY < cellY + CELL_H) {
                        this.toggleEntry(this.filteredEntries.get(idx));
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
            int totalRows = (this.filteredEntries.size() + COLS - 1) / COLS;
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
