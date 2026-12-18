package com.example.autopalette.client.util;

import com.example.autopalette.client.config.AutoPaletteConfig;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class DiscordWebhookNotifier {
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "AutoPalette-Webhook");
        t.setDaemon(true);
        return t;
    });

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
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        if (!cfg.isWebhookConfigured() || !cfg.discordNotifyOnFinish) {
            return;
        }
        JsonObject embed = new JsonObject();
        embed.addProperty("title", "Painting Finished!");
        embed.addProperty("color", 0x55FF55);
        embed.addProperty("timestamp", Instant.now().toString());
        String desc = "Finished painting **" + safeLabel(imageName) + "** on ArtMap canvas.";
        embed.addProperty("description", desc);

        if (cfg.discordIncludeStats) {
            JsonArray fields = new JsonArray();
            fields.add(field("Canvas", resolution + "x" + resolution, true));
            fields.add(field("Dithering", safeLabel(ditheringName), true));
            fields.add(field("Pixels Drawn", String.valueOf(pixelsDrawn), true));
            fields.add(field("Passes", String.valueOf(Math.max(1, passes)), true));
            fields.add(field("Time", formatDuration(elapsedMillis), true));
            if (playerName != null && !playerName.isBlank()) {
                fields.add(field("Player", playerName, true));
            }
            if (serverName != null && !serverName.isBlank()) {
                fields.add(field("Server", serverName, false));
            }
            embed.add("fields", fields);
        }
        sendEmbedAsync(cfg.discordWebhookUrl, cfg.discordCustomUsername, cfg.discordMentionText, embed, null);
    }

    public static void sendMissingItem(String imageName, String itemName, int drawn, int total) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        if (!cfg.isWebhookConfigured() || !cfg.discordNotifyOnMissingItem) {
            return;
        }
        JsonObject embed = new JsonObject();
        embed.addProperty("title", "Painting Paused — Missing Material");
        embed.addProperty("color", 0xFFAA00);
        embed.addProperty("timestamp", Instant.now().toString());
        embed.addProperty("description", "Ran out of **" + safeLabel(itemName) + "** while painting **" + safeLabel(imageName) + "**.");
        if (cfg.discordIncludeStats) {
            JsonArray fields = new JsonArray();
            int pct = total > 0 ? Math.min(100, (drawn * 100) / total) : 0;
            fields.add(field("Progress", drawn + " / " + total + " (" + pct + "%)", true));
            embed.add("fields", fields);
        }
        sendEmbedAsync(cfg.discordWebhookUrl, cfg.discordCustomUsername, cfg.discordMentionText, embed, null);
    }

    public static void sendStopped(String imageName, String reason, int drawn, int total) {
        AutoPaletteConfig cfg = AutoPaletteConfig.get();
        if (!cfg.isWebhookConfigured() || !cfg.discordNotifyOnStop) {
            return;
        }
        JsonObject embed = new JsonObject();
        embed.addProperty("title", "Painting Stopped");
        embed.addProperty("color", 0xFF5555);
        embed.addProperty("timestamp", Instant.now().toString());
        embed.addProperty("description", "Stopped painting **" + safeLabel(imageName) + "**.\nReason: " + safeLabel(reason));
        if (cfg.discordIncludeStats && total > 0) {
            JsonArray fields = new JsonArray();
            int pct = Math.min(100, (drawn * 100) / total);
            fields.add(field("Progress", drawn + " / " + total + " (" + pct + "%)", true));
            embed.add("fields", fields);
        }
        sendEmbedAsync(cfg.discordWebhookUrl, cfg.discordCustomUsername, cfg.discordMentionText, embed, null);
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
        footer.addProperty("text", "AutoPalette ArtMap Mod");
        embed.add("footer", footer);
        sendEmbedAsync(webhookUrl.trim(), username, mention, embed, callback);
    }

    private static void sendEmbedAsync(
            String url,
            String username,
            String mention,
            JsonObject embed,
            Consumer<String> callback
    ) {
        String validationError = validateUrl(url);
        if (validationError != null) {
            if (callback != null) callback.accept("ERR:" + validationError);
            return;
        }
        JsonObject payload = new JsonObject();
        if (username != null && !username.isBlank()) {
            payload.addProperty("username", username.trim());
        }
        if (mention != null && !mention.isBlank()) {
            payload.addProperty("content", mention.trim());
        }
        JsonArray embeds = new JsonArray();
        embeds.add(embed);
        payload.add("embeds", embeds);

        String body = payload.toString();
        EXECUTOR.submit(() -> {
            try {
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(url.trim()))
                        .timeout(Duration.ofSeconds(12))
                        .header("Content-Type", "application/json")
                        .header("User-Agent", "AutoPalette-Minecraft-Mod")
                        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                        .build();
                HttpResponse<String> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                int code = response.statusCode();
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
        });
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
