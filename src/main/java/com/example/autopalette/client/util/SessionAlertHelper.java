package com.example.autopalette.client.util;

import com.example.autopalette.client.automation.BatchAutomationManager;
import com.example.autopalette.client.config.AutoPaletteConfig;
import com.example.autopalette.client.painter.AutoPainter;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;

/**
 * Tracks a thread-safe snapshot of active painting/batch state so disconnect,
 * client-stop, and JVM shutdown hooks can reliably dispatch Discord alerts
 * without duplicate sends or touching Minecraft objects from the shutdown hook.
 */
public final class SessionAlertHelper {
    public record SessionSnapshot(
            boolean active,
            boolean paused,
            boolean isBatch,
            String imageName,
            String status,
            int progressPct,
            int completedPixels,
            int totalPixels,
            long elapsedMs,
            String batchProgress,
            String resumeHint,
            String playerName,
            String serverName
    ) {
        public static final SessionSnapshot INACTIVE = new SessionSnapshot(
                false, false, false, "", "", 0, 0, 0, 0L, "", "", "", ""
        );
    }

    private static volatile SessionSnapshot latestSnapshot = SessionSnapshot.INACTIVE;
    private static final AtomicBoolean exitAlertSent = new AtomicBoolean(false);

    private SessionAlertHelper() {
    }

    public static void markRunStarted() {
        exitAlertSent.set(false);
    }

    public static void updateSnapshotFromActiveJobs() {
        boolean batchActive = BatchAutomationManager.INSTANCE.isActive();
        boolean painterActive = AutoPainter.INSTANCE.isActive();
        if (!batchActive && !painterActive) {
            latestSnapshot = SessionSnapshot.INACTIVE;
            return;
        }
        if (batchActive) {
            BatchAutomationManager mgr = BatchAutomationManager.INSTANCE;
            int pct = painterActive ? AutoPainter.INSTANCE.getProgressPercent() : mgr.getOverallProgressPercent();
            int donePx = painterActive ? AutoPainter.INSTANCE.getCompletedPixels() : 0;
            int totalPx = painterActive ? AutoPainter.INSTANCE.getTotalPixels() : 0;
            latestSnapshot = new SessionSnapshot(
                    true,
                    mgr.isPaused(),
                    mgr.isBatchMode(),
                    mgr.getCurrentFileName(),
                    mgr.getStatusText(),
                    pct,
                    donePx,
                    totalPx,
                    mgr.getActiveElapsedMillis(),
                    mgr.getBatchProgressLabel(),
                    mgr.getResumeHint(),
                    mgr.getPlayerName(),
                    mgr.getServerName()
            );
        } else {
            AutoPainter painter = AutoPainter.INSTANCE;
            latestSnapshot = new SessionSnapshot(
                    true,
                    painter.isPaused(),
                    false,
                    painter.getJobImageName(),
                    painter.getStatusText(),
                    painter.getProgressPercent(),
                    painter.getCompletedPixels(),
                    painter.getTotalPixels(),
                    painter.getActiveElapsedMillis(),
                    "",
                    "",
                    painter.getPlayerName(),
                    painter.getServerName()
            );
        }
    }

    public static void onPlayDisconnect(String reason) {
        boolean liveActive = BatchAutomationManager.INSTANCE.isActive() || AutoPainter.INSTANCE.isActive();
        if (liveActive) {
            updateSnapshotFromActiveJobs();
        }
        SessionSnapshot snap = latestSnapshot;
        if (!liveActive && !snap.active()) {
            return;
        }
        if (BatchAutomationManager.INSTANCE.isActive()) {
            BatchAutomationManager.INSTANCE.stopSilently(reason);
        }
        if (AutoPainter.INSTANCE.isActive()) {
            AutoPainter.INSTANCE.stopPaintingSilently();
        }
        latestSnapshot = SessionSnapshot.INACTIVE;
        if (exitAlertSent.compareAndSet(false, true)) {
            DiscordWebhookNotifier.sendDisconnected(
                    "Disconnected / Left Server",
                    snap.imageName(),
                    reason,
                    snap.paused(),
                    snap.progressPct(),
                    snap.completedPixels(),
                    snap.totalPixels(),
                    snap.elapsedMs(),
                    snap.batchProgress(),
                    snap.resumeHint(),
                    snap.playerName(),
                    snap.serverName(),
                    false
            );
        }
    }

    public static void onClientStopping() {
        boolean liveActive = BatchAutomationManager.INSTANCE.isActive() || AutoPainter.INSTANCE.isActive();
        if (liveActive) {
            updateSnapshotFromActiveJobs();
        }
        SessionSnapshot snap = latestSnapshot;
        if ((liveActive || snap.active()) && exitAlertSent.compareAndSet(false, true)) {
            if (BatchAutomationManager.INSTANCE.isActive()) {
                BatchAutomationManager.INSTANCE.stopSilently("Minecraft closed");
            }
            if (AutoPainter.INSTANCE.isActive()) {
                AutoPainter.INSTANCE.stopPaintingSilently();
            }
            latestSnapshot = SessionSnapshot.INACTIVE;
            DiscordWebhookNotifier.sendDisconnected(
                    "Minecraft Closed While Active",
                    snap.imageName(),
                    "Minecraft closed",
                    snap.paused(),
                    snap.progressPct(),
                    snap.completedPixels(),
                    snap.totalPixels(),
                    snap.elapsedMs(),
                    snap.batchProgress(),
                    snap.resumeHint(),
                    snap.playerName(),
                    snap.serverName(),
                    true
            );
        }
        DiscordWebhookNotifier.flushPending(3000L);
    }

    /**
     * Pure JVM shutdown hook entry point — MUST NOT call any Minecraft client methods.
     */
    public static void onJvmShutdownHook() {
        SessionSnapshot snap = latestSnapshot;
        if (snap.active() && exitAlertSent.compareAndSet(false, true)) {
            DiscordWebhookNotifier.sendDisconnected(
                    "Minecraft Closed While Active",
                    snap.imageName(),
                    "Minecraft exited / closed unexpectedly",
                    snap.paused(),
                    snap.progressPct(),
                    snap.completedPixels(),
                    snap.totalPixels(),
                    snap.elapsedMs(),
                    snap.batchProgress(),
                    snap.resumeHint(),
                    snap.playerName(),
                    snap.serverName(),
                    true
            );
        }
        DiscordWebhookNotifier.flushPending(2500L);
    }

    public static void playSuccessSound() {
        if (!AutoPaletteConfig.get().soundAlerts) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.getSoundManager() != null) {
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.15f, 0.7f));
            }
        });
    }

    public static void playAlertSound() {
        if (!AutoPaletteConfig.get().soundAlerts) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.getSoundManager() != null) {
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_BASS.value(), 0.75f, 0.8f));
            }
        });
    }
}
