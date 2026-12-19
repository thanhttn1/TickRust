package me.thanhtnt2.tickrust.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.PinnedDirectBuffer;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

public final class CoreBlockEntityClusterEngine {
    public static final int HDR_SLOT_COUNT = 16;
    private static final int HDR_RECORD_BYTES = 48;
    private static final int MIN_TICKERS_TO_CLUSTER = 16;

    private static final Comparator<TickingBlockEntity> CHUNK_KEY_COMPARATOR = (a, b) -> {
        BlockPos pa = a.getPos();
        BlockPos pb = b.getPos();
        return Long.compare(chunkKey(pa), chunkKey(pb));
    };

    private static final int MODULE_COUNT = TickRustModuleId.ALL.length;
    private static final long[] MODULE_CALLS = new long[MODULE_COUNT];
    private static final long[] MODULE_NATIVE_HITS = new long[MODULE_COUNT];
    private static final long[] MODULE_JAVA_FALLBACKS = new long[MODULE_COUNT];
    private static final long[] MODULE_SKIPS = new long[MODULE_COUNT];
    private static final long[] MODULE_TOTAL_NS = new long[MODULE_COUNT];
    private static final long[] MODULE_MAX_NS = new long[MODULE_COUNT];
    private static final int[] MODULE_HDR_SLOT = new int[MODULE_COUNT];

    private static volatile boolean profilerActive = false;
    private static int profileTicksRemaining = 0;
    private static int profileTicksElapsed = 0;
    private static long profileStartWallNs = 0L;
    private static Consumer<ProfileCompletion> profileOnComplete;
    private static final ConcurrentHashMap<String, ProfileBucket> BE_PROFILE_BUCKETS = new ConcurrentHashMap<>(128);

    private static volatile long telemetryHandle = 0L;
    private static final Map<String, Integer> NAME_TO_ID = new ConcurrentHashMap<>();
    private static final Map<Integer, String> ID_TO_NAME = new ConcurrentHashMap<>();
    private static final AtomicInteger NEXT_ID = new AtomicInteger(1);

    private static final int SAMPLE_BATCH_CAP = 128;
    private static final long[] SAMPLE_KEYS = new long[SAMPLE_BATCH_CAP];
    private static final long[] SAMPLE_NS = new long[SAMPLE_BATCH_CAP];
    private static int sampleCursor = 0;

    private static final ThreadLocal<PinnedDirectBuffer> TELEMETRY_BUF =
            ThreadLocal.withInitial(() -> new PinnedDirectBuffer(SAMPLE_BATCH_CAP * 16));

    static {
        Arrays.fill(MODULE_HDR_SLOT, -1);
        MODULE_HDR_SLOT[TickRustModuleId.CORE_ASTAR_PATHFINDING.ordinal()] = 0;
        MODULE_HDR_SLOT[TickRustModuleId.CORE_SYMMETRIC_LOS.ordinal()] = 1;
        MODULE_HDR_SLOT[TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH.ordinal()] = 2;
        MODULE_HDR_SLOT[TickRustModuleId.CORE_ITEM_XP_MERGE.ordinal()] = 3;
        MODULE_HDR_SLOT[TickRustModuleId.CORE_EXPLOSION_DDA.ordinal()] = 4;
        MODULE_HDR_SLOT[TickRustModuleId.CORE_POTENTIAL_SIMD.ordinal()] = 5;
        MODULE_HDR_SLOT[TickRustModuleId.CORE_TRACKER_DIFF.ordinal()] = 6;
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_CHUNK_CLUSTER_BE, CoreBlockEntityClusterEngine::shutdownTelemetry);
        RuntimeFlags.registerNativeDisableCallback(CoreBlockEntityClusterEngine::shutdownTelemetry);
    }

    public record ModuleStats(
            TickRustModuleId module,
            long calls,
            long nativeHits,
            long javaFallbacks,
            long skips,
            long totalNs,
            long maxNs,
            long p50Ns,
            long p95Ns,
            long p99Ns,
            long hdrMaxNs
    ) {
    }

    public record HdrSlotStats(
            int slotId,
            long count,
            long totalNs,
            long p50Ns,
            long p95Ns,
            long p99Ns,
            long maxNs
    ) {
    }

    public record ProfileEntry(String name, long count, long totalNs, long maxNs) {
        public double avgUs() {
            return count > 0 ? (totalNs / (double) count) / 1000.0 : 0.0;
        }

        public double totalMs() {
            return totalNs / 1_000_000.0;
        }

        public double maxUs() {
            return maxNs / 1000.0;
        }
    }

    public record ProfileCompletion(
            int ticksSampled,
            double durationSeconds,
            List<ProfileEntry> topBlockEntities,
            String formattedReport,
            Path dumpPath
    ) {
    }

    private CoreBlockEntityClusterEngine() {
    }

    public static boolean isProfilerActive() {
        return profilerActive;
    }

    public static void clusterIfWorthwhile(List<TickingBlockEntity> tickers) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_CHUNK_CLUSTER_BE)) {
            return;
        }
        if (tickers == null || tickers.size() < MIN_TICKERS_TO_CLUSTER) {
            return;
        }
        tickers.sort(CHUNK_KEY_COMPARATOR);
    }

    public static void recordModuleCall(
            TickRustModuleId id,
            boolean nativeHit,
            boolean javaFallback,
            boolean skipped,
            long elapsedNs,
            int hdrSlotId
    ) {
        if (id == null) {
            return;
        }
        int ord = id.ordinal();
        long clamped = Math.max(0L, elapsedNs);
        MODULE_CALLS[ord]++;
        if (nativeHit) {
            MODULE_NATIVE_HITS[ord]++;
        }
        if (javaFallback) {
            MODULE_JAVA_FALLBACKS[ord]++;
        }
        if (skipped) {
            MODULE_SKIPS[ord]++;
        }
        MODULE_TOTAL_NS[ord] += clamped;
        if (clamped > MODULE_MAX_NS[ord]) {
            MODULE_MAX_NS[ord] = clamped;
        }
        if (hdrSlotId >= 0 && hdrSlotId < HDR_SLOT_COUNT && NativeBridgeLoader.isNativeActive()) {
            TickRustNative.nativeCoreTelemetryRecordHdr(hdrSlotId, clamped);
        }
    }

    public static void recordBlockEntitySample(BlockEntity be, long elapsedNs) {
        if (!profilerActive || be == null) {
            return;
        }
        ResourceLocation key = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(be.getType());
        String name = key != null ? key.toString() : be.getClass().getSimpleName();
        long clamped = Math.max(0L, elapsedNs);
        ProfileBucket bucket = BE_PROFILE_BUCKETS.computeIfAbsent(name, k -> new ProfileBucket());
        bucket.add(clamped);
        recordTiming(name, clamped);
    }

    public static synchronized boolean startProfile(int seconds, Consumer<ProfileCompletion> onComplete) {
        if (profilerActive) {
            return false;
        }
        int clampedSec = Math.max(1, Math.min(300, seconds));
        BE_PROFILE_BUCKETS.clear();
        profileTicksRemaining = clampedSec * 20;
        profileTicksElapsed = 0;
        profileStartWallNs = System.nanoTime();
        profileOnComplete = onComplete;
        profilerActive = true;
        return true;
    }

    public static synchronized ProfileCompletion stopProfile() {
        if (!profilerActive) {
            return null;
        }
        return finishProfileLocked();
    }

    public static void onServerTickPost() {
        if (!profilerActive) {
            return;
        }
        ProfileCompletion completed = null;
        Consumer<ProfileCompletion> cb = null;
        synchronized (CoreBlockEntityClusterEngine.class) {
            if (!profilerActive) {
                return;
            }
            profileTicksElapsed++;
            profileTicksRemaining--;
            if (profileTicksRemaining <= 0) {
                cb = profileOnComplete;
                completed = finishProfileLocked();
            }
        }
        if (completed != null && cb != null) {
            cb.accept(completed);
        }
    }

    private static ProfileCompletion finishProfileLocked() {
        profilerActive = false;
        profileTicksRemaining = 0;
        profileOnComplete = null;
        double durationSec = Math.max(0.05, (System.nanoTime() - profileStartWallNs) / 1_000_000_000.0);
        List<ProfileEntry> topBes = snapshotTopBuckets(BE_PROFILE_BUCKETS, 25);
        String report = TickRustDiagnostics.buildProfileReport(profileTicksElapsed, durationSec, topBes);
        Path dumpPath = RuntimeFlags.isAutoDumpProfile() ? TickRustDiagnostics.dumpReport("profile", report) : null;
        return new ProfileCompletion(profileTicksElapsed, durationSec, topBes, report, dumpPath);
    }

    private static List<ProfileEntry> snapshotTopBuckets(ConcurrentHashMap<String, ProfileBucket> map, int limit) {
        List<ProfileEntry> entries = new ArrayList<>(map.size());
        for (Map.Entry<String, ProfileBucket> e : map.entrySet()) {
            ProfileBucket b = e.getValue();
            if (b.count > 0L) {
                entries.add(new ProfileEntry(e.getKey(), b.count, b.totalNs, b.maxNs));
            }
        }
        entries.sort((a, b) -> Long.compare(b.totalNs(), a.totalNs()));
        if (entries.size() > limit) {
            return new ArrayList<>(entries.subList(0, limit));
        }
        return entries;
    }

    public static List<ModuleStats> snapshotModuleStats() {
        HdrSlotStats[] hdr = exportHdrSlots();
        List<ModuleStats> list = new ArrayList<>();
        for (TickRustModuleId id : TickRustModuleId.ALL) {
            int ord = id.ordinal();
            long calls = MODULE_CALLS[ord];
            int slot = MODULE_HDR_SLOT[ord];
            HdrSlotStats h = (slot >= 0 && slot < hdr.length) ? hdr[slot] : null;
            if (calls > 0L || (h != null && h.count() > 0L)) {
                list.add(new ModuleStats(
                        id,
                        calls,
                        MODULE_NATIVE_HITS[ord],
                        MODULE_JAVA_FALLBACKS[ord],
                        MODULE_SKIPS[ord],
                        MODULE_TOTAL_NS[ord],
                        MODULE_MAX_NS[ord],
                        h != null ? h.p50Ns() : 0L,
                        h != null ? h.p95Ns() : 0L,
                        h != null ? h.p99Ns() : 0L,
                        h != null ? h.maxNs() : 0L
                ));
            }
        }
        return list;
    }

    public static HdrSlotStats[] exportHdrSlots() {
        HdrSlotStats[] result = new HdrSlotStats[HDR_SLOT_COUNT];
        if (!NativeBridgeLoader.isNativeActive()) {
            return result;
        }
        int outBytes = HDR_SLOT_COUNT * HDR_RECORD_BYTES;
        try (DirectBufferPool.Lease lease = DirectBufferPool.acquire(outBytes)) {
            ByteBuffer out = lease.buffer();
            int n = TickRustNative.nativeCoreTelemetryExportHdr(out, HDR_SLOT_COUNT);
            int count = Math.max(0, Math.min(n, HDR_SLOT_COUNT));
            for (int i = 0; i < count; i++) {
                int off = i * HDR_RECORD_BYTES;
                result[i] = new HdrSlotStats(
                        i,
                        out.getLong(off),
                        out.getLong(off + 8),
                        out.getLong(off + 16),
                        out.getLong(off + 24),
                        out.getLong(off + 32),
                        out.getLong(off + 40)
                );
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    public static void resetModuleStats() {
        Arrays.fill(MODULE_CALLS, 0L);
        Arrays.fill(MODULE_NATIVE_HITS, 0L);
        Arrays.fill(MODULE_JAVA_FALLBACKS, 0L);
        Arrays.fill(MODULE_SKIPS, 0L);
        Arrays.fill(MODULE_TOTAL_NS, 0L);
        Arrays.fill(MODULE_MAX_NS, 0L);
        if (NativeBridgeLoader.isLibraryLoaded()) {
            try {
                TickRustNative.nativeCoreTelemetryResetHdr();
            } catch (Throwable ignored) {
            }
        }
    }

    public static void recordTiming(String bucketName, long elapsedNanos) {
        if (!RuntimeFlags.isTelemetryEnabled() || !RuntimeFlags.isEnabled(TickRustModuleId.CORE_CHUNK_CLUSTER_BE)) {
            return;
        }
        if (!NativeBridgeLoader.isNativeActive()) {
            return;
        }
        int id = NAME_TO_ID.computeIfAbsent(bucketName, k -> {
            int assigned = NEXT_ID.getAndIncrement();
            ID_TO_NAME.put(assigned, k);
            return assigned;
        });
        synchronized (SAMPLE_KEYS) {
            SAMPLE_KEYS[sampleCursor] = id;
            SAMPLE_NS[sampleCursor] = elapsedNanos;
            sampleCursor++;
            if (sampleCursor >= SAMPLE_BATCH_CAP) {
                flushSamplesLocked();
            }
        }
    }

    public static List<String> topReportLines(int maxK) {
        List<String> lines = new ArrayList<>();
        int k = Math.max(1, Math.min(50, maxK));
        if (!BE_PROFILE_BUCKETS.isEmpty()) {
            List<ProfileEntry> entries = snapshotTopBuckets(BE_PROFILE_BUCKETS, k);
            for (int i = 0; i < entries.size(); i++) {
                ProfileEntry e = entries.get(i);
                lines.add(String.format("#%d %s — total: %.2f ms | avg: %.2f us | max: %.2f us (n=%d)",
                        i + 1, e.name(), e.totalMs(), e.avgUs(), e.maxUs(), e.count()));
            }
            return lines;
        }
        if (!NativeBridgeLoader.isNativeActive()) {
            lines.add("Telemetry requires Native Rust engine active (or run /tickrust profile 15).");
            return lines;
        }
        synchronized (SAMPLE_KEYS) {
            if (sampleCursor > 0) {
                flushSamplesLocked();
            }
        }
        long handle = telemetryHandle;
        if (handle <= 0) {
            lines.add("No timing samples recorded yet (run /tickrust profile 15 for per-BlockEntity breakdown).");
            return lines;
        }
        int outBytes = k * 24;
        try (DirectBufferPool.Lease outLease = DirectBufferPool.acquire(outBytes)) {
            ByteBuffer out = outLease.buffer();
            int n = TickRustNative.nativeTelemetryExportTop(handle, k, out, outBytes);
            if (n <= 0) {
                lines.add("No timing samples recorded yet.");
                return lines;
            }
            for (int i = 0; i < n; i++) {
                int off = i * 24;
                int id = out.getInt(off);
                double ewmaUs = out.getDouble(off + 8) / 1000.0;
                double peakUs = out.getLong(off + 16) / 1000.0;
                String name = ID_TO_NAME.getOrDefault(id, "bucket#" + id);
                lines.add(String.format("#%d %s — avg: %.2f us | peak: %.2f us", i + 1, name, ewmaUs, peakUs));
            }
        }
        return lines;
    }

    public static synchronized void shutdownTelemetry() {
        profilerActive = false;
        profileTicksRemaining = 0;
        profileOnComplete = null;
        TELEMETRY_BUF.get().release();
        long h = telemetryHandle;
        telemetryHandle = 0L;
        if (h > 0 && NativeBridgeLoader.isLibraryLoaded()) {
            TickRustNative.nativeArenaFree(h);
        }
        synchronized (SAMPLE_KEYS) {
            sampleCursor = 0;
        }
    }

    private static void flushSamplesLocked() {
        int n = sampleCursor;
        sampleCursor = 0;
        if (n <= 0 || !NativeBridgeLoader.isNativeActive()) {
            return;
        }
        long h = telemetryHandle;
        if (h <= 0) {
            h = TickRustNative.nativeTelemetryCreate();
            telemetryHandle = h;
        }
        if (h <= 0) {
            return;
        }
        ByteBuffer buf = TELEMETRY_BUF.get().ensureCapacity(n * 16);
        for (int i = 0; i < n; i++) {
            buf.putLong(i * 16, SAMPLE_KEYS[i]);
            buf.putLong(i * 16 + 8, SAMPLE_NS[i]);
        }
        TickRustNative.nativeTelemetryRecord(h, buf, n);
    }

    private static long chunkKey(BlockPos pos) {
        if (pos == null) {
            return Long.MAX_VALUE;
        }
        long cx = pos.getX() >> 4;
        long cz = pos.getZ() >> 4;
        return (cx << 32) ^ (cz & 0xFFFF_FFFFL);
    }

    private static final class ProfileBucket {
        long count;
        long totalNs;
        long maxNs;

        void add(long ns) {
            count++;
            totalNs += ns;
            if (ns > maxNs) {
                maxNs = ns;
            }
        }
    }
}
