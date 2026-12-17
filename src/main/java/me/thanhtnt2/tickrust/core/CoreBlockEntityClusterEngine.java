package me.thanhtnt2.tickrust.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.TickingBlockEntity;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public final class CoreBlockEntityClusterEngine {
    private static final int MIN_TICKERS_TO_CLUSTER = 16;
    private static final Comparator<TickingBlockEntity> CHUNK_KEY_COMPARATOR = (a, b) -> {
        BlockPos pa = a.getPos();
        BlockPos pb = b.getPos();
        long ka = chunkKey(pa);
        long kb = chunkKey(pb);
        return Long.compare(ka, kb);
    };

    private static volatile long telemetryHandle = 0L;
    private static final Map<String, Integer> NAME_TO_ID = new ConcurrentHashMap<>();
    private static final Map<Integer, String> ID_TO_NAME = new ConcurrentHashMap<>();
    private static final AtomicInteger NEXT_ID = new AtomicInteger(1);

    private static final int SAMPLE_BATCH_CAP = 128;
    private static final long[] SAMPLE_KEYS = new long[SAMPLE_BATCH_CAP];
    private static final long[] SAMPLE_NS = new long[SAMPLE_BATCH_CAP];
    private static int sampleCursor = 0;

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_CHUNK_CLUSTER_BE, CoreBlockEntityClusterEngine::shutdownTelemetry);
        RuntimeFlags.registerNativeDisableCallback(CoreBlockEntityClusterEngine::shutdownTelemetry);
    }

    private CoreBlockEntityClusterEngine() {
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
        if (!NativeBridgeLoader.isNativeActive()) {
            lines.add("Telemetry requires Native Rust engine active.");
            return lines;
        }
        synchronized (SAMPLE_KEYS) {
            if (sampleCursor > 0) {
                flushSamplesLocked();
            }
        }
        long handle = telemetryHandle;
        if (handle <= 0) {
            lines.add("No timing samples recorded yet.");
            return lines;
        }
        int outBytes = Math.max(1, maxK) * 24;
        try (DirectBufferPool.Lease outLease = DirectBufferPool.acquire(outBytes)) {
            ByteBuffer out = outLease.buffer();
            int n = TickRustNative.nativeTelemetryExportTop(handle, maxK, out, outBytes);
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
        long h = telemetryHandle;
        telemetryHandle = 0L;
        if (h > 0 && NativeBridgeLoader.isNativeActive()) {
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
        int bytes = n * 16;
        try (DirectBufferPool.Lease lease = DirectBufferPool.acquire(bytes)) {
            ByteBuffer buf = lease.buffer();
            for (int i = 0; i < n; i++) {
                buf.putLong(i * 16, SAMPLE_KEYS[i]);
                buf.putLong(i * 16 + 8, SAMPLE_NS[i]);
            }
            TickRustNative.nativeTelemetryRecord(h, buf, n);
        }
    }

    private static long chunkKey(BlockPos pos) {
        if (pos == null) {
            return Long.MAX_VALUE;
        }
        long cx = pos.getX() >> 4;
        long cz = pos.getZ() >> 4;
        return (cx << 32) ^ (cz & 0xFFFF_FFFFL);
    }
}
