package com.example.autopalette.client.painter;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;

/**
 * Closed-loop adaptive pacing controller for AutoPalette Turbo.
 * <p>
 * Monitors live {@code MapItemSavedData.colors} updates pushed back by ArtMap after each stroke to:
 * <ul>
 *     <li>Measure real server round-trip time (RTT)</li>
 *     <li>Auto-detect ArtMap's 150ms brush cooldown (and its unconditional {@code lastStroke} reset lockout)</li>
 *     <li>Safely probe 40ms and 16ms intervals on no-cooldown servers (DFArt / custom forks)</li>
 *     <li>Enforce server main-tick inventory equip barriers against async Netty packet handlers</li>
 *     <li>Detect servers that do not support {@code flowBrush} and fall back automatically</li>
 * </ul>
 * This class has zero Minecraft client singleton dependencies so it can be unit-tested directly.
 */
public final class AdaptivePaceController {
    public static final long HOTBAR_SWITCH_BARRIER_NANOS = 100_000_000L; // 2 server ticks
    public static final long INV_SWAP_BARRIER_NANOS = 200_000_000L;      // 4 server ticks
    public static final long POST_CLICK_BEFORE_EQUIP_NANOS = 50_000_000L; // 1 server tick
    public static final long OFFHAND_SWAP_BARRIER_NANOS = 150_000_000L;  // 3 server ticks

    private static final long COOLDOWN_SAFE_POINT_MS = 172L;
    private static final long COOLDOWN_SAFE_FLOW_MS = 198L;
    private static final long FLOW_WINDOW_GUARD_MS = 235L;
    private static final long LOCKOUT_BREAKER_MS = 275L;
    private static final long MIN_BURST_SPACING_NANOS = 3_000_000L;
    private static final long MAX_BACKOFF_MS = 350L;
    private static final long FAST_PROBE_MS = 40L;
    private static final long BURST_PROBE_MS = 16L;
    private static final long MEDIUM_LOCK_MS = 50L;
    private static final long TELEMETRY_WINDOW_NANOS = 2_000_000_000L;

    public enum SpeedMode {
        DELAY,
        TURBO_AUTO,
        TURBO_BURST;

        public static SpeedMode byId(String id) {
            if (id == null) {
                return TURBO_AUTO;
            }
            for (SpeedMode mode : values()) {
                if (mode.name().equalsIgnoreCase(id.trim())) {
                    return mode;
                }
            }
            return TURBO_AUTO;
        }
    }

    public enum CalibrationState {
        FIXED_DELAY,
        WAIT_FIRST_CONFIRM,
        PROBE_FAST_READY,
        PROBE_FAST_IN_FLIGHT,
        PROBE_BURST_READY,
        PROBE_BURST_IN_FLIGHT,
        CALIBRATED_FAST,
        CALIBRATED_MEDIUM,
        CALIBRATED_COOLDOWN,
        MANUAL_BURST
    }

    private final SpeedMode speedMode;
    private final int targetClicksPerTick;
    private final long delayModeIntervalMs;

    private CalibrationState calibrationState;
    private long effectivePointIntervalMs;
    private long flowIntervalMs;
    private long estimatedRttMs = 120L;
    private boolean serverCooldownDetected = false;
    private boolean flowSupported = true;
    private boolean flowConfirmed = false;
    private int consecutiveDrops = 0;
    private int consecutiveFlowFails = 0;
    private int burstProbeRetries = 0;
    private long pauseUntilNanos = 0L;
    private long lastClickSentNanos = 0L;
    private double burstBudget = 1.0;
    private long lastBudgetRefillNanos = 0L;
    private int confirmedPixelsTotal = 0;
    private int droppedClicksTotal = 0;
    private int probesSentCount = 0;

    private final List<PendingStroke> pending = new ArrayList<>();
    private final Deque<ThroughputSample> throughputSamples = new ArrayDeque<>();

    public AdaptivePaceController(SpeedMode speedMode, int delayTicks, int turboClicksPerTick) {
        this.speedMode = speedMode == null ? SpeedMode.TURBO_AUTO : speedMode;
        this.targetClicksPerTick = Math.max(1, turboClicksPerTick);
        this.delayModeIntervalMs = Math.max(170L, Math.max(0, delayTicks) * 50L);
        reset();
    }

    public void reset() {
        this.pending.clear();
        this.throughputSamples.clear();
        this.estimatedRttMs = 120L;
        this.serverCooldownDetected = false;
        this.flowSupported = true;
        this.flowConfirmed = false;
        this.consecutiveDrops = 0;
        this.consecutiveFlowFails = 0;
        this.burstProbeRetries = 0;
        this.pauseUntilNanos = 0L;
        this.lastClickSentNanos = 0L;
        this.burstBudget = 1.0;
        this.lastBudgetRefillNanos = 0L;
        this.confirmedPixelsTotal = 0;
        this.droppedClicksTotal = 0;
        this.probesSentCount = 0;

        switch (this.speedMode) {
            case DELAY -> {
                this.calibrationState = CalibrationState.FIXED_DELAY;
                this.effectivePointIntervalMs = this.delayModeIntervalMs;
                this.flowIntervalMs = this.delayModeIntervalMs;
            }
            case TURBO_AUTO -> {
                this.calibrationState = CalibrationState.WAIT_FIRST_CONFIRM;
                this.effectivePointIntervalMs = COOLDOWN_SAFE_POINT_MS;
                this.flowIntervalMs = COOLDOWN_SAFE_FLOW_MS;
            }
            case TURBO_BURST -> {
                this.calibrationState = CalibrationState.MANUAL_BURST;
                long targetMs = Math.max(3L, Math.round(50.0 / this.targetClicksPerTick));
                this.effectivePointIntervalMs = targetMs;
                this.flowIntervalMs = Math.max(targetMs, 15L);
            }
        }
    }

    public void resetForNewPass(boolean keepCalibration) {
        this.pending.clear();
        this.pauseUntilNanos = 0L;
        this.consecutiveDrops = 0;
        this.burstBudget = 1.0;
        this.lastBudgetRefillNanos = 0L;
        if (!keepCalibration) {
            reset();
        }
    }

    public SpeedMode getSpeedMode() {
        return this.speedMode;
    }

    public CalibrationState getCalibrationState() {
        return this.calibrationState;
    }

    public boolean isTurboActive() {
        return this.speedMode != SpeedMode.DELAY;
    }

    public boolean isServerCooldownDetected() {
        return this.serverCooldownDetected;
    }

    public boolean isFlowSupported() {
        return this.flowSupported;
    }

    public boolean isFlowConfirmed() {
        return this.flowConfirmed;
    }

    public long getEffectivePointIntervalMs() {
        return this.effectivePointIntervalMs;
    }

    public long getFlowIntervalMs() {
        return this.flowIntervalMs;
    }

    public long getEstimatedRttMs() {
        return this.estimatedRttMs;
    }

    public long getLastClickSentNanos() {
        return this.lastClickSentNanos;
    }

    public int getPendingCount() {
        return this.pending.size();
    }

    public int getConfirmedPixelsTotal() {
        return this.confirmedPixelsTotal;
    }

    public int getDroppedClicksTotal() {
        return this.droppedClicksTotal;
    }

    public int getMaxClicksPerPump() {
        if (this.speedMode == SpeedMode.DELAY || this.serverCooldownDetected) {
            return 1;
        }
        if (this.speedMode == SpeedMode.TURBO_AUTO) {
            return switch (this.calibrationState) {
                case CALIBRATED_FAST -> 4;
                case CALIBRATED_MEDIUM -> 2;
                default -> 1;
            };
        }
        return Math.min(8, Math.max(1, this.targetClicksPerTick));
    }

    public boolean isFlowWindowExpired(long nowNanos) {
        if (!this.serverCooldownDetected || this.lastClickSentNanos == 0L) {
            return false;
        }
        long elapsedMs = (nowNanos - this.lastClickSentNanos) / 1_000_000L;
        return elapsedMs > FLOW_WINDOW_GUARD_MS;
    }

    public long intervalForKindNanos(TurboStrokePlanner.StrokeOp.Kind kind) {
        return intervalForKindNanos(kind, true);
    }

    public long intervalForKindNanos(TurboStrokePlanner.StrokeOp.Kind kind, boolean allowFastProbe) {
        if (allowFastProbe && this.speedMode == SpeedMode.TURBO_AUTO) {
            if (this.calibrationState == CalibrationState.PROBE_FAST_READY) {
                return FAST_PROBE_MS * 1_000_000L;
            }
            if (this.calibrationState == CalibrationState.PROBE_BURST_READY) {
                return BURST_PROBE_MS * 1_000_000L;
            }
        }
        if (kind == TurboStrokePlanner.StrokeOp.Kind.RIGHT_CLICK_FLOW) {
            return this.flowIntervalMs * 1_000_000L;
        }
        return this.effectivePointIntervalMs * 1_000_000L;
    }

    public long nextClickReadyNanos(TurboStrokePlanner.StrokeOp.Kind kind, long lastClickNanos, long equipReadyNanos) {
        return nextClickReadyNanos(kind, true, lastClickNanos, equipReadyNanos);
    }

    public long nextClickReadyNanos(
            TurboStrokePlanner.StrokeOp.Kind kind,
            boolean allowFastProbe,
            long lastClickNanos,
            long equipReadyNanos
    ) {
        long intervalReady = lastClickNanos == 0L ? 0L : (lastClickNanos + intervalForKindNanos(kind, allowFastProbe));
        long ready = Math.max(equipReadyNanos, intervalReady);
        return Math.max(ready, this.pauseUntilNanos);
    }

    public boolean canSendClickNow(TurboStrokePlanner.StrokeOp op, long nowNanos, long equipReadyNanos) {
        if (nowNanos < equipReadyNanos || nowNanos < this.pauseUntilNanos) {
            return false;
        }
        if (this.speedMode == SpeedMode.TURBO_BURST
                && !this.serverCooldownDetected
                && this.effectivePointIntervalMs < 16L) {
            if (this.lastClickSentNanos != 0L && nowNanos < this.lastClickSentNanos + MIN_BURST_SPACING_NANOS) {
                return false;
            }
            long intervalMs = op.kind == TurboStrokePlanner.StrokeOp.Kind.RIGHT_CLICK_FLOW
                    ? this.flowIntervalMs
                    : this.effectivePointIntervalMs;
            long barrierEnd = Math.max(equipReadyNanos, this.pauseUntilNanos);
            if (this.lastBudgetRefillNanos == 0L || this.lastBudgetRefillNanos < barrierEnd) {
                this.burstBudget = 1.0;
                this.lastBudgetRefillNanos = nowNanos;
            } else {
                long elapsedNanos = Math.max(0L, nowNanos - this.lastBudgetRefillNanos);
                double added = elapsedNanos / (Math.max(1L, intervalMs) * 1_000_000.0);
                this.burstBudget = Math.min(getMaxClicksPerPump(), this.burstBudget + added);
                this.lastBudgetRefillNanos = nowNanos;
            }
            return this.burstBudget >= 1.0;
        }
        boolean allowFastProbe = op.kind == TurboStrokePlanner.StrokeOp.Kind.LEFT_CLICK && !op.isBreaker;
        return nowNanos >= nextClickReadyNanos(op.kind, allowFastProbe, this.lastClickSentNanos, equipReadyNanos);
    }

    public boolean canPipelineEquip(long nowNanos) {
        if (this.lastClickSentNanos == 0L) {
            return true;
        }
        return nowNanos >= this.lastClickSentNanos + POST_CLICK_BEFORE_EQUIP_NANOS;
    }

    public void recordManualPause(long durationMs, long nowNanos) {
        long until = nowNanos + durationMs * 1_000_000L;
        if (until > this.pauseUntilNanos) {
            this.pauseUntilNanos = until;
        }
    }

    public void recordThroughputCredit(int pixelCount, long nowNanos) {
        if (pixelCount <= 0) {
            return;
        }
        this.throughputSamples.addLast(new ThroughputSample(nowNanos, pixelCount));
        pruneTelemetry(nowNanos);
    }

    /**
     * Records a paint click that was just dispatched to the server.
     *
     * @param op             the stroke op sent
     * @param liveMapColors  current client map byte array right BEFORE the server replies
     * @param resolution     canvas resolution (32/64/128)
     * @param nowNanos       dispatch timestamp
     * @param flowWindowSafe false if a lag spike already pushed elapsed time past ArtMap's 250ms flow window
     */
    public void recordClickSent(
            TurboStrokePlanner.StrokeOp op,
            byte[] liveMapColors,
            int resolution,
            long nowNanos,
            boolean flowWindowSafe
    ) {
        long actualIntervalMs = this.lastClickSentNanos == 0L
                ? 999L
                : Math.max(0L, (nowNanos - this.lastClickSentNanos) / 1_000_000L);
        this.lastClickSentNanos = nowNanos;
        if (this.speedMode == SpeedMode.TURBO_BURST
                && !this.serverCooldownDetected
                && this.effectivePointIntervalMs < 16L) {
            this.burstBudget = Math.max(0.0, this.burstBudget - 1.0);
        }

        boolean isProbe = false;
        ProbeKind probeKind = ProbeKind.NONE;
        if (op.kind == TurboStrokePlanner.StrokeOp.Kind.LEFT_CLICK
                && !op.isBreaker
                && this.speedMode == SpeedMode.TURBO_AUTO) {
            if (this.calibrationState == CalibrationState.PROBE_FAST_READY && actualIntervalMs <= 65L) {
                this.calibrationState = CalibrationState.PROBE_FAST_IN_FLIGHT;
                isProbe = true;
                probeKind = ProbeKind.FAST_40MS;
                this.probesSentCount++;
            } else if (this.calibrationState == CalibrationState.PROBE_BURST_READY && actualIntervalMs <= 28L) {
                this.calibrationState = CalibrationState.PROBE_BURST_IN_FLIGHT;
                isProbe = true;
                probeKind = ProbeKind.BURST_16MS;
                this.probesSentCount++;
            }
        }

        if (liveMapColors == null) {
            recordThroughputCredit(op.pixelCount(), nowNanos);
            return;
        }

        boolean isFlow = false;
        int[] checkIndices;
        if (op.kind == TurboStrokePlanner.StrokeOp.Kind.RIGHT_CLICK_FLOW && op.coveredCoords.length >= 3) {
            int startPacked = op.coveredCoords[0];
            int midPacked = op.coveredCoords[op.coveredCoords.length / 2];
            int endPacked = op.coveredCoords[op.coveredCoords.length - 1];
            int sIdx = TurboStrokePlanner.mapIndex(TurboStrokePlanner.unpackX(startPacked), TurboStrokePlanner.unpackY(startPacked), resolution);
            int mIdx = TurboStrokePlanner.mapIndex(TurboStrokePlanner.unpackX(midPacked), TurboStrokePlanner.unpackY(midPacked), resolution);
            int eIdx = TurboStrokePlanner.mapIndex(TurboStrokePlanner.unpackX(endPacked), TurboStrokePlanner.unpackY(endPacked), resolution);
            if (mIdx != sIdx && mIdx != eIdx
                    && mIdx >= 0 && mIdx < liveMapColors.length
                    && liveMapColors[mIdx] != op.expectedByte) {
                isFlow = true;
                checkIndices = new int[]{sIdx, mIdx, eIdx};
            } else {
                checkIndices = new int[]{eIdx};
            }
        } else {
            int idx = TurboStrokePlanner.mapIndex(op.x, op.y, resolution);
            checkIndices = new int[]{idx};
        }

        // Skip adding to verification tracking if every checked pixel already matches expectedByte
        // (avoids instant 0ms false confirmation corrupting RTT or cooldown probing).
        boolean anyUnmatched = false;
        for (int idx : checkIndices) {
            if (idx >= 0 && idx < liveMapColors.length && liveMapColors[idx] != op.expectedByte) {
                anyUnmatched = true;
                break;
            }
        }
        if (!anyUnmatched) {
            if (!isProbe) {
                recordThroughputCredit(op.pixelCount(), nowNanos);
                return;
            }
            // A probe click landed on an already-matching pixel; wait for the next unmatched click
            if (probeKind == ProbeKind.FAST_40MS) {
                this.calibrationState = CalibrationState.PROBE_FAST_READY;
            } else if (probeKind == ProbeKind.BURST_16MS) {
                this.calibrationState = CalibrationState.PROBE_BURST_READY;
            }
            return;
        }

        // For non-probe flow clicks on a known cooldown server where the server might apply pixels
        // slightly out of order under high RTT, track cleanly with full dynamic timeout.
        this.pending.add(new PendingStroke(
                nowNanos,
                checkIndices,
                op.expectedByte,
                isFlow,
                flowWindowSafe,
                actualIntervalMs,
                op.pixelCount(),
                probeKind
        ));
    }

    /**
     * Polls live client map bytes against in-flight strokes, updates RTT/calibration/backoff,
     * and returns any transitions that {@link AutoPainter} should react to.
     */
    public PollResult pollConfirmations(byte[] liveMapColors, long nowNanos) {
        PollResult result = new PollResult();
        if (liveMapColors == null || this.pending.isEmpty()) {
            pruneTelemetry(nowNanos);
            return result;
        }

        long timeoutMs = Math.max(480L, Math.min(1200L, this.estimatedRttMs * 2L + 280L));
        long timeoutNanos = timeoutMs * 1_000_000L;

        Iterator<PendingStroke> it = this.pending.iterator();
        while (it.hasNext()) {
            PendingStroke ps = it.next();
            boolean allMatched = true;
            for (int idx : ps.checkMapIndices) {
                if (idx < 0 || idx >= liveMapColors.length || liveMapColors[idx] != ps.expectedByte) {
                    allMatched = false;
                    break;
                }
            }

            if (allMatched) {
                it.remove();
                long rttMs = Math.max(10L, (nowNanos - ps.sentNanos) / 1_000_000L);
                this.estimatedRttMs = (this.estimatedRttMs * 3L + rttMs) / 4L;
                this.consecutiveDrops = 0;
                this.confirmedPixelsTotal += ps.pixelCount;
                result.confirmedPixels += ps.pixelCount;
                recordThroughputCredit(ps.pixelCount, nowNanos);

                if (ps.isFlowLine) {
                    this.flowConfirmed = true;
                    this.consecutiveFlowFails = 0;
                }

                if (this.speedMode == SpeedMode.TURBO_AUTO) {
                    handleAutoConfirm(ps, result);
                }
                continue;
            }

            if (nowNanos - ps.sentNanos >= timeoutNanos) {
                it.remove();
                if (ps.isFlowLine) {
                    int endIdx = ps.checkMapIndices[ps.checkMapIndices.length - 1];
                    boolean endMatched = endIdx >= 0 && endIdx < liveMapColors.length
                            && liveMapColors[endIdx] == ps.expectedByte;
                    if (endMatched) {
                        // Endpoint landed, so click was NOT dropped by cooldown!
                        // Middle pixel missed -> either lag expired flow window or server lacks flowBrush.
                        this.consecutiveDrops = 0;
                        if (ps.flowWindowSafe && ps.actualIntervalMs <= 225L) {
                            this.consecutiveFlowFails++;
                            if (!this.flowConfirmed && this.consecutiveFlowFails >= 3 && this.flowSupported) {
                                this.flowSupported = false;
                                result.disableFlowFallback = true;
                                result.message = "§e[Turbo] Server lacks flowBrush — switching to point strokes.";
                            }
                        }
                        if (this.speedMode == SpeedMode.TURBO_AUTO) {
                            handleAutoConfirm(ps, result);
                        }
                        continue;
                    }
                }

                // Endpoint missed -> server dropped click (cooldown, rate limit, or packet loss)
                this.droppedClicksTotal++;
                if (this.speedMode == SpeedMode.TURBO_AUTO && ps.probeKind != ProbeKind.NONE) {
                    handleProbeTimeout(ps, nowNanos, result);
                    continue;
                }

                // Normal drop guard (TURBO_BURST or post-calibration TURBO_AUTO)
                this.consecutiveDrops++;
                if (ps.actualIntervalMs < 165L && this.consecutiveDrops >= 2) {
                    lockCooldownMode(nowNanos, result,
                            "§e[Turbo] Detected ~150ms server cooldown — pacing at 172ms/198ms + flow lines.");
                } else if (this.effectivePointIntervalMs >= 165L && this.consecutiveDrops >= 3) {
                    this.effectivePointIntervalMs = Math.min(MAX_BACKOFF_MS, this.effectivePointIntervalMs + 20L);
                    this.flowIntervalMs = Math.max(this.flowIntervalMs, Math.min(230L, this.effectivePointIntervalMs + 20L));
                    this.pauseUntilNanos = Math.max(this.pauseUntilNanos, nowNanos + LOCKOUT_BREAKER_MS * 1_000_000L);
                    this.consecutiveDrops = 0;
                    result.triggeredBackoff = true;
                    result.message = "§e[Turbo] High drop rate — backing off to " + this.effectivePointIntervalMs + "ms.";
                }
            }
        }
        pruneTelemetry(nowNanos);
        return result;
    }

    private void handleAutoConfirm(PendingStroke ps, PollResult result) {
        if (this.calibrationState == CalibrationState.WAIT_FIRST_CONFIRM) {
            this.calibrationState = CalibrationState.PROBE_FAST_READY;
            if (this.lastClickSentNanos != 0L) {
                this.pauseUntilNanos = Math.max(this.pauseUntilNanos, this.lastClickSentNanos + 180_000_000L);
            }
        } else if (ps.probeKind == ProbeKind.FAST_40MS
                && this.calibrationState == CalibrationState.PROBE_FAST_IN_FLIGHT) {
            this.calibrationState = CalibrationState.PROBE_BURST_READY;
        } else if (ps.probeKind == ProbeKind.BURST_16MS
                && this.calibrationState == CalibrationState.PROBE_BURST_IN_FLIGHT) {
            this.calibrationState = CalibrationState.CALIBRATED_FAST;
            this.effectivePointIntervalMs = BURST_PROBE_MS;
            this.flowIntervalMs = 20L;
            result.message = "§d[Turbo] No server cooldown detected — locked at 16ms (~3x/t + flow)!";
        }
    }

    private void handleProbeTimeout(PendingStroke ps, long nowNanos, PollResult result) {
        if (ps.probeKind == ProbeKind.FAST_40MS) {
            lockCooldownMode(nowNanos, result,
                    "§d[Turbo] ArtMap 150ms cooldown detected — locked at 172ms/198ms + flow compression.");
        } else if (ps.probeKind == ProbeKind.BURST_16MS) {
            if (this.burstProbeRetries < 1) {
                this.burstProbeRetries++;
                this.pauseUntilNanos = Math.max(this.pauseUntilNanos, nowNanos + 120_000_000L);
                this.calibrationState = CalibrationState.PROBE_BURST_READY;
            } else {
                this.calibrationState = CalibrationState.CALIBRATED_MEDIUM;
                this.effectivePointIntervalMs = MEDIUM_LOCK_MS;
                this.flowIntervalMs = 55L;
                this.pauseUntilNanos = Math.max(this.pauseUntilNanos, nowNanos + LOCKOUT_BREAKER_MS * 1_000_000L);
                result.message = "§d[Turbo] Server accepts ~40-50ms strokes — locked at 50ms + flow lines!";
            }
        }
    }

    private void lockCooldownMode(long nowNanos, PollResult result, String message) {
        this.serverCooldownDetected = true;
        this.calibrationState = CalibrationState.CALIBRATED_COOLDOWN;
        this.effectivePointIntervalMs = COOLDOWN_SAFE_POINT_MS;
        this.flowIntervalMs = COOLDOWN_SAFE_FLOW_MS;
        this.pauseUntilNanos = Math.max(this.pauseUntilNanos, nowNanos + LOCKOUT_BREAKER_MS * 1_000_000L);
        this.burstBudget = 0.0;
        this.consecutiveDrops = 0;
        result.cooldownDetected = true;
        result.message = message;
    }

    private void pruneTelemetry(long nowNanos) {
        long cutoff = nowNanos - TELEMETRY_WINDOW_NANOS;
        while (!this.throughputSamples.isEmpty() && this.throughputSamples.peekFirst().timestampNanos < cutoff) {
            this.throughputSamples.pollFirst();
        }
    }

    public double getPixelsPerSecond(long nowNanos) {
        pruneTelemetry(nowNanos);
        if (this.throughputSamples.isEmpty()) {
            return 0.0;
        }
        int sum = 0;
        for (ThroughputSample s : this.throughputSamples) {
            sum += s.pixels;
        }
        long oldest = this.throughputSamples.peekFirst().timestampNanos;
        double spanSeconds = Math.max(0.25, Math.min(2.0, (nowNanos - oldest) / 1_000_000_000.0 + 0.05));
        return sum / spanSeconds;
    }

    public double getPixelsPerTick(long nowNanos) {
        return getPixelsPerSecond(nowNanos) / 20.0;
    }

    public String getEngineSummary() {
        if (this.speedMode == SpeedMode.DELAY) {
            return "Safe " + this.delayModeIntervalMs + "ms";
        }
        String flowTag = this.flowSupported ? "+Flow" : "Point";
        return switch (this.calibrationState) {
            case WAIT_FIRST_CONFIRM, PROBE_FAST_READY, PROBE_FAST_IN_FLIGHT, PROBE_BURST_READY, PROBE_BURST_IN_FLIGHT ->
                    "Calibrating... " + flowTag;
            case CALIBRATED_FAST -> "Fast " + this.effectivePointIntervalMs + "ms " + flowTag;
            case CALIBRATED_MEDIUM -> "Mid " + this.effectivePointIntervalMs + "ms " + flowTag;
            case CALIBRATED_COOLDOWN -> "CD " + this.effectivePointIntervalMs + "/" + this.flowIntervalMs + "ms " + flowTag;
            case MANUAL_BURST -> this.effectivePointIntervalMs + "ms " + flowTag;
            case FIXED_DELAY -> "Safe " + this.delayModeIntervalMs + "ms";
        };
    }

    private enum ProbeKind {
        NONE,
        FAST_40MS,
        BURST_16MS
    }

    private record ThroughputSample(long timestampNanos, int pixels) {
    }

    private static final class PendingStroke {
        final long sentNanos;
        final int[] checkMapIndices;
        final byte expectedByte;
        final boolean isFlowLine;
        final boolean flowWindowSafe;
        final long actualIntervalMs;
        final int pixelCount;
        final ProbeKind probeKind;

        PendingStroke(
                long sentNanos,
                int[] checkMapIndices,
                byte expectedByte,
                boolean isFlowLine,
                boolean flowWindowSafe,
                long actualIntervalMs,
                int pixelCount,
                ProbeKind probeKind
        ) {
            this.sentNanos = sentNanos;
            this.checkMapIndices = checkMapIndices;
            this.expectedByte = expectedByte;
            this.isFlowLine = isFlowLine;
            this.flowWindowSafe = flowWindowSafe;
            this.actualIntervalMs = actualIntervalMs;
            this.pixelCount = pixelCount;
            this.probeKind = probeKind;
        }
    }

    public static final class PollResult {
        public int confirmedPixels = 0;
        public boolean cooldownDetected = false;
        public boolean disableFlowFallback = false;
        public boolean triggeredBackoff = false;
        public String message = null;
    }
}
