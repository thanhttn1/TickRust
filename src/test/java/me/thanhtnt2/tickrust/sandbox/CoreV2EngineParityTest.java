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
import java.util.Random;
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
        try (DirectBufferPool.Lease lease = DirectBufferPool.acquire(4096)) {
            ByteBuffer buf = lease.buffer();
            buf.clear();
            buf.put(data, 0, 4096);
            buf.flip();
            return TickRustNative.nativeCompatFFUploadSection(handle, cx, sy, cz, fluidId, epoch, buf);
        }
    }

    private static void setNibble(byte[] nibbles2048, int lx, int ly, int lz, int code) {
        int idx = ((ly & 15) << 8) | ((lz & 15) << 4) | (lx & 15);
        int bIdx = idx >>> 1;
        int c = code & 0x0F;
        if ((idx & 1) == 0) {
            nibbles2048[bIdx] = (byte) ((nibbles2048[bIdx] & 0xF0) | c);
        } else {
            nibbles2048[bIdx] = (byte) ((nibbles2048[bIdx] & 0x0F) | (c << 4));
        }
    }

    private static int uploadVoxelSection(long handle, int cx, int sy, int cz, byte[] nibbles2048) {
        try (DirectBufferPool.Lease lease = DirectBufferPool.acquire(2048)) {
            ByteBuffer buf = lease.buffer();
            buf.clear();
            buf.put(nibbles2048, 0, 2048);
            buf.flip();
            return TickRustNative.nativeCoreVoxelUploadSection(handle, cx, sy, cz, buf);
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

        CoreBlockEntityClusterEngine.recordTiming("v2:test_bucket", 50_000L);
        CoreBlockEntityClusterEngine.topReportLines(3);
        assertTrue(TickRustNative.nativeActiveHandles() >= 2);

        RuntimeFlags.setNativeEnabled(false);
        assertFalse(NativeBridgeLoader.isNativeActive());
        assertTrue(NativeBridgeLoader.isLibraryLoaded());
        assertEquals(NativeStatus.FALLBACK_DISABLED_BY_CONFIG, NativeBridgeLoader.status());

        CoreBlockEntityClusterEngine.shutdownTelemetry();
        CoreVoxelGridBridge.releaseAllNativeHandles();
        FFRustWorldBridge.clearAll();
        int freed = TickRustNative.shutdownAllSafe();
        assertTrue(freed >= 1);
        assertEquals(0, TickRustNative.nativeActiveHandles());
        assertEquals(0L, TickRustNative.nativeEstimatedOffheapBytes());

        RuntimeFlags.setNativeEnabled(true);
        assertTrue(NativeBridgeLoader.isNativeActive());
    }

    @Test
    void coreVoxelGridUploadPatchEvictRaycastLosAndAStarParity() {
        long h = TickRustNative.nativeCoreVoxelCreateWorld();
        assertTrue(h > 0L);
        assertEquals(1, TickRustNative.nativeActiveHandles());

        byte[] sec0 = new byte[2048];
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                setNibble(sec0, x, 3, z, CoreVoxelGridBridge.VOXEL_FULL_SOLID);
            }
        }
        setNibble(sec0, 0, 15, 0, CoreVoxelGridBridge.VOXEL_LEAVES);
        setNibble(sec0, 1, 15, 0, CoreVoxelGridBridge.VOXEL_SLOPE);
        setNibble(sec0, 2, 15, 0, CoreVoxelGridBridge.VOXEL_NON_FULL_FALLBACK);

        int flags = uploadVoxelSection(h, 0, 0, 0, sec0);
        assertEquals(
                CoreVoxelGridBridge.FLAG_HAS_LEAVES
                        | CoreVoxelGridBridge.FLAG_HAS_SLOPE
                        | CoreVoxelGridBridge.FLAG_HAS_FALLBACK,
                flags
        );

        long samePoint = TickRustNative.nativeCoreVoxelRaycastLos(h, 2.5, 4.5, 4.5, 2.5, 4.5, 4.5);
        assertFalse(TickRustNative.isPackedNeedSection(samePoint));
        assertEquals(1, TickRustNative.decodePackedStatus(samePoint));

        long clear = TickRustNative.nativeCoreVoxelRaycastLos(h, 1.3, 4.5, 4.5, 13.0, 4.5, 4.5);
        assertFalse(TickRustNative.isPackedNeedSection(clear));
        assertEquals(1, TickRustNative.decodePackedStatus(clear));

        try (DirectBufferPool.Lease patchL = DirectBufferPool.acquire(64)) {
            ByteBuffer pb = patchL.buffer();
            pb.putInt(0, 13);
            pb.putInt(4, 4);
            pb.putInt(8, 4);
            pb.putInt(12, CoreVoxelGridBridge.VOXEL_FULL_SOLID);
            assertEquals(1, TickRustNative.nativeCoreVoxelPatchBatch(h, pb, 1));
        }
        long solidEndpoint = TickRustNative.nativeCoreVoxelRaycastLos(h, 1.3, 4.5, 4.5, 13.0, 4.5, 4.5);
        assertFalse(TickRustNative.isPackedNeedSection(solidEndpoint));
        assertEquals(0, TickRustNative.decodePackedStatus(solidEndpoint), "Solid endpoint at x=13 must block x0=1.3->x1=13.0");

        try (DirectBufferPool.Lease patchL = DirectBufferPool.acquire(64)) {
            ByteBuffer pb = patchL.buffer();
            pb.putInt(0, 7);
            pb.putInt(4, 4);
            pb.putInt(8, 4);
            pb.putInt(12, CoreVoxelGridBridge.VOXEL_NON_FULL_FALLBACK);
            assertEquals(1, TickRustNative.nativeCoreVoxelPatchBatch(h, pb, 1));
        }
        long nonFull = TickRustNative.nativeCoreVoxelRaycastLos(h, 1.3, 4.5, 4.5, 13.0, 4.5, 4.5);
        assertFalse(TickRustNative.isPackedNeedSection(nonFull));
        assertEquals(TickRustNative.STATUS_FALLBACK_JAVA, TickRustNative.decodePackedStatus(nonFull));

        try (DirectBufferPool.Lease patchL = DirectBufferPool.acquire(64)) {
            ByteBuffer pb = patchL.buffer();
            pb.putInt(0, 7);
            pb.putInt(4, 4);
            pb.putInt(8, 4);
            pb.putInt(12, CoreVoxelGridBridge.VOXEL_OPEN);
            pb.putInt(16, 13);
            pb.putInt(20, 4);
            pb.putInt(24, 4);
            pb.putInt(28, CoreVoxelGridBridge.VOXEL_OPEN);
            assertEquals(2, TickRustNative.nativeCoreVoxelPatchBatch(h, pb, 2));
        }
        long restoredClear = TickRustNative.nativeCoreVoxelRaycastLos(h, 1.3, 4.5, 4.5, 13.0, 4.5, 4.5);
        assertEquals(1, TickRustNative.decodePackedStatus(restoredClear));

        long missingNeg = TickRustNative.nativeCoreVoxelRaycastLos(h, -17.5, -2.5, -16.5, -18.5, -2.5, -16.5);
        assertTrue(TickRustNative.isPackedNeedSection(missingNeg));
        assertEquals(-2, TickRustNative.decodePackedSectionX(missingNeg));
        assertEquals(-1, TickRustNative.decodePackedSectionY(missingNeg));
        assertEquals(-2, TickRustNative.decodePackedSectionZ(missingNeg));

        long missingNegBoundary = TickRustNative.nativeCoreVoxelRaycastLos(h, -17.5, -2.5, -15.5, -18.5, -2.5, -15.5);
        assertTrue(TickRustNative.isPackedNeedSection(missingNegBoundary));
        assertEquals(-2, TickRustNative.decodePackedSectionX(missingNegBoundary));
        assertEquals(-1, TickRustNative.decodePackedSectionY(missingNegBoundary));
        assertEquals(-1, TickRustNative.decodePackedSectionZ(missingNegBoundary));

        byte[] obstacleSec = new byte[2048];
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                setNibble(obstacleSec, x, 3, z, CoreVoxelGridBridge.VOXEL_FULL_SOLID);
            }
        }
        for (int z = 2; z <= 10; z++) {
            setNibble(obstacleSec, 6, 4, z, CoreVoxelGridBridge.VOXEL_FULL_SOLID);
            setNibble(obstacleSec, 6, 5, z, CoreVoxelGridBridge.VOXEL_FULL_SOLID);
        }
        byte[] allSolid = new byte[2048];
        Arrays.fill(allSolid, (byte) ((CoreVoxelGridBridge.VOXEL_FULL_SOLID << 4) | CoreVoxelGridBridge.VOXEL_FULL_SOLID));
        for (int cx = -1; cx <= 1; cx++) {
            for (int cz = -1; cz <= 1; cz++) {
                if (cx == 0 && cz == 0) {
                    continue;
                }
                assertEquals(0, uploadVoxelSection(h, cx, 0, cz, allSolid));
                assertEquals(0, uploadVoxelSection(h, cx, -1, cz, allSolid));
                assertEquals(0, uploadVoxelSection(h, cx, 1, cz, allSolid));
            }
        }
        assertEquals(0, uploadVoxelSection(h, 0, 0, 0, obstacleSec));
        assertEquals(0, uploadVoxelSection(h, 0, -1, 0, new byte[2048]));
        assertEquals(0, uploadVoxelSection(h, 0, 1, 0, new byte[2048]));

        try (DirectBufferPool.Lease outL = DirectBufferPool.acquire(4096)) {
            ByteBuffer out = outL.buffer();
            int walkFlags = MOB_CAN_OPEN_DOORS | MOB_CAN_FLOAT | MOB_TALL_2;
            long res = TickRustNative.nativeCoreVoxelSolveAStar(
                    h, 2, 4, 5, 10, 4, 5, 1024, 32, walkFlags, out, out.capacity()
            );
            assertFalse(TickRustNative.isPackedNeedSection(res));
            int count = TickRustNative.decodePackedStatus(res);
            assertTrue(count >= 9, "Detour path must have >=9 nodes, got " + count);
            assertEquals(2, out.getInt(0));
            assertEquals(4, out.getInt(4));
            assertEquals(5, out.getInt(8));
            int lastOff = (count - 1) * 12;
            assertEquals(10, out.getInt(lastOff));
            assertEquals(4, out.getInt(lastOff + 4));
            assertEquals(5, out.getInt(lastOff + 8));
            for (int i = 0; i < count; i++) {
                int nx = out.getInt(i * 12);
                int ny = out.getInt(i * 12 + 4);
                int nz = out.getInt(i * 12 + 8);
                assertFalse(nx == 6 && ny == 4 && nz >= 2 && nz <= 10, "A* path walked through wall at " + nx + "," + ny + "," + nz);
            }

            long panicsBefore = TickRustNative.nativePanicCount();
            long minSafe = TickRustNative.nativeCoreVoxelSolveAStar(
                    h, 2, 4, 5, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE, 256, 32, walkFlags, out, out.capacity()
            );
            assertFalse(TickRustNative.isPackedNeedSection(minSafe));
            assertEquals(-1, TickRustNative.decodePackedStatus(minSafe));
            assertEquals(panicsBefore, TickRustNative.nativePanicCount(), "i32::MIN target must never trigger panic");

            byte[] chasmSec = new byte[2048];
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x <= 4; x++) {
                    setNibble(chasmSec, x, 3, z, CoreVoxelGridBridge.VOXEL_FULL_SOLID);
                }
                for (int x = 9; x < 16; x++) {
                    setNibble(chasmSec, x, 3, z, CoreVoxelGridBridge.VOXEL_FULL_SOLID);
                }
            }
            assertEquals(0, uploadVoxelSection(h, 0, 0, 0, chasmSec));

            long walkChasm = TickRustNative.nativeCoreVoxelSolveAStar(
                    h, 2, 4, 8, 12, 4, 8, 1024, 32, walkFlags, out, out.capacity()
            );
            assertFalse(TickRustNative.isPackedNeedSection(walkChasm));
            assertEquals(-1, TickRustNative.decodePackedStatus(walkChasm), "WalkNodeEvaluator must NOT fly across open air chasm");

            long swimAirChasm = TickRustNative.nativeCoreVoxelSolveAStar(
                    h, 2, 4, 8, 12, 4, 8, 1024, 32, walkFlags | MOB_CAN_SWIM, out, out.capacity()
            );
            assertFalse(TickRustNative.isPackedNeedSection(swimAirChasm));
            assertEquals(-1, TickRustNative.decodePackedStatus(swimAirChasm), "MOB_CAN_SWIM must NOT fly through open air");

            long flyChasm = TickRustNative.nativeCoreVoxelSolveAStar(
                    h, 2, 4, 8, 12, 4, 8, 1024, 32, MOB_CAN_FLY | MOB_TALL_2, out, out.capacity()
            );
            assertFalse(TickRustNative.isPackedNeedSection(flyChasm));
            assertTrue(TickRustNative.decodePackedStatus(flyChasm) > 0, "MOB_CAN_FLY must cross open air chasm");
        }

        assertEquals(1, TickRustNative.nativeCoreVoxelEvictSection(h, 0, 0, 0));
        assertEquals(0, TickRustNative.nativeCoreVoxelEvictSection(h, 0, 0, 0));
        long afterEvict = TickRustNative.nativeCoreVoxelRaycastLos(h, 1.5, 4.5, 4.5, 5.5, 4.5, 4.5);
        assertTrue(TickRustNative.isPackedNeedSection(afterEvict));
        assertEquals(0, TickRustNative.decodePackedSectionX(afterEvict));
        assertEquals(0, TickRustNative.decodePackedSectionY(afterEvict));
        assertEquals(0, TickRustNative.decodePackedSectionZ(afterEvict));

        assertEquals(0, TickRustNative.nativeArenaFree(h));
        assertEquals(0, TickRustNative.nativeActiveHandles());
        assertEquals(0L, TickRustNative.nativeEstimatedOffheapBytes());
    }

    @Test
    void coreSpatialPushAndMergeExactPairsBoundaryAndTwoConsecutiveGrows() {
        double[] xs = {10.0, 10.4, 10.2, 10.1, 10.1, 15.0};
        double[] ys = {64.0, 64.1, 63.9, 64.0, 65.0, 64.0};
        double[] zs = {-5.0, -4.7, -5.2, -5.0, -5.0, -5.0};
        long[] keys = {101L, 101L, 101L, 202L, 101L, 101L};

        int[] javaPairs = new int[32];
        int javaCount = CoreEntitySpatialEngine.solveMergeJava(xs.length, xs, ys, zs, keys, 0.5, 0.25, javaPairs);
        assertEquals(2, javaCount);

        try (DirectBufferPool.Lease inL = DirectBufferPool.acquire(xs.length * 32);
             DirectBufferPool.Lease outL = DirectBufferPool.acquire(16 * 8)) {
            ByteBuffer in = inL.buffer();
            ByteBuffer out = outL.buffer();
            for (int i = 0; i < xs.length; i++) {
                int off = i * 32;
                in.putDouble(off, xs[i]);
                in.putDouble(off + 8, ys[i]);
                in.putDouble(off + 16, zs[i]);
                in.putLong(off + 24, keys[i]);
            }
            int rustCount = TickRustNative.nativeCoreEntitySpatialMerge(in, xs.length, 0.5, 0.25, out, 16);
            assertEquals(javaCount, rustCount);
            boolean[] seenSrc = new boolean[xs.length];
            for (int k = 0; k < rustCount; k++) {
                int dst = out.getInt(k * 8);
                int src = out.getInt(k * 8 + 4);
                assertEquals(0, dst);
                assertTrue(dst < src);
                assertTrue(src == 1 || src == 2);
                assertFalse(seenSrc[src]);
                seenSrc[src] = true;
            }
            assertTrue(seenSrc[1] && seenSrc[2]);
        }

        double x0 = Double.longBitsToDouble(Double.doubleToLongBits(5.0) - 1L);
        double x1 = x0 + 2.5;
        try (DirectBufferPool.Lease inL = DirectBufferPool.acquire(2 * 32);
             DirectBufferPool.Lease outL = DirectBufferPool.acquire(4 * 8)) {
            ByteBuffer in = inL.buffer();
            ByteBuffer out = outL.buffer();
            in.putDouble(0, x0);
            in.putDouble(8, 64.0);
            in.putDouble(16, 0.0);
            in.putLong(24, 7L);
            in.putDouble(32, x1);
            in.putDouble(40, 64.0);
            in.putDouble(48, 0.0);
            in.putLong(56, 7L);
            int boundaryPairs = TickRustNative.nativeCoreEntitySpatialMerge(in, 2, 2.5, 0.5, out, 4);
            assertEquals(1, boundaryPairs, "ULP boundary pair at exact radius=2.5 must merge");
            assertEquals(0, out.getInt(0));
            assertEquals(1, out.getInt(4));
        }

        for (int n : new int[]{1_200, 2_500}) {
            try (DirectBufferPool.Lease pushInL = DirectBufferPool.acquire(n * CoreEntitySpatialEngine.ENTITY_RECORD_BYTES);
                 DirectBufferPool.Lease pushOutL = DirectBufferPool.acquire(n * CoreEntitySpatialEngine.PUSH_RESULT_BYTES);
                 DirectBufferPool.Lease mergeInL = DirectBufferPool.acquire(n * CoreEntitySpatialEngine.MERGE_RECORD_BYTES);
                 DirectBufferPool.Lease mergeOutL = DirectBufferPool.acquire(n * CoreEntitySpatialEngine.MERGE_PAIR_BYTES)) {
                ByteBuffer pIn = pushInL.buffer();
                ByteBuffer pOut = pushOutL.buffer();
                ByteBuffer mIn = mergeInL.buffer();
                ByteBuffer mOut = mergeOutL.buffer();
                for (int i = 0; i < n; i++) {
                    int pOff = i * CoreEntitySpatialEngine.ENTITY_RECORD_BYTES;
                    double baseX = (i / 2) * 4.0 + (i % 2) * 0.25;
                    pIn.putDouble(pOff, baseX);
                    pIn.putDouble(pOff + 8, 64.0);
                    pIn.putDouble(pOff + 16, 0.0);
                    pIn.putDouble(pOff + 24, baseX + 0.6);
                    pIn.putDouble(pOff + 32, 65.8);
                    pIn.putDouble(pOff + 40, 0.6);
                    pIn.putInt(pOff + 48, CoreEntitySpatialEngine.FLAG_PUSHABLE | CoreEntitySpatialEngine.FLAG_LIVING);
                    pIn.putInt(pOff + 52, 0);

                    int mOff = i * CoreEntitySpatialEngine.MERGE_RECORD_BYTES;
                    mIn.putDouble(mOff, baseX);
                    mIn.putDouble(mOff + 8, 64.0);
                    mIn.putDouble(mOff + 16, 0.0);
                    mIn.putLong(mOff + 24, 42L);
                }

                assertEquals(n, TickRustNative.nativeCoreEntitySpatialPush(n, pIn, pOut));
                for (int i = 0; i < n; i++) {
                    assertEquals(1, pOut.getInt(i * CoreEntitySpatialEngine.PUSH_RESULT_BYTES + 16),
                            "Stale-gen corruption on push grow n=" + n + " idx=" + i);
                }

                int pairs = TickRustNative.nativeCoreEntitySpatialMerge(mIn, n, 0.5, 0.5, mOut, n);
                assertEquals(n / 2, pairs, "Stale-gen corruption on merge grow n=" + n);

                int capped = TickRustNative.nativeCoreEntitySpatialMerge(mIn, n, 0.5, 0.5, mOut, 16);
                assertEquals(16, capped);
            }
        }
        assertEquals(0, TickRustNative.nativeActiveHandles());
    }

    @Test
    void adaptiveMsptGovernorDefaultsBitExactRustJavaParityAndTier0Allowlist() {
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
        CoreMsptGovernor.JavaGovernorState javaGov = CoreMsptGovernor.createJavaStateForTest();
        double target = GovernorProfile.BALANCED.targetMspt();
        double t2 = GovernorProfile.BALANCED.tier2StartMs();
        double t3 = GovernorProfile.BALANCED.tier3StartMs();
        double cap = GovernorProfile.BALANCED.hardCapMs();
        int maxS = GovernorProfile.BALANCED.maxStride();

        long last = 0L;
        for (int i = 0; i < 64; i++) {
            long r = TickRustNative.nativeCoreGovernorRecordTick(20_000_000L, target, t2, t3, cap, maxS);
            long j = javaGov.recordTick(20_000_000L, target, t2, t3, cap, maxS);
            assertEquals(j, r, "CALM bit-exact mismatch at tick " + i);
            last = r;
        }
        assertEquals(CoreMsptGovernor.PRESSURE_CALM, CoreMsptGovernor.unpackPressure(last));
        assertEquals(1, CoreMsptGovernor.unpackTier2Stride(last));
        assertEquals(1, CoreMsptGovernor.unpackTier3Stride(last));

        long spikeR = TickRustNative.nativeCoreGovernorRecordTick(55_000_000L, target, t2, t3, cap, maxS);
        long spikeJ = javaGov.recordTick(55_000_000L, target, t2, t3, cap, maxS);
        assertEquals(spikeJ, spikeR);
        assertEquals(CoreMsptGovernor.PRESSURE_CALM, CoreMsptGovernor.unpackPressure(spikeR), "Single spike must not trip governor");

        for (int i = 0; i < 64; i++) {
            long r = TickRustNative.nativeCoreGovernorRecordTick(41_000_000L, target, t2, t3, cap, maxS);
            long j = javaGov.recordTick(41_000_000L, target, t2, t3, cap, maxS);
            assertEquals(j, r, "ELEVATED bit-exact mismatch at tick " + i);
            last = r;
        }
        assertEquals(CoreMsptGovernor.PRESSURE_ELEVATED, CoreMsptGovernor.unpackPressure(last));
        assertTrue(CoreMsptGovernor.unpackTier2Stride(last) >= 2);
        assertEquals(1, CoreMsptGovernor.unpackTier3Stride(last));

        for (int i = 0; i < 64; i++) {
            long r = TickRustNative.nativeCoreGovernorRecordTick(47_000_000L, target, t2, t3, cap, maxS);
            long j = javaGov.recordTick(47_000_000L, target, t2, t3, cap, maxS);
            assertEquals(j, r, "THROTTLING bit-exact mismatch at tick " + i);
            last = r;
        }
        assertEquals(CoreMsptGovernor.PRESSURE_THROTTLING, CoreMsptGovernor.unpackPressure(last));
        assertTrue(CoreMsptGovernor.unpackTier2Stride(last) >= 2);
        assertTrue(CoreMsptGovernor.unpackTier3Stride(last) >= 2);

        for (int i = 0; i < 64; i++) {
            long r = TickRustNative.nativeCoreGovernorRecordTick(52_000_000L, target, t2, t3, cap, maxS);
            long j = javaGov.recordTick(52_000_000L, target, t2, t3, cap, maxS);
            assertEquals(j, r, "EMERGENCY bit-exact mismatch at tick " + i);
            last = r;
        }
        assertEquals(CoreMsptGovernor.PRESSURE_EMERGENCY, CoreMsptGovernor.unpackPressure(last));
        assertEquals(maxS, CoreMsptGovernor.unpackTier2Stride(last));
        assertEquals(maxS, CoreMsptGovernor.unpackTier3Stride(last));

        Random rng = new Random(0x607E_2000L);
        for (int i = 0; i < 200; i++) {
            long ns = (10L + rng.nextInt(55)) * 1_000_000L + rng.nextInt(1_000_000);
            long r = TickRustNative.nativeCoreGovernorRecordTick(ns, target, t2, t3, cap, maxS);
            long j = javaGov.recordTick(ns, target, t2, t3, cap, maxS);
            assertEquals(j, r, "Random parity mismatch at tick " + i);
        }

        String[][] tier0BlockEntities = {
                {"com.hbm.tileentity.machine.rbmk.TileEntityRBMKFuel", "hbm:rbmk_rod"},
                {"com.hbm.tileentity.machine.TileEntityReactorZirnox", "hbm:reactor_zirnox"},
                {"com.hbm.tileentity.machine.TileEntityWatz", "hbm:watz_core"},
                {"com.hbm.tileentity.bomb.TileEntityNukeBalefire", "hbm:nuke_balefire"},
                {"com.hbm.tileentity.machine.TileEntityHeatBoiler", "hbm:heat_boiler"},
                {"com.hbm.tileentity.machine.fusion.TileEntityFusionCore", "hbm:fusion_core"},
                {"com.hbm.tileentity.machine.dfc.TileEntityCore", "hbm:dfc_core"},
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
                {"com.brandon3055.draconicevolution.blocks.reactor.tileentity.TileReactorCore", "draconicevolution:reactor_core"},
                {"com.brandon3055.draconicevolution.blocks.tileentity.TileEnergyCore", "draconicevolution:energy_core"},
                {"aztech.modern_industrialization.machines.blockentities.multiblocks.NuclearReactorMultiblockBlockEntity", "modern_industrialization:nuclear_reactor"},
                {"aztech.modern_industrialization.machines.blockentities.multiblocks.FusionReactorBlockEntity", "modern_industrialization:fusion_reactor"},
                {"aztech.modern_industrialization.machines.blockentities.multiblocks.SteamBoilerMultiblockBlockEntity", "modern_industrialization:large_steam_boiler"},
                {"aztech.modern_industrialization.machines.blockentities.BoilerMachineBlockEntity", "modern_industrialization:bronze_boiler"},
                {"aztech.modern_industrialization.machines.blockentities.hatches.NuclearHatch", "modern_industrialization:nuclear_item_hatch"},
                {"net.nuclearteam.createnuclear.content.multiblock.controller.ReactorControllerBlockEntity", "createnuclear:reactor_controller"},
                {"earth.terrarium.adastra.common.blockentities.machines.OxygenDistributorBlockEntity", "ad_astra:oxygen_distributor"},
                {"appeng.blockentity.networking.ControllerBlockEntity", "ae2:controller"},
                {"appeng.blockentity.crafting.CraftingBlockEntity", "ae2:crafting_unit"},
                {"com.refinedmods.refinedstorage.common.controller.ControllerBlockEntity", "refinedstorage:controller"},
                {"com.project.explosive.block.C4BlockEntity", "projectexplosive:c4"},
                {"com.unknown.SomeGenericTile", "projectexplosive:detonator"}
        };
        for (String[] pair : tier0BlockEntities) {
            assertTrue(GovernorSafetyAllowlist.isProtectedBlockEntityClassOrId(pair[0], pair[1]),
                    "Tier-0 NEVER-THROTTLE missed critical BE: " + pair[0] + " (" + pair[1] + ")");
        }

        assertTrue(GovernorSafetyAllowlist.isProtectedEntityClassOrId("com.project.explosive.entity.NukeEntity", "projectexplosive:nuke"));
        assertTrue(GovernorSafetyAllowlist.isProtectedEntityClassOrId("com.hbm.entity.missile.EntityMissileCustom", "hbm:missile_custom"));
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
    void hdrTelemetryLoggingPresetsModuleFiltersAndPinnedDirectBufferContracts(@TempDir Path tempDir) throws Exception {
        assertEquals(0, TickRustNative.nativeCoreTelemetryResetHdr());
        for (int i = 0; i < 50; i++) {
            TickRustNative.nativeCoreTelemetryRecordHdr(3, 100L);
        }
        for (int i = 0; i < 45; i++) {
            TickRustNative.nativeCoreTelemetryRecordHdr(3, 1_000L);
        }
        for (int i = 0; i < 4; i++) {
            TickRustNative.nativeCoreTelemetryRecordHdr(3, 10_000L);
        }
        TickRustNative.nativeCoreTelemetryRecordHdr(3, 100_000L);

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
        assertEquals(10, coreCount);
        assertEquals(35, compatCount);
        assertNull(TickRustModuleId.byKey("compat_storage_and_multiblocks"));
        assertNull(TickRustModuleId.byKey("compat_create_and_sable"));
        assertEquals(TickRustModuleId.COMPAT_CREATE, TickRustModuleId.byKey("compat_create"));
        assertEquals(TickRustModuleId.COMPAT_SABLE, TickRustModuleId.byKey("compat_sable"));
        assertEquals(TickRustModuleId.CORE_ITEM_XP_MERGE, TickRustModuleId.byKey("core_item_xp_merge"));
        assertEquals(TickRustModuleId.CORE_ADAPTIVE_MSPT_GOVERNOR, TickRustModuleId.byKey("core_adaptive_mspt_governor"));
        assertEquals(TickRustModuleId.COMPAT_HYDRAKERNEL, TickRustModuleId.byKey("compat_hydrakernel"));
        assertEquals(TickRustModuleId.COMPAT_SAROSSLOPES, TickRustModuleId.byKey("compat_sarosslopes"));
        assertEquals(TickRustModuleId.COMPAT_CABLE_FACADES, TickRustModuleId.byKey("compat_cable_facades"));
        assertEquals(TickRustModuleId.COMPAT_LEAF_EVENTS, TickRustModuleId.byKey("compat_leaf_events"));
        assertArrayEquals(new String[]{"flowing_fluids"}, TickRustModuleId.COMPAT_FLOWING_FLUIDS.requiredModIds());
        assertFalse(TickRustModuleId.COMPAT_FLOWING_FLUIDS.isAnyRequiredModLoaded(Set.of("fluid")::contains));
        assertTrue(TickRustModuleId.COMPAT_CREATE.isAnyRequiredModLoaded(Set.of("fluid")::contains));

        long pinnedBase = PinnedDirectBuffer.totalPinnedBytes();
        PinnedDirectBuffer pinned = new PinnedDirectBuffer(32_768);
        assertEquals(0, pinned.capacity());
        assertEquals(pinnedBase, PinnedDirectBuffer.totalPinnedBytes());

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
