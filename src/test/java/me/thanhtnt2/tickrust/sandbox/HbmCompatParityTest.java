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
import java.nio.charset.StandardCharsets;
import java.util.BitSet;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class HbmCompatParityTest {
    @BeforeAll
    static void init() {
        RuntimeFlags.resetToDefaults();
        assertEquals(NativeStatus.ACTIVE, NativeBridgeLoader.init());
        assertEquals(2, TickRustNative.nativeAbiVersion());
    }

    @AfterEach
    void cleanup() {
        TickRustNative.shutdownAllSafe();
        HbmFastCaches.clearAll();
        RuntimeFlags.resetToDefaults();
    }

    @Test
    void hbmRadiationWorldCleanNoOpWallIsolationPocketExportDirtyDrainAndCleanup() {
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
            double neighborRad = TickRustNative.nativeHbmRadGet(h, -1, 66, 2);
            assertTrue(neighborRad > 0.0, "Open neighbor chunk must receive rad");
            assertEquals(0.0, TickRustNative.nativeHbmRadGet(h, 12, 66, 2), 1e-9, "Wall must block rad");

            int chunks = TickRustNative.nativeHbmRadExportChunkMaxima(h, outL.buffer(), 4096);
            assertTrue(chunks >= 2);
            int secs = TickRustNative.nativeHbmRadExportActiveSections(h, outL.buffer(), 4096);
            assertTrue(secs >= 2);

            // Export pockets (all + chunk-filtered) and verify values match nativeHbmRadGet
            int allPockets = TickRustNative.nativeHbmRadExportPockets(h, 0, 0, 0, outL.buffer(), 4096);
            assertTrue(allPockets >= 2);
            double sumExported = 0.0;
            for (int i = 0; i < allPockets; i++) {
                int off = i * 24;
                int bx = outL.buffer().getInt(off);
                int by = outL.buffer().getInt(off + 4);
                int bz = outL.buffer().getInt(off + 8);
                int vol = outL.buffer().getInt(off + 12);
                double density = outL.buffer().getDouble(off + 16);
                assertTrue(vol > 0);
                assertEquals(TickRustNative.nativeHbmRadGet(h, bx, by, bz), density, 1e-9);
                sumExported += density * vol;
            }
            assertTrue(sumExported > 0.0);

            int chunk0Pockets = TickRustNative.nativeHbmRadExportPockets(h, 1, 0, 0, outL.buffer(), 4096);
            assertTrue(chunk0Pockets >= 1 && chunk0Pockets < allPockets);
            for (int i = 0; i < chunk0Pockets; i++) {
                int bx = outL.buffer().getInt(i * 24);
                int bz = outL.buffer().getInt(i * 24 + 8);
                assertEquals(0, bx >> 4);
                assertEquals(0, bz >> 4);
            }

            // Mark all dirty + drain dirty sections
            int marked = TickRustNative.nativeHbmRadMarkAllDirty(h);
            assertTrue(marked >= 2);
            int drained = TickRustNative.nativeHbmRadDrainDirtySections(h, outL.buffer(), 64);
            assertEquals(marked, drained);
            assertEquals(0, TickRustNative.nativeHbmRadDrainDirtySections(h, outL.buffer(), 64));

            // O(1) cached_bytes tracking > 0 while active, 0 after clear + free
            assertTrue(TickRustNative.nativeEstimatedOffheapBytes() > 0L);
            assertEquals(0, TickRustNative.nativeHbmRadClear(h));
            assertEquals(0.0, TickRustNative.nativeHbmRadGet(h, 2, 66, 2), 1e-12);
        }

        assertEquals(0, TickRustNative.nativeArenaFree(h));
        assertEquals(0, TickRustNative.nativeActiveHandles());
        assertEquals(0L, TickRustNative.nativeEstimatedOffheapBytes());
    }

    @Test
    void hbmWeightedShareExactJavaMatchesBigIntegerAndPreventsShareGeTotalDupe() {
        Random rng = new Random(0x4B4_E1E7L);
        long[] edgeVals = {0L, 1L, 7L, 1_000_000L, 1_000_000_000_000L, Long.MAX_VALUE / 3, Long.MAX_VALUE};
        for (long a : edgeVals) {
            for (long s : edgeVals) {
                for (long t : edgeVals) {
                    long cap = Long.MAX_VALUE;
                    long expected = bigIntWeightedShareClamped(a, s, t, cap);
                    assertEquals(expected, HbmFastCaches.weightedShareExactJava(a, s, t, cap));
                }
            }
        }
        // Explicitly verify TR-AUD-043: share > total must NEVER return > amount (200% energy dupe fix!)
        assertEquals(1_000L, HbmFastCaches.weightedShareExactJava(1_000L, 2_000L, 1_000L, 5_000L));
        assertEquals(750L, HbmFastCaches.weightedShareExactJava(1_000L, 2_000L, 1_000L, 750L));
        assertEquals(1_000L, HbmFastCaches.weightedShareExactJava(1_000L, 1_000L, 1_000L, 5_000L));

        for (int i = 0; i < 10_000; i++) {
            long a = Math.abs(rng.nextLong());
            long s = Math.abs(rng.nextLong());
            long t = Math.max(1L, Math.abs(rng.nextLong()));
            long cap = Math.max(1L, Math.abs(rng.nextLong()));
            long expected = bigIntWeightedShareClamped(a, s, t, cap);
            assertEquals(expected, HbmFastCaches.weightedShareExactJava(a, s, t, cap), "Java u128 mismatch at " + i);
        }
    }

    @Test
    void hbmNukeMk5ChunkedArenaMatchesOneShotMarchAndFnv1a() {
        double[] atten = HbmFastCaches.buildAttenuationTableExact(6.0f, 120, 12);
        assertEquals(13, atten.length);
        for (int dist = 0; dist <= 12; dist++) {
            double expected = StrictMath.pow(6.0, 7.5 - (100.0 - (dist / 120.0) * 100.0) * 0.07);
            assertEquals(expected, atten[dist], 1e-12, "Attenuation formula mismatch at dist=" + dist);
        }

        // Compare one-shot nativeHbmNukeMk5March vs persistent chunked nativeHbmNukeMk5Create/Upload/Step/Drain!
        int radius = 12;
        int strength = 200;
        int ox = 16, oy = 16, oz = 16;
        int minX = ox - radius, minY = oy - radius, minZ = oz - radius;
        int sx = radius * 2 + 1, sy = radius * 2 + 1, sz = radius * 2 + 1;
        int totalCells = sx * sy * sz;
        int totalRays = 4096;
        int classCount = 2;
        int tableLen = radius + 1;
        double[] stoneAtten = HbmFastCaches.buildAttenuationTableExact(1.5f, strength, radius);

        BitSet oneShotCarved = new BitSet(totalCells);
        int tablesOff = 64;
        int gridOff = tablesOff + classCount * tableLen * 8;
        int inBytes = gridOff + totalCells;
        int outBytes = ((totalCells + 63) / 64) * 8;

        try (DirectBufferPool.Lease inL = DirectBufferPool.acquire(inBytes);
             DirectBufferPool.Lease outL = DirectBufferPool.acquire(outBytes)) {
            ByteBuffer in = inL.buffer();
            ByteBuffer out = outL.buffer();
            in.putInt(0, ox);
            in.putInt(4, oy);
            in.putInt(8, oz);
            in.putInt(12, strength);
            in.putInt(16, radius);
            in.putInt(20, minX);
            in.putInt(24, minY);
            in.putInt(28, minZ);
            in.putInt(32, sx);
            in.putInt(36, sy);
            in.putInt(40, sz);
            in.putInt(44, 0);
            in.putInt(48, totalRays);
            in.putInt(52, totalRays);
            in.putInt(56, classCount);
            in.putInt(60, tableLen);
            for (int i = 0; i < tableLen; i++) {
                in.putDouble(tablesOff + i * 8, 0.0);
                in.putDouble(tablesOff + tableLen * 8 + i * 8, stoneAtten[i]);
            }
            for (int ly = 0; ly < sy; ly++) {
                int wy = minY + ly;
                for (int lz = 0; lz < sz; lz++) {
                    for (int lx = 0; lx < sx; lx++) {
                        int idx = lx + sx * lz + (sx * sz) * ly;
                        byte cls = (wy == minY) ? (byte) 255 : (wy <= 17 ? (byte) 1 : (byte) 0);
                        in.put(gridOff + idx, cls);
                    }
                }
            }
            int carved = TickRustNative.nativeHbmNukeMk5March(in, inBytes, out, outBytes);
            assertTrue(carved > 100);
            for (int i = 0; i < totalCells; i++) {
                long word = out.getLong((i >>> 6) * 8);
                if ((word & (1L << (i & 63))) != 0L) {
                    oneShotCarved.set(i);
                }
            }
            assertEquals(carved, oneShotCarved.cardinality());
        }

        // Now run persistent chunked MK5 arena over the exact same world
        long mk5Handle = TickRustNative.nativeHbmNukeMk5Create(
                ox, oy, oz, strength, radius, minX, minY, minZ, sx, sy, sz, totalRays, 0, tableLen, null
        );
        assertTrue(mk5Handle > 0L);
        try (DirectBufferPool.Lease tblL = DirectBufferPool.acquire(classCount * tableLen * 8);
             DirectBufferPool.Lease chunkL = DirectBufferPool.acquire(16 * sy * 16);
             DirectBufferPool.Lease drainL = DirectBufferPool.acquire(2048 * 12)) {
            ByteBuffer tbl = tblL.buffer();
            for (int i = 0; i < tableLen; i++) {
                tbl.putDouble(i * 8, 0.0);
                tbl.putDouble(tableLen * 8 + i * 8, stoneAtten[i]);
            }
            assertTrue(TickRustNative.nativeHbmNukeMk5SetTables(mk5Handle, classCount, tableLen, tbl) >= 0);

            int minCx = minX >> 4, maxCx = (minX + sx - 1) >> 4;
            int minCz = minZ >> 4, maxCz = (minZ + sz - 1) >> 4;
            ByteBuffer cb = chunkL.buffer();
            for (int cz = minCz; cz <= maxCz; cz++) {
                for (int cx = minCx; cx <= maxCx; cx++) {
                    for (int ly = 0; ly < sy; ly++) {
                        int wy = minY + ly;
                        byte cls = (wy == minY) ? (byte) 255 : (wy <= 17 ? (byte) 1 : (byte) 0);
                        int yOff = ly * 256;
                        for (int i = 0; i < 256; i++) {
                            cb.put(yOff + i, cls);
                        }
                    }
                    assertTrue(TickRustNative.nativeHbmNukeMk5UploadChunk(mk5Handle, cx, cz, minY, sy, cb) >= 0);
                }
            }
            int step1 = TickRustNative.nativeHbmNukeMk5StepRays(mk5Handle, 0, totalRays / 2);
            int step2 = TickRustNative.nativeHbmNukeMk5StepRays(mk5Handle, totalRays / 2, totalRays - totalRays / 2);
            assertTrue(step1 >= 0 && step2 >= 0);

            BitSet chunkedCarved = new BitSet(totalCells);
            while (true) {
                int drained = TickRustNative.nativeHbmNukeMk5DrainCarved(mk5Handle, 2048, drainL.buffer());
                assertTrue(drained >= 0);
                if (drained == 0) break;
                for (int i = 0; i < drained; i++) {
                    int wx = drainL.buffer().getInt(i * 12);
                    int wy = drainL.buffer().getInt(i * 12 + 4);
                    int wz = drainL.buffer().getInt(i * 12 + 8);
                    int lx = wx - minX, ly = wy - minY, lz = wz - minZ;
                    chunkedCarved.set(lx + sx * lz + (sx * sz) * ly);
                }
            }
            assertEquals(oneShotCarved, chunkedCarved, "Chunked persistent MK5 arena must carve bit-exact same blocks as one-shot march");
        }
        assertEquals(0, TickRustNative.nativeArenaFree(mk5Handle));

        byte[] sample = "TickRust HBM Continuum 1.0.8 payload".getBytes(StandardCharsets.UTF_8);
        var buf = Unpooled.wrappedBuffer(sample);
        long refHash = 0xcbf29ce484222325L;
        for (byte b : sample) {
            refHash ^= (b & 0xFFL);
            refHash *= 0x100000001b3L;
        }
        assertEquals(refHash, HbmFastCaches.fnv1a64(buf));
        buf.release();
    }

    private static long bigIntWeightedShareClamped(long amount, long share, long total, long cap) {
        if (amount <= 0L || share <= 0L || total <= 0L || cap <= 0L) {
            return 0L;
        }
        if (share >= total) {
            return Math.min(amount, cap);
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
