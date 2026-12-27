package com.example.autopalette.client.util;

import com.example.autopalette.client.automation.EtaPredictor;
import com.example.autopalette.client.config.AutoPaletteConfig;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

public final class DiscordWebhookNotifier {
    private static final String FOOTER_TEXT = "AutoPalette Turbo v2.0.8";
    private static final long MIN_SEND_INTERVAL_NANOS = 350_000_000L; // 350ms pacing to avoid burst 429s
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private static final HttpClient SHUTDOWN_HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .build();

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "AutoPalette-Webhook");
        t.setDaemon(true);
        return t;
    });

    private static final AtomicInteger pendingTasks = new AtomicInteger(0);
    private static final Object pendingLock = new Object();
    private static volatile long lastSendNanos = 0L;

    private DiscordWebhookNotifier() {
    }

    public static String validateUrl(String url) {
        if (url == null || url.trim().isEmpty()) {
            return "Webhook URL is empty.";
        }
        String trimmed = url.trim();
        try {
            URI uri = URI.create(trimmed);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || (!scheme.equalsIgnoreCase("https") && !scheme.equalsIgnoreCase("http"))) {
                return "Webhook URL must start with https:// (or http://).";
            }
            if (host == null || host.isBlank()) {
                return "Webhook URL is missing a valid host.";
            }
            if (host.endsWith("discord.com") || host.endsWith("discordapp.com")) {
                if (!trimmed.contains("/api/webhooks/")) {
                    return "Discord webhook URL should contain /api/webhooks/.";
                }
            }
            return null;
        } catch (IllegalArgumentException e) {
            return "Invalid URL format.";
        }
    }

    public static void flushPending(long maxWaitMillis) {
        if (maxWaitMillis <= 0L) {
            return;
        }
        long deadline = System.currentTimeMillis() + maxWaitMillis;
        synchronized (pendingLock) {
            while (pendingTasks.get() > 0) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0L) {
                    break;
                }
                try {
                    pendingLock.wait(remaining);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
    }

    public static void sendFinished(
            String imageName,
            int resolution,
            String ditheringName,
            int pixelsDrawn,
            int passes,
            long elapsedMillis,
            String playerName,
            String serverName
    ) {
        sendFinished(imageName, resolution, ditheringName, pixelsDrawn, passes, elapsedMillis,
                playerName, serverName, "", "", "", 0, -1L);
    }

    public static void sendFinished(
            String imageName,
            int resolution,
            String ditheringName,
            int pixelsDrawn,
            int passes,
            long elapsedMillis,
            String playerName,
            String serverName,
            String savedTitle,
            String engineSummary,
            String batchProgress,
            int unmatchedRemaining,
            long batchRemainingEtaMillis
    ) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        if (!cfg.isWebhookConfigured() || !cfg.discordNotifyOnFinish) {
            return;
        }
        boolean hasWarning = unmatchedRemaining > 0;
        boolean inBatch = batchProgress != null && !batchProgress.isBlank();
        String baseTitle = hasWarning ? "Painting Saved with Warnings" : "Painting Finished!";
        String title = inBatch ? baseTitle + " (" + batchProgress + ")" : baseTitle;

        JsonObject embed = new JsonObject();
        embed.addProperty("title", title);
        embed.addProperty("color", hasWarning ? 0xFFAA00 : 0x55FF55);
        embed.addProperty("timestamp", Instant.now().toString());
        String desc = hasWarning
                ? "Saved **" + safeLabel(imageName) + "** with **" + unmatchedRemaining + "** unmatched pixel(s) remaining (logged for end summary)."
                : "Finished painting **" + safeLabel(imageName) + "** on ArtMap canvas.";
        embed.addProperty("description", desc);

        if (cfg.discordIncludeStats) {
            JsonArray fields = new JsonArray();
            fields.add(field("Canvas", resolution + "x" + resolution, true));
            fields.add(field("Dithering", safeLabel(ditheringName), true));
            fields.add(field("Pixels", String.valueOf(pixelsDrawn), true));
            if (elapsedMillis >= 500L && pixelsDrawn > 0) {
                double avgPps = (pixelsDrawn * 1000.0) / elapsedMillis;
                fields.add(field("Speed", String.format("%.1f px/s (%.2f/t)", avgPps, avgPps / 20.0), true));
            }
            fields.add(field("Passes", String.valueOf(Math.max(1, passes)), true));
            fields.add(field("Time", formatDuration(elapsedMillis), true));
            if (savedTitle != null && !savedTitle.isBlank()) {
                fields.add(field("Saved As", "`" + savedTitle.trim() + "`", true));
            }
            if (engineSummary != null && !engineSummary.isBlank()) {
                fields.add(field("Engine", engineSummary.trim(), true));
            }
            if (hasWarning) {
                fields.add(field("Unmatched", unmatchedRemaining + " px", true));
            }
            if (batchRemainingEtaMillis > 0L) {
                long targetEpoch = System.currentTimeMillis() + batchRemainingEtaMillis;
                fields.add(field("Batch ETA",
                        "~" + EtaPredictor.formatEtaShort(batchRemainingEtaMillis) + " · " + EtaPredictor.discordTimestampWithRelative(targetEpoch),
                        false));
            }
            addPlayerServerFields(fields, playerName, serverName);
            embed.add("fields", fields);
        }
        sendEmbedAsync(cfg.discordWebhookUrl, cfg.discordCustomUsername, cfg.discordMentionText, embed, !inBatch, null);
    }

    public static void sendStartingPainting(
            String imageName,
            String plannedTitle,
            int queuePosOneBased,
            int queueTotal,
            int resolution,
            String ditheringName,
            int uniqueMaterials,
            String speedLabel,
            long estPaintingMs,
            long estBatchEtaMs,
            String playerName,
            String serverName
    ) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        if (!cfg.isWebhookConfigured() || !cfg.discordNotifyOnStartNext) {
            return;
        }
        boolean isBatch = queueTotal > 1;
        JsonObject embed = new JsonObject();
        embed.addProperty("title", isBatch
                ? "Starting Painting #" + queuePosOneBased + "/" + queueTotal
                : "Starting Painting");
        embed.addProperty("color", 0x5865F2);
        embed.addProperty("timestamp", Instant.now().toString());
        String desc = "Now starting **" + safeLabel(imageName) + "**"
                + ((plannedTitle != null && !plannedTitle.isBlank()) ? "\nPlanned title: `" + plannedTitle.trim() + "`" : "");
        embed.addProperty("description", desc);

        if (cfg.discordIncludeStats) {
            JsonArray fields = new JsonArray();
            fields.add(field("Canvas", resolution + "x" + resolution, true));
            fields.add(field("Dithering", safeLabel(ditheringName), true));
            fields.add(field("Materials", String.valueOf(Math.max(0, uniqueMaterials)), true));
            if (speedLabel != null && !speedLabel.isBlank()) {
                fields.add(field("Speed Mode", speedLabel, true));
            }
            if (estPaintingMs > 0L) {
                fields.add(field("Est. Painting", "~" + EtaPredictor.formatEtaShort(estPaintingMs), true));
            }
            if (isBatch) {
                fields.add(field("Remaining", (queueTotal - queuePosOneBased) + " after this", true));
                if (estBatchEtaMs > 0L) {
                    long finishEpoch = System.currentTimeMillis() + estBatchEtaMs;
                    fields.add(field("Est. Batch Finish",
                            "~" + EtaPredictor.formatEtaShort(estBatchEtaMs) + " · " + EtaPredictor.discordTimestampWithRelative(finishEpoch),
                            false));
                }
            }
            addPlayerServerFields(fields, playerName, serverName);
            embed.add("fields", fields);
        }
        sendEmbedAsync(cfg.discordWebhookUrl, cfg.discordCustomUsername, cfg.discordMentionText, embed, false, null);
    }

    public static void sendProgressMilestone(
            String imageName,
            int milestonePct,
            int actualPct,
            int completedPixels,
            int totalPixels,
            int pass,
            double pixelsPerSec,
            long elapsedMs,
            long paintingEtaMs,
            String batchProgress,
            long batchEtaMs,
            String playerName,
            String serverName
    ) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        if (!cfg.isWebhookConfigured() || cfg.discordProgressIntervalPercent <= 0) {
            return;
        }
        boolean inBatch = batchProgress != null && !batchProgress.isBlank();
        int clampedPct = Math.max(0, Math.min(100, actualPct));
        JsonObject embed = new JsonObject();
        embed.addProperty("title", "Progress — " + milestonePct + "%" + (inBatch ? " (" + batchProgress + ")" : ""));
        embed.addProperty("color", 0x3498DB);
        embed.addProperty("timestamp", Instant.now().toString());
        embed.addProperty("description",
                "`" + ProgressMilestoneTracker.renderProgressBar(clampedPct, 10) + "` **" + clampedPct + "%**\n"
                        + "Painting **" + safeLabel(imageName) + "**");

        if (cfg.discordIncludeStats) {
            JsonArray fields = new JsonArray();
            if (totalPixels > 0) {
                fields.add(field("Pixels", completedPixels + " / " + totalPixels, true));
            }
            if (pixelsPerSec >= 0.1) {
                fields.add(field("Speed", String.format("%.1f px/s (%.2f/t)", pixelsPerSec, pixelsPerSec / 20.0), true));
            }
            fields.add(field("Pass", String.valueOf(Math.max(1, pass)), true));
            fields.add(field("Elapsed", formatDuration(elapsedMs), true));
            if (paintingEtaMs > 0L) {
                long epoch = System.currentTimeMillis() + paintingEtaMs;
                fields.add(field("Painting ETA",
                        "~" + EtaPredictor.formatEtaShort(paintingEtaMs) + " · " + EtaPredictor.discordTimestampWithRelative(epoch),
                        false));
            }
            if (inBatch) {
                fields.add(field("Batch", batchProgress, true));
            }
            if (batchEtaMs > 0L) {
                long epoch = System.currentTimeMillis() + batchEtaMs;
                fields.add(field("Batch ETA",
                        "~" + EtaPredictor.formatEtaShort(batchEtaMs) + " · " + EtaPredictor.discordTimestampWithRelative(epoch),
                        false));
            }
            addPlayerServerFields(fields, playerName, serverName);
            embed.add("fields", fields);
        }
        sendEmbedAsync(cfg.discordWebhookUrl, cfg.discordCustomUsername, cfg.discordMentionText, embed, cfg.discordPingOnProgress, null);
    }

    public static void sendTimedStatusUpdate(
            String imageName,
            String statusSummary,
            int actualPct,
            int completedPixels,
            int totalPixels,
            int pass,
            double pixelsPerSec,
            long elapsedMs,
            long paintingEtaMs,
            String batchProgress,
            long batchEtaMs,
            String playerName,
            String serverName
    ) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        if (!cfg.isWebhookConfigured() || cfg.discordTimeIntervalMinutes <= 0) {
            return;
        }
        boolean inBatch = batchProgress != null && !batchProgress.isBlank();
        int clampedPct = Math.max(0, Math.min(100, actualPct));
        JsonObject embed = new JsonObject();
        embed.addProperty("title", "Periodic Status Update" + (inBatch ? " (" + batchProgress + ")" : ""));
        embed.addProperty("color", 0x1ABC9C);
        embed.addProperty("timestamp", Instant.now().toString());
        String desc = "`" + ProgressMilestoneTracker.renderProgressBar(clampedPct, 10) + "` **" + clampedPct + "%**\n"
                + "Image: **" + safeLabel(imageName) + "**";
        if (statusSummary != null && !statusSummary.isBlank()) {
            desc += "\nStatus: " + statusSummary.trim();
        }
        embed.addProperty("description", truncate(desc, 4000));

        if (cfg.discordIncludeStats) {
            JsonArray fields = new JsonArray();
            if (totalPixels > 0) {
                fields.add(field("Pixels", completedPixels + " / " + totalPixels, true));
            }
            if (pixelsPerSec >= 0.1) {
                fields.add(field("Speed", String.format("%.1f px/s (%.2f/t)", pixelsPerSec, pixelsPerSec / 20.0), true));
            }
            fields.add(field("Pass", String.valueOf(Math.max(1, pass)), true));
            fields.add(field("Elapsed", formatDuration(elapsedMs), true));
            if (paintingEtaMs > 0L) {
                long epoch = System.currentTimeMillis() + paintingEtaMs;
                fields.add(field("Painting ETA",
                        "~" + EtaPredictor.formatEtaShort(paintingEtaMs) + " · " + EtaPredictor.discordTimestampWithRelative(epoch),
                        false));
            }
            if (inBatch) {
                fields.add(field("Batch", batchProgress, true));
            }
            if (batchEtaMs > 0L) {
                long epoch = System.currentTimeMillis() + batchEtaMs;
                fields.add(field("Batch ETA",
                        "~" + EtaPredictor.formatEtaShort(batchEtaMs) + " · " + EtaPredictor.discordTimestampWithRelative(epoch),
                        false));
            }
            addPlayerServerFields(fields, playerName, serverName);
            embed.add("fields", fields);
        }
        sendEmbedAsync(cfg.discordWebhookUrl, cfg.discordCustomUsername, cfg.discordMentionText, embed, cfg.discordPingOnProgress, null);
    }

    public static void sendBatchMilestone(
            int milestonePct,
            int completedCount,
            int totalCount,
            long elapsedMs,
            long batchEtaMs,
            int errorCount,
            String playerName,
            String serverName
    ) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        if (!cfg.isWebhookConfigured() || cfg.discordProgressIntervalPercent <= 0) {
            return;
        }
        int actualPct = totalCount > 0 ? Math.min(100, (completedCount * 100) / totalCount) : milestonePct;
        JsonObject embed = new JsonObject();
        embed.addProperty("title", "Batch Progress — " + milestonePct + "%");
        embed.addProperty("color", 0x9B59B6);
        embed.addProperty("timestamp", Instant.now().toString());
        embed.addProperty("description",
                "`" + ProgressMilestoneTracker.renderProgressBar(actualPct, 10) + "` **" + completedCount + " / " + totalCount + "** (" + actualPct + "%)");

        if (cfg.discordIncludeStats) {
            JsonArray fields = new JsonArray();
            fields.add(field("Completed", completedCount + " / " + totalCount, true));
            fields.add(field("Elapsed", formatDuration(elapsedMs), true));
            fields.add(field("Errors", String.valueOf(Math.max(0, errorCount)), true));
            if (batchEtaMs > 0L) {
                long epoch = System.currentTimeMillis() + batchEtaMs;
                fields.add(field("Batch ETA",
                        "~" + EtaPredictor.formatEtaShort(batchEtaMs) + " · " + EtaPredictor.discordTimestampWithRelative(epoch),
                        false));
            }
            addPlayerServerFields(fields, playerName, serverName);
            embed.add("fields", fields);
        }
        sendEmbedAsync(cfg.discordWebhookUrl, cfg.discordCustomUsername, cfg.discordMentionText, embed, cfg.discordPingOnProgress, null);
    }

    public static void sendDisconnected(
            String title,
            String imageName,
            String reason,
            boolean wasPaused,
            int actualPct,
            int completedPixels,
            int totalPixels,
            long elapsedMs,
            String batchProgress,
            String resumeHint,
            String playerName,
            String serverName,
            boolean synchronous
    ) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        if (!cfg.isWebhookConfigured() || (!cfg.discordNotifyOnDisconnect && !cfg.discordNotifyOnStop)) {
            return;
        }
        int clampedPct = Math.max(0, Math.min(100, actualPct));
        JsonObject embed = new JsonObject();
        embed.addProperty("title", truncate(safeLabel(title), 250));
        embed.addProperty("color", 0xE74C3C);
        embed.addProperty("timestamp", Instant.now().toString());
        String desc = "`" + ProgressMilestoneTracker.renderProgressBar(clampedPct, 10) + "` **" + clampedPct + "%**\n"
                + "Painting **" + safeLabel(imageName) + "** was interrupted.\n"
                + "Reason: **" + safeLabel(reason) + "**";
        embed.addProperty("description", truncate(desc, 4000));

        JsonArray fields = new JsonArray();
        fields.add(field("State", wasPaused ? "Paused" : "Active", true));
        if (totalPixels > 0) {
            fields.add(field("Pixels", completedPixels + " / " + totalPixels, true));
        }
        if (elapsedMs > 0L) {
            fields.add(field("Elapsed", formatDuration(elapsedMs), true));
        }
        if (batchProgress != null && !batchProgress.isBlank()) {
            fields.add(field("Batch Progress", batchProgress, true));
        }
        if (resumeHint != null && !resumeHint.isBlank()) {
            fields.add(field("Resume Hint", resumeHint, false));
        }
        addPlayerServerFields(fields, playerName, serverName);
        if (!fields.isEmpty()) {
            embed.add("fields", fields);
        }

        if (synchronous) {
            sendEmbedSync(cfg.discordWebhookUrl, cfg.discordCustomUsername, cfg.discordMentionText, embed, true, 3000L);
        } else {
            sendEmbedAsync(cfg.discordWebhookUrl, cfg.discordCustomUsername, cfg.discordMentionText, embed, true, null);
        }
    }

    public static void sendStallWarning(
            String imageName,
            int actualPct,
            int pass,
            long stalledSeconds,
            String batchProgress,
            String playerName,
            String serverName
    ) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        if (!cfg.isWebhookConfigured() || (!cfg.discordNotifyOnStop && !cfg.discordNotifyBatchEvents)) {
            return;
        }
        int clampedPct = Math.max(0, Math.min(100, actualPct));
        JsonObject embed = new JsonObject();
        embed.addProperty("title", "Painting Stalled — No Canvas Updates");
        embed.addProperty("color", 0xFFAA00);
        embed.addProperty("timestamp", Instant.now().toString());
        embed.addProperty("description",
                "`" + ProgressMilestoneTracker.renderProgressBar(clampedPct, 10) + "` **" + clampedPct + "%**\n"
                        + "No confirmed canvas updates on **" + safeLabel(imageName) + "** for **" + Math.max(1L, stalledSeconds) + "s**.");
        JsonArray fields = new JsonArray();
        fields.add(field("Pass", String.valueOf(Math.max(1, pass)), true));
        if (batchProgress != null && !batchProgress.isBlank()) {
            fields.add(field("Batch", batchProgress, true));
        }
        addPlayerServerFields(fields, playerName, serverName);
        embed.add("fields", fields);
        sendEmbedAsync(cfg.discordWebhookUrl, cfg.discordCustomUsername, cfg.discordMentionText, embed, true, null);
    }

    public static void sendAutomationLog(
            String title,
            String description,
            int color,
            Map<String, String> extraFields,
            boolean pingUser
    ) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        boolean allowed = pingUser
                ? (cfg.discordNotifyBatchEvents || cfg.discordNotifyOnStop)
                : cfg.discordNotifyBatchEvents;
        if (!cfg.isWebhookConfigured() || !allowed) {
            return;
        }
        JsonObject embed = new JsonObject();
        embed.addProperty("title", truncate(safeLabel(title), 250));
        embed.addProperty("color", color);
        embed.addProperty("timestamp", Instant.now().toString());
        if (description != null && !description.isBlank()) {
            embed.addProperty("description", truncate(description, 4000));
        }
        if (extraFields != null && !extraFields.isEmpty()) {
            JsonArray fields = new JsonArray();
            int added = 0;
            for (Map.Entry<String, String> e : extraFields.entrySet()) {
                if (added >= 20) break;
                if (e.getKey() == null || e.getKey().isBlank() || e.getValue() == null || e.getValue().isBlank()) {
                    continue;
                }
                fields.add(field(truncate(e.getKey(), 250), truncate(e.getValue(), 1000), false));
                added++;
            }
            if (!fields.isEmpty()) {
                embed.add("fields", fields);
            }
        }
        sendEmbedAsync(cfg.discordWebhookUrl, cfg.discordCustomUsername, cfg.discordMentionText, embed, pingUser, null);
    }

    public static void sendBatchFinished(
            int completedCount,
            int totalQueue,
            int startIndexOneBased,
            long totalElapsedMillis,
            List<String> errors,
            String playerName,
            String serverName
    ) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        if (!cfg.isWebhookConfigured() || (!cfg.discordNotifyOnFinish && !cfg.discordNotifyBatchEvents)) {
            return;
        }
        boolean hasErrors = errors != null && !errors.isEmpty();
        JsonObject embed = new JsonObject();
        embed.addProperty("title", hasErrors
                ? "Folder Batch Completed with " + errors.size() + " Error(s)"
                : "Folder Batch Completed!");
        embed.addProperty("color", hasErrors ? 0xFFAA00 : 0x55FF55);
        embed.addProperty("timestamp", Instant.now().toString());

        String rangeStr = "#" + Math.max(1, startIndexOneBased) + "–#" + Math.max(1, totalQueue);
        String desc = "Processed **" + completedCount + "** painting(s) (" + rangeStr + ") in **" + formatDuration(totalElapsedMillis) + "**.";
        embed.addProperty("description", desc);

        JsonArray fields = new JsonArray();
        if (cfg.discordIncludeStats) {
            fields.add(field("Completed", completedCount + " / " + totalQueue, true));
            fields.add(field("Total Time", formatDuration(totalElapsedMillis), true));
            fields.add(field("Errors / Warnings", hasErrors ? String.valueOf(errors.size()) : "0", true));
            addPlayerServerFields(fields, playerName, serverName);
        }
        if (hasErrors) {
            StringBuilder sb = new StringBuilder();
            int shown = 0;
            for (String err : errors) {
                String line = "• " + err;
                if (sb.length() + line.length() + 1 > 940) {
                    int remaining = errors.size() - shown;
                    sb.append("\n...and ").append(remaining).append(" more");
                    break;
                }
                if (sb.length() > 0) sb.append('\n');
                sb.append(line);
                shown++;
            }
            fields.add(field("Error Log", truncate(sb.toString(), 1000), false));
        }
        if (!fields.isEmpty()) {
            embed.add("fields", fields);
        }
        sendEmbedAsync(cfg.discordWebhookUrl, cfg.discordCustomUsername, cfg.discordMentionText, embed, true, null);
    }

    public static void sendMissingItem(String imageName, String itemName, int drawn, int total) {
        sendMissingItem(imageName, itemName, drawn, total, "", "");
    }

    public static void sendMissingItem(
            String imageName,
            String itemName,
            int drawn,
            int total,
            String playerName,
            String serverName
    ) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        if (!cfg.isWebhookConfigured() || !cfg.discordNotifyOnMissingItem) {
            return;
        }
        JsonObject embed = new JsonObject();
        embed.addProperty("title", "Painting Paused — Missing Material");
        embed.addProperty("color", 0xFFAA00);
        embed.addProperty("timestamp", Instant.now().toString());
        embed.addProperty("description", "Ran out of **" + safeLabel(itemName) + "** while painting **" + safeLabel(imageName) + "**.");
        JsonArray fields = new JsonArray();
        if (cfg.discordIncludeStats) {
            int pct = total > 0 ? Math.min(100, (drawn * 100) / total) : 0;
            fields.add(field("Progress", "`" + ProgressMilestoneTracker.renderProgressBar(pct, 10) + "` " + drawn + " / " + total + " (" + pct + "%)", false));
        }
        addPlayerServerFields(fields, playerName, serverName);
        if (!fields.isEmpty()) {
            embed.add("fields", fields);
        }
        sendEmbedAsync(cfg.discordWebhookUrl, cfg.discordCustomUsername, cfg.discordMentionText, embed, true, null);
    }

    public static void sendStopped(String imageName, String reason, int drawn, int total) {
        sendStopped(imageName, reason, drawn, total, 0L, "", "", "");
    }

    public static void sendStopped(
            String imageName,
            String reason,
            int drawn,
            int total,
            long elapsedMs,
            String batchProgress,
            String playerName,
            String serverName
    ) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        if (!cfg.isWebhookConfigured() || !cfg.discordNotifyOnStop) {
            return;
        }
        int pct = total > 0 ? Math.min(100, Math.max(0, (drawn * 100) / total)) : 0;
        JsonObject embed = new JsonObject();
        embed.addProperty("title", "Painting Stopped" + (batchProgress != null && !batchProgress.isBlank() ? " (" + batchProgress + ")" : ""));
        embed.addProperty("color", 0xFF5555);
        embed.addProperty("timestamp", Instant.now().toString());
        String desc = (total > 0 ? "`" + ProgressMilestoneTracker.renderProgressBar(pct, 10) + "` **" + pct + "%**\n" : "")
                + "Stopped painting **" + safeLabel(imageName) + "**.\nReason: " + safeLabel(reason);
        embed.addProperty("description", desc);
        JsonArray fields = new JsonArray();
        if (cfg.discordIncludeStats && total > 0) {
            fields.add(field("Progress", drawn + " / " + total + " (" + pct + "%)", true));
        }
        if (elapsedMs > 0L) {
            fields.add(field("Elapsed", formatDuration(elapsedMs), true));
        }
        if (batchProgress != null && !batchProgress.isBlank()) {
            fields.add(field("Batch", batchProgress, true));
        }
        addPlayerServerFields(fields, playerName, serverName);
        if (!fields.isEmpty()) {
            embed.add("fields", fields);
        }
        sendEmbedAsync(cfg.discordWebhookUrl, cfg.discordCustomUsername, cfg.discordMentionText, embed, true, null);
    }

    public static void sendTest(String webhookUrl, String username, String mention, Consumer<String> callback) {
        String err = validateUrl(webhookUrl);
        if (err != null) {
            if (callback != null) callback.accept("ERR:" + err);
            return;
        }
        JsonObject embed = new JsonObject();
        embed.addProperty("title", "AutoPalette Webhook Connected");
        embed.addProperty("description", "Your Discord webhook is configured and working!");
        embed.addProperty("color", 0x5865F2);
        embed.addProperty("timestamp", Instant.now().toString());
        JsonObject footer = new JsonObject();
        footer.addProperty("text", FOOTER_TEXT);
        embed.add("footer", footer);
        sendEmbedAsync(webhookUrl.trim(), username, mention, embed, true, callback);
    }

    private static String buildPayloadJson(String username, String mention, JsonObject embed, boolean includeMention) {
        if (!embed.has("footer")) {
            JsonObject footer = new JsonObject();
            footer.addProperty("text", FOOTER_TEXT);
            embed.add("footer", footer);
        }
        JsonObject payload = new JsonObject();
        if (username != null && !username.isBlank()) {
            payload.addProperty("username", username.trim());
        }
        if (includeMention && mention != null && !mention.isBlank()) {
            payload.addProperty("content", mention.trim());
        }
        JsonArray embeds = new JsonArray();
        embeds.add(embed);
        payload.add("embeds", embeds);
        return payload.toString();
    }

    private static void sendEmbedAsync(
            String url,
            String username,
            String mention,
            JsonObject embed,
            boolean includeMention,
            Consumer<String> callback
    ) {
        String validationError = validateUrl(url);
        if (validationError != null) {
            if (callback != null) callback.accept("ERR:" + validationError);
            return;
        }
        String body = buildPayloadJson(username, mention, embed, includeMention);
        pendingTasks.incrementAndGet();
        EXECUTOR.submit(() -> {
            try {
                long now = System.nanoTime();
                long waitNanos = MIN_SEND_INTERVAL_NANOS - (now - lastSendNanos);
                if (lastSendNanos > 0L && waitNanos > 0L) {
                    long sleepMs = Math.min(350L, waitNanos / 1_000_000L);
                    if (sleepMs > 0L) {
                        Thread.sleep(sleepMs);
                    }
                }
                postPayload(HTTP_CLIENT, url.trim(), body, Duration.ofSeconds(12), true, callback);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                if (callback != null) callback.accept("ERR:Interrupted");
            } finally {
                int remaining = pendingTasks.decrementAndGet();
                if (remaining <= 0) {
                    synchronized (pendingLock) {
                        pendingLock.notifyAll();
                    }
                }
            }
        });
    }

    private static void sendEmbedSync(
            String url,
            String username,
            String mention,
            JsonObject embed,
            boolean includeMention,
            long timeoutMs
    ) {
        String validationError = validateUrl(url);
        if (validationError != null) {
            return;
        }
        String body = buildPayloadJson(username, mention, embed, includeMention);
        postPayload(SHUTDOWN_HTTP_CLIENT, url.trim(), body, Duration.ofMillis(Math.max(1000L, timeoutMs)), false, null);
    }

    private static void postPayload(
            HttpClient client,
            String url,
            String body,
            Duration timeout,
            boolean allowRetryOn429,
            Consumer<String> callback
    ) {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(timeout)
                    .header("Content-Type", "application/json")
                    .header("User-Agent", "AutoPalette-Minecraft-Mod")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            lastSendNanos = System.nanoTime();
            int code = response.statusCode();
            if (code == 429 && allowRetryOn429) {
                long retryMs = parseRetryAfterMillis(response);
                try {
                    Thread.sleep(retryMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    if (callback != null) callback.accept("ERR:Interrupted");
                    return;
                }
                HttpResponse<String> retryResponse = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                lastSendNanos = System.nanoTime();
                response = retryResponse;
                code = retryResponse.statusCode();
            }
            if (code >= 200 && code < 300) {
                if (callback != null) callback.accept("OK:Sent successfully (HTTP " + code + ").");
            } else {
                String msg = "HTTP " + code + (response.body() != null && !response.body().isBlank() ? ": " + truncate(response.body(), 80) : "");
                System.err.println("[AutoPalette] Discord webhook failed: " + msg);
                if (callback != null) callback.accept("ERR:" + msg);
            }
        } catch (Exception e) {
            String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            System.err.println("[AutoPalette] Discord webhook error: " + msg);
            if (callback != null) callback.accept("ERR:" + truncate(msg, 80));
        }
    }

    private static long parseRetryAfterMillis(HttpResponse<String> response) {
        long fallback = 1500L;
        try {
            Optional<String> header = response.headers().firstValue("Retry-After");
            if (header.isPresent()) {
                double seconds = Double.parseDouble(header.get().trim());
                if (Double.isFinite(seconds) && seconds > 0.0) {
                    return Math.max(250L, Math.min(5000L, Math.round(seconds * 1000.0)));
                }
            }
        } catch (Exception ignored) {
        }
        try {
            String body = response.body();
            if (body != null && !body.isBlank()) {
                JsonElement el = JsonParser.parseString(body);
                if (el.isJsonObject() && el.getAsJsonObject().has("retry_after")) {
                    double seconds = el.getAsJsonObject().get("retry_after").getAsDouble();
                    if (Double.isFinite(seconds) && seconds > 0.0) {
                        return Math.max(250L, Math.min(5000L, Math.round(seconds * 1000.0)));
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return fallback;
    }

    private static void addPlayerServerFields(JsonArray fields, String playerName, String serverName) {
        if (playerName != null && !playerName.isBlank()) {
            fields.add(field("Player", playerName, true));
        }
        if (serverName != null && !serverName.isBlank()) {
            fields.add(field("Server", serverName, false));
        }
    }

    private static JsonObject field(String name, String value, boolean inline) {
        JsonObject f = new JsonObject();
        f.addProperty("name", name);
        f.addProperty("value", value);
        f.addProperty("inline", inline);
        return f;
    }

    private static String safeLabel(String value) {
        return (value == null || value.isBlank()) ? "Unknown" : value;
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 3) + "...";
    }

    public static String formatDuration(long millis) {
        long totalSec = Math.max(0L, millis / 1000L);
        long hours = totalSec / 3600L;
        long mins = (totalSec % 3600L) / 60L;
        long secs = totalSec % 60L;
        if (hours > 0) {
            return String.format("%dh %dm %ds", hours, mins, secs);
        }
        if (mins > 0) {
            return String.format("%dm %ds", mins, secs);
        }
        return secs + "s";
    }
}
