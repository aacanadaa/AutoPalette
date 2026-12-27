/* Port changes for Minecraft 26.2: Copyright (c) 2026 NeonDev.
   MIT terms: LICENSE-NeonDev-MIT; original work: Apache 2.0. */
package com.example.autopalette.client.painter;

import com.example.autopalette.client.automation.ArtTitleFormatter;
import com.example.autopalette.client.automation.BatchAutomationManager;
import com.example.autopalette.client.automation.EtaPredictor;
import com.example.autopalette.client.config.AutoPaletteConfig;
import com.example.autopalette.client.palette.ArtMapPalette;
import com.example.autopalette.client.util.DiscordWebhookNotifier;
import com.example.autopalette.client.util.MaterialHighlighter;
import com.example.autopalette.client.util.ProgressMilestoneTracker;
import com.example.autopalette.client.util.SessionAlertHelper;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.phys.Vec3;

public class AutoPainter {
    public static final AutoPainter INSTANCE = new AutoPainter();

    public interface CompletionListener {
        void onPaintingFinished(boolean completedAllPixels, int remainingPixels, Map<String, Integer> remainingMaterialCounts, String savedTitle);

        void onNeedsRestock(Map<String, Integer> remainingMaterialCounts);

        void onPaintingStopped(String reason);
    }

    private static final int MAX_PASSES = 10;
    private static final int SURGICAL_REPAIR_THRESHOLD = 64;
    private static final int SURGICAL_REPAIR_PASS_START = 5;
    private static final int MAX_SURGICAL_RETRY_PASSES = 3;
    private static final long BUCKET_PRE_CLICK_MS = 380L;
    private static final long BUCKET_VERIFY_WAIT_MS = 500L;
    private static final long VERIFY_PASS_WAIT_NANOS = 750_000_000L; // 15 ticks
    private static final long TURBO_CLOCK_PERIOD_MS = 3L;

    private final Minecraft client = Minecraft.getInstance();
    private final ScheduledExecutorService turboClockExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "AutoPalette-TurboClock");
        t.setDaemon(true);
        return t;
    });
    private ScheduledFuture<?> turboClockFuture = null;
    private final AtomicBoolean pumpQueued = new AtomicBoolean(false);

    private boolean active = false;
    private boolean paused = false;

    private AdaptivePaceController paceController = new AdaptivePaceController(AdaptivePaceController.SpeedMode.TURBO_AUTO, 0, 4);
    private int delayTicks = 0;
    private int turboClicksPerTick = 4;
    private boolean turboFlowLines = true;
    private boolean turboBucketFill = true;
    private boolean smoothRotation = false;
    private float maxRotationSpeed = 30.0f;
    private String paintOrder = "Turbo-Optimized";
    private boolean autoVerify = true;
    private boolean autoSave = false;
    private String saveName = "";
    private boolean allowPartialInventory = false;
    private boolean externalSaveHandled = false;
    private boolean forceSurgicalMode = false;
    private CompletionListener completionListener = null;

    // Job metadata for progress & Discord webhooks
    private String jobImageName = "Artwork";
    private String jobDitheringName = "Unknown";
    private int jobResolution = 32;
    private long jobStartMillis = 0L;
    private long pausedAccumulatedMillis = 0L;
    private long pauseStartedMillis = 0L;
    private long passStartActiveMillis = 0L;
    private int totalClicksThisPass = 0;
    private int completedClicksThisPass = 0;
    private int totalPixelsThisPass = 0;
    private int completedPixelsThisPass = 0;
    private int totalPixelsOverallInitial = 0;
    private int currentPass = 1;
    private int lastPassRemaining = Integer.MAX_VALUE;
    private int stagnantPasses = 0;
    private int flowClicksSavedThisPass = 0;

    // Progress milestones & stall watchdog
    private final ProgressMilestoneTracker milestoneTracker = new ProgressMilestoneTracker();
    private int lastConfirmedPixelsCount = 0;
    private long lastCanvasProgressMs = 0L;
    private int clicksSentSinceProgress = 0;
    private boolean stallAlertSent = false;

    private final Deque<TurboStrokePlanner.StrokeOp> stepQueue = new ArrayDeque<>();
    private long waitUntilNanos = 0L;
    private long equipReadyNanos = 0L;
    private int lastEquippedHotbarSlot = -1;
    private boolean skipRemainingFlowChain = false;
    private boolean hasSentRotation = false;
    private float lastSentYaw = 0.0f;
    private float lastSentPitch = 0.0f;

    // Phase 0 Paint Bucket pre-fill state
    private enum BucketPhase {
        NONE,
        EQUIP_DYE,
        SWAP_TO_OFFHAND,
        EQUIP_BUCKET,
        CLICK_BUCKET,
        WAIT_VERIFY,
        SELECT_RETURN_SLOT,
        SWAP_BACK,
        REBUILD_MAIN_PASS
    }

    private BucketPhase bucketPhase = BucketPhase.NONE;
    private TurboStrokePlanner.BucketFillPlan activeBucketPlan = null;
    private boolean bucketOffhandSwapped = false;
    private int bucketOffhandReturnSlot = -1;
    private long bucketVerifyAtNanos = 0L;

    private String statusMessage = "Idle";
    private String missingItemName = null;
    private ArtMapPalette.MappedColor[][] targetColors = new ArtMapPalette.MappedColor[32][32];
    private ItemFrame activeCanvas = null;
    private Direction canvasFacing = Direction.NORTH;

    private static float[][][] eastRotations = null;
    private static float[][][] westRotations = null;
    private static float[][][] northRotations = null;
    private static float[][][] southRotations = null;

    private AutoPainter() {
    }

    public boolean isActive() {
        return this.active;
    }

    public boolean isPaused() {
        return this.active && this.paused;
    }

    public int getCurrentPass() {
        return this.currentPass;
    }

    public int getCompletedClicks() {
        return this.completedClicksThisPass;
    }

    public int getTotalClicks() {
        return this.totalClicksThisPass;
    }

    public int getCompletedPixels() {
        return Math.min(this.totalPixelsThisPass, this.completedPixelsThisPass);
    }

    public int getTotalPixels() {
        return this.totalPixelsThisPass;
    }

    public String getJobImageName() {
        return this.jobImageName;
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

    public double getPixelsPerSecond() {
        if (!this.active || this.paused) {
            return 0.0;
        }
        return this.paceController.getPixelsPerSecond(System.nanoTime());
    }

    public double getPixelsPerTick() {
        if (!this.active || this.paused) {
            return 0.0;
        }
        return this.paceController.getPixelsPerTick(System.nanoTime());
    }

    public String getActiveEngineSummary() {
        return this.paceController.getEngineSummary();
    }

    public long getActiveElapsedMillis() {
        if (this.jobStartMillis <= 0L) {
            return 0L;
        }
        long now = System.currentTimeMillis();
        long activePause = (this.paused && this.pauseStartedMillis > 0L) ? Math.max(0L, now - this.pauseStartedMillis) : 0L;
        return Math.max(0L, now - this.jobStartMillis - this.pausedAccumulatedMillis - activePause);
    }

    public long getEstimatedRemainingMillis() {
        if (!this.active) {
            return -1L;
        }
        long intervalNanos = this.paceController.getEffectivePointIntervalMs() * 1_000_000L;
        boolean includeVerifyTail = this.autoVerify && this.currentPass == 1 && !this.forceSurgicalMode;
        long passElapsedMs = Math.max(0L, this.getActiveElapsedMillis() - this.passStartActiveMillis);
        return EtaPredictor.estimateRemainingMillis(
                this.completedClicksThisPass,
                this.totalClicksThisPass,
                passElapsedMs,
                intervalNanos,
                includeVerifyTail
        );
    }

    public int getTotalPixelsOverallInitial() {
        return this.totalPixelsOverallInitial;
    }

    public void togglePause() {
        if (!this.active) {
            return;
        }
        this.paused = !this.paused;
        this.statusMessage = this.paused ? "Paused" : "Painting...";
        if (this.paused) {
            this.pauseStartedMillis = System.currentTimeMillis();
            this.stopTurboClock();
        } else {
            if (this.pauseStartedMillis > 0L) {
                this.pausedAccumulatedMillis += Math.max(0L, System.currentTimeMillis() - this.pauseStartedMillis);
                this.pauseStartedMillis = 0L;
            }
            this.startTurboClockIfNeeded();
        }
        if (this.client.player != null) {
            this.client.player.displayClientMessage(Component.literal(this.paused ? "§eAutoPalette paused." : "§aAutoPalette resumed."), false);
        }
    }

    public void startPainting(
            ArtMapPalette.MappedColor[][] colors,
            int delay,
            boolean smooth,
            float rotSpeed,
            String order,
            boolean verify,
            boolean autoSave,
            String saveName
    ) {
        startPainting(colors, "DELAY", delay, 1, false, false, smooth, rotSpeed, order, verify, autoSave, saveName, "Artwork", "Unknown");
    }

    public void startPainting(
            ArtMapPalette.MappedColor[][] colors,
            int delay,
            boolean smooth,
            float rotSpeed,
            String order,
            boolean verify,
            boolean autoSave,
            String saveName,
            String imageName,
            String ditheringName
    ) {
        startPainting(colors, "DELAY", delay, 1, false, false, smooth, rotSpeed, order, verify, autoSave, saveName, imageName, ditheringName);
    }

    public void startPaintingAutomated(
            ArtMapPalette.MappedColor[][] colors,
            String speedModeId,
            int delay,
            int turboClicksPerTick,
            boolean turboFlowLines,
            boolean turboBucketFill,
            boolean smooth,
            float rotSpeed,
            String order,
            boolean verify,
            boolean autoSave,
            String saveName,
            String imageName,
            String ditheringName,
            boolean allowPartialInventory,
            boolean externalSaveHandled,
            CompletionListener listener
    ) {
        startPaintingAutomated(colors, speedModeId, delay, turboClicksPerTick, turboFlowLines, turboBucketFill,
                smooth, rotSpeed, order, verify, autoSave, saveName, imageName, ditheringName,
                allowPartialInventory, externalSaveHandled, false, listener);
    }

    public void startPaintingAutomated(
            ArtMapPalette.MappedColor[][] colors,
            String speedModeId,
            int delay,
            int turboClicksPerTick,
            boolean turboFlowLines,
            boolean turboBucketFill,
            boolean smooth,
            float rotSpeed,
            String order,
            boolean verify,
            boolean autoSave,
            String saveName,
            String imageName,
            String ditheringName,
            boolean allowPartialInventory,
            boolean externalSaveHandled,
            boolean forceSurgical,
            CompletionListener listener
    ) {
        this.allowPartialInventory = allowPartialInventory;
        this.externalSaveHandled = externalSaveHandled;
        this.forceSurgicalMode = forceSurgical;
        this.completionListener = listener;
        startPaintingInternal(colors, speedModeId, delay, turboClicksPerTick, turboFlowLines, turboBucketFill,
                smooth, rotSpeed, order, verify, autoSave, saveName, imageName, ditheringName);
    }

    public void startPainting(
            ArtMapPalette.MappedColor[][] colors,
            String speedModeId,
            int delay,
            int turboClicksPerTick,
            boolean turboFlowLines,
            boolean turboBucketFill,
            boolean smooth,
            float rotSpeed,
            String order,
            boolean verify,
            boolean autoSave,
            String saveName,
            String imageName,
            String ditheringName
    ) {
        this.allowPartialInventory = false;
        this.externalSaveHandled = false;
        this.forceSurgicalMode = false;
        this.completionListener = null;
        startPaintingInternal(colors, speedModeId, delay, turboClicksPerTick, turboFlowLines, turboBucketFill,
                smooth, rotSpeed, order, verify, autoSave, saveName, imageName, ditheringName);
    }

    private void startPaintingInternal(
            ArtMapPalette.MappedColor[][] colors,
            String speedModeId,
            int delay,
            int turboClicksPerTick,
            boolean turboFlowLines,
            boolean turboBucketFill,
            boolean smooth,
            float rotSpeed,
            String order,
            boolean verify,
            boolean autoSave,
            String saveName,
            String imageName,
            String ditheringName
    ) {
        if (this.client.player == null || this.client.level == null) {
            this.clearAutomationHooks();
            return;
        }
        if (colors == null || colors.length == 0 || colors[0] == null || colors.length != colors[0].length) {
            this.client.player.displayClientMessage(Component.literal("§cNo valid image loaded to draw!"), false);
            CompletionListener cb = this.completionListener;
            this.clearAutomationHooks();
            if (cb != null) cb.onPaintingStopped("No valid image loaded");
            return;
        }
        int res = colors.length;
        if (res != 32 && res != 64 && res != 128) {
            this.client.player.displayClientMessage(Component.literal("§cUnsupported canvas resolution: " + res), false);
            CompletionListener cb = this.completionListener;
            this.clearAutomationHooks();
            if (cb != null) cb.onPaintingStopped("Unsupported canvas resolution: " + res);
            return;
        }
        this.activeCanvas = this.findEaselCanvas();
        if (this.activeCanvas == null) {
            this.statusMessage = "No canvas found";
            this.client.player.displayClientMessage(Component.literal("§cCould not find ArtMap canvas! Please sit on the easel."), false);
            CompletionListener cb = this.completionListener;
            this.clearAutomationHooks();
            if (cb != null) cb.onPaintingStopped("No canvas found");
            return;
        }

        // Cache facing once at start so verification passes never drift if the player shifts camera.
        // In automated mode derive facing directly from the easel ItemFrame orientation.
        Direction frameFacing = facingFromCanvas(this.activeCanvas);
        this.canvasFacing = (this.externalSaveHandled && frameFacing != null)
                ? frameFacing
                : this.client.player.getDirection();
        this.loadRotationsIfNeeded();

        AdaptivePaceController.SpeedMode mode = AdaptivePaceController.SpeedMode.byId(speedModeId);
        this.delayTicks = Math.max(0, delay);
        this.turboClicksPerTick = Math.max(1, turboClicksPerTick);
        this.turboFlowLines = turboFlowLines;
        this.turboBucketFill = turboBucketFill;
        this.smoothRotation = mode == AdaptivePaceController.SpeedMode.DELAY && smooth;
        this.maxRotationSpeed = Math.max(5.0f, rotSpeed);
        this.paintOrder = order == null ? "Turbo-Optimized" : order;
        this.autoVerify = verify;
        this.autoSave = autoSave;
        this.saveName = saveName == null ? "" : saveName;
        this.jobImageName = (imageName == null || imageName.isBlank()) ? "Artwork" : imageName;
        this.jobDitheringName = (ditheringName == null || ditheringName.isBlank()) ? "Unknown" : ditheringName;
        this.jobResolution = res;
        this.jobStartMillis = System.currentTimeMillis();
        this.pausedAccumulatedMillis = 0L;
        this.pauseStartedMillis = 0L;
        this.passStartActiveMillis = 0L;
        this.targetColors = colors;

        this.paceController = new AdaptivePaceController(mode, this.delayTicks, this.turboClicksPerTick);
        this.stepQueue.clear();
        this.waitUntilNanos = 0L;
        this.equipReadyNanos = 0L;
        this.lastEquippedHotbarSlot = -1;
        this.skipRemainingFlowChain = false;
        this.hasSentRotation = false;
        this.bucketPhase = BucketPhase.NONE;
        this.activeBucketPlan = null;
        this.bucketOffhandSwapped = false;
        this.bucketOffhandReturnSlot = -1;
        this.bucketVerifyAtNanos = 0L;
        this.currentPass = 1;
        this.stagnantPasses = 0;
        this.missingItemName = null;
        this.paused = false;

        byte[] liveColors = this.getLiveMapColors();
        int initialRemaining = TurboStrokePlanner.countRemainingPixels(
                this.targetColors, liveColors, this.jobResolution, ArtMapPalette.getInstance()
        );
        if (initialRemaining == 0) {
            this.statusMessage = "Finished (already matched)";
            this.client.player.displayClientMessage(Component.literal("§aDrawing completed! Canvas already matches image."), false);
            CompletionListener cb = this.completionListener;
            String title = this.resolveSaveTitle();
            this.clearAutomationHooks();
            if (cb != null) {
                cb.onPaintingFinished(true, 0, Map.of(), title);
            }
            return;
        }
        this.lastPassRemaining = initialRemaining;
        this.totalPixelsOverallInitial = initialRemaining;

        // Check optional Phase 0 Paint Bucket pre-fill in Turbo mode (skip during surgical repair retries)
        if (!this.forceSurgicalMode && this.paceController.isTurboActive() && this.turboBucketFill && liveColors != null) {
            boolean hasBucket = this.findItemInInventory("minecraft:bucket") != -1;
            if (hasBucket) {
                TurboStrokePlanner.BucketFillPlan plan = TurboStrokePlanner.planBucketPreFill(
                        this.targetColors,
                        liveColors,
                        this.jobResolution,
                        true,
                        id -> this.findItemInInventory(id) != -1,
                        ArtMapPalette.getInstance()
                );
                if (plan != null) {
                    this.activeBucketPlan = plan;
                    this.bucketPhase = BucketPhase.EQUIP_DYE;
                }
            }
        }

        if (this.bucketPhase == BucketPhase.NONE) {
            this.planAndLoadPass(liveColors, this.forceSurgicalMode);
            if (this.allowPartialInventory && this.totalClicksThisPass == 0) {
                this.triggerNeedsRestock(liveColors);
                return;
            }
        } else {
            this.totalPixelsThisPass = initialRemaining;
            this.completedPixelsThisPass = 0;
            this.totalClicksThisPass = 1;
            this.completedClicksThisPass = 0;
            this.client.player.displayClientMessage(Component.literal(
                    "§d[Turbo] Testing Phase 0 bucket pre-fill (~" + this.activeBucketPlan.estimatedGain + " px gain)..."
            ), false);
        }

        long startedNowMs = System.currentTimeMillis();
        this.milestoneTracker.resetForNewPainting(startedNowMs);
        if (!this.externalSaveHandled) {
            this.milestoneTracker.resetSession(startedNowMs);
            SessionAlertHelper.markRunStarted();
        }
        this.lastConfirmedPixelsCount = 0;
        this.lastCanvasProgressMs = startedNowMs;
        this.clicksSentSinceProgress = 0;
        this.stallAlertSent = false;

        this.active = true;
        this.statusMessage = this.forceSurgicalMode ? "Repairing..." : "Painting...";
        this.startTurboClockIfNeeded();
        SessionAlertHelper.updateSnapshotFromActiveJobs();

        String speedTag = this.paceController.isTurboActive()
                ? " §d[TURBO " + (mode == AdaptivePaceController.SpeedMode.TURBO_AUTO ? "AUTO" : this.turboClicksPerTick + "x/t") + "]§a"
                : "";
        String savedTag = this.flowClicksSavedThisPass > 0
                ? " (flow saved " + this.flowClicksSavedThisPass + " clicks)"
                : "";
        this.client.player.displayClientMessage(Component.literal(
                (this.forceSurgicalMode ? "§eStarting surgical repair pass" : "§aStarting ArtMap Auto-Draw")
                        + speedTag + " (" + this.totalPixelsThisPass + " px, " + this.totalClicksThisPass + " clicks" + savedTag + ")..."
        ), false);
    }

    private void planAndLoadPass(byte[] liveColors, boolean surgicalRepairMode) {
        this.passStartActiveMillis = this.getActiveElapsedMillis();
        boolean allowFlow = this.paceController.isTurboActive()
                && this.turboFlowLines
                && this.paceController.isFlowSupported()
                && !surgicalRepairMode;
        boolean reserveCalibration = this.currentPass == 1 && !this.forceSurgicalMode && this.paceController.isTurboActive();
        Predicate<String> filter = this.allowPartialInventory ? (id -> this.findItemInInventory(id) != -1) : null;

        TurboStrokePlanner.PassPlan plan = TurboStrokePlanner.planPass(
                this.targetColors,
                liveColors,
                this.jobResolution,
                this.paintOrder,
                allowFlow,
                surgicalRepairMode,
                reserveCalibration,
                filter,
                ArtMapPalette.getInstance()
        );
        this.stepQueue.clear();
        this.stepQueue.addAll(plan.ops);
        this.skipRemainingFlowChain = false;
        if (this.autoVerify || this.allowPartialInventory) {
            this.stepQueue.add(TurboStrokePlanner.StrokeOp.waitTicks(15));
            this.stepQueue.add(TurboStrokePlanner.StrokeOp.checkPass());
        }
        this.totalPixelsThisPass = plan.totalTargetPixels;
        this.completedPixelsThisPass = 0;
        this.totalClicksThisPass = plan.totalClicks;
        this.completedClicksThisPass = 0;
        this.flowClicksSavedThisPass = plan.flowCompressedClicksSaved;
    }

    private void clearAutomationHooks() {
        this.allowPartialInventory = false;
        this.externalSaveHandled = false;
        this.forceSurgicalMode = false;
        this.completionListener = null;
    }

    private synchronized void startTurboClockIfNeeded() {
        this.stopTurboClock();
        if (!this.active || this.paused || !this.paceController.isTurboActive()) {
            return;
        }
        this.turboClockFuture = this.turboClockExecutor.scheduleWithFixedDelay(() -> {
            if (!this.active || this.paused) {
                return;
            }
            if (this.pumpQueued.compareAndSet(false, true)) {
                this.client.execute(() -> {
                    try {
                        this.pump();
                    } finally {
                        this.pumpQueued.set(false);
                    }
                });
            }
        }, TURBO_CLOCK_PERIOD_MS, TURBO_CLOCK_PERIOD_MS, TimeUnit.MILLISECONDS);
    }

    private synchronized void stopTurboClock() {
        if (this.turboClockFuture != null) {
            this.turboClockFuture.cancel(false);
            this.turboClockFuture = null;
        }
        this.pumpQueued.set(false);
    }

    public void stopPainting() {
        stopPaintingWithReason(null);
    }

    public void stopPaintingSilently() {
        stopPaintingWithReason(null);
    }

    public void stopPaintingByUser() {
        boolean wasActive = this.active;
        stopPaintingWithReason("Stopped by user");
        if (wasActive && this.client.player != null) {
            this.client.player.displayClientMessage(Component.literal("§eAutoPalette stopped."), false);
        }
    }

    private void stopPaintingWithReason(String webhookReason) {
        boolean wasActive = this.active;
        long elapsed = this.getActiveElapsedMillis();
        int donePx = this.completedPixelsThisPass;
        int totalPx = this.totalPixelsThisPass;
        String imgName = this.jobImageName;
        String playerName = this.getPlayerName();
        String serverName = this.getServerName();
        this.active = false;
        this.paused = false;
        this.stopTurboClock();
        this.restoreOffhandSafety();
        this.stepQueue.clear();
        this.bucketPhase = BucketPhase.NONE;
        this.activeBucketPlan = null;
        this.statusMessage = "Stopped";
        CompletionListener cb = this.completionListener;
        this.clearAutomationHooks();
        if (wasActive && webhookReason != null) {
            if (cb != null) {
                cb.onPaintingStopped(webhookReason);
            } else {
                DiscordWebhookNotifier.sendStopped(imgName, webhookReason, donePx, totalPx, elapsed, "", playerName, serverName);
                SessionAlertHelper.playAlertSound();
            }
        }
        SessionAlertHelper.updateSnapshotFromActiveJobs();
    }

    private void restoreOffhandSafety() {
        if (!this.bucketOffhandSwapped) {
            return;
        }
        try {
            if (this.client.player != null && this.client.player.connection != null) {
                if (this.bucketOffhandReturnSlot >= 0 && this.bucketOffhandReturnSlot <= 8) {
                    this.client.player.getInventory().setSelectedSlot(this.bucketOffhandReturnSlot);
                    this.client.player.connection.send(new ServerboundSetCarriedItemPacket(this.bucketOffhandReturnSlot));
                }
                this.client.player.connection.send(new ServerboundPlayerActionPacket(
                        ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND,
                        BlockPos.ZERO,
                        Direction.DOWN
                ));
            }
        } catch (Exception ignored) {
        } finally {
            this.bucketOffhandSwapped = false;
            this.bucketOffhandReturnSlot = -1;
        }
    }

    public int getProgressPercent() {
        if (this.totalClicksThisPass > 0) {
            return Math.min(100, Math.max(0, (int) ((this.completedClicksThisPass * 100L) / this.totalClicksThisPass)));
        }
        if (this.totalPixelsThisPass > 0) {
            return Math.min(100, Math.max(0, (int) ((this.completedPixelsThisPass * 100L) / this.totalPixelsThisPass)));
        }
        return 0;
    }

    public String getStatusText() {
        if (this.missingItemName != null) {
            return "§cMissing: " + this.missingItemName;
        }
        if (this.active) {
            if (this.paused) {
                return "§ePaused: " + this.getProgressPercent() + "%";
            }
            if (this.bucketPhase != BucketPhase.NONE) {
                return "§dBucket pre-fill...";
            }
            int pct = this.getProgressPercent();
            if (this.paceController.isTurboActive()) {
                double pps = this.getPixelsPerSecond();
                double ppt = pps / 20.0;
                if (pps >= 0.5) {
                    return String.format("P%d %d%% · %.0f px/s (%.1f/t)", this.currentPass, pct, pps, ppt);
                }
                return "P" + this.currentPass + ": " + this.completedPixelsThisPass + "/" + this.totalPixelsThisPass + " (" + pct + "%)";
            }
            return "Pass " + this.currentPass + ": " + this.completedClicksThisPass + "/" + this.totalClicksThisPass + " (" + pct + "%)";
        }
        return this.statusMessage;
    }

    public void clientTick() {
        this.pump();
        if (this.active && !this.paused && !this.externalSaveHandled) {
            AutoPaletteConfig cfg = AutoPaletteConfig.get();
            if (cfg.discordTimeIntervalMinutes > 0
                    && this.milestoneTracker.checkTimedInterval(cfg.discordTimeIntervalMinutes, System.currentTimeMillis())) {
                DiscordWebhookNotifier.sendTimedStatusUpdate(
                        this.jobImageName,
                        this.getStatusText(),
                        this.getProgressPercent(),
                        this.getCompletedPixels(),
                        this.getTotalPixels(),
                        this.currentPass,
                        this.getPixelsPerSecond(),
                        this.getActiveElapsedMillis(),
                        this.getEstimatedRemainingMillis(),
                        "",
                        -1L,
                        this.getPlayerName(),
                        this.getServerName()
                );
            }
        }
    }

    private void pump() {
        if (!this.client.isSameThread()) {
            return;
        }
        if (!this.active || this.paused) {
            return;
        }
        if (this.client.player == null || this.client.level == null || this.client.gameMode == null) {
            SessionAlertHelper.onPlayDisconnect("Disconnected from world");
            return;
        }
        if (!this.client.player.isAlive()) {
            this.client.player.displayClientMessage(Component.literal("§cStopping: Player died."), false);
            this.stopPaintingWithReason("Player died");
            return;
        }
        if (this.activeCanvas == null || !this.activeCanvas.isAlive()) {
            this.client.player.displayClientMessage(Component.literal("§cStopping: ArtMap canvas is no longer available."), false);
            this.stopPaintingWithReason("Canvas disappeared or moved out of range");
            return;
        }
        if (this.activeCanvas.distanceToSqr(this.client.player) > 36.0) {
            this.client.player.displayClientMessage(Component.literal("§cStopping: Moved too far from ArtMap canvas."), false);
            this.stopPaintingWithReason("Moved too far from canvas");
            return;
        }

        long now = System.nanoTime();
        byte[] liveColors = this.getLiveMapColors();

        // Always poll closed-loop confirmations first (even while waiting for timers/barriers)
        if (this.bucketPhase == BucketPhase.NONE) {
            AdaptivePaceController.PollResult poll = this.paceController.pollConfirmations(liveColors, now);
            if (poll.message != null) {
                this.client.player.displayClientMessage(Component.literal(poll.message), false);
            }
            int confirmedNow = this.paceController.getConfirmedPixelsTotal();
            if (confirmedNow > this.lastConfirmedPixelsCount) {
                this.lastConfirmedPixelsCount = confirmedNow;
                this.lastCanvasProgressMs = System.currentTimeMillis();
                this.clicksSentSinceProgress = 0;
                this.stallAlertSent = false;
            } else if (!this.stallAlertSent && this.clicksSentSinceProgress >= 15) {
                long stalledMs = System.currentTimeMillis() - this.lastCanvasProgressMs;
                if (stalledMs >= 30_000L) {
                    this.stallAlertSent = true;
                    long stalledSec = stalledMs / 1000L;
                    this.client.player.displayClientMessage(Component.literal(
                            "§e[AutoPalette] Warning: no confirmed canvas updates for " + stalledSec + "s (check easel / lag / protection)."
                    ), false);
                    SessionAlertHelper.playAlertSound();
                    String batchLabel = BatchAutomationManager.INSTANCE.isActive()
                            ? BatchAutomationManager.INSTANCE.getBatchProgressLabel()
                            : "";
                    DiscordWebhookNotifier.sendStallWarning(
                            this.jobImageName,
                            this.getProgressPercent(),
                            this.currentPass,
                            stalledSec,
                            batchLabel,
                            this.getPlayerName(),
                            this.getServerName()
                    );
                }
            }
            if (poll.disableFlowFallback) {
                this.planAndLoadPass(liveColors, false);
                return;
            }
        }

        if (now < this.waitUntilNanos) {
            return;
        }

        if (this.bucketPhase != BucketPhase.NONE) {
            this.stepBucketPreFill(now, liveColors);
            return;
        }

        if (this.stepQueue.isEmpty()) {
            this.finishJob();
            return;
        }

        boolean turbo = this.paceController.isTurboActive();
        int maxClicksThisPump = turbo ? this.paceController.getMaxClicksPerPump() : 1;
        int clicksThisPump = 0;

        while (!this.stepQueue.isEmpty()) {
            TurboStrokePlanner.StrokeOp step = this.stepQueue.peek();

            if (step.kind == TurboStrokePlanner.StrokeOp.Kind.WAIT_TICKS) {
                this.stepQueue.poll();
                this.skipRemainingFlowChain = false;
                long waitMs = Math.max(1, step.waitTicks) * 50L;
                this.waitUntilNanos = Math.max(this.waitUntilNanos, now + (waitMs * 1_000_000L));
                if (this.waitUntilNanos > now) {
                    return;
                }
                continue;
            }

            if (step.kind == TurboStrokePlanner.StrokeOp.Kind.CHECK_PASS) {
                this.stepQueue.poll();
                this.skipRemainingFlowChain = false;
                this.handleCheckPass(liveColors);
                return;
            }

            if (step.kind == TurboStrokePlanner.StrokeOp.Kind.EQUIP) {
                // Pipeline equip during remaining cooldown once >= 1 server tick has passed since last click
                if (turbo && !this.paceController.canPipelineEquip(now)) {
                    return;
                }
                long barrierNanos = this.tryEquipItemSmart(step.itemId, -1);
                if (barrierNanos == -1L) {
                    this.handleMissingItem(step.itemId);
                    return;
                }
                this.stepQueue.poll();
                this.skipRemainingFlowChain = false;
                this.equipReadyNanos = Math.max(this.equipReadyNanos, now + barrierNanos);
                if (!turbo && barrierNanos > 0L) {
                    this.waitUntilNanos = Math.max(this.waitUntilNanos, this.equipReadyNanos);
                    return;
                }
                // After pipelining equip, stop loop so we don't fire a click before equipReadyNanos
                if (now < this.equipReadyNanos) {
                    return;
                }
                continue;
            }

            if (step.isClick()) {
                if (step.kind == TurboStrokePlanner.StrokeOp.Kind.RIGHT_CLICK_FLOW && this.skipRemainingFlowChain) {
                    this.completedClicksThisPass++;
                    this.completedPixelsThisPass = Math.min(this.totalPixelsThisPass, this.completedPixelsThisPass + step.pixelCount());
                    this.stepQueue.poll();
                    continue;
                }
                if (step.isShadeOp && liveColors != null) {
                    int targetColorId = (step.expectedByte & 0xFF) / 4;
                    boolean colorMismatch = false;
                    if (step.coveredCoords.length > 0) {
                        for (int packed : step.coveredCoords) {
                            int cIdx = TurboStrokePlanner.mapIndex(
                                    TurboStrokePlanner.unpackX(packed),
                                    TurboStrokePlanner.unpackY(packed),
                                    this.jobResolution
                            );
                            if (cIdx < 0 || cIdx >= liveColors.length || (liveColors[cIdx] & 0xFF) / 4 != targetColorId) {
                                colorMismatch = true;
                                break;
                            }
                        }
                    } else {
                        int cIdx = TurboStrokePlanner.mapIndex(step.x, step.y, this.jobResolution);
                        if (cIdx < 0 || cIdx >= liveColors.length || (liveColors[cIdx] & 0xFF) / 4 != targetColorId) {
                            colorMismatch = true;
                        }
                    }
                    if (colorMismatch) {
                        if (step.kind == TurboStrokePlanner.StrokeOp.Kind.RIGHT_CLICK_START
                                || step.kind == TurboStrokePlanner.StrokeOp.Kind.RIGHT_CLICK_FLOW
                                || step.isBreaker) {
                            this.skipRemainingFlowChain = true;
                        }
                        this.completedClicksThisPass++;
                        this.completedPixelsThisPass = Math.min(this.totalPixelsThisPass, this.completedPixelsThisPass + step.pixelCount());
                        this.stepQueue.poll();
                        continue;
                    }
                    if (step.kind == TurboStrokePlanner.StrokeOp.Kind.LEFT_CLICK && !step.isBreaker) {
                        int cIdx = TurboStrokePlanner.mapIndex(step.x, step.y, this.jobResolution);
                        if (cIdx >= 0 && cIdx < liveColors.length && liveColors[cIdx] == step.expectedByte) {
                            this.completedClicksThisPass++;
                            this.completedPixelsThisPass = Math.min(this.totalPixelsThisPass, this.completedPixelsThisPass + step.pixelCount());
                            this.stepQueue.poll();
                            continue;
                        }
                    }
                }

                if (clicksThisPump >= maxClicksThisPump) {
                    return;
                }
                if (!this.paceController.canSendClickNow(step, now, this.equipReadyNanos)) {
                    return;
                }

                // Re-sync selected slot if user accidentally scrolled mouse wheel
                if (this.lastEquippedHotbarSlot >= 0 && this.lastEquippedHotbarSlot <= 8
                        && this.client.player.getInventory().getSelectedSlot() != this.lastEquippedHotbarSlot) {
                    this.client.player.getInventory().setSelectedSlot(this.lastEquippedHotbarSlot);
                    this.client.player.connection.send(new ServerboundSetCarriedItemPacket(this.lastEquippedHotbarSlot));
                    this.equipReadyNanos = Math.max(this.equipReadyNanos, now + AdaptivePaceController.HOTBAR_SWITCH_BARRIER_NANOS);
                    return;
                }

                // Smooth rotation only in DELAY mode when smoothRotation is enabled
                float[] rot = this.getRotationForPixel(step.x, step.y);
                if (this.smoothRotation) {
                    if (!this.smoothRotateTowards(rot[0], rot[1])) {
                        return;
                    }
                } else {
                    this.snapRotateIfNeeded(rot[0], rot[1]);
                }

                boolean flowWindowSafe = true;
                if (step.kind == TurboStrokePlanner.StrokeOp.Kind.RIGHT_CLICK_FLOW) {
                    flowWindowSafe = !this.paceController.isFlowWindowExpired(now);
                }

                if (step.kind == TurboStrokePlanner.StrokeOp.Kind.LEFT_CLICK) {
                    this.client.gameMode.attack(this.client.player, this.activeCanvas);
                    this.skipRemainingFlowChain = false;
                } else {
                    // Send a single MC 1.21.8 ServerboundInteractPacket directly (no local ItemFrame prediction)
                    this.client.player.connection.send(ServerboundInteractPacket.createInteractionPacket(
                            this.activeCanvas,
                            this.client.player.isShiftKeyDown(),
                            InteractionHand.MAIN_HAND
                    ));
                }

                this.paceController.recordClickSent(step, liveColors, this.jobResolution, now, flowWindowSafe);
                this.completedClicksThisPass++;
                this.clicksSentSinceProgress++;
                this.completedPixelsThisPass = Math.min(this.totalPixelsThisPass, this.completedPixelsThisPass + step.pixelCount());
                this.stepQueue.poll();
                clicksThisPump++;

                if (!this.forceSurgicalMode && this.currentPass == 1) {
                    AutoPaletteConfig cfg = AutoPaletteConfig.get();
                    if (cfg.discordProgressIntervalPercent > 0) {
                        int pctNow = this.getProgressPercent();
                        int milestone = this.milestoneTracker.checkProgressMilestone(
                                pctNow, cfg.discordProgressIntervalPercent, System.currentTimeMillis(), 4_000L
                        );
                        if (milestone > 0) {
                            boolean inBatch = BatchAutomationManager.INSTANCE.isActive() && BatchAutomationManager.INSTANCE.isBatchMode();
                            String batchLabel = inBatch ? BatchAutomationManager.INSTANCE.getBatchProgressLabel() : "";
                            long batchEtaMs = inBatch ? BatchAutomationManager.INSTANCE.getBatchRemainingEtaMillis() : -1L;
                            DiscordWebhookNotifier.sendProgressMilestone(
                                    this.jobImageName,
                                    milestone,
                                    pctNow,
                                    this.getCompletedPixels(),
                                    this.getTotalPixels(),
                                    this.currentPass,
                                    this.getPixelsPerSecond(),
                                    this.getActiveElapsedMillis(),
                                    this.getEstimatedRemainingMillis(),
                                    batchLabel,
                                    batchEtaMs,
                                    this.getPlayerName(),
                                    this.getServerName()
                            );
                        }
                    }
                }

                if (!turbo) {
                    this.waitUntilNanos = now + this.paceController.intervalForKindNanos(step.kind);
                    return;
                }
                // Refresh timestamp for subsequent clicks in a multi-click fast burst
                now = System.nanoTime();
                continue;
            }

            this.stepQueue.poll();
        }
    }

    private void stepBucketPreFill(long now, byte[] liveColors) {
        TurboStrokePlanner.BucketFillPlan plan = this.activeBucketPlan;
        if (plan == null) {
            this.bucketPhase = BucketPhase.REBUILD_MAIN_PASS;
            return;
        }
        switch (this.bucketPhase) {
            case EQUIP_DYE -> {
                long barrier = this.tryEquipItemSmart(plan.dyeItemId, -1);
                if (barrier == -1L) {
                    this.bucketPhase = BucketPhase.REBUILD_MAIN_PASS;
                    return;
                }
                this.bucketOffhandReturnSlot = this.client.player.getInventory().getSelectedSlot();
                this.waitUntilNanos = now + Math.max(barrier, AdaptivePaceController.HOTBAR_SWITCH_BARRIER_NANOS);
                this.bucketPhase = BucketPhase.SWAP_TO_OFFHAND;
            }
            case SWAP_TO_OFFHAND -> {
                this.client.player.connection.send(new ServerboundPlayerActionPacket(
                        ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND,
                        BlockPos.ZERO,
                        Direction.DOWN
                ));
                this.bucketOffhandSwapped = true;
                this.waitUntilNanos = now + AdaptivePaceController.OFFHAND_SWAP_BARRIER_NANOS;
                this.bucketPhase = BucketPhase.EQUIP_BUCKET;
            }
            case EQUIP_BUCKET -> {
                long barrier = this.tryEquipItemSmart("minecraft:bucket", this.bucketOffhandReturnSlot);
                if (barrier == -1L) {
                    this.bucketPhase = BucketPhase.SELECT_RETURN_SLOT;
                    return;
                }
                this.waitUntilNanos = now + Math.max(barrier, AdaptivePaceController.HOTBAR_SWITCH_BARRIER_NANOS);
                this.bucketPhase = BucketPhase.CLICK_BUCKET;
            }
            case CLICK_BUCKET -> {
                long minReady = this.paceController.getLastClickSentNanos() == 0L
                        ? 0L
                        : this.paceController.getLastClickSentNanos() + BUCKET_PRE_CLICK_MS * 1_000_000L;
                if (now < minReady) {
                    this.waitUntilNanos = minReady;
                    return;
                }
                float[] rot = this.getRotationForPixel(plan.sampleX, plan.sampleY);
                this.snapRotateIfNeeded(rot[0], rot[1]);
                this.client.gameMode.attack(this.client.player, this.activeCanvas);
                this.bucketVerifyAtNanos = now + BUCKET_VERIFY_WAIT_MS * 1_000_000L;
                this.waitUntilNanos = this.bucketVerifyAtNanos;
                this.bucketPhase = BucketPhase.WAIT_VERIFY;
            }
            case WAIT_VERIFY -> {
                int matched = 0;
                if (liveColors != null) {
                    for (int packed : plan.sampleCheckCoords) {
                        int idx = TurboStrokePlanner.mapIndex(
                                TurboStrokePlanner.unpackX(packed),
                                TurboStrokePlanner.unpackY(packed),
                                this.jobResolution
                        );
                        if (idx >= 0 && idx < liveColors.length && liveColors[idx] == plan.expectedBaseByte) {
                            matched++;
                        }
                    }
                }
                if (plan.sampleCheckCoords.length > 0 && matched * 2 >= plan.sampleCheckCoords.length) {
                    this.client.player.displayClientMessage(Component.literal(
                            "§d[Turbo] Bucket pre-fill landed (" + matched + "/" + plan.sampleCheckCoords.length + " sample checks)!"
                    ), false);
                } else {
                    this.client.player.displayClientMessage(Component.literal(
                            "§e[Turbo] Bucket pre-fill did not apply (server may use legacy ArtMap) — continuing normally."
                    ), false);
                }
                this.bucketPhase = BucketPhase.SELECT_RETURN_SLOT;
            }
            case SELECT_RETURN_SLOT -> {
                if (this.bucketOffhandReturnSlot >= 0 && this.bucketOffhandReturnSlot <= 8) {
                    this.client.player.getInventory().setSelectedSlot(this.bucketOffhandReturnSlot);
                    this.client.player.connection.send(new ServerboundSetCarriedItemPacket(this.bucketOffhandReturnSlot));
                    this.lastEquippedHotbarSlot = this.bucketOffhandReturnSlot;
                }
                this.waitUntilNanos = now + AdaptivePaceController.HOTBAR_SWITCH_BARRIER_NANOS;
                this.bucketPhase = BucketPhase.SWAP_BACK;
            }
            case SWAP_BACK -> {
                this.restoreOffhandSafety();
                this.waitUntilNanos = now + AdaptivePaceController.HOTBAR_SWITCH_BARRIER_NANOS;
                this.bucketPhase = BucketPhase.REBUILD_MAIN_PASS;
            }
            case REBUILD_MAIN_PASS -> {
                this.activeBucketPlan = null;
                this.bucketPhase = BucketPhase.NONE;
                int remaining = TurboStrokePlanner.countRemainingPixels(
                        this.targetColors, liveColors, this.jobResolution, ArtMapPalette.getInstance()
                );
                if (remaining == 0) {
                    this.finishJob();
                    return;
                }
                this.lastPassRemaining = remaining;
                this.planAndLoadPass(liveColors, false);
                this.client.player.displayClientMessage(Component.literal(
                        "§a[Turbo] Continuing with " + this.totalPixelsThisPass + " pixels (" + this.totalClicksThisPass + " clicks)..."
                ), false);
            }
            case NONE -> {
            }
        }
    }

    private void handleCheckPass(byte[] liveColors) {
        int remaining = TurboStrokePlanner.countRemainingPixels(
                this.targetColors, liveColors, this.jobResolution, ArtMapPalette.getInstance()
        );
        int passLimit = this.forceSurgicalMode ? MAX_SURGICAL_RETRY_PASSES : MAX_PASSES;
        if (remaining == 0 || this.currentPass >= passLimit) {
            this.finishJob();
            return;
        }
        if (this.allowPartialInventory) {
            boolean surgicalCheck = this.forceSurgicalMode
                    || remaining <= SURGICAL_REPAIR_THRESHOLD
                    || (this.currentPass + 1) >= SURGICAL_REPAIR_PASS_START;
            TurboStrokePlanner.PassPlan probe = TurboStrokePlanner.planPass(
                    this.targetColors,
                    liveColors,
                    this.jobResolution,
                    this.paintOrder,
                    this.paceController.isTurboActive() && this.turboFlowLines && this.paceController.isFlowSupported() && !surgicalCheck,
                    surgicalCheck,
                    false,
                    id -> this.findItemInInventory(id) != -1,
                    ArtMapPalette.getInstance()
            );
            if (probe.totalClicks == 0) {
                this.triggerNeedsRestock(liveColors);
                return;
            }
        }
        if (remaining >= this.lastPassRemaining) {
            this.stagnantPasses++;
            if (this.stagnantPasses >= 2) {
                if (this.allowPartialInventory) {
                    this.triggerNeedsRestock(liveColors);
                    return;
                }
                this.client.player.displayClientMessage(Component.literal(
                        "§eStopping verification: " + remaining + " pixels unchanged across 2 passes."
                ), false);
                this.finishJob();
                return;
            }
        } else {
            this.stagnantPasses = 0;
        }
        this.lastPassRemaining = remaining;
        this.currentPass++;
        boolean surgical = this.forceSurgicalMode
                || remaining <= SURGICAL_REPAIR_THRESHOLD
                || this.currentPass >= SURGICAL_REPAIR_PASS_START;
        this.paceController.resetForNewPass(true);
        this.planAndLoadPass(liveColors, surgical);
        this.client.player.displayClientMessage(Component.literal(
                "§aStarting pass " + this.currentPass + (surgical ? " (surgical)" : "") + " (" + remaining + " pixels remaining, " + this.totalClicksThisPass + " clicks)..."
        ), false);
    }

    private void triggerNeedsRestock(byte[] liveColors) {
        Map<String, Integer> remainingCounts = TurboStrokePlanner.computeRemainingMaterialCounts(
                this.targetColors, liveColors, this.jobResolution, ArtMapPalette.getInstance()
        );
        this.active = false;
        this.paused = false;
        this.stopTurboClock();
        this.restoreOffhandSafety();
        this.stepQueue.clear();
        this.bucketPhase = BucketPhase.NONE;
        this.activeBucketPlan = null;
        this.statusMessage = "Restocking...";
        CompletionListener cb = this.completionListener;
        this.clearAutomationHooks();
        if (cb != null) {
            cb.onNeedsRestock(remainingCounts);
        }
    }

    private void handleMissingItem(String itemId) {
        if (this.allowPartialInventory) {
            this.triggerNeedsRestock(this.getLiveMapColors());
            return;
        }
        this.missingItemName = this.getDisplayNameFor(itemId);
        this.client.player.displayClientMessage(Component.literal("§cStopping: Missing " + this.missingItemName + "!"), false);
        SessionAlertHelper.playAlertSound();
        DiscordWebhookNotifier.sendMissingItem(
                this.jobImageName,
                this.missingItemName,
                this.completedPixelsThisPass,
                this.totalPixelsThisPass,
                this.getPlayerName(),
                this.getServerName()
        );
        this.stopPaintingWithReason(null);
        this.statusMessage = "Missing: " + this.missingItemName;
    }

    private void finishJob() {
        byte[] liveColors = this.getLiveMapColors();
        int remaining = TurboStrokePlanner.countRemainingPixels(
                this.targetColors, liveColors, this.jobResolution, ArtMapPalette.getInstance()
        );
        boolean allDone = remaining == 0;
        Map<String, Integer> remainingMaterials = allDone
                ? Map.of()
                : TurboStrokePlanner.computeRemainingMaterialCounts(
                        this.targetColors, liveColors, this.jobResolution, ArtMapPalette.getInstance()
                );
        long activeElapsed = this.getActiveElapsedMillis();
        EtaPredictor.recordMeasuredClickMs(this.paceController.getEffectivePointIntervalMs());
        if (!this.forceSurgicalMode && allDone && activeElapsed >= 2000L) {
            EtaPredictor.recordCompletedPainting(this.jobResolution, activeElapsed);
        }
        String resolvedTitle = this.resolveSaveTitle();
        CompletionListener cb = this.completionListener;
        this.active = false;
        this.paused = false;
        this.stopTurboClock();
        this.restoreOffhandSafety();
        this.stepQueue.clear();
        this.bucketPhase = BucketPhase.NONE;
        this.activeBucketPlan = null;
        this.statusMessage = allDone ? "Finished" : "Finished (" + remaining + " left)";
        boolean skipInternalSave = this.externalSaveHandled;
        this.clearAutomationHooks();
        this.onPaintingFinished(skipInternalSave, resolvedTitle, remaining, cb != null);
        if (cb != null) {
            cb.onPaintingFinished(allDone, remaining, remainingMaterials, resolvedTitle);
        }
    }

    private long tryEquipItemSmart(String itemId, int protectedSlot) {
        if (this.client.player == null || this.client.gameMode == null) {
            return -1L;
        }
        int invSlot = this.findItemInInventory(itemId);
        if (invSlot == -1) {
            return -1L;
        }
        int currentSlot = this.client.player.getInventory().getSelectedSlot();
        if (invSlot >= 0 && invSlot <= 8) {
            this.lastEquippedHotbarSlot = invSlot;
            if (currentSlot != invSlot) {
                this.client.player.getInventory().setSelectedSlot(invSlot);
                this.client.player.connection.send(new ServerboundSetCarriedItemPacket(invSlot));
                return AdaptivePaceController.HOTBAR_SWITCH_BARRIER_NANOS;
            }
            return 0L;
        }

        int targetHotbarSlot = this.chooseHotbarSlotForSwap(protectedSlot);
        this.client.gameMode.handleInventoryMouseClick(
                this.client.player.inventoryMenu.containerId,
                invSlot,
                targetHotbarSlot,
                ClickType.SWAP,
                this.client.player
        );
        this.lastEquippedHotbarSlot = targetHotbarSlot;
        if (currentSlot != targetHotbarSlot) {
            this.client.player.getInventory().setSelectedSlot(targetHotbarSlot);
            this.client.player.connection.send(new ServerboundSetCarriedItemPacket(targetHotbarSlot));
        }
        return AdaptivePaceController.INV_SWAP_BARRIER_NANOS;
    }

    private int chooseHotbarSlotForSwap(int protectedSlot) {
        // 1. Prefer an empty slot
        for (int s = 0; s < 9; s++) {
            if (s == protectedSlot) continue;
            if (this.client.player.getInventory().getItem(s).isEmpty()) {
                return s;
            }
        }
        // Build set of items still queued for EQUIP
        Set<String> neededLater = new HashSet<>();
        for (TurboStrokePlanner.StrokeOp op : this.stepQueue) {
            if (op.kind == TurboStrokePlanner.StrokeOp.Kind.EQUIP && op.itemId != null) {
                neededLater.add(op.itemId);
            }
        }
        // 2. Prefer a slot whose item is not needed later (and not a core shading/bucket tool)
        for (int s = 0; s < 9; s++) {
            if (s == protectedSlot) continue;
            String id = getItemIdAt(s);
            if (!isProtectedTool(id) && !containsMatchingItem(neededLater, id)) {
                return s;
            }
        }
        // 3. Prefer any slot that is not coal/feather/bucket
        for (int s = 0; s < 9; s++) {
            if (s == protectedSlot) continue;
            String id = getItemIdAt(s);
            if (!isProtectedTool(id)) {
                return s;
            }
        }
        // 4. Fallback
        return protectedSlot == 0 ? 1 : 0;
    }

    private String getItemIdAt(int slot) {
        ItemStack stack = this.client.player.getInventory().getItem(slot);
        if (stack.isEmpty()) {
            return "";
        }
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    private static boolean isProtectedTool(String itemId) {
        return "minecraft:coal".equals(itemId)
                || "minecraft:feather".equals(itemId)
                || "minecraft:bucket".equals(itemId);
    }

    private static boolean containsMatchingItem(Set<String> set, String candidate) {
        if (candidate == null || candidate.isEmpty()) {
            return false;
        }
        for (String target : set) {
            if (MaterialHighlighter.matchesItem(candidate, target)) {
                return true;
            }
        }
        return false;
    }

    private int findItemInInventory(String itemId) {
        if (this.client.player == null || itemId == null || itemId.isEmpty()) {
            return -1;
        }
        ResourceLocation targetId = ResourceLocation.parse(itemId);
        // Prefer exact match in hotbar first (avoids unnecessary container SWAPs!)
        for (int i = 0; i < 9; i++) {
            ItemStack stack = this.client.player.getInventory().getItem(i);
            if (!stack.isEmpty() && BuiltInRegistries.ITEM.getKey(stack.getItem()).equals(targetId)) {
                return i;
            }
        }
        for (int i = 9; i < 36; i++) {
            ItemStack stack = this.client.player.getInventory().getItem(i);
            if (!stack.isEmpty() && BuiltInRegistries.ITEM.getKey(stack.getItem()).equals(targetId)) {
                return i;
            }
        }
        return -1;
    }

    private String getDisplayNameFor(String itemId) {
        ResourceLocation targetId = ResourceLocation.parse(itemId);
        Item item = BuiltInRegistries.ITEM.getValue(targetId);
        return item.getName(new ItemStack(item)).getString();
    }

    private float[] getRotationForPixel(int x, int y) {
        this.loadRotationsIfNeeded();
        float[][][] rotationsCache = switch (this.canvasFacing) {
            case EAST -> eastRotations;
            case WEST -> westRotations;
            case SOUTH -> southRotations;
            default -> northRotations;
        };
        int mapX = CanvasLayout.mapCoordinate(x, this.jobResolution);
        int mapY = CanvasLayout.mapCoordinate(y, this.jobResolution);
        return new float[]{rotationsCache[mapX][mapY][0], rotationsCache[mapX][mapY][1]};
    }

    private void snapRotateIfNeeded(float yaw, float pitch) {
        if (this.client.player == null) {
            return;
        }
        if (this.hasSentRotation
                && Float.compare(this.lastSentYaw, yaw) == 0
                && Float.compare(this.lastSentPitch, pitch) == 0
                && Float.compare(this.client.player.getYRot(), yaw) == 0
                && Float.compare(this.client.player.getXRot(), pitch) == 0) {
            return;
        }
        this.client.player.setYRot(yaw);
        this.client.player.setXRot(pitch);
        this.client.player.connection.send(new ServerboundMovePlayerPacket.Rot(
                yaw, pitch,
                this.client.player.onGround(), this.client.player.horizontalCollision
        ));
        this.hasSentRotation = true;
        this.lastSentYaw = yaw;
        this.lastSentPitch = pitch;
    }

    private boolean smoothRotateTowards(double targetYaw, double targetPitch) {
        if (this.client.player == null) {
            return true;
        }
        float yaw = this.client.player.getYRot();
        float pitch = this.client.player.getXRot();
        double yawDiff = Mth.wrapDegrees(targetYaw - yaw);
        double pitchDiff = targetPitch - pitch;
        if (Math.abs(yawDiff) < 1.0 && Math.abs(pitchDiff) < 1.0) {
            this.snapRotateIfNeeded((float) targetYaw, (float) targetPitch);
            return true;
        }
        float stepYaw = (float) (yaw + Math.signum(yawDiff) * Math.min(this.maxRotationSpeed, Math.abs(yawDiff)));
        float stepPitch = (float) (pitch + Math.signum(pitchDiff) * Math.min(this.maxRotationSpeed, Math.abs(pitchDiff)));
        this.client.player.setYRot(stepYaw);
        this.client.player.setXRot(stepPitch);
        this.client.player.connection.send(new ServerboundMovePlayerPacket.Rot(
                stepYaw, stepPitch,
                this.client.player.onGround(), this.client.player.horizontalCollision
        ));
        this.hasSentRotation = true;
        this.lastSentYaw = stepYaw;
        this.lastSentPitch = stepPitch;
        return false;
    }

    private byte[] getLiveMapColors() {
        if (this.activeCanvas == null || this.client.level == null) {
            return null;
        }
        ItemStack mapStack = this.activeCanvas.getItem();
        MapId mapId = mapStack.get(DataComponents.MAP_ID);
        if (mapId == null) {
            return null;
        }
        MapItemSavedData mapState = this.client.level.getMapData(mapId);
        return mapState != null ? mapState.colors : null;
    }

    public static Direction facingFromCanvas(ItemFrame frame) {
        if (frame == null) {
            return null;
        }
        Direction dir = frame.getDirection();
        if (dir != null && dir.getAxis().isHorizontal()) {
            return dir.getOpposite();
        }
        return null;
    }

    private String resolveSaveTitle() {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        if (cfg.autoTitleEnabled) {
            return ArtTitleFormatter.buildTitle(this.jobImageName, cfg.autoTitleCustomWord, null);
        }
        return this.saveName == null ? "" : this.saveName.trim();
    }

    private ItemFrame findEaselCanvas() {
        if (this.client.level == null || this.client.player == null) {
            return null;
        }
        List<ItemFrame> frames = this.client.level.getEntitiesOfClass(
                ItemFrame.class,
                this.client.player.getBoundingBox().inflate(3.5),
                entity -> entity.getItem().getItem() == Items.FILLED_MAP
        );
        if (frames.isEmpty()) {
            return null;
        }
        ItemFrame closest = null;
        double minDist = Double.MAX_VALUE;
        for (ItemFrame frame : frames) {
            double dist = frame.distanceToSqr(this.client.player);
            if (dist < minDist) {
                minDist = dist;
                closest = frame;
            }
        }
        return closest;
    }

    private synchronized void loadRotationsIfNeeded() {
        if (eastRotations != null && westRotations != null && northRotations != null && southRotations != null) {
            return;
        }
        eastRotations = this.loadRotationAsset("/assets/autopalette/east.ser");
        westRotations = this.loadRotationAsset("/assets/autopalette/west.ser");
        northRotations = this.loadRotationAsset("/assets/autopalette/north.ser");
        southRotations = this.loadRotationAsset("/assets/autopalette/south.ser");
    }

    @SuppressWarnings("unchecked")
    private float[][][] loadRotationAsset(String resourcePath) {
        float[][][] rotations = new float[128][128][2];
        try (InputStream is = AutoPainter.class.getResourceAsStream(resourcePath)) {
            if (is == null) {
                System.err.println("[AutoPalette] Rotation asset not found: " + resourcePath);
                return rotations;
            }
            try (ObjectInputStream ois = new ObjectInputStream(is)) {
                Map<List<Integer>, List<Float>> map = (Map<List<Integer>, List<Float>>) ois.readObject();
                for (Map.Entry<List<Integer>, List<Float>> entry : map.entrySet()) {
                    int x = entry.getKey().get(0);
                    int y = entry.getKey().get(1);
                    float yaw = entry.getValue().get(0);
                    float pitch = entry.getValue().get(1);
                    if (x < 0 || x >= 128 || y < 0 || y >= 128) continue;
                    rotations[x][y][0] = yaw;
                    rotations[x][y][1] = pitch;
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return rotations;
    }

    private void onPaintingFinished(boolean skipInternalSave, String resolvedTitle, int remainingUnmatched, boolean externalManaged) {
        long elapsed = this.getActiveElapsedMillis();
        String playerName = this.client.player != null ? this.client.player.getName().getString() : "";
        String serverName = "Singleplayer";
        ServerData serverData = this.client.getCurrentServer();
        if (serverData != null) {
            serverName = serverData.name + " (" + serverData.ip + ")";
        } else if (this.client.getSingleplayerServer() != null) {
            serverName = "Singleplayer: " + this.client.getSingleplayerServer().getWorldData().getLevelName();
        }
        double avgPps = elapsed > 0 ? (this.totalPixelsOverallInitial * 1000.0) / elapsed : 0.0;
        if (this.client.player != null) {
            String rateStr = elapsed >= 500
                    ? String.format(" · %.1f px/s (%.2f/t)", avgPps, avgPps / 20.0)
                    : "";
            if (remainingUnmatched > 0) {
                this.client.player.displayClientMessage(Component.literal(
                        "§ePass ended with " + remainingUnmatched + " unmatched pixel(s) (" + DiscordWebhookNotifier.formatDuration(elapsed) + rateStr + ")."
                ), false);
            } else {
                this.client.player.displayClientMessage(Component.literal(
                        "§aDrawing successfully finished! (" + DiscordWebhookNotifier.formatDuration(elapsed) + rateStr + ")"
                ), false);
            }
            if (!skipInternalSave && this.autoSave && resolvedTitle != null && !resolvedTitle.isBlank()) {
                if (hasEmptyMainInventorySlot(this.client.player)) {
                    this.client.player.connection.sendCommand("artmap save " + resolvedTitle.trim());
                } else {
                    String title = resolvedTitle.trim();
                    this.client.player.displayClientMessage(Component.literal(
                            "§c[AutoPalette] Inventory full (0/36 main slots free) — skipped /artmap save '"
                                    + title + "' so artmap won't drop! Free 1 slot and save manually."
                    ), false);
                    DiscordWebhookNotifier.sendAutomationLog(
                            "Save Skipped — Inventory Full",
                            "Skipped `/artmap save " + title + "` because all 36 main inventory slots are full (armor/offhand excluded).",
                            0xFF5555,
                            Map.of("Image", this.jobImageName, "Title", title),
                            true
                    );
                }
            }
        }
        if (!externalManaged) {
            SessionAlertHelper.playSuccessSound();
            DiscordWebhookNotifier.sendFinished(
                    this.jobImageName,
                    this.jobResolution,
                    this.jobDitheringName,
                    this.totalPixelsOverallInitial,
                    this.currentPass,
                    elapsed,
                    playerName,
                    serverName,
                    resolvedTitle == null ? "" : resolvedTitle.trim(),
                    this.getActiveEngineSummary(),
                    "",
                    remainingUnmatched,
                    -1L
            );
        }
        SessionAlertHelper.updateSnapshotFromActiveJobs();
    }

    private static boolean hasEmptyMainInventorySlot(net.minecraft.client.player.LocalPlayer player) {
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
}
