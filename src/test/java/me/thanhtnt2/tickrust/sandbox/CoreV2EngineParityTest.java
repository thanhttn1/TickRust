package me.thanhtnt2.tickrust.sandbox;

import me.thanhtnt2.tickrust.api.NativeStatus;
import me.thanhtnt2.tickrust.compat.flowingfluids.FFFluidCaches;
import me.thanhtnt2.tickrust.compat.flowingfluids.FFRustWorldBridge;
import me.thanhtnt2.tickrust.config.GovernorProfile;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustLogLevel;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.config.TickRustStartupConfig;
import me.thanhtnt2.tickrust.core.CoreBlockEntityClusterEngine;
import me.thanhtnt2.tickrust.core.CoreEntitySpatialEngine;
import me.thanhtnt2.tickrust.core.CoreMsptGovernor;
import me.thanhtnt2.tickrust.core.CoreVoxelGridBridge;
import me.thanhtnt2.tickrust.core.GovernorSafetyAllowlist;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.PinnedDirectBuffer;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class CoreV2EngineParityTest {
    private static final int MOB_CAN_OPEN_DOORS = 1 << 0;
    private static final int MOB_CAN_FLOAT = 1 << 1;
    private static final int MOB_CAN_FLY = 1 << 2;
    private static final int MOB_CAN_SWIM = 1 << 3;
    private static final int MOB_TALL_2 = 1 << 4;

    @BeforeAll
    static void initNative() {
        RuntimeFlags.resetToDefaults();
        assertEquals(NativeStatus.ACTIVE, NativeBridgeLoader.init());
        assertTrue(NativeBridgeLoader.isNativeActive());
        assertEquals(2, TickRustNative.nativeAbiVersion());
    }

    @AfterEach
    void cleanup() {
        RuntimeFlags.setNativeEnabled(true);
        CoreBlockEntityClusterEngine.shutdownTelemetry();
        CoreBlockEntityClusterEngine.resetModuleStats();
        CoreMsptGovernor.reset();
        CoreVoxelGridBridge.clearAll();
        FFRustWorldBridge.clearAll();
        FFFluidCaches.clearAll();
        TickRustNative.shutdownAllSafe();
        RuntimeFlags.resetToDefaults();
        assertEquals(0, TickRustNative.nativeActiveHandles());
        assertEquals(0L, TickRustNative.nativeEstimatedOffheapBytes());
    }

    private static int ffVoxIdx(int lx, int ly, int lz) {
        return ((ly & 15) << 8) | ((lz & 15) << 4) | (lx & 15);
    }

    private static byte[] filledFfSection(int voxel) {
        byte[] arr = new byte[4096];
        Arrays.fill(arr, (byte) voxel);
        return arr;
    }

    private static int uploadFfSection(long handle, int cx, int sy, int cz, int fluidId, int epoch, byte[] data) {
        try (DirectBufferPool.Lease lease = DirectBufferPool.acquire(4096);
             DirectBufferPool.Lease evictLease = DirectBufferPool.acquire(16)) {
            ByteBuffer buf = lease.buffer();
            buf.clear();
            buf.put(data, 0, 4096);
            buf.flip();
            return TickRustNative.nativeCompatFFUploadSection(handle, cx, sy, cz, fluidId, epoch, buf, evictLease.buffer());
        }
    }

    private static void setBit(long[] plane, int lx, int ly, int lz) {
        int word = (ly << 2) | (lz >> 2);
        long bit = 1L << (((lz & 3) << 4) | lx);
        plane[word] |= bit;
    }

    private static long uploadBitSection(long handle, int cx, int sy, int cz, long[] solid, long[] complex, long[] fluid, long[] rtick) {
        try (DirectBufferPool.Lease lease = DirectBufferPool.acquire(2048)) {
            ByteBuffer buf = lease.buffer();
            for (int i = 0; i < 64; i++) {
                buf.putLong(i * 8, solid[i]);
                buf.putLong(512 + i * 8, complex[i]);
                buf.putLong(1024 + i * 8, fluid[i]);
                buf.putLong(1536 + i * 8, rtick[i]);
            }
            return TickRustNative.nativeCoreBitVoxelUploadSection(handle, cx, sy, cz, 0, buf);
        }
    }

    @Test
    void flowingFluidsV2PersistencePatchBatchPackedSignExtendAndDisableCleanup() {
        long handle = TickRustNative.nativeCompatFFCreateWorld();
        assertTrue(handle > 0L);
        assertEquals(0, TickRustNative.nativeCompatFFBeginTick(handle, 1));

        byte[] waterSec = filledFfSection(FFRustWorldBridge.VOXEL_FULL_SOLID);
        for (int z = 4; z <= 12; z++) {
            for (int x = 4; x <= 12; x++) {
                waterSec[ffVoxIdx(x, 4, z)] = (byte) (FFRustWorldBridge.VOXEL_SIMPLE_LIQUID | 4);
            }
        }
        waterSec[ffVoxIdx(8, 4, 8)] = (byte) (FFRustWorldBridge.VOXEL_SIMPLE_LIQUID | 5);
        waterSec[ffVoxIdx(10, 3, 8)] = (byte) FFRustWorldBridge.VOXEL_AIR;
        assertEquals(0, uploadFfSection(handle, 0, 0, 0, 1, 1, waterSec));

        byte[] lavaSec = filledFfSection(FFRustWorldBridge.VOXEL_FULL_SOLID);
        lavaSec[ffVoxIdx(8, 4, 8)] = (byte) (FFRustWorldBridge.VOXEL_SIMPLE_LIQUID | 6);
        lavaSec[ffVoxIdx(9, 4, 8)] = (byte) FFRustWorldBridge.VOXEL_AIR;
        lavaSec[ffVoxIdx(9, 3, 8)] = (byte) FFRustWorldBridge.VOXEL_AIR;
        assertEquals(0, uploadFfSection(handle, 0, 0, 0, 2, 1, lavaSec));

        long packed1 = TickRustNative.nativeCompatFFSolveSlopePacked(handle, 8, 4, 8, 1, 5, 4, 0, 0);
        assertFalse(TickRustNative.isPackedNeedSection(packed1));
        assertEquals(1, TickRustNative.decodePackedStatus(packed1));

        for (int epoch = 2; epoch <= 50; epoch++) {
            assertEquals(0, TickRustNative.nativeCompatFFBeginTick(handle, epoch));
        }
        long afterTicks = TickRustNative.nativeCompatFFSolveSlopePacked(handle, 8, 4, 8, 1, 5, 4, 0, 0);
        assertFalse(TickRustNative.isPackedNeedSection(afterTicks), "Section must persist across ticks without 1-tick wipe");
        assertEquals(1, TickRustNative.decodePackedStatus(afterTicks));

        try (DirectBufferPool.Lease patchLease = DirectBufferPool.acquire(64)) {
            ByteBuffer patchBuf = patchLease.buffer();
            patchBuf.putInt(0, 8);
            patchBuf.putInt(4, 3);
            patchBuf.putInt(8, 7);
            patchBuf.putInt(12, 1);
            patchBuf.putInt(16, FFRustWorldBridge.VOXEL_AIR);

            patchBuf.putInt(20, 7);
            patchBuf.putInt(24, 4);
            patchBuf.putInt(28, 8);
            patchBuf.putInt(32, 1);
            patchBuf.putInt(36, FFRustWorldBridge.VOXEL_SIMPLE_LIQUID | 4);

            patchBuf.putInt(40, 7);
            patchBuf.putInt(44, 4);
            patchBuf.putInt(48, 8);
            patchBuf.putInt(52, 2);
            patchBuf.putInt(56, FFRustWorldBridge.VOXEL_FOREIGN_FLUID);

            int patched = TickRustNative.nativeCompatFFPatchBatch(handle, patchBuf, 3);
            assertTrue(patched >= 2);
        }

        long afterBatch = TickRustNative.nativeCompatFFSolveSlopePacked(handle, 8, 4, 8, 1, 5, 4, 0, 0);
        assertFalse(TickRustNative.isPackedNeedSection(afterBatch));
        assertEquals(0, TickRustNative.decodePackedStatus(afterBatch), "Batch-patched NORTH drop must beat EAST drop");

        long lavaCheck = TickRustNative.nativeCompatFFSolveSlopePacked(handle, 8, 4, 8, 2, 6, 4, 0, 0);
        assertFalse(TickRustNative.isPackedNeedSection(lavaCheck), "Patching fluid 1 must not evict fluid 2");
        assertEquals(TickRustNative.STATUS_FALLBACK_JAVA, TickRustNative.decodePackedStatus(lavaCheck));

        long missingNeg = TickRustNative.nativeCompatFFSolveSlopePacked(handle, -17, -2, -16, 1, 5, 4, 0, 0);
        assertTrue(TickRustNative.isPackedNeedSection(missingNeg));
        assertEquals(-2, TickRustNative.decodePackedSectionX(missingNeg));
        assertEquals(-1, TickRustNative.decodePackedSectionY(missingNeg));
        assertEquals(-1, TickRustNative.decodePackedSectionZ(missingNeg));

        long missingDeepNeg = TickRustNative.nativeCompatFFSolveSlopePacked(handle, -5000, -100, -12345, 1, 5, 4, 0, 0);
        assertTrue(TickRustNative.isPackedNeedSection(missingDeepNeg));
        assertEquals(-5000 >> 4, TickRustNative.decodePackedSectionX(missingDeepNeg));
        assertEquals(-100 >> 4, TickRustNative.decodePackedSectionY(missingDeepNeg));
        assertEquals(-12345 >> 4, TickRustNative.decodePackedSectionZ(missingDeepNeg));

        int[] testCx = {-1_000_000, -313, -2, -1, 0, 1, 1_000_000};
        int[] testSy = {-2048, -64, -4, -1, 0, 19, 2047};
        int[] testCz = {-1_000_000, -772, -1, 0, 1, 500_000, 1_000_000};
        for (int i = 0; i < testCx.length; i++) {
            long p = TickRustNative.packNeedSection(testCx[i], testSy[i], testCz[i]);
            assertTrue(TickRustNative.isPackedNeedSection(p));
            assertEquals(testCx[i], TickRustNative.decodePackedSectionX(p));
            assertEquals(testSy[i], TickRustNative.decodePackedSectionY(p));
            assertEquals(testCz[i], TickRustNative.decodePackedSectionZ(p));
        }

        byte[] negSec = filledFfSection(FFRustWorldBridge.VOXEL_FULL_SOLID);
        negSec[ffVoxIdx(8, 10, 8)] = (byte) (FFRustWorldBridge.VOXEL_SIMPLE_LIQUID | 5);
        negSec[ffVoxIdx(9, 10, 8)] = (byte) FFRustWorldBridge.VOXEL_FALLBACK;
        assertEquals(0, uploadFfSection(handle, -2, -1, -1, 1, 50, negSec));
        long negFallback = TickRustNative.nativeCompatFFSolveSlopePacked(handle, -24, -6, -8, 1, 5, 4, 0, 0);
        assertFalse(TickRustNative.isPackedNeedSection(negFallback));
        assertEquals(TickRustNative.STATUS_FALLBACK_JAVA, TickRustNative.decodePackedStatus(negFallback));

        RuntimeFlags.setNativeEnabled(false);
        assertFalse(NativeBridgeLoader.isNativeActive());
        assertTrue(NativeBridgeLoader.isLibraryLoaded());
        assertEquals(NativeStatus.FALLBACK_DISABLED_BY_CONFIG, NativeBridgeLoader.status());

        int freed = TickRustNative.shutdownAllSafe();
        assertTrue(freed >= 1);
        assertEquals(0, TickRustNative.nativeActiveHandles());
        assertEquals(0L, TickRustNative.nativeEstimatedOffheapBytes());

        RuntimeFlags.setNativeEnabled(true);
        assertTrue(NativeBridgeLoader.isNativeActive());
    }

    @Test
    void coreBitVoxelUploadPatchEvictChunkAndBitAStarParity() {
        long h = TickRustNative.nativeCoreBitVoxelCreateWorld();
        assertTrue(h > 0L);
        assertEquals(1, TickRustNative.nativeActiveHandles());

        long[] zeros = new long[64];
        long[] allSolid = new long[64];
        Arrays.fill(allSolid, -1L);

        long[] obstacleSolid = new long[64];
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                setBit(obstacleSolid, x, 3, z);
            }
        }
        for (int z = 2; z <= 10; z++) {
            setBit(obstacleSolid, 6, 4, z);
            setBit(obstacleSolid, 6, 5, z);
        }
        for (int cx = -1; cx <= 1; cx++) {
            for (int cz = -1; cz <= 1; cz++) {
                if (cx == 0 && cz == 0) continue;
                assertEquals(0, TickRustNative.decodePackedStatus(uploadBitSection(h, cx, 0, cz, allSolid, zeros, zeros, zeros)));
                assertEquals(0, TickRustNative.decodePackedStatus(uploadBitSection(h, cx, -1, cz, allSolid, zeros, zeros, zeros)));
                assertEquals(0, TickRustNative.decodePackedStatus(uploadBitSection(h, cx, 1, cz, allSolid, zeros, zeros, zeros)));
            }
        }
        assertEquals(0, TickRustNative.decodePackedStatus(uploadBitSection(h, 0, 0, 0, obstacleSolid, zeros, zeros, zeros)));
        assertEquals(0, TickRustNative.decodePackedStatus(uploadBitSection(h, 0, -1, 0, zeros, zeros, zeros, zeros)));
        assertEquals(0, TickRustNative.decodePackedStatus(uploadBitSection(h, 0, 1, 0, zeros, zeros, zeros, zeros)));

        try (DirectBufferPool.Lease tgtL = DirectBufferPool.acquire(12);
             DirectBufferPool.Lease outL = DirectBufferPool.acquire(16_384)) {
            ByteBuffer tgt = tgtL.buffer();
            ByteBuffer out = outL.buffer();
            tgt.putInt(0, 10);
            tgt.putInt(4, 4);
            tgt.putInt(8, 5);
            int walkFlags = MOB_CAN_OPEN_DOORS | MOB_CAN_FLOAT | MOB_TALL_2;
            long res = TickRustNative.nativeCoreBitAStarSolve(
                    h, 2, 4, 5, tgt, 1, 1024, 32, 0, 3, walkFlags, out, out.capacity()
            );
            assertFalse(TickRustNative.isPackedNeedSection(res));
            int status = TickRustNative.decodePackedStatus(res);
            assertTrue(status > 0);
            assertNotEquals(0, status & 0x4000_0000);
            int count = status & 0xFFFF;
            assertTrue(count >= 9, "Detour path must have >=9 nodes, got " + count);
            assertEquals(2, out.getInt(0));
            assertEquals(4, out.getInt(4));
            assertEquals(5, out.getInt(8));
            int lastOff = (count - 1) * 16;
            assertEquals(10, out.getInt(lastOff));
            assertEquals(4, out.getInt(lastOff + 4));
            assertEquals(5, out.getInt(lastOff + 8));
            for (int i = 0; i < count; i++) {
                int nx = out.getInt(i * 16);
                int ny = out.getInt(i * 16 + 4);
                int nz = out.getInt(i * 16 + 8);
                assertFalse(nx == 6 && ny == 4 && nz >= 2 && nz <= 10, "A* walked through wall at " + nx + "," + ny + "," + nz);
            }

            // Patch a hole at (6,4,5) and (6,5,5) via nativeCoreBitVoxelPatchBatch -> path must now go straight through!
            try (DirectBufferPool.Lease patchL = DirectBufferPool.acquire(64)) {
                ByteBuffer pb = patchL.buffer();
                pb.putInt(0, 6);
                pb.putInt(4, 4);
                pb.putInt(8, 5);
                pb.putInt(12, 0);
                pb.putInt(16, 6);
                pb.putInt(20, 5);
                pb.putInt(24, 5);
                pb.putInt(28, 0);
                assertEquals(2, TickRustNative.nativeCoreBitVoxelPatchBatch(h, pb, 2));
            }
            long straightRes = TickRustNative.nativeCoreBitAStarSolve(
                    h, 2, 4, 5, tgt, 1, 1024, 32, 0, 3, walkFlags, out, out.capacity()
            );
            int straightCount = TickRustNative.decodePackedStatus(straightRes) & 0xFFFF;
            assertEquals(9, straightCount, "Straight doorway path from x=2 to x=10 must be 9 nodes");

            // i32::MIN/MAX safety: 0 panics
            long panicsBefore = TickRustNative.nativePanicCount();
            tgt.putInt(0, Integer.MIN_VALUE);
            tgt.putInt(4, Integer.MIN_VALUE);
            tgt.putInt(8, Integer.MAX_VALUE);
            long minSafe = TickRustNative.nativeCoreBitAStarSolve(
                    h, 2, 4, 5, tgt, 1, 256, 32, 0, 3, walkFlags, out, out.capacity()
            );
            assertFalse(TickRustNative.isPackedNeedSection(minSafe));
            assertEquals(-1, TickRustNative.decodePackedStatus(minSafe));
            assertEquals(panicsBefore, TickRustNative.nativePanicCount(), "i32::MIN target must never panic");

            // Chasm: walk & swim must NOT cross open air; fly MUST cross
            long[] chasmSolid = new long[64];
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x <= 4; x++) setBit(chasmSolid, x, 3, z);
                for (int x = 9; x < 16; x++) setBit(chasmSolid, x, 3, z);
            }
            assertEquals(0, TickRustNative.decodePackedStatus(uploadBitSection(h, 0, 0, 0, chasmSolid, zeros, zeros, zeros)));
            tgt.putInt(0, 12);
            tgt.putInt(4, 4);
            tgt.putInt(8, 8);

            long walkChasm = TickRustNative.nativeCoreBitAStarSolve(
                    h, 2, 4, 8, tgt, 1, 1024, 32, 0, 3, walkFlags, out, out.capacity()
            );
            assertFalse(TickRustNative.isPackedNeedSection(walkChasm));
            int walkStatus = TickRustNative.decodePackedStatus(walkChasm);
            assertEquals(0, walkStatus > 0 ? (walkStatus & 0x4000_0000) : 0, "WalkNodeEvaluator must NOT cross open air chasm");

            long swimChasm = TickRustNative.nativeCoreBitAStarSolve(
                    h, 2, 4, 8, tgt, 1, 1024, 32, 0, 3, walkFlags | MOB_CAN_SWIM, out, out.capacity()
            );
            int swimStatus = TickRustNative.decodePackedStatus(swimChasm);
            assertEquals(0, swimStatus > 0 ? (swimStatus & 0x4000_0000) : 0, "MOB_CAN_SWIM must NOT fly through open air");

            long flyChasm = TickRustNative.nativeCoreBitAStarSolve(
                    h, 2, 4, 8, tgt, 1, 1024, 32, 0, 3, MOB_CAN_FLY | MOB_TALL_2, out, out.capacity()
            );
            int flyStatus = TickRustNative.decodePackedStatus(flyChasm);
            assertTrue(flyStatus > 0 && (flyStatus & 0x4000_0000) != 0, "MOB_CAN_FLY must cross open air chasm");
        }

        // Section & chunk eviction
        assertEquals(1, TickRustNative.nativeCoreBitVoxelEvictSection(h, 0, 0, 0));
        assertEquals(0, TickRustNative.nativeCoreBitVoxelEvictSection(h, 0, 0, 0));
        int evictedChunk = TickRustNative.nativeCoreBitVoxelEvictChunk(h, 1, 0);
        assertEquals(3, evictedChunk, "Evicting chunk (1,0) must evict all 3 resident sections (-1, 0, 1)");
        assertEquals(0, TickRustNative.nativeCoreBitVoxelEvictChunk(h, 1, 0));

        assertEquals(0, TickRustNative.nativeArenaFree(h));
        assertEquals(0, TickRustNative.nativeActiveHandles());
        assertEquals(0L, TickRustNative.nativeEstimatedOffheapBytes());
    }

    @Test
    void pureJavaSpatialPushAndMergeExactPairsAndBoundary() {
        double[] xs = {10.0, 10.4, 10.2, 10.1, 10.1, 15.0};
        double[] ys = {64.0, 64.1, 63.9, 64.0, 65.0, 64.0};
        double[] zs = {-5.0, -4.7, -5.2, -5.0, -5.0, -5.0};
        long[] keys = {101L, 101L, 101L, 202L, 101L, 101L};

        int[] pairs = new int[32];
        int count = CoreEntitySpatialEngine.solveMergeJava(xs.length, xs, ys, zs, keys, 0.5, 0.25, pairs);
        assertEquals(2, count);
        assertEquals(0, pairs[0]);
        assertEquals(1, pairs[1]);
        assertEquals(0, pairs[2]);
        assertEquals(2, pairs[3]);

        // Exact ULP boundary test at radius=2.5
        double x0 = Double.longBitsToDouble(Double.doubleToLongBits(5.0) - 1L);
        double x1 = x0 + 2.5;
        int[] bPairs = new int[8];
        int bCount = CoreEntitySpatialEngine.solveMergeJava(
                2, new double[]{x0, x1}, new double[]{64.0, 64.0}, new double[]{0.0, 0.0},
                new long[]{7L, 7L}, 2.5, 0.5, bPairs
        );
        assertEquals(1, bCount, "Exact boundary pair at radius=2.5 must merge");
        assertEquals(0, bPairs[0]);
        assertEquals(1, bPairs[1]);

        for (int n : new int[]{1_200, 2_500}) {
            double[] minX = new double[n], minY = new double[n], minZ = new double[n];
            double[] maxX = new double[n], maxY = new double[n], maxZ = new double[n];
            int[] flags = new int[n];
            double[] dx = new double[n], dz = new double[n];
            int[] cram = new int[n];
            for (int i = 0; i < n; i++) {
                double baseX = (i / 2) * 4.0 + (i % 2) * 0.25;
                minX[i] = baseX;
                minY[i] = 64.0;
                minZ[i] = 0.0;
                maxX[i] = baseX + 0.6;
                maxY[i] = 65.8;
                maxZ[i] = 0.6;
                flags[i] = CoreEntitySpatialEngine.FLAG_PUSHABLE | CoreEntitySpatialEngine.FLAG_LIVING;
            }
            CoreEntitySpatialEngine.solvePushJava(n, minX, minY, minZ, maxX, maxY, maxZ, flags, dx, dz, cram);
            for (int i = 0; i < n; i++) {
                assertEquals(1, cram[i], "Each pair must cram exactly 1 neighbor at n=" + n + " idx=" + i);
            }
        }
        assertEquals(0, TickRustNative.nativeActiveHandles());
    }

    @Test
    void adaptiveMsptGovernorPureJavaStateMachineHysteresisSpikeClampAndTier0Allowlist() {
        assertFalse(TickRustModuleId.CORE_ADAPTIVE_MSPT_GOVERNOR.defaultEnabled());
        assertFalse(RuntimeFlags.isEnabled(TickRustModuleId.CORE_ADAPTIVE_MSPT_GOVERNOR));
        assertFalse(RuntimeFlags.isGovernorEnabled());

        CoreMsptGovernor.GovernorSnapshot initial = CoreMsptGovernor.snapshot();
        assertFalse(initial.enabled());
        assertEquals(CoreMsptGovernor.PRESSURE_CALM, initial.pressure());
        assertEquals("CALM", initial.pressureName());
        assertEquals(1, initial.tier2Stride());
        assertEquals(1, initial.tier3Stride());

        CoreMsptGovernor.reset();
        CoreMsptGovernor.JavaGovernorState gov = CoreMsptGovernor.createJavaStateForTest();
        double target = GovernorProfile.BALANCED.targetMspt();
        double t2 = GovernorProfile.BALANCED.tier2StartMs();
        double t3 = GovernorProfile.BALANCED.tier3StartMs();
        double cap = GovernorProfile.BALANCED.hardCapMs();
        int maxS = GovernorProfile.BALANCED.maxStride();

        long last = 0L;
        for (int i = 0; i < 64; i++) {
            last = gov.recordTick(20_000_000L, target, t2, t3, cap, maxS);
        }
        assertEquals(CoreMsptGovernor.PRESSURE_CALM, CoreMsptGovernor.unpackPressure(last));
        assertEquals(1, CoreMsptGovernor.unpackTier2Stride(last));
        assertEquals(1, CoreMsptGovernor.unpackTier3Stride(last));

        // 30-second GC freeze spike must be clamped to 250ms so EWMA stays <= 55ms and does not poison state for minutes!
        long gcSpike = gov.recordTick(30_000_000_000L, target, t2, t3, cap, maxS);
        double ewmaAfterSpike = CoreMsptGovernor.unpackEwmaUs(gcSpike) / 1000.0;
        assertEquals(20.0 * 0.85 + 250.0 * 0.15, ewmaAfterSpike, 0.05, "EWMA must clamp single spike to 250ms");

        gov.reset();
        for (int i = 0; i < 64; i++) {
            last = gov.recordTick(41_000_000L, target, t2, t3, cap, maxS);
        }
        assertEquals(CoreMsptGovernor.PRESSURE_ELEVATED, CoreMsptGovernor.unpackPressure(last));
        assertTrue(CoreMsptGovernor.unpackTier2Stride(last) >= 2);
        assertEquals(1, CoreMsptGovernor.unpackTier3Stride(last));

        for (int i = 0; i < 64; i++) {
            last = gov.recordTick(47_000_000L, target, t2, t3, cap, maxS);
        }
        assertEquals(CoreMsptGovernor.PRESSURE_THROTTLING, CoreMsptGovernor.unpackPressure(last));
        assertTrue(CoreMsptGovernor.unpackTier2Stride(last) >= 2);
        assertTrue(CoreMsptGovernor.unpackTier3Stride(last) >= 2);

        for (int i = 0; i < 64; i++) {
            last = gov.recordTick(52_000_000L, target, t2, t3, cap, maxS);
        }
        assertEquals(CoreMsptGovernor.PRESSURE_EMERGENCY, CoreMsptGovernor.unpackPressure(last));
        assertEquals(maxS, CoreMsptGovernor.unpackTier2Stride(last));
        assertEquals(maxS, CoreMsptGovernor.unpackTier3Stride(last));

        // Hysteresis check: dropping slightly below hardCap (48.0 -> 46.5ms, within 2.5ms band) stays EMERGENCY
        for (int i = 0; i < 80; i++) {
            last = gov.recordTick(46_500_000L, target, t2, t3, cap, maxS);
        }
        assertEquals(CoreMsptGovernor.PRESSURE_EMERGENCY, CoreMsptGovernor.unpackPressure(last),
                "2.5ms hysteresis must prevent oscillation at cap-1.5ms");

        String[][] tier0BlockEntities = {
                {"com.hbm.tileentity.machine.rbmk.TileEntityRBMKFuel", "hbm:rbmk_rod"},
                {"com.hbm.tileentity.machine.TileEntityReactorZirnox", "hbm:reactor_zirnox"},
                {"com.hbm.tileentity.machine.TileEntityWatz", "hbm:watz_core"},
                {"com.hbm.tileentity.bomb.TileEntityNukeBalefire", "hbm:nuke_balefire"},
                {"com.hbm.tileentity.machine.TileEntityHeatBoiler", "hbm:heat_boiler"},
                {"com.hbm.tileentity.machine.fusion.TileEntityFusionCore", "hbm:fusion_core"},
                {"com.hbm.tileentity.machine.dfc.TileEntityCore", "hbm:dfc_core"},
                {"com.hbm.tileentity.network.TileEntityPipeBaseNT", "hbm:coolant_pipe"},
                {"com.hbm.tileentity.machine.TileEntityPump", "hbm:electric_pump"},
                {"com.hbm.tileentity.network.TileEntityPylon", "hbm:red_pylon"},
                {"com.hbm.tileentity.machine.TileEntityMachineRadarNT", "hbm:machine_radar"},
                {"com.hbm.tileentity.turret.TileEntityTurretChekhov", "hbm:turret_chekhov"},
                {"com.ntmspace.tileentity.dyson.TileEntityDysonLauncher", "ntmspace:dyson_launcher"},
                {"com.ntmspace.tileentity.rocket.TileEntityLaunchPadRocket", "ntmspace:rocket_pad"},
                {"com.ntmspace.tileentity.station.TileEntityOrbitalStationLauncher", "ntmspace:station_launcher"},
                {"com.ntmspace.tileentity.war.TileEntityMachineWarController", "ntmspace:war_controller"},
                {"com.ntmspace.tileentity.atmosphere.TileEntityAtmosphereVent", "ntmspace:atmosphere_vent"},
                {"mekanism.generators.common.tile.fission.TileEntityFissionReactorCasing", "mekanismgenerators:fission_reactor_casing"},
                {"mekanism.generators.common.tile.fusion.TileEntityFusionReactorController", "mekanismgenerators:fusion_reactor_controller"},
                {"mekanism.generators.common.tile.turbine.TileEntityTurbineCasing", "mekanismgenerators:turbine_casing"},
                {"mekanism.common.tile.multiblock.TileEntityBoilerCasing", "mekanism:boiler_casing"},
                {"fr.iglee42.evolvedmekanism.multiblock.apt.TileEntityAptCasing", "evolvedmekanism:apt_casing"},
                {"com.nred.nuclearcraft.block_entity.fission.SolidFissionControllerEntity", "nuclearcraft:solid_fission_controller"},
                {"com.nred.nuclearcraft.block_entity.hx.HeatExchangerControllerEntity", "nuclearcraft:heat_exchanger_controller"},
                {"com.nred.nuclearcraft.block_entity.turbine.TurbineControllerEntity", "nuclearcraft:turbine_controller"},
                {"igentuman.nc.block.fission.FissionControllerBE", "nuclearcraft:fission_reactor_controller"},
                {"com.brandon3055.draconicevolution.blocks.reactor.tileentity.TileReactorCore", "draconicevolution:reactor_core"},
                {"com.brandon3055.draconicevolution.blocks.tileentity.TileEnergyCore", "draconicevolution:energy_core"},
                {"aztech.modern_industrialization.machines.blockentities.multiblocks.NuclearReactorMultiblockBlockEntity", "modern_industrialization:nuclear_reactor"},
                {"aztech.modern_industrialization.machines.blockentities.multiblocks.FusionReactorBlockEntity", "modern_industrialization:fusion_reactor"},
                {"aztech.modern_industrialization.machines.blockentities.multiblocks.SteamBoilerMultiblockBlockEntity", "modern_industrialization:large_steam_boiler"},
                {"aztech.modern_industrialization.machines.blockentities.BoilerMachineBlockEntity", "modern_industrialization:bronze_boiler"},
                {"aztech.modern_industrialization.machines.blockentities.hatches.NuclearHatch", "modern_industrialization:nuclear_item_hatch"},
                {"net.nuclearteam.createnuclear.content.multiblock.controller.ReactorControllerBlockEntity", "createnuclear:reactor_controller"},
                {"earth.terrarium.adastra.common.blockentities.machines.OxygenDistributorBlockEntity", "ad_astra:oxygen_distributor"},
                {"earth.terrarium.adastra.common.blockentities.machines.CryoFreezerBlockEntity", "ad_astra:cryo_freezer"},
                {"appeng.blockentity.networking.ControllerBlockEntity", "ae2:controller"},
                {"appeng.blockentity.networking.CableBusBlockEntity", "ae2:cable_bus"},
                {"appeng.blockentity.crafting.CraftingBlockEntity", "ae2:crafting_unit"},
                {"com.refinedmods.refinedstorage.common.controller.ControllerBlockEntity", "refinedstorage:controller"},
                {"com.project.explosive.block.C4BlockEntity", "projectexplosive:c4"},
                {"com.gregtechceu.gtceu.api.machine.steam.LargeBoilerMachine", "gtceu:bronze_large_boiler"},
                {"me.desht.pneumaticcraft.common.block.entity.PressureTubeBlockEntity", "pneumaticcraft:pressure_tube"},
                {"com.enderio.enderio.content.conduits.ConduitBlockEntity", "enderio:conduit"}
        };
        for (String[] pair : tier0BlockEntities) {
            assertTrue(GovernorSafetyAllowlist.isProtectedBlockEntityClassOrId(pair[0], pair[1]),
                    "Tier-0 NEVER-THROTTLE missed critical BE: " + pair[0] + " (" + pair[1] + ")");
        }

        assertTrue(GovernorSafetyAllowlist.isProtectedEntityClassOrId("com.project.explosive.entity.NukeEntity", "projectexplosive:nuke"));
        assertTrue(GovernorSafetyAllowlist.isProtectedEntityClassOrId("com.hbm.entity.missile.EntityMissileCustom", "hbm:missile_custom"));
        assertTrue(GovernorSafetyAllowlist.isProtectedEntityClassOrId("com.github.alexmodguy.alexscaves.server.entity.item.NuclearBombEntity", "alexscaves:nuclear_bomb"));
        assertFalse(GovernorSafetyAllowlist.isProtectedBlockEntityClassOrId("net.minecraft.world.level.block.entity.FurnaceBlockEntity", "minecraft:furnace"));
        assertFalse(GovernorSafetyAllowlist.isProtectedEntityClassOrId("net.minecraft.world.entity.animal.Cow", "minecraft:cow"));

        RuntimeFlags.setGovernorCustomAllowlist(List.of("my_custom_generator", "custommod:plasma_core"));
        assertTrue(GovernorSafetyAllowlist.isProtectedBlockEntityClassOrId("com.example.MyCustomGeneratorBE", "example:my_custom_generator"));
        assertTrue(GovernorSafetyAllowlist.isProtectedBlockEntityClassOrId("com.example.AnyBlockEntity", "custommod:plasma_core"));
        assertTrue(GovernorSafetyAllowlist.isProtectedEntityClassOrId("com.example.AnyEntity", "custommod:plasma_core"));

        RuntimeFlags.setGovernorCustomAllowlist(List.of());
        assertFalse(GovernorSafetyAllowlist.isProtectedBlockEntityClassOrId("com.example.MyCustomGeneratorBE", "example:my_custom_generator"));
    }

    @Test
    void pureJavaHdrLoggingPresets50ModulesAndPinnedDirectBufferContracts(@TempDir Path tempDir) throws Exception {
        CoreBlockEntityClusterEngine.resetModuleStats();
        for (int i = 0; i < 50; i++) CoreBlockEntityClusterEngine.recordHdrSample(3, 100L);
        for (int i = 0; i < 45; i++) CoreBlockEntityClusterEngine.recordHdrSample(3, 1_000L);
        for (int i = 0; i < 4; i++) CoreBlockEntityClusterEngine.recordHdrSample(3, 10_000L);
        CoreBlockEntityClusterEngine.recordHdrSample(3, 100_000L);

        CoreBlockEntityClusterEngine.HdrSlotStats[] slots = CoreBlockEntityClusterEngine.exportHdrSlots();
        assertNotNull(slots[3]);
        assertEquals(100L, slots[3].count());
        assertEquals(50L * 100L + 45L * 1_000L + 4L * 10_000L + 100_000L, slots[3].totalNs());
        assertEquals(100_000L, slots[3].maxNs());
        assertTrue(slots[3].p50Ns() <= slots[3].p95Ns());
        assertTrue(slots[3].p95Ns() <= slots[3].p99Ns());
        assertTrue(slots[3].p99Ns() <= slots[3].maxNs());

        CoreBlockEntityClusterEngine.recordModuleCall(TickRustModuleId.CORE_ASTAR_PATHFINDING, true, false, false, 2_500L, 0);
        List<CoreBlockEntityClusterEngine.ModuleStats> modStats = CoreBlockEntityClusterEngine.snapshotModuleStats();
        assertTrue(modStats.stream().anyMatch(s -> s.module() == TickRustModuleId.CORE_ASTAR_PATHFINDING && s.calls() == 1L && s.nativeHits() == 1L));
        CoreBlockEntityClusterEngine.resetModuleStats();
        CoreBlockEntityClusterEngine.HdrSlotStats[] cleared = CoreBlockEntityClusterEngine.exportHdrSlots();
        assertEquals(0L, cleared[3].count());
        assertEquals(0L, cleared[3].maxNs());

        assertEquals(TickRustLogLevel.NORMAL, TickRustLogLevel.parse("normal"));
        assertEquals(TickRustLogLevel.DEBUG, TickRustLogLevel.parse("DEBUG"));
        assertEquals(TickRustLogLevel.VERBOSE, TickRustLogLevel.parse("  Verbose "));
        assertNull(TickRustLogLevel.parse("unknown"));
        assertNull(TickRustLogLevel.parse(null));
        assertEquals(TickRustLogLevel.DEBUG, TickRustLogLevel.parseOrDefault("invalid", TickRustLogLevel.DEBUG));

        RuntimeFlags.setLogLevel(TickRustLogLevel.NORMAL);
        assertFalse(RuntimeFlags.isLogDebug());
        assertFalse(RuntimeFlags.isLogVerbose());
        RuntimeFlags.setLogLevel(TickRustLogLevel.DEBUG);
        assertTrue(RuntimeFlags.isLogDebug());
        assertFalse(RuntimeFlags.isLogVerbose());
        RuntimeFlags.setLogLevel(TickRustLogLevel.VERBOSE);
        assertTrue(RuntimeFlags.isLogDebug());
        assertTrue(RuntimeFlags.isLogVerbose());

        Path legacyToml = tempDir.resolve("legacy-startup.toml");
        Files.writeString(legacyToml,
                "[general]\nmaster_enabled = true\ndebug_logging = true\n[industrial]\ncompat_create_and_sable = false\n",
                StandardCharsets.UTF_8);
        TickRustStartupConfig migrated = TickRustStartupConfig.forPath(legacyToml);
        assertEquals(TickRustLogLevel.DEBUG, migrated.getLogLevel());
        assertFalse(migrated.isModuleMixinEnabled(TickRustModuleId.COMPAT_CREATE));
        assertFalse(migrated.isModuleMixinEnabled(TickRustModuleId.COMPAT_SABLE));

        assertEquals(44.0, GovernorProfile.BALANCED.targetMspt());
        assertEquals(38.0, GovernorProfile.BALANCED.tier2StartMs());
        assertEquals(46.0, GovernorProfile.BALANCED.tier3StartMs());
        assertEquals(48.0, GovernorProfile.BALANCED.hardCapMs());
        assertEquals(3, GovernorProfile.BALANCED.maxStride());
        assertFalse(GovernorProfile.BALANCED.isCustom());

        assertEquals(40.0, GovernorProfile.LOW_END.targetMspt());
        assertEquals(34.0, GovernorProfile.LOW_END.tier2StartMs());
        assertEquals(43.0, GovernorProfile.LOW_END.tier3StartMs());
        assertEquals(47.0, GovernorProfile.LOW_END.hardCapMs());
        assertEquals(4, GovernorProfile.LOW_END.maxStride());
        assertFalse(GovernorProfile.LOW_END.isCustom());

        assertEquals(46.0, GovernorProfile.HIGH_END.targetMspt());
        assertEquals(42.0, GovernorProfile.HIGH_END.tier2StartMs());
        assertEquals(48.0, GovernorProfile.HIGH_END.tier3StartMs());
        assertEquals(49.0, GovernorProfile.HIGH_END.hardCapMs());
        assertEquals(2, GovernorProfile.HIGH_END.maxStride());
        assertFalse(GovernorProfile.HIGH_END.isCustom());

        assertTrue(GovernorProfile.CUSTOM.isCustom());
        assertEquals(GovernorProfile.LOW_END, GovernorProfile.parseOrDefault("low_end", GovernorProfile.BALANCED));
        assertEquals(GovernorProfile.HIGH_END, GovernorProfile.parseOrDefault("bogus", GovernorProfile.HIGH_END));

        RuntimeFlags.setGovernorProfile(GovernorProfile.LOW_END);
        assertEquals(40.0, RuntimeFlags.getGovernorTargetMspt());
        assertEquals(4, RuntimeFlags.getGovernorMaxStride());
        RuntimeFlags.setGovernorProfile(GovernorProfile.HIGH_END);
        assertEquals(46.0, RuntimeFlags.getGovernorTargetMspt());
        assertEquals(2, RuntimeFlags.getGovernorMaxStride());

        int coreCount = 0;
        int compatCount = 0;
        for (TickRustModuleId id : TickRustModuleId.ALL) {
            String[] req = id.requiredModIds();
            if (id.isCore()) {
                coreCount++;
                assertEquals(0, req.length);
                assertTrue(id.isAnyRequiredModLoaded(m -> false));
            } else {
                compatCount++;
                assertTrue(req.length >= 1, "Compat module must declare requiredModIds: " + id);
                assertFalse(id.isAnyRequiredModLoaded(m -> false));
                for (String mod : req) {
                    assertTrue(id.isAnyRequiredModLoaded(Set.of(mod)::contains));
                }
                req[0] = "mutated_sentinel";
                assertNotEquals("mutated_sentinel", id.requiredModIds()[0]);
            }
        }
        assertEquals(14, coreCount, "Expected 14 Core modules in v2.1.0");
        assertEquals(36, compatCount, "Expected 36 Compat modules in v2.1.0");
        assertEquals(TickRustModuleId.CORE_ASYNC_POI_PREFETCH, TickRustModuleId.byKey("core_async_poi_prefetch"));
        assertEquals(TickRustModuleId.CORE_BITMASK_SPAWNER, TickRustModuleId.byKey("core_bitmask_spawner"));
        assertEquals(TickRustModuleId.CORE_INLINE_BLOCK_COLLISION, TickRustModuleId.byKey("core_inline_block_collision"));
        assertEquals(TickRustModuleId.CORE_PROFILER_FASTPATH, TickRustModuleId.byKey("core_profiler_fastpath"));
        assertEquals(TickRustModuleId.COMPAT_DOESPOTATOTICK, TickRustModuleId.byKey("compat_doespotatotick"));
        assertNull(TickRustModuleId.byKey("compat_storage_and_multiblocks"));
        assertNull(TickRustModuleId.byKey("compat_create_and_sable"));
        assertArrayEquals(new String[]{"flowing_fluids"}, TickRustModuleId.COMPAT_FLOWING_FLUIDS.requiredModIds());
        assertFalse(TickRustModuleId.COMPAT_FLOWING_FLUIDS.isAnyRequiredModLoaded(Set.of("fluid")::contains));
        assertTrue(TickRustModuleId.COMPAT_CREATE.isAnyRequiredModLoaded(Set.of("fluid")::contains));

        long pinnedBase = PinnedDirectBuffer.totalPinnedBytes();
        PinnedDirectBuffer nonPow2 = new PinnedDirectBuffer(12_288);
        assertEquals(16_384, nonPow2.maxCapacity(), "Non-pow2 maxCapacity must round up to 16384 (TR-AUD-018)");
        ByteBuffer p1 = nonPow2.ensureCapacity(12_288);
        assertEquals(16_384, nonPow2.capacity());
        assertSame(p1, nonPow2.ensureCapacity(12_288), "Reuse must not allocate unpinned buffers");
        assertEquals(pinnedBase + 16_384L, PinnedDirectBuffer.totalPinnedBytes());
        nonPow2.release();
        assertEquals(0, nonPow2.capacity());
        assertEquals(pinnedBase, PinnedDirectBuffer.totalPinnedBytes());

        PinnedDirectBuffer pinned = new PinnedDirectBuffer(32_768);
        ByteBuffer b1 = pinned.ensureCapacity(5_000);
        assertTrue(b1.isDirect());
        assertEquals(ByteOrder.LITTLE_ENDIAN, b1.order());
        assertEquals(8_192, pinned.capacity());
        assertEquals(pinnedBase + 8_192L, PinnedDirectBuffer.totalPinnedBytes());

        ByteBuffer b2 = pinned.ensureCapacity(12_000);
        assertTrue(b2.isDirect());
        assertEquals(16_384, pinned.capacity());
        assertEquals(pinnedBase + 16_384L, PinnedDirectBuffer.totalPinnedBytes());

        ByteBuffer spike = pinned.ensureCapacity(40_000);
        assertTrue(spike.isDirect());
        assertTrue(spike.capacity() >= 40_000);
        assertEquals(16_384, pinned.capacity());
        assertEquals(pinnedBase + 16_384L, PinnedDirectBuffer.totalPinnedBytes());

        pinned.release();
        assertEquals(0, pinned.capacity());
        assertEquals(pinnedBase, PinnedDirectBuffer.totalPinnedBytes());
        pinned.release();
        assertEquals(pinnedBase, PinnedDirectBuffer.totalPinnedBytes());
    }
}
