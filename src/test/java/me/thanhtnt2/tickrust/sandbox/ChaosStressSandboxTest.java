package me.thanhtnt2.tickrust.sandbox;

import io.netty.buffer.Unpooled;
import me.thanhtnt2.tickrust.api.NativeStatus;
import me.thanhtnt2.tickrust.compat.ecosystem.DoesPotatoTickClaimCache;
import me.thanhtnt2.tickrust.compat.flowingfluids.FFFluidCaches;
import me.thanhtnt2.tickrust.compat.flowingfluids.FFRustWorldBridge;
import me.thanhtnt2.tickrust.compat.hbm.HbmFastCaches;
import me.thanhtnt2.tickrust.compat.industrial.AdAstraGravityCache;
import me.thanhtnt2.tickrust.compat.pipes.PipesSolverBridge;
import me.thanhtnt2.tickrust.compat.sable.SableIdleCaches;
import me.thanhtnt2.tickrust.config.GovernorProfile;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.config.TickRustStartupConfig;
import me.thanhtnt2.tickrust.core.CoreBlockEntityClusterEngine;
import me.thanhtnt2.tickrust.core.CoreEntitySpatialEngine;
import me.thanhtnt2.tickrust.core.CoreExplosionDdaEngine;
import me.thanhtnt2.tickrust.core.CoreMsptGovernor;
import me.thanhtnt2.tickrust.core.CorePotentialEngine;
import me.thanhtnt2.tickrust.mixinplugin.TickRustMixinPlugin;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.PinnedDirectBuffer;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

final class ChaosStressSandboxTest {
    private static final int MOB_CAN_FLOAT = 1 << 1;
    private static final int MOB_TALL_2 = 1 << 4;

    @BeforeAll
    static void init() {
        RuntimeFlags.resetToDefaults();
        assertEquals(NativeStatus.ACTIVE, NativeBridgeLoader.init());
        assertEquals(2, TickRustNative.nativeAbiVersion());
    }

    @AfterEach
    void cleanup() {
        CoreBlockEntityClusterEngine.shutdownTelemetry();
        CoreBlockEntityClusterEngine.resetModuleStats();
        CoreMsptGovernor.reset();
        CorePotentialEngine.releaseBuffers();
        CoreExplosionDdaEngine.releaseBuffers();
        HbmFastCaches.clearAll();
        FFRustWorldBridge.clearAll();
        FFFluidCaches.clearAll();
        AdAstraGravityCache.clearAll();
        DoesPotatoTickClaimCache.clearAll();
        SableIdleCaches.clearAll();
        TickRustNative.shutdownAllSafe();
        RuntimeFlags.resetToDefaults();
    }

    @Test
    void idleWorldZeroCostProfile() {
        // Warm up Netty buffer / JIT paths so timing reflects runtime cost rather than first-test classload
        var warmBuf = Unpooled.buffer(64);
        warmBuf.writeLong(1L);
        HbmFastCaches.fnv1a64(warmBuf);
        warmBuf.release();

        long t0 = System.nanoTime();
        long radWorld = TickRustNative.nativeHbmRadCreateWorld();
        assertTrue(radWorld > 0);
        for (int cx = -8; cx < 8; cx++) {
            for (int cz = -4; cz < 4; cz++) {
                TickRustNative.nativeHbmRadLoadChunk(radWorld, cx, cz);
            }
        }
        for (int tick = 0; tick < 50; tick++) {
            assertEquals(0, TickRustNative.nativeHbmRadStepTick(radWorld, 0.9997, 0.5, 1e-5, 200_000.0, -4, 19));
        }

        var buf = Unpooled.buffer(128);
        for (int i = 0; i < 32; i++) {
            buf.writeInt(i * 17);
        }
        long expectedHash = HbmFastCaches.fnv1a64(buf);
        for (int i = 0; i < 500; i++) {
            assertEquals(expectedHash, HbmFastCaches.fnv1a64(buf));
        }
        buf.release();

        // Separated entities with valid pushable flags: must produce exact zero push and zero cramming
        int n = 128;
        double[] minX = new double[n], minY = new double[n], minZ = new double[n];
        double[] maxX = new double[n], maxY = new double[n], maxZ = new double[n];
        int[] flags = new int[n];
        double[] outDx = new double[n], outDz = new double[n];
        int[] outCram = new int[n];
        for (int i = 0; i < n; i++) {
            double x = i * 4.0;
            minX[i] = x - 0.3;
            maxX[i] = x + 0.3;
            minY[i] = 64.0;
            maxY[i] = 65.8;
            minZ[i] = -0.3;
            maxZ[i] = 0.3;
            flags[i] = CoreEntitySpatialEngine.FLAG_PUSHABLE | CoreEntitySpatialEngine.FLAG_LIVING;
        }
        CoreEntitySpatialEngine.solvePushJava(n, minX, minY, minZ, maxX, maxY, maxZ, flags, outDx, outDz, outCram);
        for (int i = 0; i < n; i++) {
            assertEquals(0, outCram[i]);
            assertEquals(0.0, outDx[i], 0.0);
            assertEquals(0.0, outDz[i], 0.0);
        }

        assertEquals(0, TickRustNative.nativeArenaFree(radWorld));
        double elapsedMs = (System.nanoTime() - t0) / 1_000_000.0;
        System.out.printf("[TickRust Sandbox] Idle World Profile (128 rad chunks x50t + 500 FNV hashes + 128 spread push): %.2f ms%n", elapsedMs);
        assertTrue(elapsedMs < 500.0, "Idle world profile took unexpectedly long: " + elapsedMs + " ms");
        assertEquals(0, TickRustNative.nativeActiveHandles());
    }

    @Test
    void megabaseExtremeStressProfileAndMemoryCap() {
        Random rng = new Random(0x3E6A_BA5EL);
        long startAll = System.nanoTime();

        // 1. HBM Radiation: 256 chunks x 20 ticks
        long tRad0 = System.nanoTime();
        long radWorld = TickRustNative.nativeHbmRadCreateWorld();
        for (int cx = 0; cx < 16; cx++) {
            for (int cz = 0; cz < 16; cz++) {
                TickRustNative.nativeHbmRadLoadChunk(radWorld, cx, cz);
            }
        }
        for (int i = 0; i < 64; i++) {
            int cx = (i * 3) % 16;
            int cz = (i * 5) % 16;
            TickRustNative.nativeHbmRadSet(radWorld, cx * 16 + 4, 66, cz * 16 + 4, 500.0 + i * 25.0, 200_000.0, 1e-5);
        }
        int lastActiveRad = 0;
        for (int tick = 0; tick < 20; tick++) {
            lastActiveRad = TickRustNative.nativeHbmRadStepTick(radWorld, 0.9997, 0.5, 1e-5, 200_000.0, -4, 19);
        }
        assertTrue(lastActiveRad >= 64);
        assertEquals(0, TickRustNative.nativeArenaFree(radWorld));
        double radMs = (System.nanoTime() - tRad0) / 1_000_000.0;

        // 2. HBM Nuke MK5 (AVX2 raymarch)
        long tNuke0 = System.nanoTime();
        int sx = 32, sy = 32, sz = 32;
        int totalCells = sx * sy * sz;
        int radius = 15;
        int rayCount = 50_000;
        int classCount = 2;
        int tableLen = radius + 1;
        double[] blockAtten = HbmFastCaches.buildAttenuationTableExact(1.5f, 350, radius);
        int tablesOff = 64;
        int gridOff = tablesOff + classCount * tableLen * 8;
        int inNukeBytes = gridOff + totalCells;
        int outNukeBytes = ((totalCells + 63) / 64) * 8;
        try (DirectBufferPool.Lease inL = DirectBufferPool.acquire(inNukeBytes);
             DirectBufferPool.Lease outL = DirectBufferPool.acquire(outNukeBytes)) {
            ByteBuffer in = inL.buffer();
            ByteBuffer out = outL.buffer();
            in.putInt(0, 16);
            in.putInt(4, 16);
            in.putInt(8, 16);
            in.putInt(12, 350);
            in.putInt(16, radius);
            in.putInt(20, 0);
            in.putInt(24, 0);
            in.putInt(28, 0);
            in.putInt(32, sx);
            in.putInt(36, sy);
            in.putInt(40, sz);
            in.putInt(44, 0);
            in.putInt(48, rayCount);
            in.putInt(52, rayCount);
            in.putInt(56, classCount);
            in.putInt(60, tableLen);
            for (int i = 0; i < tableLen; i++) {
                in.putDouble(tablesOff + i * 8, 0.0);
                in.putDouble(tablesOff + tableLen * 8 + i * 8, blockAtten[i]);
            }
            for (int y = 0; y < sy; y++) {
                for (int z = 0; z < sz; z++) {
                    for (int x = 0; x < sx; x++) {
                        int idx = x + sx * z + (sx * sz) * y;
                        byte cls = (y == 0) ? (byte) 255 : ((y < 18) ? (byte) 1 : (byte) 0);
                        in.put(gridOff + idx, cls);
                    }
                }
            }
            int carved = TickRustNative.nativeHbmNukeMk5March(in, inNukeBytes, out, outNukeBytes);
            assertTrue(carved > 500, "MK5 nuke must carve substantial crater, got " + carved);
        }
        double nukeMs = (System.nanoTime() - tNuke0) / 1_000_000.0;

        // 3. PipesNPhysics dense Gaussian 128x128 + residual ground-truth check (||Ax - b||_inf < 1e-8)
        long tPipes0 = System.nanoTime();
        int pn = 128;
        double[][] pA = new double[pn][pn];
        double[] pB = new double[pn];
        for (int i = 0; i < pn; i++) {
            pA[i][i] = 10.0;
            if (i > 0) pA[i][i - 1] = -2.0;
            if (i + 1 < pn) pA[i][i + 1] = -2.0;
            pB[i] = i + 1.0;
        }
        double[] pX = PipesSolverBridge.trySolveGaussianRust(pA, pB);
        assertNotNull(pX);
        assertEquals(pn, pX.length);
        double maxResidual = 0.0;
        for (int r = 0; r < pn; r++) {
            double ax = 0.0;
            for (int c = 0; c < pn; c++) {
                ax += pA[r][c] * pX[c];
            }
            maxResidual = Math.max(maxResidual, Math.abs(ax - pB[r]));
        }
        assertTrue(maxResidual < 1e-8, "Pipes Gaussian residual exceeded 1e-8: " + maxResidual);
        double pipesMs = (System.nanoTime() - tPipes0) / 1_000_000.0;

        // 4. Core v2.1.0 BitVoxel + FlatBiDir A* (R=48) + AVX2 NaturalSpawner + AVX2 ExplosionDDA + SoA Potential + SpatialPush (valid non-zero flags!)
        long tCore0 = System.nanoTime();
        long bvWorld = TickRustNative.nativeCoreBitVoxelCreateWorld();
        assertTrue(bvWorld > 0L);
        try (DirectBufferPool.Lease secL = DirectBufferPool.acquire(2048);
             DirectBufferPool.Lease tgtL = DirectBufferPool.acquire(12);
             DirectBufferPool.Lease outPathL = DirectBufferPool.acquire(16_384);
             DirectBufferPool.Lease spawnInL = DirectBufferPool.acquire(16 * 12);
             DirectBufferPool.Lease spawnOutL = DirectBufferPool.acquire(64 * 16)) {
            ByteBuffer floorSec = secL.buffer();
            for (int i = 0; i < 256; i++) {
                floorSec.putLong(i * 8, 0L);
            }
            // Solid floor at ly = 3 (words 12..15 = all ones)
            for (int wz = 0; wz < 4; wz++) {
                floorSec.putLong(((3 << 2) | wz) * 8, -1L);
            }
            for (int cx = 0; cx < 4; cx++) {
                for (int cz = 0; cz < 2; cz++) {
                    assertEquals(0, TickRustNative.decodePackedStatus(
                            TickRustNative.nativeCoreBitVoxelUploadSection(bvWorld, cx, 0, cz, 0, floorSec)));
                }
            }
            // Upload empty air sections above (sy=1) and solid below (sy=-1)
            for (int i = 0; i < 256; i++) {
                floorSec.putLong(i * 8, 0L);
            }
            for (int cx = 0; cx < 4; cx++) {
                for (int cz = 0; cz < 2; cz++) {
                    assertEquals(0, TickRustNative.decodePackedStatus(
                            TickRustNative.nativeCoreBitVoxelUploadSection(bvWorld, cx, 1, cz, 0, floorSec)));
                    assertEquals(0, TickRustNative.decodePackedStatus(
                            TickRustNative.nativeCoreBitVoxelUploadSection(bvWorld, cx, -1, cz, 0, floorSec)));
                }
            }
            ByteBuffer tgt = tgtL.buffer();
            tgt.putInt(0, 56);
            tgt.putInt(4, 4);
            tgt.putInt(8, 12);
            long pathRes = TickRustNative.nativeCoreBitAStarSolve(
                    bvWorld, 2, 4, 2, tgt, 1, 8192, 64, 0, 3, MOB_CAN_FLOAT | MOB_TALL_2, outPathL.buffer(), 16_384
            );
            assertFalse(TickRustNative.isPackedNeedSection(pathRes));
            int pathStatus = TickRustNative.decodePackedStatus(pathRes);
            assertTrue(pathStatus > 0, "FlatBiDir A* must reach R=56 goal");
            assertNotEquals(0, pathStatus & 0x4000_0000, "REACHED_FLAG must be set");

            ByteBuffer spIn = spawnInL.buffer();
            for (int cx = 0; cx < 4; cx++) {
                spIn.putInt(cx * 12, cx);
                spIn.putInt(cx * 12 + 4, 0);
                spIn.putInt(cx * 12 + 8, 0);
            }
            int spawnCount = TickRustNative.nativeCoreNaturalSpawnBatch(bvWorld, spIn, 4, null, 0, 4, spawnOutL.buffer(), 64);
            assertEquals(16, spawnCount, "4 flat sections x 4 maxPerSection must emit 16 valid spawn candidates");
        }
        assertEquals(0, TickRustNative.nativeArenaFree(bvWorld));

        // TR-AUD-084 FIX: 500 overlapping entities with VALID non-zero flags (FLAG_PUSHABLE | FLAG_LIVING)
        int ec = 500;
        double[] minX = new double[ec], minY = new double[ec], minZ = new double[ec];
        double[] maxX = new double[ec], maxY = new double[ec], maxZ = new double[ec];
        int[] flags = new int[ec];
        double[] pushDx = new double[ec], pushDz = new double[ec];
        int[] cram = new int[ec];
        for (int i = 0; i < ec; i++) {
            double x = (rng.nextDouble() - 0.5) * 6.0;
            double z = (rng.nextDouble() - 0.5) * 6.0;
            minX[i] = x - 0.35;
            maxX[i] = x + 0.35;
            minY[i] = 64.0;
            maxY[i] = 65.8;
            minZ[i] = z - 0.35;
            maxZ[i] = z + 0.35;
            flags[i] = CoreEntitySpatialEngine.FLAG_PUSHABLE | CoreEntitySpatialEngine.FLAG_LIVING;
        }
        CoreEntitySpatialEngine.solvePushJava(ec, minX, minY, minZ, maxX, maxY, maxZ, flags, pushDx, pushDz, cram);
        int totalCram = 0;
        double totalPushMag = 0.0;
        for (int i = 0; i < ec; i++) {
            totalCram += cram[i];
            totalPushMag += Math.hypot(pushDx[i], pushDz[i]);
        }
        assertTrue(totalCram > 500, "500 packed pushable entities must produce substantial non-zero cramming, got " + totalCram);
        assertTrue(totalPushMag > 10.0, "500 packed pushable entities must produce non-zero push impulses, got " + totalPushMag);

        // Potential SoA AVX2 stress
        int pCount = 256;
        double[] px = new double[pCount], py = new double[pCount], pz = new double[pCount], pc = new double[pCount];
        for (int i = 0; i < pCount; i++) {
            px[i] = (rng.nextDouble() - 0.5) * 80.0;
            py[i] = 64.0 + rng.nextDouble() * 16.0;
            pz[i] = (rng.nextDouble() - 0.5) * 80.0;
            pc[i] = 0.5 + rng.nextDouble() * 2.0;
        }
        Object owner = new Object();
        double potRust = CorePotentialEngine.evaluateSoa(owner, pCount, px, py, pz, pc, 5.0, 68.0, -3.0, 1.5);
        double potJava = CorePotentialEngine.evaluateJavaSoa(pCount, px, py, pz, pc, 5.0, 68.0, -3.0, 1.5);
        assertEquals(potJava, potRust, 1e-10);
        double coreMs = (System.nanoTime() - tCore0) / 1_000_000.0;
        double totalMs = (System.nanoTime() - startAll) / 1_000_000.0;

        System.out.printf(
                "[TickRust v2.1.0 Megabase Stress] Total=%.2fms | HBM Rad(256c x20t)=%.2fms | MK5(50k rays)=%.2fms | Pipes128=%.2fms | Core(BitA*+Spawn+500ePush+SoAPot)=%.2fms (cram=%d)%n",
                totalMs, radMs, nukeMs, pipesMs, coreMs, totalCram
        );

        assertTrue(DirectBufferPool.pooledBytesEstimate() <= 16L * 1024L * 1024L,
                "DirectBufferPool exceeded 16 MiB cap: " + DirectBufferPool.pooledBytesEstimate());
        CorePotentialEngine.releaseBuffers();
        TickRustNative.shutdownAllSafe();
        assertEquals(0, TickRustNative.nativeActiveHandles());
        assertEquals(0L, TickRustNative.nativeEstimatedOffheapBytes());
        assertEquals(0L, PinnedDirectBuffer.totalPinnedBytes());
    }

    @Test
    void pathologicalEdgeCasesNeverCrashJvm() {
        ByteBuffer heapBuf = ByteBuffer.allocate(64);
        assertTrue(TickRustNative.nativeCoreExplosionDda(null, 64, null, 64) < 0);
        assertTrue(TickRustNative.nativeCoreExplosionDda(heapBuf, 64, heapBuf, 64) < 0);
        assertTrue(TickRustNative.nativeCoreNaturalSpawnBatch(-1L, heapBuf, 1, null, 0, 1, heapBuf, 1) < 0);
        assertTrue(TickRustNative.decodePackedStatus(
                TickRustNative.nativeCoreBitAStarSolve(-1L, 0, 0, 0, heapBuf, 1, 64, 16, 0, 3, 0, heapBuf, 64)) < 0);
        assertTrue(TickRustNative.nativeCompatPipesGaussianSolve(4, heapBuf, heapBuf, heapBuf) < 0);
        assertTrue(TickRustNative.nativeCompatPipesSolveNetwork(heapBuf, 64, heapBuf, 64) < 0);
        assertTrue(TickRustNative.nativeCompatCreateCollideMany(heapBuf, 160, heapBuf, 88) < 0);
        assertTrue(TickRustNative.nativeHbmVntMarch(heapBuf, 64, heapBuf, 64) < 0);
        assertTrue(TickRustNative.nativeHbmNukeMk5March(heapBuf, 64, heapBuf, 64) < 0);
        assertTrue(TickRustNative.nativeCompatFFUploadSection(-1L, 0, 0, 0, 1, 1, heapBuf, heapBuf) < 0);

        long h = TickRustNative.nativeHbmRadCreateWorld();
        TickRustNative.nativeHbmRadLoadChunk(h, -1_875_000, 1_875_000);
        TickRustNative.nativeHbmRadSet(h, -30_000_000, 64, 30_000_000, Double.NaN, 200_000.0, 1e-5);
        TickRustNative.nativeHbmRadSet(h, -30_000_000, 64, 30_000_000, Double.POSITIVE_INFINITY, 200_000.0, 1e-5);
        TickRustNative.nativeHbmRadSet(h, -30_000_000, 64, 30_000_000, -999.0, 200_000.0, 1e-5);
        double radVal = TickRustNative.nativeHbmRadGet(h, -30_000_000, 64, 30_000_000);
        assertTrue(Double.isFinite(radVal) && radVal >= 0.0, "Rad value must remain finite & non-negative: " + radVal);
        assertEquals(0, TickRustNative.nativeArenaFree(h));
        assertTrue(TickRustNative.nativeArenaFree(h) < 0, "Double free must return error code");

        assertEquals(0L, HbmFastCaches.weightedShareExactJava(0L, Long.MAX_VALUE, 0L, Long.MAX_VALUE));
        assertEquals(0L, HbmFastCaches.weightedShareExactJava(-100L, 50L, 100L, 1000L));
        assertEquals(Long.MAX_VALUE, HbmFastCaches.weightedShareExactJava(Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE));
        assertEquals(500L, HbmFastCaches.weightedShareExactJava(500L, 2_000L, 1_000L, 10_000L),
                "share >= total must cap at Math.min(amount, cap), preventing 200% energy dupe (TR-AUD-043)");

        double[][] nanMat = {{Double.NaN, 0, 0, 0}, {0, 1, 0, 0}, {0, 0, 1, 0}, {0, 0, 0, 1}};
        assertNull(PipesSolverBridge.trySolveGaussianRust(nanMat, new double[]{1, 2, 3, 4}));

        for (int i = 0; i < 1000; i++) {
            long dh = TickRustNative.nativeArenaCreateDummy(1024);
            assertTrue(dh > 0);
            assertEquals(0, TickRustNative.nativeArenaFree(dh));
        }
        assertEquals(0, TickRustNative.nativeActiveHandles());
        assertEquals(0L, TickRustNative.nativeEstimatedOffheapBytes());
    }

    @Test
    void trueDisableProofAll50ModulesRealCacheReleaseAndNativeFallback(@TempDir Path tempDir) throws Exception {
        assertEquals(50, TickRustModuleId.ALL.length, "Expected 50 modules (14 Core + 36 Compat) in v2.1.0");
        assertFalse(TickRustModuleId.CORE_ADAPTIVE_MSPT_GOVERNOR.defaultEnabled());
        assertFalse(RuntimeFlags.isEnabled(TickRustModuleId.CORE_ADAPTIVE_MSPT_GOVERNOR));
        assertFalse(RuntimeFlags.isGovernorEnabled());

        // Real cache release proof on live disable (not just counting dummy callbacks!)
        ResourceKey<Level> moonDim = ResourceKey.create(Registries.DIMENSION, ResourceLocation.fromNamespaceAndPath("ad_astra", "moon"));
        AdAstraGravityCache.put(moonDim, 0.165f);
        assertEquals(0.165f, AdAstraGravityCache.get(moonDim), 1e-6f);
        RuntimeFlags.setModuleEnabled(TickRustModuleId.COMPAT_AD_ASTRA, false);
        assertNull(AdAstraGravityCache.get(moonDim), "Disabling COMPAT_AD_ASTRA must clear AdAstraGravityCache immediately");
        RuntimeFlags.setModuleEnabled(TickRustModuleId.COMPAT_AD_ASTRA, true);

        CoreBlockEntityClusterEngine.recordTiming("test:heavy_machine", 90_000L);
        assertTrue(CoreBlockEntityClusterEngine.topReportLines(5).get(0).contains("test:heavy_machine"));
        RuntimeFlags.setModuleEnabled(TickRustModuleId.CORE_CHUNK_CLUSTER_BE, false);
        assertTrue(CoreBlockEntityClusterEngine.topReportLines(5).get(0).contains("No timing samples"),
                "Disabling CORE_CHUNK_CLUSTER_BE must clear timing buckets immediately");
        RuntimeFlags.setModuleEnabled(TickRustModuleId.CORE_CHUNK_CLUSTER_BE, true);

        double[] flat = new double[64 * 4];
        for (int i = 0; i < 64; i++) {
            flat[i * 4] = i + 1.0;
            flat[i * 4 + 1] = 2.0;
            flat[i * 4 + 2] = -i - 1.0;
            flat[i * 4 + 3] = 1.0;
        }
        double nativeVal = CorePotentialEngine.evaluate(64, flat, 0.0, 0.0, 0.0, 1.0);
        assertTrue(PinnedDirectBuffer.totalPinnedBytes() > 0L);
        RuntimeFlags.setModuleEnabled(TickRustModuleId.CORE_POTENTIAL_SIMD, false);
        assertEquals(0L, PinnedDirectBuffer.totalPinnedBytes(),
                "Disabling CORE_POTENTIAL_SIMD must release its pinned DirectByteBuffer");
        RuntimeFlags.setModuleEnabled(TickRustModuleId.CORE_POTENTIAL_SIMD, true);

        AtomicInteger callbackCount = new AtomicInteger();
        for (TickRustModuleId id : TickRustModuleId.ALL) {
            RuntimeFlags.registerDisableCallback(id, callbackCount::incrementAndGet);
        }
        for (TickRustModuleId id : TickRustModuleId.ALL) {
            assertEquals(id.defaultEnabled(), RuntimeFlags.isEnabled(id), "Default mismatch for " + id);
            RuntimeFlags.setModuleEnabled(id, true);
            assertTrue(RuntimeFlags.isEnabled(id), "Live enable failed for " + id);
            RuntimeFlags.setModuleEnabled(id, false);
            assertFalse(RuntimeFlags.isEnabled(id), "Live disable failed for " + id);
            RuntimeFlags.setModuleEnabled(id, id.defaultEnabled());
            assertEquals(id.defaultEnabled(), RuntimeFlags.isEnabled(id), "Restore default failed for " + id);
        }
        assertTrue(callbackCount.get() >= TickRustModuleId.ALL.length);

        RuntimeFlags.setNativeEnabled(false);
        assertEquals(NativeStatus.FALLBACK_DISABLED_BY_CONFIG, NativeBridgeLoader.status());
        assertFalse(NativeBridgeLoader.isNativeActive());
        assertTrue(NativeBridgeLoader.isLibraryLoaded());
        double fallbackVal = CorePotentialEngine.evaluate(64, flat, 0.0, 0.0, 0.0, 1.0);
        assertEquals(nativeVal, fallbackVal, 1e-11, "Pure-Java fallback must match Rust AVX2 potential");
        assertNull(PipesSolverBridge.trySolveGaussianRust(new double[][]{{1,0,0,0},{0,1,0,0},{0,0,1,0},{0,0,0,1}}, new double[]{1,1,1,1}));
        RuntimeFlags.setNativeEnabled(true);
        assertTrue(NativeBridgeLoader.isNativeActive());

        Path toml = tempDir.resolve("tickrust-startup.toml");
        TickRustStartupConfig cfg = TickRustStartupConfig.forPath(toml);
        String ratsHarvest = "me.thanhtnt2.tickrust.mixin.compat.mobs.RatsRebornHarvestMixin";
        assertTrue(TickRustMixinPlugin.evaluateRuleForTest(
                ratsHarvest, cfg, Set.of("rats"),
                Set.of("com.github.alexthe666.rats.server.entity.ai.goal.harvest.BaseRatHarvestGoal")),
                "RatsRebornHarvestMixin must apply when BaseRatHarvestGoal exists (both Rats 8.3.0 & 9.0.0)");
        assertFalse(TickRustMixinPlugin.evaluateRuleForTest(
                ratsHarvest, cfg, Set.of("rats"), Set.of()),
                "RatsRebornHarvestMixin must skip cleanly when BaseRatHarvestGoal is absent");

        cfg.setMasterEnabled(false);
        Set<String> sampleMods = Set.of("hbm", "ntmspace", "create", "sable", "mekanism", "rats",
                "hydrakernel", "sarosslopes", "cable_facades", "adchimneys", "fastleafdecay",
                "treeharvester", "doespotatotick");
        for (String mixin : TickRustMixinPlugin.registeredMixins()) {
            assertFalse(TickRustMixinPlugin.evaluateRuleForTest(mixin, cfg, sampleMods, Set.of()),
                    "master_enabled=false must block mixin " + mixin);
        }
    }
}
