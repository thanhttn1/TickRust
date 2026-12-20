package me.thanhtnt2.tickrust.core;

import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.TickingBlockEntity;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

public final class CoreBlockEntityClusterEngine {
    public static final int HDR_SLOT_COUNT = 16;
    private static final int HDR_BUCKETS = 64;
    private static final int HDR_MAX_SLOTS = 64;
    private static final int MIN_TICKERS_TO_CLUSTER = 16;
    private static final int MAX_TIMING_BUCKETS = 256;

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

    private static final long[] HDR_HIST = new long[HDR_MAX_SLOTS * HDR_BUCKETS];
    private static final long[] HDR_COUNT = new long[HDR_MAX_SLOTS];
    private static final long[] HDR_TOTAL_NS = new long[HDR_MAX_SLOTS];
    private static final long[] HDR_MAX_NS = new long[HDR_MAX_SLOTS];

    private static volatile boolean profilerActive = false;
    private static int profileTicksRemaining = 0;
    private static int profileTicksElapsed = 0;
    private static long profileStartWallNs = 0L;
    private static Consumer<ProfileCompletion> profileOnComplete;
    private static final Reference2ObjectOpenHashMap<BlockEntityType<?>, ProfileBucket> BE_PROFILE_BUCKETS =
            new Reference2ObjectOpenHashMap<>(128);
    private static final ConcurrentHashMap<String, TimingBucket> TIMING_BUCKETS = new ConcurrentHashMap<>(64);

    static {
        Arrays.fill(MODULE_HDR_SLOT, -1);
        MODULE_HDR_SLOT[TickRustModuleId.CORE_ASTAR_PATHFINDING.ordinal()] = 0;
        MODULE_HDR_SLOT[TickRustModuleId.CORE_SYMMETRIC_LOS.ordinal()] = 1;
        MODULE_HDR_SLOT[TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH.ordinal()] = 2;
        MODULE_HDR_SLOT[TickRustModuleId.CORE_ITEM_XP_MERGE.ordinal()] = 3;
        MODULE_HDR_SLOT[TickRustModuleId.CORE_EXPLOSION_DDA.ordinal()] = 4;
        MODULE_HDR_SLOT[TickRustModuleId.CORE_POTENTIAL_SIMD.ordinal()] = 5;
        MODULE_HDR_SLOT[TickRustModuleId.CORE_TRACKER_DIFF.ordinal()] = 6;
        MODULE_HDR_SLOT[TickRustModuleId.CORE_BITMASK_SPAWNER.ordinal()] = 7;
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_CHUNK_CLUSTER_BE, CoreBlockEntityClusterEngine::shutdownTelemetry);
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
        if (hdrSlotId >= 0 && hdrSlotId < HDR_MAX_SLOTS) {
            recordHdrSample(hdrSlotId, clamped);
        }
    }

    public static void recordHdrSample(int slotId, long elapsedNs) {
        if (slotId < 0 || slotId >= HDR_MAX_SLOTS) {
            return;
        }
        long clamped = Math.max(0L, elapsedNs);
        int bucket = clamped <= 0L ? 0 : Math.min(63, 63 - Long.numberOfLeadingZeros(clamped));
        HDR_HIST[(slotId << 6) | bucket]++;
        HDR_COUNT[slotId]++;
        HDR_TOTAL_NS[slotId] += clamped;
        if (clamped > HDR_MAX_NS[slotId]) {
            HDR_MAX_NS[slotId] = clamped;
        }
    }

    public static void recordBlockEntitySample(BlockEntity be, long elapsedNs) {
        if (!profilerActive || be == null) {
            return;
        }
        BlockEntityType<?> type = be.getType();
        if (type == null) {
            return;
        }
        long clamped = Math.max(0L, elapsedNs);
        synchronized (BE_PROFILE_BUCKETS) {
            ProfileBucket bucket = BE_PROFILE_BUCKETS.get(type);
            if (bucket == null) {
                bucket = new ProfileBucket();
                BE_PROFILE_BUCKETS.put(type, bucket);
            }
            bucket.add(clamped);
        }
    }

    public static synchronized boolean startProfile(int seconds, Consumer<ProfileCompletion> onComplete) {
        if (profilerActive) {
            return false;
        }
        int clampedSec = Math.max(1, Math.min(300, seconds));
        synchronized (BE_PROFILE_BUCKETS) {
            BE_PROFILE_BUCKETS.clear();
        }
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
        List<ProfileEntry> topBes = snapshotTopBlockEntityBuckets(25);
        String report = TickRustDiagnostics.buildProfileReport(profileTicksElapsed, durationSec, topBes);
        Path dumpPath = RuntimeFlags.isAutoDumpProfile() ? TickRustDiagnostics.dumpReport("profile", report) : null;
        return new ProfileCompletion(profileTicksElapsed, durationSec, topBes, report, dumpPath);
    }

    private static List<ProfileEntry> snapshotTopBlockEntityBuckets(int limit) {
        List<ProfileEntry> entries;
        synchronized (BE_PROFILE_BUCKETS) {
            entries = new ArrayList<>(BE_PROFILE_BUCKETS.size());
            for (var it = BE_PROFILE_BUCKETS.reference2ObjectEntrySet().fastIterator(); it.hasNext(); ) {
                var e = it.next();
                ProfileBucket b = e.getValue();
                if (b.count > 0L) {
                    ResourceLocation key = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(e.getKey());
                    String name = key != null ? key.toString() : String.valueOf(e.getKey());
                    entries.add(new ProfileEntry(name, b.count, b.totalNs, b.maxNs));
                }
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
        for (int s = 0; s < HDR_SLOT_COUNT; s++) {
            long cnt = HDR_COUNT[s];
            long max = HDR_MAX_NS[s];
            long total = HDR_TOTAL_NS[s];
            if (cnt <= 0L) {
                result[s] = new HdrSlotStats(s, 0L, 0L, 0L, 0L, 0L, 0L);
            } else {
                result[s] = new HdrSlotStats(
                        s,
                        cnt,
                        total,
                        quantileNs(s, cnt, 0.50, max),
                        quantileNs(s, cnt, 0.95, max),
                        quantileNs(s, cnt, 0.99, max),
                        max
                );
            }
        }
        return result;
    }

    private static long quantileNs(int slotId, long count, double q, long maxNs) {
        long target = Math.max(1L, (long) Math.ceil(count * q));
        long acc = 0L;
        int base = slotId << 6;
        for (int b = 0; b < HDR_BUCKETS; b++) {
            acc += HDR_HIST[base | b];
            if (acc >= target) {
                if (b == 0) {
                    return 0L;
                }
                long lo = 1L << b;
                long est = b > 1 ? lo + (1L << (b - 2)) : lo;
                return Math.min(maxNs, est);
            }
        }
        return maxNs;
    }

    public static void resetModuleStats() {
        Arrays.fill(MODULE_CALLS, 0L);
        Arrays.fill(MODULE_NATIVE_HITS, 0L);
        Arrays.fill(MODULE_JAVA_FALLBACKS, 0L);
        Arrays.fill(MODULE_SKIPS, 0L);
        Arrays.fill(MODULE_TOTAL_NS, 0L);
        Arrays.fill(MODULE_MAX_NS, 0L);
        Arrays.fill(HDR_HIST, 0L);
        Arrays.fill(HDR_COUNT, 0L);
        Arrays.fill(HDR_TOTAL_NS, 0L);
        Arrays.fill(HDR_MAX_NS, 0L);
    }

    public static void recordTiming(String bucketName, long elapsedNanos) {
        if (!RuntimeFlags.isTelemetryEnabled() || !RuntimeFlags.isEnabled(TickRustModuleId.CORE_CHUNK_CLUSTER_BE)) {
            return;
        }
        if (bucketName == null || bucketName.isEmpty()) {
            return;
        }
        TimingBucket bucket = TIMING_BUCKETS.get(bucketName);
        if (bucket == null) {
            if (TIMING_BUCKETS.size() >= MAX_TIMING_BUCKETS) {
                return;
            }
            bucket = TIMING_BUCKETS.computeIfAbsent(bucketName, k -> new TimingBucket());
        }
        bucket.add(Math.max(0L, elapsedNanos));
    }

    public static List<String> topReportLines(int maxK) {
        List<String> lines = new ArrayList<>();
        int k = Math.max(1, Math.min(50, maxK));
        List<ProfileEntry> beEntries = snapshotTopBlockEntityBuckets(k);
        if (!beEntries.isEmpty()) {
            for (int i = 0; i < beEntries.size(); i++) {
                ProfileEntry e = beEntries.get(i);
                lines.add(String.format("#%d %s — total: %.2f ms | avg: %.2f us | max: %.2f us (n=%d)",
                        i + 1, e.name(), e.totalMs(), e.avgUs(), e.maxUs(), e.count()));
            }
            return lines;
        }
        if (TIMING_BUCKETS.isEmpty()) {
            lines.add("No timing samples recorded yet (run /tickrust profile 15 for per-BlockEntity breakdown).");
            return lines;
        }
        List<Map.Entry<String, TimingBucket>> sorted = new ArrayList<>(TIMING_BUCKETS.entrySet());
        sorted.sort((a, b) -> Double.compare(b.getValue().ewmaNs, a.getValue().ewmaNs));
        int n = Math.min(k, sorted.size());
        for (int i = 0; i < n; i++) {
            Map.Entry<String, TimingBucket> e = sorted.get(i);
            TimingBucket b = e.getValue();
            lines.add(String.format("#%d %s — avg: %.2f us | peak: %.2f us",
                    i + 1, e.getKey(), b.ewmaNs / 1000.0, b.maxNs / 1000.0));
        }
        return lines;
    }

    public static synchronized void shutdownTelemetry() {
        profilerActive = false;
        profileTicksRemaining = 0;
        profileOnComplete = null;
        synchronized (BE_PROFILE_BUCKETS) {
            BE_PROFILE_BUCKETS.clear();
        }
        TIMING_BUCKETS.clear();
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

    private static final class TimingBucket {
        volatile double ewmaNs;
        volatile long maxNs;
        private boolean initialized;

        synchronized void add(long ns) {
            if (!initialized) {
                ewmaNs = ns;
                initialized = true;
            } else {
                ewmaNs = ewmaNs * 0.85 + ns * 0.15;
            }
            if (ns > maxNs) {
                maxNs = ns;
            }
        }
    }
}
