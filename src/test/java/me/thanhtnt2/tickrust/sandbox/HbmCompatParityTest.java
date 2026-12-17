package me.thanhtnt2.tickrust.sandbox;

import io.netty.buffer.Unpooled;
import me.thanhtnt2.tickrust.api.NativeStatus;
import me.thanhtnt2.tickrust.compat.hbm.HbmFastCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class HbmCompatParityTest {
    @BeforeAll
    static void init() {
        RuntimeFlags.resetToDefaults();
        assertEquals(NativeStatus.ACTIVE, NativeBridgeLoader.init());
    }

    @AfterEach
    void cleanup() {
        TickRustNative.shutdownAllSafe();
        HbmFastCaches.clearAll();
        RuntimeFlags.resetToDefaults();
    }

    @Test
    void hbmRadiationWorldCleanNoOpWallIsolationDiffusionAndCleanup() {
        long h = TickRustNative.nativeHbmRadCreateWorld();
        assertTrue(h > 0);

        assertEquals(0, TickRustNative.nativeHbmRadStepTick(h, 0.9997, 0.5, 1e-5, 200_000.0, -4, 19));

        TickRustNative.nativeHbmRadLoadChunk(h, 0, 0);
        TickRustNative.nativeHbmRadLoadChunk(h, -1, 0);

        try (DirectBufferPool.Lease wallL = DirectBufferPool.acquire(512);
             DirectBufferPool.Lease outL = DirectBufferPool.acquire(4096)) {
            ByteBuffer wall = wallL.buffer();
            for (int i = 0; i < 64; i++) {
                wall.putLong(i * 8, 0L);
            }
            for (int ly = 0; ly < 16; ly++) {
                for (int lz = 0; lz < 16; lz++) {
                    int bit = (ly << 8) | (lz << 4) | 8;
                    int off = (bit >>> 6) * 8;
                    wall.putLong(off, wall.getLong(off) | (1L << (bit & 63)));
                }
            }
            assertEquals(0, TickRustNative.nativeHbmRadRebuildSection(h, 0, 4, 0, wall));

            TickRustNative.nativeHbmRadSet(h, 2, 66, 2, 250.0, 200_000.0, 1e-5);
            assertEquals(250.0, TickRustNative.nativeHbmRadGet(h, 2, 66, 2), 1e-9);
            assertEquals(0.0, TickRustNative.nativeHbmRadGet(h, 12, 66, 2), 1e-9);

            int active = TickRustNative.nativeHbmRadStepTick(h, 0.9997, 0.5, 1e-5, 200_000.0, -4, 19);
            assertTrue(active >= 2);
            assertTrue(TickRustNative.nativeHbmRadGet(h, -1, 66, 2) > 0.0, "Open neighbor chunk must receive rad");
            assertEquals(0.0, TickRustNative.nativeHbmRadGet(h, 12, 66, 2), 1e-9, "Wall must block rad");

            int chunks = TickRustNative.nativeHbmRadExportChunkMaxima(h, outL.buffer(), 4096);
            assertTrue(chunks >= 2);
            int secs = TickRustNative.nativeHbmRadExportActiveSections(h, outL.buffer(), 4096);
            assertTrue(secs >= 2);
        }

        assertEquals(0, TickRustNative.nativeArenaFree(h));
        assertEquals(0, TickRustNative.nativeActiveHandles());
    }

    @Test
    void hbmWeightedShareMatchesBigIntegerBitForBitAcross10kCases() {
        Random rng = new Random(0x4B4_E1E7L);
        long[] edgeVals = {0L, 1L, 7L, 1_000_000L, 1_000_000_000_000L, Long.MAX_VALUE / 3, Long.MAX_VALUE};
        for (long a : edgeVals) {
            for (long s : edgeVals) {
                for (long t : edgeVals) {
                    long cap = Long.MAX_VALUE;
                    long expected = bigIntWeightedShare(a, s, t, cap);
                    assertEquals(expected, HbmFastCaches.weightedShareExactJava(a, s, t, cap));
                    assertEquals(expected, TickRustNative.nativeHbmWeightedShareU128(a, s, t, cap));
                }
            }
        }
        for (int i = 0; i < 10_000; i++) {
            long a = Math.abs(rng.nextLong());
            long s = Math.abs(rng.nextLong());
            long t = Math.max(1L, Math.abs(rng.nextLong()));
            long cap = Math.max(1L, Math.abs(rng.nextLong()));
            long expected = bigIntWeightedShare(a, s, t, cap);
            assertEquals(expected, HbmFastCaches.weightedShareExactJava(a, s, t, cap), "Java u128 mismatch at " + i);
            assertEquals(expected, TickRustNative.nativeHbmWeightedShareU128(a, s, t, cap), "Rust u128 mismatch at " + i);
        }
    }

    @Test
    void hbmDebitBatchConservesExactSum() {
        int count = 16;
        long totalDist = 5_000_000_000_000L;
        long totalWeight = 0L;
        long[] weights = new long[count];
        long[] caps = new long[count];
        Random rng = new Random(0xDEB17L);
        for (int i = 0; i < count; i++) {
            weights[i] = 100_000_000_000L + Math.abs(rng.nextLong() % 500_000_000_000L);
            caps[i] = weights[i] * 2;
            totalWeight += weights[i];
        }
        try (DirectBufferPool.Lease inL = DirectBufferPool.acquire(count * 16);
             DirectBufferPool.Lease outL = DirectBufferPool.acquire(count * 8)) {
            ByteBuffer in = inL.buffer();
            ByteBuffer out = outL.buffer();
            for (int i = 0; i < count; i++) {
                in.putLong(i * 16, weights[i]);
                in.putLong(i * 16 + 8, caps[i]);
            }
            int nextCursor = TickRustNative.nativeHbmSolveDebitBatch(count, totalDist, totalWeight, 3, in, out);
            assertTrue(nextCursor >= 0 && nextCursor < count);
            long sum = 0L;
            for (int i = 0; i < count; i++) {
                long d = out.getLong(i * 8);
                assertTrue(d >= 0 && d <= caps[i]);
                sum += d;
            }
            assertEquals(totalDist, sum, "Total distributed energy must conserve 100%");
        }
    }

    @Test
    void hbmNukeMk5AndRbmkHeatAndFnv1aWorkCleanly() {
        double[] atten = HbmFastCaches.buildAttenuationTableExact(6.0f, 12);
        assertEquals(13, atten.length);
        assertTrue(atten[0] > 0.0 && Double.isFinite(atten[12]));

        int n = 25;
        int inBytes = 16 + n * 8;
        try (DirectBufferPool.Lease inL = DirectBufferPool.acquire(inBytes);
             DirectBufferPool.Lease outL = DirectBufferPool.acquire(n * 8)) {
            ByteBuffer in = inL.buffer();
            ByteBuffer out = outL.buffer();
            in.putInt(0, 5);
            in.putInt(4, 5);
            in.putDouble(8, 0.5);
            for (int i = 0; i < n; i++) {
                in.putDouble(16 + i * 8, 20.0);
            }
            assertEquals(0, TickRustNative.nativeHbmRbmkHeat2D(in, inBytes, out, n * 8));
            in.putDouble(16 + 12 * 8, 900.0);
            int changed = TickRustNative.nativeHbmRbmkHeat2D(in, inBytes, out, n * 8);
            assertEquals(5, changed);
            double totalAfter = 0.0;
            for (int i = 0; i < n; i++) {
                totalAfter += out.getDouble(i * 8);
            }
            assertEquals(24.0 * 20.0 + 900.0, totalAfter, 1e-6);
        }

        byte[] sample = "TickRust HBM Continuum 1.0.8 payload".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var buf = Unpooled.wrappedBuffer(sample);
        long refHash = 0xcbf29ce484222325L;
        for (byte b : sample) {
            refHash ^= (b & 0xFFL);
            refHash *= 0x100000001b3L;
        }
        assertEquals(refHash, HbmFastCaches.fnv1a64(buf));
        buf.release();
    }

    private static long bigIntWeightedShare(long amount, long share, long total, long cap) {
        if (amount <= 0L || share <= 0L || total <= 0L || cap <= 0L) {
            return 0L;
        }
        BigInteger q = BigInteger.valueOf(amount)
                .multiply(BigInteger.valueOf(share))
                .divide(BigInteger.valueOf(total));
        if (q.compareTo(BigInteger.valueOf(cap)) >= 0) {
            return cap;
        }
        return q.longValue();
    }
}
