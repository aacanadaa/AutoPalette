package com.example.autopalette.client.gui;

import com.example.autopalette.client.config.AutoPaletteConfig;
import com.example.autopalette.client.state.ArtMapCache;
import com.example.autopalette.client.util.ImageFileHelper;
import com.example.autopalette.client.util.ImageSplitter;
import com.mojang.blaze3d.platform.NativeImage;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

public class ImageSplitterScreen extends ScaledPanelScreen {
    private static final int PANEL_W = 440;
    private static final int PANEL_H = 248;
    private static final int[] TILE_SIZE_OPTIONS = {0, 128, 64, 32}; // 0 = Full Original
    private static final Identifier PREVIEW_TEX_ID = Identifier.fromNamespaceAndPath("autopalette", "splitter_preview");

    private final DrawScreen parent;

    private Path sourcePath = null;
    private BufferedImage sourceImage = null;
    private int cols;
    private int rows;
    private ImageSplitter.FitMode fitMode;
    private int tileSizeIndex = 0;

    private DynamicTexture previewTexture = null;
    private int previewDrawW = 0;
    private int previewDrawH = 0;
    private int previewTexW = 0;
    private int previewTexH = 0;
    private boolean hasPreview = false;

    private EditBox colsBox;
    private EditBox rowsBox;
    private boolean syncingGridBoxes = false;
    private volatile boolean splitting = false;
    private EditBox folderBox;
    private Button fitButton;
    private Button tileSizeButton;
    private Button splitButton;
    private volatile String statusMessage = "Pick an image to split into crisp PNG tiles.";
    private volatile int statusColor = 0xFFBBBBBB;

    public ImageSplitterScreen(DrawScreen parent) {
        super(Component.literal("Image Splitter"), PANEL_W, PANEL_H);
        this.parent = parent;
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        this.cols = Math.max(1, Math.min(ImageSplitter.MAX_GRID_DIM, cfg.splitterCols));
        this.rows = Math.max(1, Math.min(ImageSplitter.MAX_GRID_DIM, cfg.splitterRows));
        this.fitMode = ImageSplitter.FitMode.byId(cfg.splitterFitMode);
        this.tileSizeIndex = 0;
        for (int i = 0; i < TILE_SIZE_OPTIONS.length; i++) {
            if (TILE_SIZE_OPTIONS[i] == cfg.splitterTileSize) {
                this.tileSizeIndex = i;
                break;
            }
        }
    }

    @Override
    protected void initPanel() {
        String prevFolder = this.folderBox != null ? this.folderBox.getValue() : "";

        this.addRenderableWidget(Button.builder(Component.literal("Choose Image..."), b -> {
            this.statusMessage = "Opening file picker...";
            this.statusColor = 0xFFFFDD66;
            ImageFileHelper.chooseImageAsync(
                    "Choose Image to Split for Multi-ArtMap",
                    path -> {
                        if (path != null) {
                            this.loadSource(path);
                        } else {
                            this.statusMessage = "Selection cancelled.";
                            this.statusColor = 0xFFAAAAAA;
                        }
                    },
                    err -> {
                        this.statusMessage = err;
                        this.statusColor = 0xFFFF6666;
                    }
            );
        }).bounds(10, 26, 122, 18).build());

        this.addRenderableWidget(Button.builder(Component.literal("Paste Path"), b -> {
            String clip = Minecraft.getInstance().keyboardHandler.getClipboard();
            if (clip != null && !clip.isBlank()) {
                String cleaned = clip.trim().replaceAll("^\"|\"$", "");
                this.loadSource(Path.of(cleaned));
            } else {
                this.statusMessage = "Clipboard is empty.";
                this.statusColor = 0xFFFFAA55;
            }
        }).bounds(136, 26, 70, 18).build());

        // Columns & rows controls (1..MAX_GRID_DIM, direct numeric entry + Shift-click ±5 + scroll)
        this.addRenderableWidget(Button.builder(Component.literal("-"), b ->
                this.adjustGrid(-(Minecraft.getInstance().hasShiftDown() ? 5 : 1), 0))
                .bounds(36, 62, 16, 18).build());

        this.colsBox = new EditBox(this.font, 53, 62, 28, 18, Component.literal("Columns"));
        this.colsBox.setMaxLength(3);
        this.colsBox.setValue(String.valueOf(this.cols));
        this.colsBox.setResponder(val -> {
            if (this.syncingGridBoxes || val == null || !val.matches("\\d+")) {
                return;
            }
            int parsed = Math.max(1, Math.min(ImageSplitter.MAX_GRID_DIM, Integer.parseInt(val)));
            if (parsed != this.cols) {
                this.cols = parsed;
                this.onGridChanged(false);
            }
        });
        this.addRenderableWidget(this.colsBox);

        this.addRenderableWidget(Button.builder(Component.literal("+"), b ->
                this.adjustGrid(Minecraft.getInstance().hasShiftDown() ? 5 : 1, 0))
                .bounds(82, 62, 16, 18).build());

        this.addRenderableWidget(Button.builder(Component.literal("-"), b ->
                this.adjustGrid(0, -(Minecraft.getInstance().hasShiftDown() ? 5 : 1)))
                .bounds(134, 62, 16, 18).build());

        this.rowsBox = new EditBox(this.font, 151, 62, 28, 18, Component.literal("Rows"));
        this.rowsBox.setMaxLength(3);
        this.rowsBox.setValue(String.valueOf(this.rows));
        this.rowsBox.setResponder(val -> {
            if (this.syncingGridBoxes || val == null || !val.matches("\\d+")) {
                return;
            }
            int parsed = Math.max(1, Math.min(ImageSplitter.MAX_GRID_DIM, Integer.parseInt(val)));
            if (parsed != this.rows) {
                this.rows = parsed;
                this.onGridChanged(false);
            }
        });
        this.addRenderableWidget(this.rowsBox);

        this.addRenderableWidget(Button.builder(Component.literal("+"), b ->
                this.adjustGrid(0, Minecraft.getInstance().hasShiftDown() ? 5 : 1))
                .bounds(180, 62, 16, 18).build());

        // Preset buttons
        int[][] presets = {{2, 2}, {3, 3}, {4, 3}, {8, 8}, {16, 9}};
        int presetX = 10;
        for (int[] p : presets) {
            int pc = p[0];
            int pr = p[1];
            this.addRenderableWidget(Button.builder(Component.literal(pc + "x" + pr), b -> {
                this.cols = pc;
                this.rows = pr;
                this.onGridChanged(true);
            }).bounds(presetX, 85, 37, 17).build());
            presetX += 40;
        }

        this.fitButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            this.fitMode = this.fitMode.next();
            this.persistSettings();
            this.updateLabels();
            this.rebuildPreview();
        }).bounds(10, 108, 196, 18).build());

        this.tileSizeButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            this.tileSizeIndex = (this.tileSizeIndex + 1) % TILE_SIZE_OPTIONS.length;
            this.persistSettings();
            this.updateLabels();
            this.rebuildPreview();
        }).bounds(10, 141, 196, 18).build());

        this.folderBox = new EditBox(this.font, 10, 175, 196, 18, Component.literal("Output Subfolder"));
        this.folderBox.setMaxLength(48);
        this.folderBox.setHint(Component.literal("my_mural_2x2"));
        if (!prevFolder.isBlank()) {
            this.folderBox.setValue(prevFolder);
        } else if (this.sourcePath != null) {
            this.suggestFolderName();
        }
        this.addRenderableWidget(this.folderBox);

        // Bottom actions
        this.splitButton = this.addRenderableWidget(Button.builder(Component.literal("Split & Save to Folder"), b -> this.performSplit())
                .bounds(10, 220, 150, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("Open Images Dir"), b ->
                ImageFileHelper.openFolderInOs(AutoPaletteConfig.getImagesDir()))
                .bounds(230, 220, 120, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("Back"), b -> this.onClose())
                .bounds(358, 220, 72, 20).build());

        this.updateLabels();
        if (this.sourceImage != null) {
            this.rebuildPreview();
        }
    }

    private void adjustGrid(int dCols, int dRows) {
        int nextCols = Math.max(1, Math.min(ImageSplitter.MAX_GRID_DIM, this.cols + dCols));
        int nextRows = Math.max(1, Math.min(ImageSplitter.MAX_GRID_DIM, this.rows + dRows));
        if (nextCols == this.cols && nextRows == this.rows) {
            return;
        }
        this.cols = nextCols;
        this.rows = nextRows;
        this.onGridChanged(true);
    }

    private void syncGridBoxes() {
        this.syncingGridBoxes = true;
        try {
            if (this.colsBox != null) {
                this.colsBox.setValue(String.valueOf(this.cols));
            }
            if (this.rowsBox != null) {
                this.rowsBox.setValue(String.valueOf(this.rows));
            }
        } finally {
            this.syncingGridBoxes = false;
        }
    }

    private void loadSource(Path path) {
        try {
            if (!Files.isRegularFile(path)) {
                this.statusMessage = "File not found: " + path.getFileName();
                this.statusColor = 0xFFFF6666;
                return;
            }
            BufferedImage img = ImageIO.read(path.toFile());
            if (img == null) {
                this.statusMessage = "Unsupported image format.";
                this.statusColor = 0xFFFF6666;
                return;
            }
            this.sourcePath = path;
            this.sourceImage = img;
            this.suggestFolderName();
            this.rebuildPreview();
            this.statusMessage = "Loaded " + path.getFileName() + " (" + img.getWidth() + "x" + img.getHeight() + ")";
            this.statusColor = 0xFF66FF88;
            this.updateLabels();
        } catch (Exception e) {
            this.statusMessage = "Error: " + e.getMessage();
            this.statusColor = 0xFFFF6666;
        }
    }

    private void suggestFolderName() {
        if (this.sourcePath == null || this.folderBox == null) return;
        String name = this.sourcePath.getFileName().toString();
        int dot = name.lastIndexOf('.');
        if (dot > 0) name = name.substring(0, dot);
        this.folderBox.setValue(ImageSplitter.sanitizeFolderName(name, "mural") + "_" + this.cols + "x" + this.rows);
    }

    private void onGridChanged(boolean syncBoxes) {
        if (syncBoxes) {
            this.syncGridBoxes();
        }
        this.persistSettings();
        if (this.sourcePath != null) {
            this.suggestFolderName();
        }
        this.updateLabels();
        this.rebuildPreview();
    }

    private void persistSettings() {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        cfg.splitterCols = this.cols;
        cfg.splitterRows = this.rows;
        cfg.splitterFitMode = this.fitMode.name();
        cfg.splitterTileSize = TILE_SIZE_OPTIONS[this.tileSizeIndex];
        cfg.save();
    }

    private void updateLabels() {
        if (this.fitButton != null) {
            this.fitButton.setMessage(Component.literal("Fit Mode: " + this.fitMode.label));
        }
        if (this.tileSizeButton != null) {
            int ts = TILE_SIZE_OPTIONS[this.tileSizeIndex];
            String label;
            if (ts == 0) {
                if (this.sourceImage != null) {
                    int actual = ImageSplitter.computeOutputTileSize(this.sourceImage, this.cols, this.rows, 0, this.fitMode);
                    label = "Full (" + actual + "x" + actual + ")";
                } else {
                    label = "Full Original";
                }
            } else {
                label = ts + " x " + ts;
            }
            this.tileSizeButton.setMessage(Component.literal("Output Tile: " + label));
        }
        if (this.splitButton != null) {
            this.splitButton.active = this.sourceImage != null && !this.splitting;
        }
    }

    private void rebuildPreview() {
        if (this.sourceImage == null) {
            this.hasPreview = false;
            return;
        }
        int maxW = 200;
        int maxH = 156;
        double tilePx = Math.min((double) maxW / this.cols, (double) maxH / this.rows);
        int exactDrawW = Math.max(1, Math.min(maxW, (int) Math.round(this.cols * tilePx)));
        int exactDrawH = Math.max(1, Math.min(maxH, (int) Math.round(this.rows * tilePx)));

        // Render preview texture at real physical screen resolution (high-DPI)
        // so MC's nearest-neighbor GUI blit never blows up pixels into chunky blocks.
        Minecraft mc = Minecraft.getInstance();
        double guiScale = Math.max(1.0, mc.getWindow().getGuiScale() * this.getPanelScale());
        int texW = Math.max(1, (int) Math.round(exactDrawW * guiScale));
        int texH = Math.max(1, (int) Math.round(exactDrawH * guiScale));
        int maxTexDim = 1024;
        if (texW > maxTexDim || texH > maxTexDim) {
            double clamp = Math.min((double) maxTexDim / texW, (double) maxTexDim / texH);
            texW = Math.max(1, (int) Math.round(texW * clamp));
            texH = Math.max(1, (int) Math.round(texH * clamp));
        }

        BufferedImage composed = ImageSplitter.composeToExactSize(this.sourceImage, texW, texH, this.fitMode);
        NativeImage ni = new NativeImage(texW, texH, false);
        for (int y = 0; y < texH; y++) {
            for (int x = 0; x < texW; x++) {
                int rgb = composed.getRGB(x, y);
                int r = (rgb >> 16) & 0xFF;
                int g = (rgb >> 8) & 0xFF;
                int b = rgb & 0xFF;
                ni.setPixelABGR(x, y, 0xFF000000 | (b << 16) | (g << 8) | r);
            }
        }
        if (this.previewTexture != null) {
            mc.getTextureManager().release(PREVIEW_TEX_ID);
        }
        this.previewTexture = new DynamicTexture(() -> "autopalette_splitter_preview", ni);
        mc.getTextureManager().register(PREVIEW_TEX_ID, this.previewTexture);
        this.previewDrawW = exactDrawW;
        this.previewDrawH = exactDrawH;
        this.previewTexW = texW;
        this.previewTexH = texH;
        this.hasPreview = true;
    }

    private void performSplit() {
        if (this.splitting) {
            return;
        }
        if (this.sourceImage == null) {
            this.statusMessage = "Please choose an image first!";
            this.statusColor = 0xFFFF6666;
            return;
        }
        final BufferedImage srcCopy = this.sourceImage;
        final int runCols = this.cols;
        final int runRows = this.rows;
        final int totalTiles = runCols * runRows;
        final ImageSplitter.FitMode runFit = this.fitMode;
        final int runTileSize = TILE_SIZE_OPTIONS[this.tileSizeIndex];
        final String rawDesired = this.folderBox != null ? this.folderBox.getValue().trim() : "";
        final String desired = rawDesired.isEmpty() ? ("split_" + runCols + "x" + runRows) : rawDesired;
        final Path imagesDir = AutoPaletteConfig.getImagesDir();

        this.splitting = true;
        if (this.splitButton != null) {
            this.splitButton.active = false;
        }
        this.statusMessage = "Splitting " + totalTiles + " tiles...";
        this.statusColor = 0xFFFFDD66;

        Thread worker = new Thread(() -> {
            try {
                ImageSplitter.SplitResult result = ImageSplitter.splitAndSave(
                        srcCopy,
                        imagesDir,
                        desired,
                        runCols,
                        runRows,
                        runFit,
                        runTileSize,
                        (done, total) -> {
                            if (done == total || done % 10 == 0) {
                                this.statusMessage = "Splitting... " + done + "/" + total + " tiles";
                            }
                        }
                );
                String relFolder = ImageFileHelper.toRelativeString(imagesDir, result.outputFolder());
                Minecraft mc = Minecraft.getInstance();
                mc.execute(() -> {
                    this.splitting = false;
                    AutoPaletteConfig cfg = AutoPaletteConfig.get();
                    cfg.currentSubfolder = relFolder;
                    cfg.save();
                    ArtMapCache.INSTANCE.setFileScrollOffset(0);
                    ArtMapCache.INSTANCE.setNotice("Split " + result.tiles().size() + " tiles -> images/" + relFolder, 0xFF66FF88);
                    if (mc.player != null) {
                        mc.player.sendSystemMessage(Component.literal(
                                "§aSplit into " + result.tiles().size() + " tiles in config/autopalette/images/" + relFolder + "/"
                        ));
                    }
                    if (this.parent != null) {
                        this.parent.navigateToSubfolder(relFolder);
                    }
                    if (mc.gui.screen() == this) {
                        this.onClose();
                    }
                });
            } catch (Exception e) {
                Minecraft mc = Minecraft.getInstance();
                mc.execute(() -> {
                    this.splitting = false;
                    this.statusMessage = "Split failed: " + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
                    this.statusColor = 0xFFFF6666;
                    this.updateLabels();
                });
            }
        }, "AutoPalette-Splitter");
        worker.setDaemon(true);
        worker.start();
    }

    @Override
    protected void extractPanel(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta) {
        context.fill(0, 0, PANEL_W, PANEL_H, 0x70101012);
        context.outline(0, 0, PANEL_W, PANEL_H, 0x55FFFFFF);
        context.fill(0, 0, PANEL_W, 20, 0x66000000);
        context.centeredText(this.font, this.title, PANEL_W / 2, 6, 0xFFFFFFFF);

        String srcLine = this.sourcePath != null
                ? this.sourcePath.getFileName().toString() + " (" + this.sourceImage.getWidth() + "x" + this.sourceImage.getHeight() + ")"
                : "No source selected (original stays put)";
        context.text(this.font, this.trimToWidth(srcLine, 196), 10, 48, this.sourcePath != null ? 0xFF88FFAA : 0xFFCCCCCC);

        context.text(this.font, "Cols:", 10, 67, 0xFFDDDDDD);
        context.text(this.font, "Rows:", 104, 67, 0xFFDDDDDD);

        context.text(this.font, this.trimToWidth(this.fitMode.description, 196), 10, 129, 0xFFBBBBBB);
        context.text(this.font, "Subfolder in images/:", 10, 164, 0xFFCCCCCC);
        context.text(this.font, this.trimToWidth(this.statusMessage, 196), 10, 200, this.statusColor);

        int boxX = 218;
        int boxY = 26;
        int boxW = 212;
        int boxH = 166;
        context.fill(boxX, boxY, boxX + boxW, boxY + boxH, 0x52000000);
        context.outline(boxX, boxY, boxW, boxH, 0x38FFFFFF);

        if (this.hasPreview && this.previewDrawW > 0 && this.previewDrawH > 0 && this.previewTexW > 0 && this.previewTexH > 0) {
            int ox = boxX + (boxW - this.previewDrawW) / 2;
            int oy = boxY + (boxH - this.previewDrawH) / 2;
            context.blit(
                    RenderPipelines.GUI_TEXTURED,
                    PREVIEW_TEX_ID,
                    ox, oy,
                    0.0f, 0.0f,
                    this.previewDrawW, this.previewDrawH,
                    this.previewTexW, this.previewTexH,
                    this.previewTexW, this.previewTexH
            );
            double cellW = (double) this.previewDrawW / this.cols;
            double cellH = (double) this.previewDrawH / this.rows;
            int stepC = cellW >= 4.0 ? 1 : (cellW >= 1.5 ? 5 : 10);
            int stepR = cellH >= 4.0 ? 1 : (cellH >= 1.5 ? 5 : 10);
            int lineColorC = (stepC == 1 && cellW >= 8.0) ? 0xCC00FFFF : 0x7700FFFF;
            int lineColorR = (stepR == 1 && cellH >= 8.0) ? 0xCC00FFFF : 0x7700FFFF;
            for (int c = stepC; c < this.cols; c += stepC) {
                int lx = ox + (int) Math.round(c * cellW);
                context.fill(lx, oy, lx + 1, oy + this.previewDrawH, lineColorC);
            }
            for (int r = stepR; r < this.rows; r += stepR) {
                int ly = oy + (int) Math.round(r * cellH);
                context.fill(ox, ly, ox + this.previewDrawW, ly + 1, lineColorR);
            }
            context.outline(ox - 1, oy - 1, this.previewDrawW + 2, this.previewDrawH + 2, 0xFF00FFFF);
            if (cellW >= 26 && cellH >= 14) {
                for (int r = 0; r < this.rows; r++) {
                    for (int c = 0; c < this.cols; c++) {
                        int cx = ox + (int) Math.round((c + 0.5) * cellW);
                        int cy = oy + (int) Math.round((r + 0.5) * cellH) - 4;
                        context.centeredText(this.font, (r + 1) + "," + (c + 1), cx, cy, 0xDDFFFFFF);
                    }
                }
            }
        } else {
            context.centeredText(this.font, "Grid Preview", boxX + boxW / 2, boxY + boxH / 2 - 4, 0xFF667080);
        }

        String folderPreview = this.folderBox != null && !this.folderBox.getValue().isBlank()
                ? ImageSplitter.sanitizeFolderName(this.folderBox.getValue(), "split_" + this.cols + "x" + this.rows)
                : "split_" + this.cols + "x" + this.rows;
        context.centeredText(
                this.font,
                this.trimToWidth("-> images/" + folderPreview + "/ (" + (this.cols * this.rows) + " tiles)", boxW),
                boxX + boxW / 2,
                boxY + boxH + 7,
                0xFF88CCFF
        );

        this.extractWidgets(context, mouseX, mouseY, delta);
    }

    @Override
    protected void extractScreenOverlays(GuiGraphicsExtractor context, int screenMouseX, int screenMouseY) {
        int lx = this.toLocalMouseX(screenMouseX);
        int ly = this.toLocalMouseY(screenMouseY);
        if (lx >= 10 && lx <= 200 && ly >= 62 && ly <= 80) {
            context.setComponentTooltipForNextFrame(this.font, List.of(
                    Component.literal("§bGrid Size: §f1–" + ImageSplitter.MAX_GRID_DIM + " per axis"),
                    Component.literal("§7Type directly, scroll wheel, or Shift-click ±5."),
                    Component.literal("§8Total tiles: §f" + (this.cols * this.rows))
            ), screenMouseX, screenMouseY);
        }
    }

    @Override
    protected boolean onPanelMouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (mouseY >= 62 && mouseY <= 80) {
            int step = Minecraft.getInstance().hasShiftDown() ? 5 : 1;
            int delta = verticalAmount > 0 ? step : -step;
            if (mouseX >= 36 && mouseX <= 98) {
                this.adjustGrid(delta, 0);
                return true;
            }
            if (mouseX >= 134 && mouseX <= 196) {
                this.adjustGrid(0, delta);
                return true;
            }
        }
        return this.superMouseScrolledLocal(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    @Override
    public void onClose() {
        if (this.previewTexture != null) {
            Minecraft.getInstance().getTextureManager().release(PREVIEW_TEX_ID);
            this.previewTexture = null;
            this.hasPreview = false;
        }
        Minecraft.getInstance().gui.setScreen(this.parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
