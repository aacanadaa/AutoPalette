package com.example.autopalette.client.automation;

import java.util.List;

/**
 * Pure, unit-testable ETA & time prediction engine for single paintings and folder batches.
 * Combines live click pacing observations with session-calibrated fallback estimates.
 */
public final class EtaPredictor {
    private static volatile double sessionClickMs = 0.0;
    private static volatile long sessionLastPaintingMs = 0L;
    private static volatile int sessionLastResolution = 0;

    private EtaPredictor() {
    }

    public static void resetSessionCalibration() {
        sessionClickMs = 0.0;
        sessionLastPaintingMs = 0L;
        sessionLastResolution = 0;
    }

    public static void recordMeasuredClickMs(double clickMs) {
        if (!Double.isFinite(clickMs) || clickMs < 5.0 || clickMs > 5000.0) {
            return;
        }
        double prev = sessionClickMs;
        sessionClickMs = (prev <= 0.0) ? clickMs : (0.4 * clickMs + 0.6 * prev);
    }

    public static void recordCompletedPainting(int resolution, long elapsedMs) {
        if (resolution <= 0 || elapsedMs <= 0L) {
            return;
        }
        sessionLastResolution = resolution;
        sessionLastPaintingMs = elapsedMs;
    }

    public static long estimateRemainingMillis(
            int completedClicks,
            int totalClicks,
            long activeElapsedMs,
            long paceClickIntervalNanos,
            boolean includeVerifyTail
    ) {
        if (totalClicks <= 0) {
            return -1L;
        }
        if (completedClicks >= totalClicks) {
            return 0L;
        }
        int rem = totalClicks - Math.max(0, completedClicks);
        double paceMs = paceClickIntervalNanos > 0L
                ? Math.max(8.0, paceClickIntervalNanos / 1_000_000.0)
                : (sessionClickMs > 0.0 ? sessionClickMs : 185.0);
        double modelMsPerClick = paceMs * 1.15;

        double effMsPerClick;
        if (completedClicks >= 8 && activeElapsedMs >= 2000L) {
            double obsMsPerClick = (double) activeElapsedMs / completedClicks;
            double weight = Math.min(1.0, completedClicks / 40.0);
            effMsPerClick = weight * obsMsPerClick + (1.0 - weight) * modelMsPerClick;
        } else {
            effMsPerClick = modelMsPerClick;
        }

        double est = rem * effMsPerClick;
        if (includeVerifyTail) {
            est = est * 1.05 + 1500.0;
        }
        return Math.max(0L, Math.round(est));
    }

    public static long estimateStaticPaintingMillis(
            int resolution,
            int uniqueShades,
            String speedMode,
            int delayTicks,
            int turboBurst,
            boolean flowLines
    ) {
        if (resolution <= 0) {
            return -1L;
        }
        if (sessionLastPaintingMs > 0L && sessionLastResolution == resolution) {
            return sessionLastPaintingMs;
        }
        int pixels = resolution * resolution;
        double shadeFactor = uniqueShades > 1 ? 1.35 : 1.0;
        double flowFactor;
        if (flowLines && !"DELAY".equalsIgnoreCase(speedMode)) {
            flowFactor = uniqueShades <= 8 ? 0.25 : (uniqueShades <= 24 ? 0.45 : 0.62);
        } else {
            flowFactor = 1.0;
        }
        double estClicks = Math.max(1.0, pixels * shadeFactor * flowFactor);

        double msPerClick;
        if ("DELAY".equalsIgnoreCase(speedMode)) {
            msPerClick = Math.max(50.0, delayTicks * 50.0) * 1.10;
        } else if (sessionClickMs > 0.0) {
            msPerClick = sessionClickMs * 1.15;
        } else if ("TURBO_BURST".equalsIgnoreCase(speedMode)) {
            msPerClick = Math.max(12.0, 50.0 / Math.max(1, turboBurst)) * 1.20;
        } else {
            msPerClick = 190.0;
        }
        return Math.max(1000L, Math.round(estClicks * msPerClick));
    }

    public static long estimateBatchRemainingMillis(
            long currentRemainingMs,
            int remainingAfterCurrent,
            List<Long> completedDurationsMs,
            long fallbackPerPaintingMs,
            long perTileOverheadMs
    ) {
        long cur = Math.max(0L, currentRemainingMs);
        if (remainingAfterCurrent <= 0) {
            return cur;
        }
        long avgTileMs = 0L;
        if (completedDurationsMs != null && !completedDurationsMs.isEmpty()) {
            long sum = 0L;
            int count = 0;
            for (Long d : completedDurationsMs) {
                if (d != null && d > 0L) {
                    sum += d;
                    count++;
                }
            }
            if (count > 0) {
                avgTileMs = sum / count;
            }
        }
        if (avgTileMs <= 0L) {
            avgTileMs = Math.max(0L, fallbackPerPaintingMs);
        }
        if (avgTileMs <= 0L) {
            return -1L;
        }
        return cur + remainingAfterCurrent * (avgTileMs + Math.max(0L, perTileOverheadMs));
    }

    public static String formatEtaShort(long millis) {
        if (millis < 0L) {
            return "?";
        }
        if (millis < 1000L) {
            return "<1s";
        }
        long sec = (millis + 500L) / 1000L;
        if (sec < 60L) {
            return sec + "s";
        }
        if (sec < 3600L) {
            long m = sec / 60L;
            long s = sec % 60L;
            return s == 0L ? (m + "m") : (m + "m " + s + "s");
        }
        long h = sec / 3600L;
        long m = (sec % 3600L) / 60L;
        return h + "h " + m + "m";
    }

    public static String discordTimestampWithRelative(long futureEpochMillis) {
        long epochSec = Math.max(0L, futureEpochMillis / 1000L);
        return "<t:" + epochSec + ":R> (<t:" + epochSec + ":t>)";
    }
}
