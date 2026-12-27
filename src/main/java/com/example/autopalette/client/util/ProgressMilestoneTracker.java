package com.example.autopalette.client.util;

/**
 * Pure, dependency-free tracker for Discord progress percentage milestones
 * and optional periodic timed status updates.
 */
public final class ProgressMilestoneTracker {
    public static final int[] PROGRESS_INTERVAL_PRESETS = {0, 50, 25, 20, 10};
    public static final int[] TIME_INTERVAL_PRESETS = {0, 5, 10, 15, 30, 60};

    private int lastMilestonePct = 0;
    private long lastMilestoneSentMs = 0L;
    private long lastTimedSentMs = 0L;

    public static int snapProgressInterval(int value) {
        for (int preset : PROGRESS_INTERVAL_PRESETS) {
            if (preset == value) {
                return preset;
            }
        }
        if (value <= 0) {
            return 0;
        }
        int best = PROGRESS_INTERVAL_PRESETS[1];
        int bestDiff = Integer.MAX_VALUE;
        for (int i = 1; i < PROGRESS_INTERVAL_PRESETS.length; i++) {
            int preset = PROGRESS_INTERVAL_PRESETS[i];
            int diff = Math.abs(value - preset);
            if (diff < bestDiff) {
                best = preset;
                bestDiff = diff;
            }
        }
        return best;
    }

    public static int nextProgressInterval(int current) {
        int snapped = snapProgressInterval(current);
        for (int i = 0; i < PROGRESS_INTERVAL_PRESETS.length; i++) {
            if (PROGRESS_INTERVAL_PRESETS[i] == snapped) {
                return PROGRESS_INTERVAL_PRESETS[(i + 1) % PROGRESS_INTERVAL_PRESETS.length];
            }
        }
        return PROGRESS_INTERVAL_PRESETS[0];
    }

    public static String formatProgressInterval(int value) {
        int snapped = snapProgressInterval(value);
        return snapped <= 0 ? "Off" : snapped + "%";
    }

    public static int snapTimeInterval(int value) {
        for (int preset : TIME_INTERVAL_PRESETS) {
            if (preset == value) {
                return preset;
            }
        }
        if (value <= 0) {
            return 0;
        }
        int best = TIME_INTERVAL_PRESETS[1];
        int bestDiff = Integer.MAX_VALUE;
        for (int i = 1; i < TIME_INTERVAL_PRESETS.length; i++) {
            int preset = TIME_INTERVAL_PRESETS[i];
            int diff = Math.abs(value - preset);
            if (diff < bestDiff) {
                best = preset;
                bestDiff = diff;
            }
        }
        return best;
    }

    public static int nextTimeInterval(int current) {
        int snapped = snapTimeInterval(current);
        for (int i = 0; i < TIME_INTERVAL_PRESETS.length; i++) {
            if (TIME_INTERVAL_PRESETS[i] == snapped) {
                return TIME_INTERVAL_PRESETS[(i + 1) % TIME_INTERVAL_PRESETS.length];
            }
        }
        return TIME_INTERVAL_PRESETS[0];
    }

    public static String formatTimeInterval(int value) {
        int snapped = snapTimeInterval(value);
        return snapped <= 0 ? "Off" : snapped + "m";
    }

    public static String renderProgressBar(int percent, int width) {
        int safeWidth = Math.max(1, width);
        int clamped = Math.max(0, Math.min(100, percent));
        int filled = (clamped * safeWidth) / 100;
        StringBuilder sb = new StringBuilder(safeWidth);
        for (int i = 0; i < safeWidth; i++) {
            sb.append(i < filled ? '█' : '░');
        }
        return sb.toString();
    }

    public void resetForNewPainting(long nowMs) {
        this.lastMilestonePct = 0;
        this.lastMilestoneSentMs = 0L;
    }

    public void resetSession(long nowMs) {
        this.lastMilestonePct = 0;
        this.lastMilestoneSentMs = 0L;
        this.lastTimedSentMs = nowMs;
    }

    /**
     * Checks whether a progress percentage milestone should fire.
     * Consolidates skipped intermediate milestones and respects {@code minGapMs}
     * without advancing {@code lastMilestonePct} when throttled so a later tick still fires.
     */
    public int checkProgressMilestone(int currentPercent, int intervalPercent, long nowMs, long minGapMs) {
        if (intervalPercent <= 0 || currentPercent < intervalPercent || currentPercent >= 100) {
            return -1;
        }
        int milestone = (currentPercent / intervalPercent) * intervalPercent;
        if (milestone >= 100 || milestone <= this.lastMilestonePct) {
            return -1;
        }
        if (this.lastMilestoneSentMs > 0L && minGapMs > 0L && (nowMs - this.lastMilestoneSentMs) < minGapMs) {
            return -1;
        }
        this.lastMilestonePct = milestone;
        this.lastMilestoneSentMs = nowMs;
        return milestone;
    }

    /**
     * Checks whether a periodic timed status notification should fire.
     */
    public boolean checkTimedInterval(int intervalMinutes, long nowMs) {
        if (intervalMinutes <= 0) {
            return false;
        }
        if (this.lastTimedSentMs <= 0L) {
            this.lastTimedSentMs = nowMs;
            return false;
        }
        long periodMs = intervalMinutes * 60_000L;
        if ((nowMs - this.lastTimedSentMs) >= periodMs) {
            this.lastTimedSentMs = nowMs;
            return true;
        }
        return false;
    }
}
