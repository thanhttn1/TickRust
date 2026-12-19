package me.thanhtnt2.tickrust.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;

public final class CoreMsptGovernor {
    private static final Logger LOGGER = LoggerFactory.getLogger("TickRust/Governor");

    public static final int PRESSURE_CALM = 0;
    public static final int PRESSURE_ELEVATED = 1;
    public static final int PRESSURE_THROTTLING = 2;
    public static final int PRESSURE_EMERGENCY = 3;

    private static final int RING_SIZE = 64;
    private static final double EWMA_ALPHA = 0.15;
    private static final long EMERGENCY_WARN_COOLDOWN_NS = 30_000_000_000L;

    private static long tickStartNs = 0L;
    private static long serverTickCount = 0L;
    private static long lastEmergencyWarnNs = 0L;

    private static volatile int pressure = PRESSURE_CALM;
    private static volatile int tier2Stride = 1;
    private static volatile int tier3Stride = 1;
    private static volatile int ewmaUs = 0;
    private static volatile int p95Us = 0;

    private static volatile long throttledBeTicks = 0L;
    private static volatile long throttledEntityTicks = 0L;
    private static volatile long protectedTier0Ticks = 0L;

    private static final JavaGovernorState JAVA_FALLBACK = new JavaGovernorState();

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_ADAPTIVE_MSPT_GOVERNOR, CoreMsptGovernor::reset);
    }

    public record GovernorSnapshot(
            boolean enabled,
            int pressure,
            String pressureName,
            int tier2Stride,
            int tier3Stride,
            double ewmaMspt,
            double p95Mspt,
            long throttledBeTicks,
            long throttledEntityTicks,
            long protectedTier0Ticks
    ) {
    }

    private CoreMsptGovernor() {
    }

    public static void onServerTickPre() {
        serverTickCount++;
        if (RuntimeFlags.isGovernorEnabled() || RuntimeFlags.isTelemetryEnabled()) {
            tickStartNs = System.nanoTime();
        } else {
            tickStartNs = 0L;
        }
    }

    public static void onServerTickPost() {
        long start = tickStartNs;
        tickStartNs = 0L;
        if (start == 0L) {
            return;
        }
        long durationNs = Math.max(0L, System.nanoTime() - start);
        if (!RuntimeFlags.isGovernorEnabled()) {
            long packed = JAVA_FALLBACK.recordTick(
                    durationNs,
                    RuntimeFlags.getGovernorTargetMspt(),
                    RuntimeFlags.getGovernorTier2StartMs(),
                    RuntimeFlags.getGovernorTier3StartMs(),
                    RuntimeFlags.getGovernorHardCapMs(),
                    1
            );
            ewmaUs = unpackEwmaUs(packed);
            p95Us = unpackP95Us(packed);
            pressure = PRESSURE_CALM;
            tier2Stride = 1;
            tier3Stride = 1;
            return;
        }

        double target = RuntimeFlags.getGovernorTargetMspt();
        double t2 = RuntimeFlags.getGovernorTier2StartMs();
        double t3 = RuntimeFlags.getGovernorTier3StartMs();
        double hardCap = RuntimeFlags.getGovernorHardCapMs();
        int maxStride = RuntimeFlags.getGovernorMaxStride();

        long packed;
        if (NativeBridgeLoader.isNativeActive()) {
            packed = TickRustNative.nativeCoreGovernorRecordTick(durationNs, target, t2, t3, hardCap, maxStride);
        } else {
            packed = JAVA_FALLBACK.recordTick(durationNs, target, t2, t3, hardCap, maxStride);
        }

        int prevPressure = pressure;
        int nextPressure = unpackPressure(packed);
        int earlyFarStride = Math.max(1, unpackTier2Stride(packed));
        int heavyStdStride = Math.max(1, unpackTier3Stride(packed));
        pressure = nextPressure;
        tier2Stride = heavyStdStride;
        tier3Stride = Math.max(earlyFarStride, heavyStdStride);
        ewmaUs = unpackEwmaUs(packed);
        p95Us = unpackP95Us(packed);

        if (nextPressure != prevPressure && RuntimeFlags.isLogDebug()) {
            LOGGER.info("[TickRust] Governor pressure {} -> {} (ewma={}ms, p95={}ms, T2(std)=1/{}, T3(far)=1/{})",
                    pressureName(prevPressure), pressureName(nextPressure),
                    String.format("%.2f", ewmaUs / 1000.0),
                    String.format("%.2f", p95Us / 1000.0),
                    tier2Stride, tier3Stride);
        }
        if (nextPressure == PRESSURE_EMERGENCY) {
            long now = System.nanoTime();
            if (now - lastEmergencyWarnNs >= EMERGENCY_WARN_COOLDOWN_NS) {
                lastEmergencyWarnNs = now;
                LOGGER.warn("[TickRust] Governor EMERGENCY (ewma={}ms, p95={}ms) — throttling Tier-2/3 at stride 1/{}; Tier-0 protected.",
                        String.format("%.2f", ewmaUs / 1000.0),
                        String.format("%.2f", p95Us / 1000.0),
                        tier3Stride);
            }
        }
    }

    public static boolean shouldTickBlockEntity(ServerLevel level, BlockEntity be) {
        if (!RuntimeFlags.isGovernorEnabled()) {
            return true;
        }
        int curPressure = pressure;
        if (curPressure == PRESSURE_CALM) {
            return true;
        }
        byte tier = GovernorSafetyAllowlist.classifyBlockEntity(level, be);
        if (tier == GovernorSafetyAllowlist.TIER_0_PROTECTED) {
            protectedTier0Ticks++;
            return true;
        }
        int stride = tier == GovernorSafetyAllowlist.TIER_3_LOW_PRIORITY ? tier3Stride : tier2Stride;
        if (stride <= 1) {
            return true;
        }
        long posLong = be.getBlockPos().asLong();
        int phase = (int) ((posLong ^ (posLong >>> 32)) & 0x7FFF_FFFFL);
        if (((serverTickCount + phase) % stride) == 0L) {
            return true;
        }
        throttledBeTicks++;
        return false;
    }

    public static boolean shouldTickEntity(ServerLevel level, Entity entity) {
        if (!RuntimeFlags.isGovernorEnabled()) {
            return true;
        }
        int curPressure = pressure;
        if (curPressure == PRESSURE_CALM) {
            return true;
        }
        byte tier = GovernorSafetyAllowlist.classifyEntity(level, entity);
        if (tier == GovernorSafetyAllowlist.TIER_0_PROTECTED) {
            protectedTier0Ticks++;
            return true;
        }
        int stride = tier == GovernorSafetyAllowlist.TIER_3_LOW_PRIORITY ? tier3Stride : tier2Stride;
        if (stride <= 1) {
            return true;
        }
        int phase = entity.getId() & 0x7FFF_FFFF;
        if (((serverTickCount + phase) % stride) == 0L) {
            return true;
        }
        throttledEntityTicks++;
        return false;
    }

    public static int currentPressure() {
        return pressure;
    }

    public static double currentEwmaMspt() {
        return ewmaUs / 1000.0;
    }

    public static GovernorSnapshot snapshot() {
        int p = pressure;
        return new GovernorSnapshot(
                RuntimeFlags.isGovernorEnabled(),
                p,
                pressureName(p),
                tier2Stride,
                tier3Stride,
                ewmaUs / 1000.0,
                p95Us / 1000.0,
                throttledBeTicks,
                throttledEntityTicks,
                protectedTier0Ticks
        );
    }

    public static void reset() {
        tickStartNs = 0L;
        pressure = PRESSURE_CALM;
        tier2Stride = 1;
        tier3Stride = 1;
        ewmaUs = 0;
        p95Us = 0;
        throttledBeTicks = 0L;
        throttledEntityTicks = 0L;
        protectedTier0Ticks = 0L;
        JAVA_FALLBACK.reset();
        GovernorSafetyAllowlist.clearCaches();
        if (NativeBridgeLoader.isLibraryLoaded()) {
            try {
                TickRustNative.nativeCoreGovernorReset();
            } catch (Throwable ignored) {
            }
        }
    }

    public static String pressureName(int p) {
        return switch (p) {
            case PRESSURE_CALM -> "CALM";
            case PRESSURE_ELEVATED -> "ELEVATED";
            case PRESSURE_THROTTLING -> "THROTTLING";
            case PRESSURE_EMERGENCY -> "EMERGENCY";
            default -> "UNKNOWN";
        };
    }

    public static int unpackPressure(long packed) {
        return (int) (packed & 0xFFL);
    }

    public static int unpackTier2Stride(long packed) {
        return (int) ((packed >>> 8) & 0xFFL);
    }

    public static int unpackTier3Stride(long packed) {
        return (int) ((packed >>> 16) & 0xFFL);
    }

    public static int unpackEwmaUs(long packed) {
        return (int) ((packed >>> 24) & 0xF_FFFFL);
    }

    public static int unpackP95Us(long packed) {
        return (int) ((packed >>> 44) & 0xF_FFFFL);
    }

    public static JavaGovernorState createJavaStateForTest() {
        return new JavaGovernorState();
    }

    public static final class JavaGovernorState {
        private final long[] ringNs = new long[RING_SIZE];
        private final long[] sortScratch = new long[RING_SIZE];
        private int count = 0;
        private int cursor = 0;
        private double ewmaNs = 0.0;

        public synchronized void reset() {
            Arrays.fill(ringNs, 0L);
            count = 0;
            cursor = 0;
            ewmaNs = 0.0;
        }

        public synchronized long recordTick(
                long tickDurationNs,
                double targetMspt,
                double tier2StartMs,
                double tier3StartMs,
                double hardCapMs,
                int maxStride
        ) {
            long clampedNs = Math.max(0L, tickDurationNs);
            double durMs = clampedNs / 1_000_000.0;
            if (count == 0) {
                ewmaNs = durMs;
            } else {
                ewmaNs = ewmaNs * (1.0 - EWMA_ALPHA) + durMs * EWMA_ALPHA;
            }
            ringNs[cursor] = clampedNs;
            cursor = (cursor + 1) & (RING_SIZE - 1);
            if (count < RING_SIZE) {
                count++;
            }

            System.arraycopy(ringNs, 0, sortScratch, 0, count);
            Arrays.sort(sortScratch, 0, count);
            int p95Idx = Math.min(count - 1, Math.max(0, ((count * 95 + 99) / 100) - 1));
            long p95NsVal = sortScratch[p95Idx];
            double p95Ms = p95NsVal / 1_000_000.0;
            double ewmaMs = ewmaNs;

            double target = (Double.isFinite(targetMspt) && targetMspt > 1.0) ? targetMspt : 44.0;
            double t2 = (Double.isFinite(tier2StartMs) && tier2StartMs > 0.0) ? tier2StartMs : target * 0.85;
            double t3 = (Double.isFinite(tier3StartMs) && tier3StartMs >= t2) ? tier3StartMs : Math.max(target, t2 + 1.0);
            double cap = (Double.isFinite(hardCapMs) && hardCapMs >= t3) ? hardCapMs : Math.max(t3 + 2.0, 48.0);
            int maxS = Math.max(1, Math.min(16, maxStride));

            double loadMs = Math.max(ewmaMs, p95Ms * 0.90);
            int p;
            int s2;
            int s3;
            if (loadMs >= cap) {
                p = PRESSURE_EMERGENCY;
                s2 = maxS;
                s3 = maxS;
            } else if (loadMs >= t3) {
                p = PRESSURE_THROTTLING;
                s2 = rampStride(loadMs, t2, cap, maxS);
                s3 = rampStride(loadMs, t3, cap, maxS);
            } else if (loadMs >= t2) {
                p = PRESSURE_ELEVATED;
                s2 = rampStride(loadMs, t2, cap, maxS);
                s3 = 1;
            } else {
                p = PRESSURE_CALM;
                s2 = 1;
                s3 = 1;
            }

            long ewmaMicro = Math.min(0xF_FFFFL, Math.max(0L, Math.round(ewmaMs * 1000.0)));
            long p95Micro = Math.min(0xF_FFFFL, p95NsVal / 1000L);
            return ((long) (p & 0xFF))
                    | (((long) (s2 & 0xFF)) << 8)
                    | (((long) (s3 & 0xFF)) << 16)
                    | ((ewmaMicro & 0xF_FFFFL) << 24)
                    | ((p95Micro & 0xF_FFFFL) << 44);
        }

        private static int rampStride(double loadMs, double startMs, double capMs, int maxS) {
            if (maxS <= 1) {
                return 1;
            }
            if (maxS == 2) {
                return 2;
            }
            double span = Math.max(0.5, capMs - startMs);
            double frac = Math.max(0.0, Math.min(1.0, (loadMs - startMs) / span));
            int step = (int) Math.floor(frac * (maxS - 2));
            return Math.max(2, Math.min(maxS, 2 + step));
        }
    }
}
