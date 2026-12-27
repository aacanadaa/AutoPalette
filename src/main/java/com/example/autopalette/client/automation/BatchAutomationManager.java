package com.example.autopalette.client.automation;

import com.example.autopalette.client.config.AutoPaletteConfig;
import com.example.autopalette.client.painter.AutoPainter;
import com.example.autopalette.client.palette.ArtMapPalette;
import com.example.autopalette.client.palette.DitherEngine;
import com.example.autopalette.client.state.ArtMapCache;
import com.example.autopalette.client.util.DiscordWebhookNotifier;
import com.example.autopalette.client.util.ImageFileHelper;
import com.example.autopalette.client.util.ProgressMilestoneTracker;
import com.example.autopalette.client.util.SessionAlertHelper;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Full end-to-end automation orchestrator for AutoPalette Turbo:
 * <ul>
 *     <li>Single-image automated mode (restock + offhand canvas + auto-title + output deposit)</li>
 *     <li>Folder batch queue using shared settings in natural alphanumeric order</li>
 *     <li>No-look Supply & Output container opening and safe 3-click exact-1 splitting</li>
 *     <li>Multi-trip partial-inventory restocking for &gt;32-color murals or finite paint</li>
 *     <li>Offhand blank canvas auto-placement with strict non-shift easel clicks</li>
 *     <li>Auto-save with ArtMap-compliant titles and duplicate-collision retry</li>
 * </ul>
 */
public final class BatchAutomationManager implements AutoPainter.CompletionListener {
    public static final BatchAutomationManager INSTANCE = new BatchAutomationManager();

    private enum State {
        IDLE,
        PREPARE_NEXT,
        DISMOUNT_EASEL,
        OPEN_CONTAINER,
        WAIT_CONTAINER_OPEN,
        TRANSFER_CONTAINER,
        CLOSE_CONTAINER,
        ENSURE_CANVAS_PREP,
        ENSURE_CANVAS_SWAP_IN,
        ENSURE_CANVAS_CLICK,
        ENSURE_CANVAS_WAIT_MAP,
        ENSURE_CANVAS_SWAP_OUT,
        MOUNT_EASEL,
        WAIT_EASEL_MOUNT,
        PAINTING,
        SEND_SAVE,
        WAIT_SAVE_CONFIRM,
        WAIT_BETWEEN_STEPS
    }

    private enum ContainerPurpose {
        SUPPLY,
        OUTPUT,
        MAKE_SAVE_ROOM
    }

    private final Minecraft client = Minecraft.getInstance();

    private boolean active = false;
    private boolean paused = false;
    private boolean isBatchMode = false;
    private boolean isCustomSelectionBatch = false;
    private boolean pendingSaveAfterMount = false;
    private int saveRoomAttempts = 0;
    private State state = State.IDLE;
    private State afterDismountState = State.OPEN_CONTAINER;
    private State afterWaitState = State.PREPARE_NEXT;
    private State afterRestockState = State.ENSURE_CANVAS_PREP;
    private int waitTicks = 0;
    private int stateTicks = 0;
    private int clickCooldownTicks = 0;

    // Queue & progress
    private final List<Path> queue = new ArrayList<>();
    private int currentIndex = 0;
    private final Set<String> usedTitlesLower = new HashSet<>();
    private String basePlannedTitle = "";
    private String activeSaveTitle = "";
    private int saveAttempt = 0;
    private String statusText = "Idle";

    // Easel & canvas tracking
    private BlockPos easelAnchorPos = null;
    private int canvasReturnHotbarSlot = 8;
    private boolean canvasSwappedToMain = false;
    private final Set<Integer> preExistingMapIds = new HashSet<>();

    // Restock & container state
    private Map<String, Integer> currentRequiredMap = new HashMap<>();
    private boolean currentNeedBlankCanvas = false;
    private boolean midPaintingRestock = false;
    private String lastRestockSignature = "";
    private int restockRepeatsForState = 0;
    private final Deque<AutoPaletteConfig.ContainerPos> pendingContainers = new ArrayDeque<>();
    private AutoPaletteConfig.ContainerPos activeContainerPos = null;
    private ContainerPurpose activeContainerPurpose = ContainerPurpose.SUPPLY;
    private static final int MAX_UNMATCHED_RETRIES = 3;
    private static final long PER_TILE_OVERHEAD_MS = 8_000L;

    private final Deque<ContainerTransferPlanner.TransferStep> pendingTransfers = new ArrayDeque<>();
    private int splitSubStep = 0;
    private int activeSplitDst = -1;
    private boolean containerOpenSent = false;
    private int mountRetries = 0;
    private int dismountRetries = 0;

    // Batch metrics, ETA & non-blocking error log
    private int batchInitialStartIndex = 0;
    private long batchStartMillis = 0L;
    private long currentPaintingStartMillis = 0L;
    private int currentPaintingTotalPasses = 0;
    private int currentPaintingInitialPixels = 0;
    private int currentPaintingUnmatchedRemaining = 0;
    private int unmatchedRetryCount = 0;
    private boolean pendingSurgicalRetry = false;
    private final List<String> batchErrors = new ArrayList<>();
    private final List<Long> completedPaintingDurationsMs = new ArrayList<>();
    private final ProgressMilestoneTracker batchMilestoneTracker = new ProgressMilestoneTracker();
    private int dismountedPaintingTicks = 0;
    private int midPaintingRemountAttempts = 0;

    private BatchAutomationManager() {
    }

    public static int clampBatchStartIndex(int requested, int totalCount) {
        return BatchQueueHelper.clampBatchStartIndex(requested, totalCount);
    }

    public static String formatUnmatchedErrorEntry(
            int oneBasedIndex,
            String fileName,
            String title,
            int remainingPixels,
            Map<String, Integer> remainingMaterials
    ) {
        return BatchQueueHelper.formatUnmatchedErrorEntry(oneBasedIndex, fileName, title, remainingPixels, remainingMaterials);
    }

    private static String formatTopMaterialIds(Map<String, Integer> materials, int limit) {
        return BatchQueueHelper.formatTopMaterialIds(materials, limit);
    }

    public boolean isActive() {
        return this.active;
    }

    public boolean isPaused() {
        return this.active && this.paused;
    }

    public boolean isBatchMode() {
        return this.active && this.isBatchMode;
    }

    public String getStatusText() {
        return this.statusText;
    }

    public int getCurrentIndex() {
        return this.currentIndex;
    }

    public int getQueueSize() {
        return this.queue.size();
    }

    public String getCurrentFileName() {
        return this.currentFileName();
    }

    public String getBatchProgressLabel() {
        if (!this.isBatchMode || this.queue.isEmpty()) {
            return "";
        }
        return "#" + Math.min(this.queue.size(), this.currentIndex + 1) + "/" + this.queue.size();
    }

    public String getResumeHint() {
        if (!this.isBatchMode || this.queue.isEmpty()) {
            return "";
        }
        if (this.isCustomSelectionBatch) {
            return "Remaining selected files are saved — reopen Auto tab to resume.";
        }
        return "Resume from #" + Math.min(this.queue.size(), this.currentIndex + 1) + " in Auto tab.";
    }

    public long getActiveElapsedMillis() {
        if (this.isBatchMode && this.batchStartMillis > 0L) {
            return Math.max(0L, System.currentTimeMillis() - this.batchStartMillis);
        }
        if (this.currentPaintingStartMillis > 0L) {
            return Math.max(0L, System.currentTimeMillis() - this.currentPaintingStartMillis);
        }
        return AutoPainter.INSTANCE.getActiveElapsedMillis();
    }

    public List<String> getLastBatchErrors() {
        return List.copyOf(this.batchErrors);
    }

    public long getCurrentPaintingEtaMillis() {
        if (this.state == State.PAINTING && AutoPainter.INSTANCE.isActive()) {
            return AutoPainter.INSTANCE.getEstimatedRemainingMillis();
        }
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        int res = ArtMapCache.CANVAS_SIZES[cfg.canvasSizeIndex];
        int shades = Math.max(1, ArtMapCache.INSTANCE.getUniqueColorCount());
        return EtaPredictor.estimateStaticPaintingMillis(
                res, shades, cfg.speedMode, cfg.drawDelayTicks, cfg.turboClicksPerTick, cfg.turboFlowLines
        );
    }

    public long getBatchRemainingEtaMillis() {
        if (!this.active || this.queue.isEmpty()) {
            return -1L;
        }
        long curEta = this.getCurrentPaintingEtaMillis();
        if (curEta < 0L) {
            return -1L;
        }
        int remainingAfterCurrent = Math.max(0, this.queue.size() - (this.currentIndex + 1));
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        int res = ArtMapCache.CANVAS_SIZES[cfg.canvasSizeIndex];
        int shades = Math.max(1, ArtMapCache.INSTANCE.getUniqueColorCount());
        long staticEst = EtaPredictor.estimateStaticPaintingMillis(
                res, shades, cfg.speedMode, cfg.drawDelayTicks, cfg.turboClicksPerTick, cfg.turboFlowLines
        );
        long fallbackPerTileMs = staticEst;
        if (this.state == State.PAINTING && AutoPainter.INSTANCE.isActive() && AutoPainter.INSTANCE.getProgressPercent() >= 5) {
            long elapsed = this.currentPaintingStartMillis > 0L
                    ? Math.max(0L, System.currentTimeMillis() - this.currentPaintingStartMillis)
                    : 0L;
            fallbackPerTileMs = Math.max(staticEst > 0L ? staticEst / 4L : 1000L, elapsed + curEta);
        }
        return EtaPredictor.estimateBatchRemainingMillis(
                curEta,
                remainingAfterCurrent,
                this.completedPaintingDurationsMs,
                fallbackPerTileMs,
                PER_TILE_OVERHEAD_MS
        );
    }

    public int getOverallProgressPercent() {
        if (!this.active || this.queue.isEmpty()) {
            return 0;
        }
        int base = this.currentIndex * 100;
        int cur = (this.state == State.PAINTING && AutoPainter.INSTANCE.isActive())
                ? AutoPainter.INSTANCE.getProgressPercent()
                : (this.state == State.SEND_SAVE || this.state == State.WAIT_SAVE_CONFIRM ? 95 : 0);
        return Math.min(100, Math.max(0, (base + cur) / this.queue.size()));
    }

    /**
     * Checks strictly the 36 main inventory slots (hotbar 0..8 + main 9..35),
     * excluding armor and offhand slots.
     */
    public static boolean hasEmptyMainInventorySlot(LocalPlayer player) {
        if (player == null) {
            return false;
        }
        for (int i = 0; i < 36; i++) {
            if (player.getInventory().getItem(i).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    public boolean startFolderBatch(Path folder) {
        if (this.client.player == null || this.client.level == null) {
            return false;
        }
        List<Path> allImages = ImageFileHelper.listImagesInFolder(folder);
        if (allImages.isEmpty()) {
            this.client.player.displayClientMessage(Component.literal("§c[AutoPalette] No supported images found in selected folder."), false);
            return false;
        }
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        if (cfg.batchCustomSelectionActive) {
            List<Path> selected = BatchQueueHelper.resolveBatchQueue(allImages, true, cfg.batchSelectedFiles, 0);
            if (selected.isEmpty()) {
                this.client.player.displayClientMessage(Component.literal(
                        "§c[AutoPalette] No artmaps selected in folder! Use checkboxes or Pick to select at least 1."
                ), false);
                return false;
            }
            this.isCustomSelectionBatch = true;
            return beginQueue(selected, 0, true);
        }
        this.isCustomSelectionBatch = false;
        int startIdx = clampBatchStartIndex(cfg.batchStartIndex, allImages.size());
        return beginQueue(allImages, startIdx, true);
    }

    public boolean startSingleAutomated(Path imagePath) {
        if (this.client.player == null || this.client.level == null || imagePath == null) {
            return false;
        }
        this.isCustomSelectionBatch = false;
        return beginQueue(List.of(imagePath.toAbsolutePath().normalize()), 0, false);
    }

    private boolean beginQueue(List<Path> images, int startIndex, boolean batchMode) {
        LocalPlayer player = this.client.player;
        if (player == null || this.client.level == null) {
            return false;
        }
        ItemFrame frame = this.findEaselFrameNear(null, 4.5);
        if (frame == null) {
            player.displayClientMessage(Component.literal("§c[AutoPalette] No ArtMap easel found within 4.5 blocks!"), false);
            return false;
        }
        this.easelAnchorPos = frame.blockPosition();
        this.preExistingMapIds.clear();
        this.snapshotExistingMaps(player);

        this.queue.clear();
        this.queue.addAll(images);
        this.currentIndex = clampBatchStartIndex(startIndex, images.size());
        this.batchInitialStartIndex = this.currentIndex;
        this.batchStartMillis = System.currentTimeMillis();
        this.currentPaintingStartMillis = this.batchStartMillis;
        this.currentPaintingTotalPasses = 0;
        this.currentPaintingInitialPixels = 0;
        this.currentPaintingUnmatchedRemaining = 0;
        this.unmatchedRetryCount = 0;
        this.pendingSurgicalRetry = false;
        this.pendingSaveAfterMount = false;
        this.saveRoomAttempts = 0;
        this.batchErrors.clear();
        this.completedPaintingDurationsMs.clear();
        this.batchMilestoneTracker.resetSession(this.batchStartMillis);
        this.dismountedPaintingTicks = 0;
        this.midPaintingRemountAttempts = 0;

        this.isBatchMode = batchMode;
        this.usedTitlesLower.clear();
        this.active = true;
        this.paused = false;
        this.canvasSwappedToMain = false;
        this.midPaintingRestock = false;
        this.lastRestockSignature = "";
        this.restockRepeatsForState = 0;
        this.pendingContainers.clear();
        this.pendingTransfers.clear();
        this.splitSubStep = 0;
        this.activeSplitDst = -1;
        this.waitTicks = 0;
        this.stateTicks = 0;
        this.clickCooldownTicks = 0;
        this.state = State.PREPARE_NEXT;
        this.statusText = batchMode
                ? "Batch starting (" + (this.currentIndex + 1) + "/" + this.queue.size() + ")..."
                : "Preparing...";
        SessionAlertHelper.markRunStarted();
        SessionAlertHelper.updateSnapshotFromActiveJobs();
        player.displayClientMessage(Component.literal(
                batchMode
                        ? "§d[AutoPalette] Starting folder batch (" + (this.queue.size() - this.currentIndex) + " images, starting at #" + (this.currentIndex + 1) + ")..."
                        : "§d[AutoPalette] Starting automated painting..."
        ), false);

        if (batchMode) {
            AutoPaletteConfig cfg = AutoPaletteConfig.get();
            int remainingInBatch = this.queue.size() - this.currentIndex;
            long totalEtaMs = this.getBatchRemainingEtaMillis();
            Map<String, String> fields = new LinkedHashMap<>();
            fields.put("Range", "#" + (this.currentIndex + 1) + "–#" + this.queue.size() + " (" + remainingInBatch + " images)");
            if (totalEtaMs > 0L) {
                fields.put("Est. Total Time", "~" + EtaPredictor.formatEtaShort(totalEtaMs)
                        + " · " + EtaPredictor.discordTimestampWithRelative(System.currentTimeMillis() + totalEtaMs));
            }
            fields.put("Mode", "Infinite Paint: " + (cfg.infinitePaint ? "ON" : "OFF")
                    + " · Offhand Canvas: " + (cfg.autoOffhandCanvas ? "ON" : "OFF")
                    + " · Auto Title: " + (cfg.autoTitleEnabled ? "ON" : "OFF"));
            fields.put("Containers", cfg.supplyContainers.size() + " Supply · " + (cfg.outputContainer != null ? "1 Output" : "No Output"));
            String startFile = this.queue.get(this.currentIndex).getFileName().toString();
            DiscordWebhookNotifier.sendAutomationLog(
                    "Folder Batch Started",
                    "Starting batch from **" + startFile + "**"
                            + ((cfg.batchFolderRelative != null && !cfg.batchFolderRelative.isBlank())
                            ? " in `images/" + cfg.batchFolderRelative + "`" : " in `images/`") + ".",
                    0x9B59B6,
                    fields,
                    false
            );
        }
        return true;
    }

    public void togglePause() {
        if (!this.active) {
            return;
        }
        this.paused = !this.paused;
        if (this.state == State.PAINTING && AutoPainter.INSTANCE.isActive()) {
            if (AutoPainter.INSTANCE.isPaused() != this.paused) {
                AutoPainter.INSTANCE.togglePause();
            }
        }
        if (this.client.player != null) {
            this.client.player.displayClientMessage(Component.literal(
                    this.paused ? "§e[AutoPalette] Automation paused." : "§a[AutoPalette] Automation resumed."
            ), false);
        }
        this.statusText = this.paused ? "Paused" : "Resuming...";
    }

    public void stopByUser() {
        boolean wasActive = this.active;
        String fileName = this.currentFileName();
        String batchLabel = this.getBatchProgressLabel();
        long elapsedMs = this.getActiveElapsedMillis();
        int donePx = AutoPainter.INSTANCE.isActive() ? AutoPainter.INSTANCE.getCompletedPixels() : 0;
        int totalPx = AutoPainter.INSTANCE.isActive() ? AutoPainter.INSTANCE.getTotalPixels() : 0;
        String playerName = this.getPlayerName();
        String serverName = this.getServerName();
        this.cleanupAndStop("Stopped by user");
        if (wasActive) {
            DiscordWebhookNotifier.sendStopped(fileName, "Stopped by user", donePx, totalPx, elapsedMs, batchLabel, playerName, serverName);
            if (this.client.player != null) {
                this.client.player.displayClientMessage(Component.literal("§e[AutoPalette] Automation stopped."), false);
            }
        }
    }

    public void stopSilently(String reason) {
        this.cleanupAndStop(reason);
    }

    private void stopWithError(String message) {
        if (this.client.player != null) {
            this.client.player.displayClientMessage(Component.literal("§c[AutoPalette] " + message), false);
        }
        Map<String, String> fields = new LinkedHashMap<>();
        if (this.active && !this.queue.isEmpty()) {
            fields.put("Painting", "#" + (this.currentIndex + 1) + "/" + this.queue.size() + " (" + this.currentFileName() + ")");
        }
        if (!this.batchErrors.isEmpty()) {
            fields.put("Prior Errors", String.valueOf(this.batchErrors.size()));
        }
        String playerName = this.getPlayerName();
        if (!playerName.isBlank()) {
            fields.put("Player", playerName);
        }
        String serverName = this.getServerName();
        if (!serverName.isBlank()) {
            fields.put("Server", serverName);
        }
        DiscordWebhookNotifier.sendAutomationLog(
                "Automation Stopped — Error",
                message,
                0xFF5555,
                fields,
                true
        );
        SessionAlertHelper.playAlertSound();
        this.cleanupAndStop(message);
    }

    private String currentFileName() {
        if (this.currentIndex >= 0 && this.currentIndex < this.queue.size()) {
            return this.queue.get(this.currentIndex).getFileName().toString();
        }
        String sel = ArtMapCache.INSTANCE.getSelectedImageName();
        return (sel == null || sel.isBlank()) ? "Artwork" : sel;
    }

    public String getPlayerName() {
        return this.client.player != null ? this.client.player.getName().getString() : "";
    }

    public String getServerName() {
        ServerData serverData = this.client.getCurrentServer();
        if (serverData != null) {
            return serverData.name + " (" + serverData.ip + ")";
        }
        if (this.client.getSingleplayerServer() != null) {
            return "Singleplayer: " + this.client.getSingleplayerServer().getWorldData().getLevelName();
        }
        return "Singleplayer";
    }

    private void cleanupAndStop(String reason) {
        this.active = false;
        this.paused = false;
        this.state = State.IDLE;
        this.pendingContainers.clear();
        this.pendingTransfers.clear();
        this.splitSubStep = 0;
        this.pendingSaveAfterMount = false;
        this.saveRoomAttempts = 0;
        this.dismountedPaintingTicks = 0;
        this.midPaintingRemountAttempts = 0;
        if (AutoPainter.INSTANCE.isActive()) {
            AutoPainter.INSTANCE.stopPainting();
        }
        LocalPlayer player = this.client.player;
        if (player != null) {
            if (player.connection != null) {
                player.connection.send(new ServerboundPlayerInputPacket(Input.EMPTY));
            }
            if (this.client.level != null && player.containerMenu != player.inventoryMenu) {
                this.returnCarriedItemSafely(player, player.containerMenu);
                player.closeContainer();
            }
            this.restoreCanvasOffhandSafety(player);
        }
        this.statusText = reason == null ? "Idle" : reason;
        SessionAlertHelper.updateSnapshotFromActiveJobs();
    }

    private void restoreCanvasOffhandSafety(LocalPlayer player) {
        if (!this.canvasSwappedToMain) {
            return;
        }
        try {
            if (player.connection != null) {
                player.getInventory().setSelectedSlot(this.canvasReturnHotbarSlot);
                player.connection.send(new ServerboundSetCarriedItemPacket(this.canvasReturnHotbarSlot));
                player.connection.send(new ServerboundPlayerActionPacket(
                        ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND,
                        BlockPos.ZERO,
                        Direction.DOWN
                ));
            }
        } catch (Exception ignored) {
        } finally {
            this.canvasSwappedToMain = false;
        }
    }

    public void clientTick() {
        if (!this.active || this.paused) {
            return;
        }
        LocalPlayer player = this.client.player;
        if (player == null || this.client.level == null || this.client.gameMode == null) {
            SessionAlertHelper.onPlayDisconnect("Disconnected from world");
            return;
        }
        if (!player.isAlive()) {
            this.stopWithError("Player died while automating.");
            return;
        }
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        if (cfg.discordTimeIntervalMinutes > 0
                && this.batchMilestoneTracker.checkTimedInterval(cfg.discordTimeIntervalMinutes, System.currentTimeMillis())) {
            boolean painting = this.state == State.PAINTING && AutoPainter.INSTANCE.isActive();
            int pct = painting ? AutoPainter.INSTANCE.getProgressPercent() : this.getOverallProgressPercent();
            int donePx = painting ? AutoPainter.INSTANCE.getCompletedPixels() : 0;
            int totalPx = painting ? AutoPainter.INSTANCE.getTotalPixels() : 0;
            int pass = painting ? AutoPainter.INSTANCE.getCurrentPass() : 1;
            double pps = painting ? AutoPainter.INSTANCE.getPixelsPerSecond() : 0.0;
            long pEta = painting ? AutoPainter.INSTANCE.getEstimatedRemainingMillis() : -1L;
            long bEta = this.isBatchMode ? this.getBatchRemainingEtaMillis() : pEta;
            DiscordWebhookNotifier.sendTimedStatusUpdate(
                    this.currentFileName(),
                    this.statusText,
                    pct,
                    donePx,
                    totalPx,
                    pass,
                    pps,
                    this.getActiveElapsedMillis(),
                    pEta,
                    this.getBatchProgressLabel(),
                    bEta,
                    this.getPlayerName(),
                    this.getServerName()
            );
        }
        if (this.clickCooldownTicks > 0) {
            this.clickCooldownTicks--;
            return;
        }
        if (this.waitTicks > 0) {
            this.waitTicks--;
            return;
        }
        this.stateTicks++;

        switch (this.state) {
            case IDLE -> {
            }
            case PREPARE_NEXT -> this.tickPrepareNext(player);
            case DISMOUNT_EASEL -> this.tickDismount(player);
            case OPEN_CONTAINER -> this.tickOpenContainer(player);
            case WAIT_CONTAINER_OPEN -> this.tickWaitContainerOpen(player);
            case TRANSFER_CONTAINER -> this.tickTransferContainer(player);
            case CLOSE_CONTAINER -> this.tickCloseContainer(player);
            case ENSURE_CANVAS_PREP -> this.tickEnsureCanvasPrep(player);
            case ENSURE_CANVAS_SWAP_IN -> this.tickEnsureCanvasSwapIn(player);
            case ENSURE_CANVAS_CLICK -> this.tickEnsureCanvasClick(player);
            case ENSURE_CANVAS_WAIT_MAP -> this.tickEnsureCanvasWaitMap(player);
            case ENSURE_CANVAS_SWAP_OUT -> this.tickEnsureCanvasSwapOut(player);
            case MOUNT_EASEL -> this.tickMountEasel(player);
            case WAIT_EASEL_MOUNT -> this.tickWaitEaselMount(player);
            case PAINTING -> this.tickPainting();
            case SEND_SAVE -> this.tickSendSave(player);
            case WAIT_SAVE_CONFIRM -> this.tickWaitSaveConfirm(player);
            case WAIT_BETWEEN_STEPS -> {
                this.state = this.afterWaitState;
                this.stateTicks = 0;
            }
        }
    }

    private void tickPrepareNext(LocalPlayer player) {
        if (this.currentIndex >= this.queue.size()) {
            AutoPaletteConfig cfg = AutoPaletteConfig.get();
            if (this.isBatchMode) {
                cfg.batchStartIndex = 0;
                if (this.isCustomSelectionBatch) {
                    cfg.batchCustomSelectionActive = false;
                    cfg.batchSelectedFiles.clear();
                }
                cfg.save();
            }
            int completedInRun = Math.max(0, this.queue.size() - this.batchInitialStartIndex);
            long totalElapsed = this.batchStartMillis > 0L ? Math.max(0L, System.currentTimeMillis() - this.batchStartMillis) : 0L;
            if (this.batchErrors.isEmpty()) {
                player.displayClientMessage(Component.literal(
                        this.isBatchMode
                                ? "§a[AutoPalette] Batch finished! Completed all " + completedInRun + " painting(s) cleanly (" + DiscordWebhookNotifier.formatDuration(totalElapsed) + ")."
                                : "§a[AutoPalette] Automated painting finished!"
                ), false);
            } else {
                player.displayClientMessage(Component.literal(
                        "§e[AutoPalette] Finished with " + this.batchErrors.size() + " error(s)/warning(s):"
                ), false);
                for (String err : this.batchErrors) {
                    player.displayClientMessage(Component.literal("§c  • " + err), false);
                }
            }
            if (this.isBatchMode) {
                DiscordWebhookNotifier.sendBatchFinished(
                        completedInRun,
                        this.queue.size(),
                        this.batchInitialStartIndex + 1,
                        totalElapsed,
                        this.batchErrors,
                        this.getPlayerName(),
                        this.getServerName()
                );
            }
            this.active = false;
            this.state = State.IDLE;
            this.statusText = this.batchErrors.isEmpty()
                    ? "Batch Finished"
                    : "Done (" + this.batchErrors.size() + " err)";
            SessionAlertHelper.playSuccessSound();
            SessionAlertHelper.updateSnapshotFromActiveJobs();
            return;
        }

        Path imagePath = this.queue.get(this.currentIndex);
        boolean loaded = ArtMapCache.INSTANCE.selectImage(imagePath);
        if (!loaded || !ArtMapCache.INSTANCE.hasActiveArtMap()) {
            String loadErr = "#" + (this.currentIndex + 1) + " " + imagePath.getFileName() + ": failed to load image";
            if (this.isBatchMode) {
                this.batchErrors.add(loadErr);
                player.displayClientMessage(Component.literal("§e[AutoPalette] " + loadErr + " — skipping to next."), false);
                DiscordWebhookNotifier.sendAutomationLog(
                        "Skipped Unreadable Image",
                        loadErr,
                        0xFFAA00,
                        Map.of("Queue", "#" + (this.currentIndex + 1) + "/" + this.queue.size()),
                        false
                );
                this.advanceToNextImage(player);
            } else {
                this.stopWithError("Failed to load image: " + imagePath.getFileName());
            }
            return;
        }

        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        String fileName = imagePath.getFileName().toString();
        if (cfg.autoTitleEnabled) {
            this.basePlannedTitle = ArtTitleFormatter.buildTitle(fileName, cfg.autoTitleCustomWord, this.usedTitlesLower);
        } else if (cfg.saveName != null && !cfg.saveName.isBlank()) {
            this.basePlannedTitle = this.isBatchMode
                    ? ArtTitleFormatter.buildTitle(fileName, cfg.saveName, this.usedTitlesLower)
                    : cfg.saveName.trim();
        } else {
            this.basePlannedTitle = ArtTitleFormatter.buildTitle(fileName, "", this.usedTitlesLower);
        }
        this.activeSaveTitle = this.basePlannedTitle;
        this.saveAttempt = 0;
        this.midPaintingRestock = false;
        this.lastRestockSignature = "";
        this.restockRepeatsForState = 0;
        this.unmatchedRetryCount = 0;
        this.pendingSurgicalRetry = false;
        this.pendingSaveAfterMount = false;
        this.saveRoomAttempts = 0;
        this.dismountedPaintingTicks = 0;
        this.midPaintingRemountAttempts = 0;
        this.currentPaintingStartMillis = System.currentTimeMillis();
        this.currentPaintingTotalPasses = 0;
        this.currentPaintingInitialPixels = 0;
        this.currentPaintingUnmatchedRemaining = 0;

        int res = ArtMapCache.CANVAS_SIZES[cfg.canvasSizeIndex];
        DitherEngine.DitheringMode ditherMode = DitherEngine.DitheringMode.byId(cfg.ditheringModeId);
        int uniqueShades = Math.max(1, ArtMapCache.INSTANCE.getUniqueColorCount());
        long estPaintingMs = EtaPredictor.estimateStaticPaintingMillis(
                res, uniqueShades, cfg.speedMode, cfg.drawDelayTicks, cfg.turboClicksPerTick, cfg.turboFlowLines
        );
        long estBatchEtaMs = this.isBatchMode ? this.getBatchRemainingEtaMillis() : estPaintingMs;
        DiscordWebhookNotifier.sendStartingPainting(
                fileName,
                this.activeSaveTitle,
                this.currentIndex + 1,
                this.queue.size(),
                res,
                ditherMode.displayName,
                ArtMapCache.INSTANCE.getMaterialsList().size(),
                cfg.getSpeedLabel(),
                estPaintingMs,
                estBatchEtaMs,
                this.getPlayerName(),
                this.getServerName()
        );

        Map<String, Integer> pixelCounts = new HashMap<>();
        for (ArtMapCache.MaterialEntry entry : ArtMapCache.INSTANCE.getMaterialsList()) {
            pixelCounts.put(entry.itemId, entry.count);
        }
        this.currentRequiredMap = ContainerTransferPlanner.computeRequiredItems(
                pixelCounts,
                cfg.infinitePaint,
                cfg.turboBucketFill && !cfg.supplyContainers.isEmpty()
        );

        ItemFrame frame = this.findEaselFrameNear(this.easelAnchorPos, 4.5);
        boolean frameHasMap = frame != null && frame.getItem().getItem() == Items.FILLED_MAP;
        boolean hasAnyCanvas = hasOffhandBlankCanvas(player) || findBlankCanvasInInventory(player) != -1;
        this.currentNeedBlankCanvas = cfg.autoOffhandCanvas && !frameHasMap && !hasAnyCanvas;

        Map<String, Integer> deficits = ContainerTransferPlanner.computeDeficits(
                this.currentRequiredMap,
                countInventoryItems(player)
        );
        // Never block solely on optional bucket
        boolean missingEssential = false;
        for (String id : deficits.keySet()) {
            if (!"minecraft:bucket".equals(id)) {
                missingEssential = true;
                break;
            }
        }

        this.statusText = prefix() + "Preparing " + fileName;

        if ((missingEssential || this.currentNeedBlankCanvas) && !cfg.supplyContainers.isEmpty()) {
            this.queueSupplyContainers(player, ContainerPurpose.SUPPLY, State.ENSURE_CANVAS_PREP);
            if (!this.pendingContainers.isEmpty()) {
                this.transitionToContainerTrip(player);
                return;
            }
            this.stopWithError("Bound supply containers are out of reach (>4.9m or wrong dimension)!");
            return;
        }

        if (this.currentNeedBlankCanvas) {
            this.stopWithError("Need a blank ArtMap canvas (offhand, inventory, or a Supply container)!");
            return;
        }

        if (missingEssential && cfg.supplyContainers.isEmpty()) {
            // Check if partial work is still possible? In single mode with no supply chests, let AutoPainter report missing cleanly.
            this.statusText = prefix() + "Mounting easel...";
        }

        this.state = State.ENSURE_CANVAS_PREP;
        this.stateTicks = 0;
    }

    private void queueSupplyContainers(LocalPlayer player, ContainerPurpose purpose, State nextAfterAll) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        this.pendingContainers.clear();
        this.activeContainerPurpose = purpose;
        this.afterRestockState = nextAfterAll;
        if (purpose == ContainerPurpose.OUTPUT) {
            if (cfg.outputContainer != null && ContainerPicker.isWithinReach(player, cfg.outputContainer)) {
                this.pendingContainers.addLast(cfg.outputContainer);
            }
            return;
        }
        for (AutoPaletteConfig.ContainerPos cp : cfg.supplyContainers) {
            if (ContainerPicker.isWithinReach(player, cp)) {
                this.pendingContainers.addLast(cp);
            }
        }
    }

    private void transitionToContainerTrip(LocalPlayer player) {
        if (this.pendingContainers.isEmpty()) {
            this.state = this.afterRestockState;
            this.stateTicks = 0;
            return;
        }
        if (player.isPassenger()) {
            this.afterDismountState = State.OPEN_CONTAINER;
            this.dismountRetries = 0;
            this.state = State.DISMOUNT_EASEL;
            this.stateTicks = 0;
        } else {
            this.state = State.OPEN_CONTAINER;
            this.stateTicks = 0;
        }
    }

    private void tickDismount(LocalPlayer player) {
        if (!player.isPassenger()) {
            if (player.connection != null) {
                player.connection.send(new ServerboundPlayerInputPacket(Input.EMPTY));
            }
            this.waitTicks = 3;
            this.state = this.afterDismountState;
            this.stateTicks = 0;
            return;
        }
        this.statusText = prefix() + "Dismounting easel...";
        if (this.stateTicks == 1 || (this.stateTicks == 20 && this.dismountRetries < 2)) {
            this.dismountRetries++;
            player.connection.send(new ServerboundPlayerInputPacket(new Input(false, false, false, false, false, true, false)));
        } else if (this.stateTicks == 3 || this.stateTicks == 22) {
            player.connection.send(new ServerboundPlayerInputPacket(Input.EMPTY));
        } else if (this.stateTicks > 45) {
            player.connection.send(new ServerboundPlayerInputPacket(Input.EMPTY));
            this.stopWithError("Could not dismount easel.");
        }
    }

    private void tickOpenContainer(LocalPlayer player) {
        if (this.pendingContainers.isEmpty()) {
            this.state = this.afterRestockState;
            this.stateTicks = 0;
            return;
        }
        if (player.isPassenger()) {
            this.afterDismountState = State.OPEN_CONTAINER;
            this.dismountRetries = 0;
            this.state = State.DISMOUNT_EASEL;
            this.stateTicks = 0;
            return;
        }
        this.activeContainerPos = this.pendingContainers.pollFirst();
        if (!ContainerPicker.isWithinReach(player, this.activeContainerPos)) {
            player.displayClientMessage(Component.literal(
                    "§e[AutoPalette] Skipping out-of-range container " + this.activeContainerPos.shortCoords() + "."
            ), false);
            return;
        }

        // Clear any shift state so chest opens normally
        player.connection.send(new ServerboundPlayerInputPacket(Input.EMPTY));
        BlockPos pos = new BlockPos(this.activeContainerPos.x, this.activeContainerPos.y, this.activeContainerPos.z);
        Vec3 center = Vec3.atCenterOf(pos);
        Direction face = closestFaceToward(center, player.getEyePosition());

        if (!AutoPaletteConfig.get().openContainersNoLook) {
            snapLookToward(player, center);
        }

        String openVerb = switch (this.activeContainerPurpose) {
            case OUTPUT -> "Depositing art ";
            case MAKE_SAVE_ROOM -> "Freeing slot ";
            case SUPPLY -> "Opening ";
        };
        this.statusText = prefix() + openVerb + this.activeContainerPos.shortCoords();
        this.client.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, new BlockHitResult(center, face, pos, false));
        this.containerOpenSent = true;
        this.state = State.WAIT_CONTAINER_OPEN;
        this.stateTicks = 0;
    }

    private void tickWaitContainerOpen(LocalPlayer player) {
        if (player.containerMenu != player.inventoryMenu) {
            this.waitTicks = 4; // Let server finish syncing slots
            this.pendingTransfers.clear();
            this.splitSubStep = 0;
            this.activeSplitDst = -1;
            this.state = State.TRANSFER_CONTAINER;
            this.stateTicks = 0;
            return;
        }
        if (this.stateTicks > 30) {
            if (this.activeContainerPurpose == ContainerPurpose.OUTPUT) {
                this.stopWithError("Could not open Output container " + this.activeContainerPos.shortCoords() + " (move closer or disable NoLook).");
            } else {
                player.displayClientMessage(Component.literal(
                        "§e[AutoPalette] Timed out opening " + this.activeContainerPos.shortCoords() + " — trying next container."
                ), false);
                this.state = this.pendingContainers.isEmpty() ? this.afterRestockState : State.OPEN_CONTAINER;
                this.stateTicks = 0;
            }
        }
    }

    private void tickTransferContainer(LocalPlayer player) {
        AbstractContainerMenu menu = player.containerMenu;
        if (menu == player.inventoryMenu) {
            this.state = State.CLOSE_CONTAINER;
            this.stateTicks = 0;
            return;
        }

        if (this.pendingTransfers.isEmpty() && this.splitSubStep == 0) {
            if (this.stateTicks <= 1) {
                // First tick inside container: plan transfers from synced slots
                List<ContainerTransferPlanner.SlotSnapshot> snapshots = buildSlotSnapshots(menu);
                AutoPaletteConfig cfg = AutoPaletteConfig.get();
                List<ContainerTransferPlanner.TransferStep> plan;
                if (this.activeContainerPurpose == ContainerPurpose.OUTPUT) {
                    plan = ContainerTransferPlanner.planOutputDeposit(snapshots, this.preExistingMapIds);
                } else if (this.activeContainerPurpose == ContainerPurpose.MAKE_SAVE_ROOM) {
                    plan = ContainerTransferPlanner.planFreeSlotDeposit(snapshots, getAllPaletteItemIds(), 1);
                } else {
                    Set<String> paletteIds = getAllPaletteItemIds();
                    plan = ContainerTransferPlanner.planSupplyTransfer(
                            snapshots,
                            this.currentRequiredMap,
                            paletteIds,
                            cfg.infinitePaint,
                            this.currentNeedBlankCanvas,
                            Set.of(),
                            1
                    );
                }
                this.pendingTransfers.addAll(plan);
                if (this.pendingTransfers.isEmpty()) {
                    this.state = State.CLOSE_CONTAINER;
                    this.stateTicks = 0;
                    return;
                }
            } else {
                this.state = State.CLOSE_CONTAINER;
                this.stateTicks = 0;
                return;
            }
        }

        ContainerTransferPlanner.TransferStep step = this.pendingTransfers.peekFirst();
        if (step == null) {
            this.state = State.CLOSE_CONTAINER;
            this.stateTicks = 0;
            return;
        }

        if (step.kind() == ContainerTransferPlanner.TransferStep.Kind.QUICK_MOVE
                || step.kind() == ContainerTransferPlanner.TransferStep.Kind.DEPOSIT_QUICK_MOVE) {
            this.client.gameMode.handleInventoryMouseClick(menu.containerId, step.menuSlot(), 0, ClickType.QUICK_MOVE, player);
            this.pendingTransfers.pollFirst();
            this.clickCooldownTicks = 2;
            return;
        }

        // Exact-1 split: 3 safe clicks (pickup all -> right-click 1 into empty player slot -> put remainder back)
        if (step.kind() == ContainerTransferPlanner.TransferStep.Kind.SPLIT_ONE) {
            if (this.splitSubStep == 0) {
                int containerSize = Math.max(0, menu.slots.size() - 36);
                if (step.menuSlot() < 0 || step.menuSlot() >= menu.slots.size()
                        || menu.slots.get(step.menuSlot()).getItem().isEmpty()) {
                    this.pendingTransfers.pollFirst();
                    this.activeSplitDst = -1;
                    return;
                }
                int dst = step.secondarySlot();
                if (dst < containerSize || dst >= menu.slots.size() || !menu.slots.get(dst).getItem().isEmpty()) {
                    dst = -1;
                    for (int i = containerSize; i < menu.slots.size(); i++) {
                        if (menu.slots.get(i).getItem().isEmpty()) {
                            dst = i;
                            break;
                        }
                    }
                }
                if (dst == -1) {
                    this.pendingTransfers.pollFirst();
                    this.activeSplitDst = -1;
                    return;
                }
                this.activeSplitDst = dst;
                this.client.gameMode.handleInventoryMouseClick(menu.containerId, step.menuSlot(), 0, ClickType.PICKUP, player);
                this.splitSubStep = 1;
                this.clickCooldownTicks = 2;
            } else if (this.splitSubStep == 1) {
                int dst = this.activeSplitDst;
                if (dst >= 0 && dst < menu.slots.size() && menu.slots.get(dst).getItem().isEmpty()) {
                    this.client.gameMode.handleInventoryMouseClick(menu.containerId, dst, 1, ClickType.PICKUP, player);
                }
                this.splitSubStep = 2;
                this.clickCooldownTicks = 2;
            } else {
                if (!menu.getCarried().isEmpty()) {
                    this.client.gameMode.handleInventoryMouseClick(menu.containerId, step.menuSlot(), 0, ClickType.PICKUP, player);
                }
                this.splitSubStep = 0;
                this.activeSplitDst = -1;
                this.pendingTransfers.pollFirst();
                this.clickCooldownTicks = 2;
            }
        }
    }

    private void tickCloseContainer(LocalPlayer player) {
        if (player.containerMenu != player.inventoryMenu) {
            this.returnCarriedItemSafely(player, player.containerMenu);
            player.closeContainer();
            this.waitTicks = 3;
        }

        if (this.activeContainerPurpose == ContainerPurpose.MAKE_SAVE_ROOM) {
            if (hasEmptyMainInventorySlot(player)) {
                this.pendingContainers.clear();
                this.state = State.MOUNT_EASEL;
                this.stateTicks = 0;
                return;
            }
            if (!this.pendingContainers.isEmpty()) {
                this.state = State.OPEN_CONTAINER;
                this.stateTicks = 0;
                return;
            }
            this.pendingSaveAfterMount = false;
            this.stopWithError("Inventory full (0/36 main slots free) — could not free space in Supply containers! Skipped /artmap save '"
                    + this.activeSaveTitle + "' so artmap won't drop & despawn.");
            return;
        }

        if (this.activeContainerPurpose == ContainerPurpose.OUTPUT) {
            // Confirm no newly finished artworks remain un-deposited
            boolean leftOverMap = false;
            for (int i = 0; i < 36; i++) {
                ItemStack s = player.getInventory().getItem(i);
                if (isFinishedArtworkStack(s)) {
                    int id = getMapIdOf(s);
                    if (id >= 0 && !this.preExistingMapIds.contains(id)) {
                        leftOverMap = true;
                        break;
                    }
                }
            }
            if (leftOverMap) {
                this.stopWithError("Output container " + (this.activeContainerPos != null ? this.activeContainerPos.shortCoords() : "") + " appears full — artwork kept in inventory!");
                return;
            }
            this.advanceToNextImage(player);
            return;
        }

        // Update remaining canvas / deficit check after closing supply chest
        if (this.currentNeedBlankCanvas && (hasOffhandBlankCanvas(player) || findBlankCanvasInInventory(player) != -1)) {
            this.currentNeedBlankCanvas = false;
        }
        Map<String, Integer> deficits = ContainerTransferPlanner.computeDeficits(
                this.currentRequiredMap,
                countInventoryItems(player)
        );
        boolean stillMissingEssential = false;
        for (String id : deficits.keySet()) {
            if (!"minecraft:bucket".equals(id)) {
                stillMissingEssential = true;
                break;
            }
        }

        if ((stillMissingEssential || this.currentNeedBlankCanvas) && !this.pendingContainers.isEmpty()) {
            this.state = State.OPEN_CONTAINER;
            this.stateTicks = 0;
            return;
        }

        if (this.midPaintingRestock && stillMissingEssential) {
            // Check whether we at least got SOME of the missing items so we can do another trip;
            // if none at all, stop cleanly with a clear error.
            Set<String> invIds = countInventoryItems(player).keySet();
            boolean anyAvailable = false;
            for (String id : this.currentRequiredMap.keySet()) {
                if (!"minecraft:bucket".equals(id) && invIds.contains(id)) {
                    anyAvailable = true;
                    break;
                }
            }
            if (!anyAvailable) {
                this.stopWithError("Out of required materials in all Supply containers: " + deficits.keySet());
                return;
            }
        }

        this.state = this.afterRestockState;
        this.stateTicks = 0;
    }

    private void tickEnsureCanvasPrep(LocalPlayer player) {
        ItemFrame frame = this.findEaselFrameNear(this.easelAnchorPos, 4.5);
        if (frame == null) {
            this.stopWithError("Lost sight of ArtMap easel!");
            return;
        }
        if (frame.getItem().getItem() == Items.FILLED_MAP) {
            this.state = State.MOUNT_EASEL;
            this.stateTicks = 0;
            return;
        }
        if (!AutoPaletteConfig.get().autoOffhandCanvas) {
            this.stopWithError("Easel has no canvas! Place a canvas or enable Offhand Canvas in Auto tab.");
            return;
        }
        if (player.isPassenger()) {
            this.afterDismountState = State.ENSURE_CANVAS_PREP;
            this.dismountRetries = 0;
            this.state = State.DISMOUNT_EASEL;
            this.stateTicks = 0;
            return;
        }
        if (!hasOffhandBlankCanvas(player)) {
            if (this.stateTicks > 25) {
                this.stopWithError("Could not move blank canvas into offhand!");
                return;
            }
            int invSlot = findBlankCanvasInInventory(player);
            if (invSlot == -1) {
                this.stopWithError("No blank ArtMap canvas found in offhand or inventory!");
                return;
            }
            int menuSlot = (invSlot < 9) ? (36 + invSlot) : invSlot;
            this.client.gameMode.handleInventoryMouseClick(player.inventoryMenu.containerId, menuSlot, 0, ClickType.PICKUP, player);
            this.client.gameMode.handleInventoryMouseClick(player.inventoryMenu.containerId, InventoryMenu.SHIELD_SLOT, 0, ClickType.PICKUP, player);
            if (!player.inventoryMenu.getCarried().isEmpty()) {
                this.client.gameMode.handleInventoryMouseClick(player.inventoryMenu.containerId, menuSlot, 0, ClickType.PICKUP, player);
            }
            this.waitTicks = 4;
            return;
        }

        this.canvasReturnHotbarSlot = chooseEmptyHotbarSlot(player);
        this.state = State.ENSURE_CANVAS_SWAP_IN;
        this.stateTicks = 0;
    }

    private void tickEnsureCanvasSwapIn(LocalPlayer player) {
        this.statusText = prefix() + "Placing canvas...";
        player.connection.send(new ServerboundPlayerInputPacket(Input.EMPTY));
        player.getInventory().setSelectedSlot(this.canvasReturnHotbarSlot);
        player.connection.send(new ServerboundSetCarriedItemPacket(this.canvasReturnHotbarSlot));
        player.connection.send(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND,
                BlockPos.ZERO,
                Direction.DOWN
        ));
        this.canvasSwappedToMain = true;
        this.waitTicks = 4;
        this.state = State.ENSURE_CANVAS_CLICK;
        this.stateTicks = 0;
    }

    private void tickEnsureCanvasClick(LocalPlayer player) {
        ItemFrame frame = this.findEaselFrameNear(this.easelAnchorPos, 4.5);
        if (frame == null) {
            this.restoreCanvasOffhandSafety(player);
            this.stopWithError("Lost sight of ArtMap easel!");
            return;
        }
        // Strictly non-shift interact so ArtMap NEVER breaks the easel!
        player.connection.send(new ServerboundPlayerInputPacket(Input.EMPTY));
        player.connection.send(ServerboundInteractPacket.createInteractionPacket(frame, false, InteractionHand.MAIN_HAND));
        this.state = State.ENSURE_CANVAS_WAIT_MAP;
        this.stateTicks = 0;
    }

    private void tickEnsureCanvasWaitMap(LocalPlayer player) {
        ItemFrame frame = this.findEaselFrameNear(this.easelAnchorPos, 4.5);
        if (frame != null && frame.getItem().getItem() == Items.FILLED_MAP) {
            this.state = State.ENSURE_CANVAS_SWAP_OUT;
            this.stateTicks = 0;
            return;
        }
        if (this.stateTicks == 20 && frame != null) {
            player.connection.send(new ServerboundPlayerInputPacket(Input.EMPTY));
            player.connection.send(ServerboundInteractPacket.createInteractionPacket(frame, false, InteractionHand.MAIN_HAND));
        } else if (this.stateTicks > 40) {
            this.restoreCanvasOffhandSafety(player);
            this.stopWithError("Failed to place blank canvas onto easel!");
        }
    }

    private void tickEnsureCanvasSwapOut(LocalPlayer player) {
        this.restoreCanvasOffhandSafety(player);
        this.waitTicks = 4;
        this.state = State.MOUNT_EASEL;
        this.stateTicks = 0;
    }

    private void tickMountEasel(LocalPlayer player) {
        if (player.isPassenger()) {
            this.state = State.WAIT_EASEL_MOUNT;
            this.stateTicks = 0;
            return;
        }
        ItemFrame frame = this.findEaselFrameNear(this.easelAnchorPos, 4.5);
        if (frame == null || frame.getItem().getItem() != Items.FILLED_MAP) {
            this.state = State.ENSURE_CANVAS_PREP;
            this.stateTicks = 0;
            return;
        }
        this.statusText = prefix() + "Mounting easel...";
        player.connection.send(new ServerboundPlayerInputPacket(Input.EMPTY));
        player.connection.send(ServerboundInteractPacket.createInteractionPacket(frame, false, InteractionHand.MAIN_HAND));
        this.mountRetries = 0;
        this.state = State.WAIT_EASEL_MOUNT;
        this.stateTicks = 0;
    }

    private void tickWaitEaselMount(LocalPlayer player) {
        ItemFrame frame = this.findEaselFrameNear(this.easelAnchorPos, 4.5);
        if (player.isPassenger() && frame != null) {
            if (this.pendingSaveAfterMount) {
                this.pendingSaveAfterMount = false;
                this.waitTicks = 4;
                this.afterWaitState = State.SEND_SAVE;
                this.state = State.WAIT_BETWEEN_STEPS;
                this.stateTicks = 0;
                return;
            }
            if (getLiveMapColors(frame) != null) {
                this.waitTicks = 4;
                this.launchAutoPainter();
                return;
            }
        }
        if (this.stateTicks == 20 && this.mountRetries < 1 && frame != null) {
            this.mountRetries++;
            player.connection.send(new ServerboundPlayerInputPacket(Input.EMPTY));
            player.connection.send(ServerboundInteractPacket.createInteractionPacket(frame, false, InteractionHand.MAIN_HAND));
        } else if (this.stateTicks > 45) {
            this.stopWithError("Could not mount easel (ensure it has a canvas and is within reach).");
        }
    }

    private void launchAutoPainter() {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        DitherEngine.DitheringMode mode = DitherEngine.DitheringMode.byId(cfg.ditheringModeId);
        boolean allowPartial = !cfg.supplyContainers.isEmpty();
        boolean externalSave = this.isBatchMode || cfg.autoSave || cfg.outputContainer != null;

        this.state = State.PAINTING;
        this.stateTicks = 0;
        this.statusText = prefix() + "Painting " + ArtMapCache.INSTANCE.getSelectedImageName();

        AutoPainter.INSTANCE.startPaintingAutomated(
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
                this.activeSaveTitle,
                ArtMapCache.INSTANCE.getSelectedImageName(),
                mode.displayName,
                allowPartial,
                externalSave,
                this.pendingSurgicalRetry,
                this
        );
        if (this.currentPaintingInitialPixels == 0) {
            this.currentPaintingInitialPixels = AutoPainter.INSTANCE.getTotalPixelsOverallInitial();
        }
    }

    private void tickPainting() {
        if (AutoPainter.INSTANCE.isActive()) {
            LocalPlayer player = this.client.player;
            if (player != null && !AutoPainter.INSTANCE.isPaused()) {
                if (!player.isPassenger()) {
                    this.dismountedPaintingTicks++;
                    if (this.dismountedPaintingTicks >= 20) {
                        this.dismountedPaintingTicks = 0;
                        if (this.midPaintingRemountAttempts < 3) {
                            this.midPaintingRemountAttempts++;
                            AutoPainter.INSTANCE.stopPaintingSilently();
                            String fileName = this.currentFileName();
                            player.displayClientMessage(Component.literal(
                                    "§e[AutoPalette] Dismounted from easel — auto-remounting ("
                                            + this.midPaintingRemountAttempts + "/3)..."
                            ), false);
                            Map<String, String> fields = new LinkedHashMap<>();
                            fields.put("Painting", (this.isBatchMode ? this.getBatchProgressLabel() + " · " : "") + fileName);
                            fields.put("Attempt", this.midPaintingRemountAttempts + "/3");
                            DiscordWebhookNotifier.sendAutomationLog(
                                    "Auto-Remounting Easel",
                                    "Player left the easel while painting. Attempting automatic remount to continue.",
                                    0xFFCC33,
                                    fields,
                                    false
                            );
                            this.statusText = prefix() + "Remounting (" + this.midPaintingRemountAttempts + "/3)...";
                            this.state = State.MOUNT_EASEL;
                            this.stateTicks = 0;
                            return;
                        }
                        this.stopWithError("Dismounted from easel 3 times — stopping for safety.");
                        return;
                    }
                } else {
                    this.dismountedPaintingTicks = 0;
                }
            }
            this.statusText = prefix() + AutoPainter.INSTANCE.getStatusText();
            return;
        }
        // AutoPainter finished/restocked/stopped via CompletionListener callbacks.
    }

    private void beginSaveFlow(LocalPlayer player) {
        if (player == null) {
            this.cleanupAndStop("Disconnected");
            return;
        }
        if (hasEmptyMainInventorySlot(player)) {
            if (player.isPassenger()) {
                this.pendingSaveAfterMount = false;
                this.state = State.SEND_SAVE;
                this.stateTicks = 0;
            } else {
                this.pendingSaveAfterMount = true;
                this.state = State.MOUNT_EASEL;
                this.stateTicks = 0;
            }
            return;
        }
        this.saveRoomAttempts++;
        if (this.saveRoomAttempts > 2) {
            this.pendingSaveAfterMount = false;
            this.stopWithError("Inventory still full (0/36 main slots free) — skipped /artmap save '"
                    + this.activeSaveTitle + "' so artmap won't drop & despawn!");
            return;
        }
        this.queueSupplyContainers(player, ContainerPurpose.MAKE_SAVE_ROOM, State.MOUNT_EASEL);
        if (!this.pendingContainers.isEmpty()) {
            this.pendingSaveAfterMount = true;
            player.displayClientMessage(Component.literal(
                    "§e[AutoPalette] Inventory full (0/36 free) — offloading 1 dye to Supply before /artmap save..."
            ), false);
            Map<String, String> fields = new LinkedHashMap<>();
            fields.put("Painting", (this.isBatchMode ? "#" + (this.currentIndex + 1) + "/" + this.queue.size() + " · " : "") + this.currentFileName());
            fields.put("Title", this.activeSaveTitle);
            fields.put("Attempt", this.saveRoomAttempts + "/2");
            DiscordWebhookNotifier.sendAutomationLog(
                    "Freeing Slot Before Save",
                    "Main inventory is full (0/36 slots free, armor/offhand excluded). Offloading 1 item before `/artmap save`.",
                    0xFFCC33,
                    fields,
                    false
            );
            this.transitionToContainerTrip(player);
        } else {
            this.pendingSaveAfterMount = false;
            this.stopWithError("Inventory full (0/36 main slots free) — skipped /artmap save '"
                    + this.activeSaveTitle + "' so artmap won't drop & despawn! Free 1 slot and save manually.");
        }
    }

    private void tickSendSave(LocalPlayer player) {
        if (!hasEmptyMainInventorySlot(player)) {
            this.beginSaveFlow(player);
            return;
        }
        if (!player.isPassenger()) {
            this.pendingSaveAfterMount = true;
            this.state = State.MOUNT_EASEL;
            this.stateTicks = 0;
            return;
        }
        this.statusText = prefix() + "Saving '" + this.activeSaveTitle + "'...";
        player.connection.sendCommand("artmap save " + this.activeSaveTitle);
        this.state = State.WAIT_SAVE_CONFIRM;
        this.stateTicks = 0;
    }

    private void tickWaitSaveConfirm(LocalPlayer player) {
        ItemFrame frame = this.findEaselFrameNear(this.easelAnchorPos, 4.5);
        boolean saved = !player.isPassenger() && (frame == null || frame.getItem().isEmpty());
        if (!saved && !player.isPassenger() && this.stateTicks >= 10) {
            saved = true;
        }
        if (saved) {
            this.waitTicks = 6;
            AutoPaletteConfig cfg = AutoPaletteConfig.get();
            if (cfg.outputContainer != null) {
                this.queueSupplyContainers(player, ContainerPurpose.OUTPUT, State.PREPARE_NEXT);
                if (this.pendingContainers.isEmpty()) {
                    this.stopWithError("Output container is out of reach (>4.9m or wrong dimension)! Artwork is in your inventory.");
                    return;
                }
                this.afterWaitState = State.OPEN_CONTAINER;
            } else {
                this.afterWaitState = State.WAIT_BETWEEN_STEPS;
                this.advanceToNextImage(player);
                return;
            }
            this.state = State.WAIT_BETWEEN_STEPS;
            this.stateTicks = 0;
            return;
        }
        if (this.stateTicks > 50) {
            this.saveAttempt++;
            if (this.saveAttempt <= 3) {
                this.activeSaveTitle = ArtTitleFormatter.buildRetryTitle(this.basePlannedTitle, this.saveAttempt + 1);
                player.displayClientMessage(Component.literal(
                        "§e[AutoPalette] Save did not finish — retrying title '" + this.activeSaveTitle + "'..."
                ), false);
                this.state = State.SEND_SAVE;
                this.stateTicks = 0;
            } else {
                this.stopWithError("/artmap save failed after 3 retries (check title rules or permissions).");
            }
        }
    }

    private void advanceToNextImage(LocalPlayer player) {
        if (this.isBatchMode) {
            AutoPaletteConfig cfg = AutoPaletteConfig.get();
            if (this.isCustomSelectionBatch) {
                String finishedName = this.currentFileName();
                cfg.batchSelectedFiles.removeIf(s -> s != null && s.equalsIgnoreCase(finishedName));
                cfg.save();
            } else {
                cfg.batchStartIndex = (this.currentIndex + 1) < this.queue.size() ? (this.currentIndex + 1) : 0;
                cfg.save();
            }
        }
        this.currentIndex++;
        if (this.currentIndex < this.queue.size()) {
            player.displayClientMessage(Component.literal(
                    "§a[AutoPalette] Saved '" + this.activeSaveTitle + "' — advancing to #" + (this.currentIndex + 1) + "/" + this.queue.size() + "."
            ), false);
        }
        this.waitTicks = 10;
        this.afterWaitState = State.PREPARE_NEXT;
        this.state = State.WAIT_BETWEEN_STEPS;
        this.stateTicks = 0;
    }

    // =========================================================================
    // AutoPainter.CompletionListener
    // =========================================================================

    @Override
    public void onPaintingFinished(boolean completedAllPixels, int remainingPixels, Map<String, Integer> remainingMaterialCounts, String savedTitle) {
        if (!this.active) {
            return;
        }
        LocalPlayer player = this.client.player;
        this.currentPaintingTotalPasses += Math.max(1, AutoPainter.INSTANCE.getCurrentPass());
        if (savedTitle != null && !savedTitle.isBlank()) {
            this.activeSaveTitle = savedTitle;
        }
        if (!completedAllPixels && this.unmatchedRetryCount < MAX_UNMATCHED_RETRIES) {
            this.unmatchedRetryCount++;
            this.pendingSurgicalRetry = true;
            String fileName = this.currentFileName();
            if (player != null) {
                player.displayClientMessage(Component.literal(
                        "§e[AutoPalette] " + remainingPixels + " unmatched pixel(s) on '" + fileName
                                + "' — running extra repair pass (" + this.unmatchedRetryCount + "/" + MAX_UNMATCHED_RETRIES + ")..."
                ), false);
            }
            Map<String, String> fields = new LinkedHashMap<>();
            fields.put("Painting", (this.isBatchMode ? "#" + (this.currentIndex + 1) + "/" + this.queue.size() + " · " : "") + fileName);
            fields.put("Remaining", remainingPixels + " px");
            String topMats = formatTopMaterialIds(remainingMaterialCounts, 4);
            if (!topMats.isEmpty()) {
                fields.put("Top Materials", topMats);
            }
            DiscordWebhookNotifier.sendAutomationLog(
                    "Extra Repair Pass (" + this.unmatchedRetryCount + "/" + MAX_UNMATCHED_RETRIES + ")",
                    "Retrying unmatched pixels before saving.",
                    0xFFCC33,
                    fields,
                    false
            );
            this.statusText = prefix() + "Repairing " + this.unmatchedRetryCount + "/" + MAX_UNMATCHED_RETRIES + " (" + remainingPixels + " px)";
            this.waitTicks = 20;
            this.afterWaitState = State.MOUNT_EASEL;
            this.state = State.WAIT_BETWEEN_STEPS;
            this.stateTicks = 0;
            return;
        }

        if (!completedAllPixels) {
            String fileName = this.currentFileName();
            String errEntry = formatUnmatchedErrorEntry(
                    this.currentIndex + 1, fileName, this.activeSaveTitle, remainingPixels, remainingMaterialCounts
            );
            this.batchErrors.add(errEntry);
            this.currentPaintingUnmatchedRemaining = remainingPixels;
            this.pendingSurgicalRetry = false;
            if (player != null) {
                player.displayClientMessage(Component.literal(
                        "§e[AutoPalette] '" + fileName + "' still has " + remainingPixels
                                + " unmatched pixel(s) after " + MAX_UNMATCHED_RETRIES
                                + " extra tries — saving & logging error, continuing."
                ), false);
            }
        } else {
            this.currentPaintingUnmatchedRemaining = 0;
            this.pendingSurgicalRetry = false;
        }

        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        long elapsedMs = this.currentPaintingStartMillis > 0L
                ? Math.max(0L, System.currentTimeMillis() - this.currentPaintingStartMillis)
                : AutoPainter.INSTANCE.getActiveElapsedMillis();
        if (elapsedMs >= 2000L) {
            this.completedPaintingDurationsMs.add(elapsedMs);
            if (completedAllPixels) {
                EtaPredictor.recordCompletedPainting(ArtMapCache.CANVAS_SIZES[cfg.canvasSizeIndex], elapsedMs);
            }
        }
        int remainingAfterCurrent = this.isBatchMode ? Math.max(0, this.queue.size() - (this.currentIndex + 1)) : 0;
        long batchEtaMs = remainingAfterCurrent > 0
                ? EtaPredictor.estimateBatchRemainingMillis(
                        0L,
                        remainingAfterCurrent,
                        this.completedPaintingDurationsMs,
                        elapsedMs,
                        PER_TILE_OVERHEAD_MS
                )
                : -1L;
        DitherEngine.DitheringMode mode = DitherEngine.DitheringMode.byId(cfg.ditheringModeId);
        int res = ArtMapCache.CANVAS_SIZES[cfg.canvasSizeIndex];
        int pixels = this.currentPaintingInitialPixels > 0 ? this.currentPaintingInitialPixels : (res * res);
        DiscordWebhookNotifier.sendFinished(
                this.currentFileName(),
                res,
                mode.displayName,
                pixels,
                Math.max(1, this.currentPaintingTotalPasses),
                elapsedMs,
                this.getPlayerName(),
                this.getServerName(),
                this.activeSaveTitle,
                AutoPainter.INSTANCE.getActiveEngineSummary(),
                this.isBatchMode ? "#" + (this.currentIndex + 1) + "/" + this.queue.size() : "",
                this.currentPaintingUnmatchedRemaining,
                batchEtaMs
        );

        if (this.isBatchMode && this.queue.size() >= 2 && cfg.discordProgressIntervalPercent > 0) {
            int doneInRun = (this.currentIndex - this.batchInitialStartIndex) + 1;
            int totalInRun = Math.max(1, this.queue.size() - this.batchInitialStartIndex);
            int batchPct = (doneInRun * 100) / totalInRun;
            int batchMilestone = this.batchMilestoneTracker.checkProgressMilestone(
                    batchPct, cfg.discordProgressIntervalPercent, System.currentTimeMillis(), 0L
            );
            if (batchMilestone > 0 && doneInRun < totalInRun) {
                DiscordWebhookNotifier.sendBatchMilestone(
                        batchMilestone,
                        doneInRun,
                        totalInRun,
                        this.getActiveElapsedMillis(),
                        batchEtaMs,
                        this.batchErrors.size(),
                        this.getPlayerName(),
                        this.getServerName()
                );
            }
        }

        if (this.isBatchMode || cfg.autoSave || cfg.outputContainer != null) {
            this.saveAttempt = 0;
            this.beginSaveFlow(player);
        } else {
            if (!this.batchErrors.isEmpty() && player != null) {
                player.displayClientMessage(Component.literal("§e[AutoPalette] Completed with warning:"), false);
                for (String err : this.batchErrors) {
                    player.displayClientMessage(Component.literal("§c  • " + err), false);
                }
            }
            this.active = false;
            this.state = State.IDLE;
            this.statusText = this.batchErrors.isEmpty() ? "Finished" : "Finished (warn)";
            SessionAlertHelper.playSuccessSound();
            SessionAlertHelper.updateSnapshotFromActiveJobs();
        }
    }

    @Override
    public void onNeedsRestock(Map<String, Integer> remainingMaterialCounts) {
        if (!this.active) {
            return;
        }
        LocalPlayer player = this.client.player;
        if (player == null) {
            this.cleanupAndStop("Disconnected");
            return;
        }
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        if (cfg.supplyContainers.isEmpty()) {
            this.stopWithError("Missing materials (bind Supply containers in Auto tab): " + remainingMaterialCounts.keySet());
            return;
        }
        String sig = remainingMaterialCounts.toString();
        if (sig.equals(this.lastRestockSignature)) {
            this.restockRepeatsForState++;
            if (this.restockRepeatsForState >= 2) {
                this.stopWithError("No progress after restock — missing materials: " + remainingMaterialCounts.keySet());
                return;
            }
        } else {
            this.lastRestockSignature = sig;
            this.restockRepeatsForState = 0;
        }

        this.midPaintingRestock = true;
        this.currentRequiredMap = ContainerTransferPlanner.computeRequiredItems(
                remainingMaterialCounts, cfg.infinitePaint, false
        );
        this.currentNeedBlankCanvas = false;
        this.queueSupplyContainers(player, ContainerPurpose.SUPPLY, State.MOUNT_EASEL);
        if (this.pendingContainers.isEmpty()) {
            this.stopWithError("Supply containers out of reach for mid-painting restock!");
            return;
        }
        player.displayClientMessage(Component.literal(
                "§d[AutoPalette] Restocking remaining " + remainingMaterialCounts.size() + " material(s)..."
        ), false);
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("Painting", (this.isBatchMode ? "#" + (this.currentIndex + 1) + "/" + this.queue.size() + " · " : "") + this.currentFileName());
        String sample = formatTopMaterialIds(remainingMaterialCounts, 6);
        fields.put("Materials (" + remainingMaterialCounts.size() + ")", sample.isEmpty() ? "?" : sample);
        DiscordWebhookNotifier.sendAutomationLog(
                "Mid-Painting Restock",
                "Fetching remaining materials from bound Supply containers.",
                0x3498DB,
                fields,
                false
        );
        this.transitionToContainerTrip(player);
    }

    @Override
    public void onPaintingStopped(String reason) {
        if (!this.active) {
            return;
        }
        String stopReason = reason == null ? "Stopped" : reason;
        String fileName = this.currentFileName();
        String batchLabel = this.getBatchProgressLabel();
        long elapsedMs = this.getActiveElapsedMillis();
        int donePx = AutoPainter.INSTANCE.getCompletedPixels();
        int totalPx = AutoPainter.INSTANCE.getTotalPixels();
        String playerName = this.getPlayerName();
        String serverName = this.getServerName();
        this.cleanupAndStop(stopReason);
        DiscordWebhookNotifier.sendStopped(fileName, stopReason, donePx, totalPx, elapsedMs, batchLabel, playerName, serverName);
        SessionAlertHelper.playAlertSound();
    }

    // =========================================================================
    // HUD Overlay
    // =========================================================================

    public void renderHud(GuiGraphics context, DeltaTracker delta) {
        if (this.client.player == null || this.client.screen != null) {
            return;
        }
        String text = null;
        int accent = 0xFFEE88FF;
        int barPct = -1;
        boolean barPaused = false;
        if (ContainerPicker.INSTANCE.getMode() == ContainerPicker.PickMode.SUPPLY) {
            text = "§d[Pick Supply] §fRight-click chests to toggle · §eH§f to finish";
            accent = 0xFF55FF88;
        } else if (ContainerPicker.INSTANCE.getMode() == ContainerPicker.PickMode.OUTPUT) {
            text = "§d[Pick Output] §fRight-click chest for finished art · §eH§f to cancel";
            accent = 0xFFFFDD55;
        } else if (this.active) {
            String etaSuffix = "";
            if (this.state == State.PAINTING && AutoPainter.INSTANCE.isActive()) {
                long pEta = this.getCurrentPaintingEtaMillis();
                if (pEta >= 0L) {
                    etaSuffix += " §8| §bETA ~" + EtaPredictor.formatEtaShort(pEta);
                }
                if (this.isBatchMode && this.queue.size() > 1) {
                    long bEta = this.getBatchRemainingEtaMillis();
                    if (bEta > 0L) {
                        etaSuffix += " §7· Batch ~" + EtaPredictor.formatEtaShort(bEta);
                    }
                }
            } else if (this.isBatchMode) {
                long bEta = this.getBatchRemainingEtaMillis();
                if (bEta > 0L) {
                    etaSuffix += " §8| §bBatch ~" + EtaPredictor.formatEtaShort(bEta);
                }
            }
            text = "§dAutoPalette §f" + this.statusText + etaSuffix + " §8[J/K]";
            accent = this.paused ? 0xFFFFCC33 : 0xFFEE88FF;
            barPct = this.getOverallProgressPercent();
            barPaused = this.paused;
        } else if (AutoPainter.INSTANCE.isActive()) {
            long pEta = AutoPainter.INSTANCE.getEstimatedRemainingMillis();
            String etaSuffix = pEta >= 0L ? " §8| §bETA ~" + EtaPredictor.formatEtaShort(pEta) : "";
            text = "§dAutoPalette §f" + AutoPainter.INSTANCE.getStatusText() + etaSuffix + " §8[J/K]";
            accent = AutoPainter.INSTANCE.isPaused() ? 0xFFFFCC33 : 0xFFEE88FF;
            barPct = AutoPainter.INSTANCE.getProgressPercent();
            barPaused = AutoPainter.INSTANCE.isPaused();
        }
        if (text == null) {
            return;
        }
        int sw = this.client.getWindow().getGuiScaledWidth();
        int w = this.client.font.width(text) + 14;
        int x = (sw - w) / 2;
        int y = 6;
        int h = barPct >= 0 ? 17 : 16;
        context.fill(x, y, x + w, y + h, 0xAA101012);
        drawOutline(context, x, y, w, h, (accent & 0x00FFFFFF) | 0x88000000);
        context.drawCenteredString(this.client.font, text, sw / 2, y + 4, 0xFFFFFFFF);
        if (barPct >= 0) {
            int clamped = Math.max(0, Math.min(100, barPct));
            int innerW = Math.max(1, w - 2);
            int fillW = (innerW * clamped) / 100;
            context.fill(x + 1, y + h - 3, x + w - 1, y + h - 1, 0x44000000);
            if (fillW > 0) {
                context.fill(x + 1, y + h - 3, x + 1 + fillW, y + h - 1, barPaused ? 0xFFFFCC33 : 0xFF44EE66);
            }
        }
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private String prefix() {
        return this.isBatchMode ? "[" + (this.currentIndex + 1) + "/" + this.queue.size() + "] " : "";
    }

    private ItemFrame findEaselFrameNear(BlockPos anchor, double radius) {
        if (this.client.level == null || this.client.player == null) {
            return null;
        }
        AABB box = anchor != null
                ? new AABB(anchor).inflate(2.0)
                : this.client.player.getBoundingBox().inflate(radius);
        List<ItemFrame> frames = this.client.level.getEntitiesOfClass(
                ItemFrame.class,
                box,
                f -> f.getItem().isEmpty() || f.getItem().getItem() == Items.FILLED_MAP
        );
        if (frames.isEmpty()) {
            return null;
        }
        Vec3 ref = anchor != null ? Vec3.atCenterOf(anchor) : this.client.player.position();
        ItemFrame best = null;
        double bestDist = Double.MAX_VALUE;
        for (ItemFrame f : frames) {
            double d = f.position().distanceToSqr(ref);
            // Slightly prefer frames already holding a map if equidistant
            if (f.getItem().getItem() == Items.FILLED_MAP) {
                d -= 0.05;
            }
            if (d < bestDist) {
                bestDist = d;
                best = f;
            }
        }
        return best;
    }

    private byte[] getLiveMapColors(ItemFrame frame) {
        if (frame == null || this.client.level == null) {
            return null;
        }
        MapId mapId = frame.getItem().get(DataComponents.MAP_ID);
        if (mapId == null) {
            return null;
        }
        MapItemSavedData data = this.client.level.getMapData(mapId);
        return data != null ? data.colors : null;
    }

    private void snapshotExistingMaps(LocalPlayer player) {
        for (int i = 0; i < 36; i++) {
            int id = getMapIdOf(player.getInventory().getItem(i));
            if (id >= 0) this.preExistingMapIds.add(id);
        }
        int offId = getMapIdOf(player.getOffhandItem());
        if (offId >= 0) this.preExistingMapIds.add(offId);
    }

    private static int getMapIdOf(ItemStack stack) {
        if (stack.isEmpty() || stack.getItem() != Items.FILLED_MAP) {
            return -1;
        }
        MapId id = stack.get(DataComponents.MAP_ID);
        return id != null ? id.id() : -1;
    }

    public static boolean isBlankCanvasStack(ItemStack stack, boolean allowPlainPaperOrMap) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        if (stack.getItem() != Items.PAPER && stack.getItem() != Items.MAP) {
            return false;
        }
        if (allowPlainPaperOrMap) {
            return true;
        }
        if (stack.getHoverName().getString().toLowerCase(Locale.ROOT).contains("canvas")) {
            return true;
        }
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore != null) {
            for (Component line : lore.lines()) {
                if (line.getString().toLowerCase(Locale.ROOT).contains("canvas")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isFinishedArtworkStack(ItemStack stack) {
        if (stack == null || stack.isEmpty() || stack.getItem() != Items.FILLED_MAP) {
            return false;
        }
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore != null) {
            for (Component line : lore.lines()) {
                if (line.getString().toLowerCase(Locale.ROOT).contains("artwork")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasOffhandBlankCanvas(LocalPlayer player) {
        return isBlankCanvasStack(player.getOffhandItem(), true);
    }

    private static int findBlankCanvasInInventory(LocalPlayer player) {
        for (int i = 0; i < 36; i++) {
            if (isBlankCanvasStack(player.getInventory().getItem(i), false)) {
                return i;
            }
        }
        return -1;
    }

    private static int chooseEmptyHotbarSlot(LocalPlayer player) {
        for (int s = 8; s >= 0; s--) {
            if (player.getInventory().getItem(s).isEmpty()) {
                return s;
            }
        }
        return 8;
    }

    private static Map<String, Integer> countInventoryItems(LocalPlayer player) {
        Map<String, Integer> counts = new HashMap<>();
        for (int i = 0; i < 36; i++) {
            ItemStack s = player.getInventory().getItem(i);
            if (s.isEmpty()) continue;
            String id = BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
            counts.merge(id, s.getCount(), Integer::sum);
        }
        return counts;
    }

    private static Set<String> getAllPaletteItemIds() {
        Set<String> ids = new HashSet<>();
        for (ArtMapPalette.PaletteEntry e : ArtMapPalette.getInstance().getBaseEntries()) {
            if (e.itemId != null && !e.itemId.isEmpty()) {
                ids.add(e.itemId);
            }
        }
        return ids;
    }

    private List<ContainerTransferPlanner.SlotSnapshot> buildSlotSnapshots(AbstractContainerMenu menu) {
        int total = menu.slots.size();
        int containerSize = Math.max(0, total - 36);
        List<ContainerTransferPlanner.SlotSnapshot> list = new ArrayList<>(total);
        for (int i = 0; i < total; i++) {
            Slot slot = menu.slots.get(i);
            ItemStack s = slot.getItem();
            boolean isPlayer = i >= containerSize;
            String id = s.isEmpty() ? "" : BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
            list.add(new ContainerTransferPlanner.SlotSnapshot(
                    i,
                    id,
                    s.isEmpty() ? 0 : s.getCount(),
                    isPlayer,
                    isBlankCanvasStack(s, false),
                    isFinishedArtworkStack(s),
                    getMapIdOf(s)
            ));
        }
        return list;
    }

    private void returnCarriedItemSafely(LocalPlayer player, AbstractContainerMenu menu) {
        if (menu.getCarried().isEmpty()) {
            return;
        }
        int total = menu.slots.size();
        // Prefer an empty container or player slot so cursor item is NEVER dropped
        for (int i = 0; i < total; i++) {
            if (menu.slots.get(i).getItem().isEmpty()) {
                this.client.gameMode.handleInventoryMouseClick(menu.containerId, i, 0, ClickType.PICKUP, player);
                if (menu.getCarried().isEmpty()) {
                    return;
                }
            }
        }
    }

    private static Direction closestFaceToward(Vec3 blockCenter, Vec3 eyePos) {
        double dx = eyePos.x - blockCenter.x;
        double dy = eyePos.y - blockCenter.y;
        double dz = eyePos.z - blockCenter.z;
        double ax = Math.abs(dx);
        double ay = Math.abs(dy);
        double az = Math.abs(dz);
        if (ay >= ax && ay >= az) {
            return dy >= 0 ? Direction.UP : Direction.DOWN;
        }
        if (ax >= az) {
            return dx >= 0 ? Direction.EAST : Direction.WEST;
        }
        return dz >= 0 ? Direction.SOUTH : Direction.NORTH;
    }

    private static void snapLookToward(LocalPlayer player, Vec3 target) {
        Vec3 eye = player.getEyePosition();
        double dx = target.x - eye.x;
        double dy = target.y - eye.y;
        double dz = target.z - eye.z;
        double distXZ = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Mth.atan2(dz, dx) * (180.0 / Math.PI)) - 90.0f;
        float pitch = (float) -(Mth.atan2(dy, distXZ) * (180.0 / Math.PI));
        player.setYRot(yaw);
        player.setXRot(pitch);
        player.connection.send(new ServerboundMovePlayerPacket.Rot(
                yaw, pitch, player.onGround(), player.horizontalCollision
        ));
    }

    private static void drawOutline(GuiGraphics context, int x, int y, int w, int h, int color) {
        if (w <= 0 || h <= 0) return;
        context.fill(x, y, x + w, y + 1, color);
        if (h > 1) context.fill(x, y + h - 1, x + w, y + h, color);
        if (h > 2) {
            context.fill(x, y + 1, x + 1, y + h - 1, color);
            if (w > 1) context.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
        }
    }
}
