package com.example.autopalette.client.gui;

import com.example.autopalette.client.automation.EtaPredictor;
import com.example.autopalette.client.config.AutoPaletteConfig;
import com.example.autopalette.client.palette.ArtMapPalette;
import com.example.autopalette.client.palette.DitherEngine;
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
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * Large interactive modal that stitches all image tiles in a folder into one mosaic
 * preview using {@link FolderMosaicHelper} (auto-detecting rows/columns from
 * {@code r<row>_c<col>} filenames and {@code layout.txt}, with manual override).
 */
public class FolderPreviewScreen extends ScaledPanelScreen {
    private static final int PANEL_W = 468;
    private static final int PANEL_H = 256;

    private static final int VP_X = 8;
    private static final int VP_Y = 42;
    private static final int VP_W = 452;
    private static final int VP_H = 192;

    private static final int MAX_TEX_DIM = 2048;
    private static final int CHECK_DARK_ABGR = 0xFF1A1D22;
    private static final int CHECK_LIGHT_ABGR = 0xFF23272F;
    private static final Identifier MOSAIC_TEX_ID = Identifier.fromNamespaceAndPath("autopalette", "folder_mosaic_preview");

    private final DrawScreen parent;
    private final Path folder;
    private final List<Path> sortedImages;

    private FolderMosaicHelper.GridLayout layout;
    private boolean manualGrid = false;
    private boolean showMapped;
    private boolean showGrid = true;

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

    private int hoveredRow = -1;
    private int hoveredCol = -1;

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

    @Override
    protected void initPanel() {
        int y = 22;
        int h = 17;

        this.viewModeBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            this.showMapped = !this.showMapped;
            this.updateLabels();
            this.startAsyncRender();
        }).bounds(8, y, 88, h).build());

        this.gridBtn = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            this.showGrid = !this.showGrid;
            this.updateLabels();
        }).bounds(99, y, 54, h).build());

        this.colsMinusBtn = this.addRenderableWidget(Button.builder(Component.literal("-"), b ->
                this.adjustManualGrid(-(Minecraft.getInstance().hasShiftDown() ? 5 : 1), 0))
                .bounds(156, y, 14, h).build());

        this.colsPlusBtn = this.addRenderableWidget(Button.builder(Component.literal("+"), b ->
                this.adjustManualGrid(Minecraft.getInstance().hasShiftDown() ? 5 : 1, 0))
                .bounds(190, y, 14, h).build());

        this.rowsMinusBtn = this.addRenderableWidget(Button.builder(Component.literal("-"), b ->
                this.adjustManualGrid(0, -(Minecraft.getInstance().hasShiftDown() ? 5 : 1)))
                .bounds(214, y, 14, h).build());

        this.rowsPlusBtn = this.addRenderableWidget(Button.builder(Component.literal("+"), b ->
                this.adjustManualGrid(0, Minecraft.getInstance().hasShiftDown() ? 5 : 1))
                .bounds(248, y, 14, h).build());

        this.autoGridBtn = this.addRenderableWidget(Button.builder(Component.literal("Auto"), b -> {
            AutoPaletteConfig cfg = AutoPaletteConfig.get();
            this.manualGrid = false;
            this.layout = FolderMosaicHelper.detectLayout(this.folder, this.sortedImages, cfg.splitterCols, cfg.splitterRows);
            this.resetView();
            this.updateLabels();
            this.startAsyncRender();
        }).bounds(265, y, 38, h).build());

        this.zoomOutBtn = this.addRenderableWidget(Button.builder(Component.literal("-"), b ->
                this.zoomBy(1.0 / 1.25, VP_X + VP_W * 0.5, VP_Y + VP_H * 0.5))
                .bounds(307, y, 16, h).build());

        this.zoomInBtn = this.addRenderableWidget(Button.builder(Component.literal("+"), b ->
                this.zoomBy(1.25, VP_X + VP_W * 0.5, VP_Y + VP_H * 0.5))
                .bounds(357, y, 16, h).build());

        this.resetViewBtn = this.addRenderableWidget(Button.builder(Component.literal("Reset"), b -> this.resetView())
                .bounds(376, y, 40, h).build());

        this.addRenderableWidget(Button.builder(Component.literal("Back"), b -> this.onClose())
                .bounds(420, y, 40, h).build());

        this.updateLabels();
        if (!this.hasTexture && !this.rendering) {
            this.startAsyncRender();
        }
    }

    private void adjustManualGrid(int dCols, int dRows) {
        int nextCols = Math.max(1, Math.min(ImageSplitter.MAX_GRID_DIM, this.layout.cols() + dCols));
        int nextRows = Math.max(1, Math.min(ImageSplitter.MAX_GRID_DIM, this.layout.rows() + dRows));
        if (nextCols == this.layout.cols() && nextRows == this.layout.rows() && this.manualGrid) {
            return;
        }
        this.manualGrid = true;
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
        if (this.viewModeBtn != null) {
            this.viewModeBtn.setMessage(Component.literal(this.showMapped ? "Mode: §bMapped" : "Mode: §eOriginal"));
        }
        if (this.gridBtn != null) {
            this.gridBtn.setMessage(Component.literal("Grid: " + (this.showGrid ? "§aON" : "§7OFF")));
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
    }

    private void startAsyncRender() {
        // Warm up palette on the client thread before spinning worker threads
        ArtMapPalette.getInstance();

        final AutoPaletteConfig cfg = AutoPaletteConfig.get();
        final ArtMapCache.QuantizeSettings settings = ArtMapCache.snapshotSettings(cfg);
        final boolean mapped = this.showMapped;
        final FolderMosaicHelper.GridLayout snapLayout = this.layout;
        final String speedMode = cfg.speedMode;
        final int delayTicks = cfg.drawDelayTicks;
        final int turboClicksPerTick = cfg.turboClicksPerTick;
        final boolean turboFlowLines = cfg.turboFlowLines;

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
                    this.flushBuffer(abgr, outW, outH, myGen);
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

                Runnable processAll = () -> {
                    for (TileJob job : jobs) {
                        if (this.renderGen.get() != myGen || this.closed) {
                            return;
                        }
                        this.renderSingleTile(job, abgr, outW, cellPx, mapped, settings, dyeIds, shadeSum, shadeCount);
                        int countNow = done.incrementAndGet();
                        this.renderedTiles = countNow;
                        this.uniqueDyeCount = dyeIds.size();
                        long now = System.currentTimeMillis();
                        if (countNow == jobs.size() || now - lastFlushMs.get() >= 250L) {
                            synchronized (flushLock) {
                                if (countNow == jobs.size() || System.currentTimeMillis() - lastFlushMs.get() >= 250L) {
                                    lastFlushMs.set(System.currentTimeMillis());
                                    this.flushBuffer(abgr, outW, outH, myGen);
                                }
                            }
                        }
                    }
                };

                if (jobs.size() <= 4) {
                    processAll.run();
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
                                        this.flushBuffer(abgr, outW, outH, myGen);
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
                    this.flushBuffer(abgr, outW, outH, myGen);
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

    private void flushBuffer(int[] abgr, int outW, int outH, int myGen) {
        if (this.renderGen.get() != myGen || this.closed) {
            return;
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
        });
    }

    private double[] computeDrawRect() {
        int innerW = VP_W - 4;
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

        double drawX = VP_X + VP_W * 0.5 - drawW * 0.5 + this.panX;
        double drawY = VP_Y + VP_H * 0.5 - drawH * 0.5 + this.panY;
        return new double[]{drawX, drawY, drawW, drawH};
    }

    private void zoomBy(double factor, double anchorX, double anchorY) {
        double oldZoom = this.zoom;
        double nextZoom = Math.max(1.0, Math.min(8.0, oldZoom * factor));
        if (Math.abs(nextZoom - oldZoom) < 1e-4) {
            return;
        }
        double cx = VP_X + VP_W * 0.5;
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

        context.fill(0, 0, PANEL_W, PANEL_H, 0x70101012);
        context.outline(0, 0, PANEL_W, PANEL_H, 0x55FFFFFF);
        context.fill(0, 0, PANEL_W, 20, 0x66000000);

        String folderName = (this.folder != null && this.folder.getFileName() != null)
                ? this.folder.getFileName().toString()
                : "images";
        String titleStr = "Folder Preview — " + folderName + " (" + this.layout.cols() + "x" + this.layout.rows() + ")";
        context.centeredText(this.font, this.trimToWidth(titleStr, PANEL_W - 20), PANEL_W / 2, 6, 0xFFFFFFFF);

        // Toolbar inline readouts (cols, x, rows, zoom)
        context.fill(171, 22, 189, 39, 0x52000000);
        context.outline(171, 22, 18, 17, 0x38FFFFFF);
        context.centeredText(this.font, String.valueOf(this.layout.cols()), 180, 27, this.manualGrid ? 0xFFFFDD66 : 0xFF88FFAA);

        context.centeredText(this.font, "×", 209, 27, 0xFFBBBBBB);

        context.fill(229, 22, 247, 39, 0x52000000);
        context.outline(229, 22, 18, 17, 0x38FFFFFF);
        context.centeredText(this.font, String.valueOf(this.layout.rows()), 238, 27, this.manualGrid ? 0xFFFFDD66 : 0xFF88FFAA);

        context.fill(324, 22, 356, 39, 0x52000000);
        context.outline(324, 22, 32, 17, 0x38FFFFFF);
        String zoomLabel = (Math.abs(this.zoom - Math.rint(this.zoom)) < 0.05)
                ? ((int) Math.rint(this.zoom)) + ".0x"
                : String.format("%.1fx", this.zoom);
        context.centeredText(this.font, zoomLabel, 340, 27, 0xFFDDDDDD);

        // Main mosaic viewport
        context.fill(VP_X, VP_Y, VP_X + VP_W, VP_Y + VP_H, 0x62000000);
        context.outline(VP_X, VP_Y, VP_W, VP_H, 0x38FFFFFF);

        int ix0 = VP_X + 1;
        int iy0 = VP_Y + 1;
        int ix1 = VP_X + VP_W - 1;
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

        if (this.hasTexture && this.texW > 0 && this.texH > 0 && cx1 > cx0 && cy1 > cy0) {
            float u0 = (float) Math.max(0.0, Math.min(this.texW, ((cx0 - drawX) / drawW) * this.texW));
            float v0 = (float) Math.max(0.0, Math.min(this.texH, ((cy0 - drawY) / drawH) * this.texH));
            float u1 = (float) Math.max(u0, Math.min(this.texW, ((cx1 - drawX) / drawW) * this.texW));
            float v1 = (float) Math.max(v0, Math.min(this.texH, ((cy1 - drawY) / drawH) * this.texH));
            int regW = Math.max(1, Math.min(this.texW - (int) Math.floor(u0), Math.round(u1 - u0)));
            int regH = Math.max(1, Math.min(this.texH - (int) Math.floor(v0), Math.round(v1 - v0)));

            context.blit(
                    RenderPipelines.GUI_TEXTURED,
                    MOSAIC_TEX_ID,
                    cx0, cy0,
                    u0, v0,
                    cx1 - cx0, cy1 - cy0,
                    regW, regH,
                    this.texW, this.texH
            );
        } else if (this.sortedImages.isEmpty()) {
            context.centeredText(this.font, "No images in folder", VP_X + VP_W / 2, VP_Y + VP_H / 2 - 4, 0xFFAAAAAA);
        } else {
            context.centeredText(this.font, "Rendering mosaic...", VP_X + VP_W / 2, VP_Y + VP_H / 2 - 4, 0xFFDDDDDD);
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
            int fillW = ((VP_W - 2) * pct) / 100;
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
        if (lx >= 156 && lx <= 262 && ly >= 22 && ly <= 39) {
            context.setComponentTooltipForNextFrame(this.font, List.of(
                    Component.literal("§bGrid Override: §fCols × Rows"),
                    Component.literal("§7Shift-click §f-/+§7 to step by 5."),
                    Component.literal("§8Detected: §f" + this.layout.sourceLabel())
            ), screenMouseX, screenMouseY);
        }
    }

    @Override
    protected boolean onPanelMouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            double mx = event.x();
            double my = event.y();
            if (mx >= VP_X && mx <= VP_X + VP_W && my >= VP_Y && my <= VP_Y + VP_H) {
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
                    this.onClose();
                    return true;
                }
            }
            return true;
        }
        return this.superMouseReleasedLocal(event);
    }

    @Override
    protected boolean onPanelMouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (mouseX >= VP_X && mouseX <= VP_X + VP_W && mouseY >= VP_Y && mouseY <= VP_Y + VP_H) {
            double factor = verticalAmount > 0 ? 1.25 : (1.0 / 1.25);
            this.zoomBy(factor, mouseX, mouseY);
            return true;
        }
        return this.superMouseScrolledLocal(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    @Override
    public void onClose() {
        this.closed = true;
        this.renderGen.incrementAndGet();
        if (this.mosaicTexture != null) {
            Minecraft.getInstance().getTextureManager().release(MOSAIC_TEX_ID);
            this.mosaicTexture = null;
            this.hasTexture = false;
        }
        Minecraft.getInstance().gui.setScreen(this.parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
