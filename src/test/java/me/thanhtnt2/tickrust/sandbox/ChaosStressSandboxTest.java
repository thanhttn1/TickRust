package me.thanhtnt2.tickrust.sandbox;

import io.netty.buffer.Unpooled;
import me.thanhtnt2.tickrust.api.NativeStatus;
import me.thanhtnt2.tickrust.compat.hbm.HbmFastCaches;
import me.thanhtnt2.tickrust.compat.industrial.MekHeatSolverBridge;
import me.thanhtnt2.tickrust.compat.nr.NrDdaBridge;
import me.thanhtnt2.tickrust.compat.ntmspace.FloodFill3DEngine;
import me.thanhtnt2.tickrust.compat.pipes.PipesSolverBridge;
import me.thanhtnt2.tickrust.compat.sable.ObbVoxelBridge;
import me.thanhtnt2.tickrust.compat.smog.SmogStencilBridge;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.config.TickRustStartupConfig;
import me.thanhtnt2.tickrust.core.CoreBlockEntityClusterEngine;
import me.thanhtnt2.tickrust.core.CoreExplosionDdaEngine;
import me.thanhtnt2.tickrust.core.CorePotentialEngine;
import me.thanhtnt2.tickrust.mixinplugin.TickRustMixinPlugin;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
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
    @BeforeAll
    static void init() {
        RuntimeFlags.resetToDefaults();
        assertEquals(NativeStatus.ACTIVE, NativeBridgeLoader.init());
    }

    @AfterEach
    void cleanup() {
        CoreBlockEntityClusterEngine.shutdownTelemetry();
        TickRustNative.shutdownAllSafe();
        HbmFastCaches.clearAll();
        RuntimeFlags.resetToDefaults();
    }

    @Test
    void idleWorldZeroCostProfile() {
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

        int n = 256;
        double[] temps = new double[n];
        double[] ones = new double[n];
        Arrays.fill(temps, 300.0);
        Arrays.fill(ones, 1.0);
        int[] eu = new int[n - 1];
        int[] ev = new int[n - 1];
        for (int i = 0; i < n - 1; i++) {
            eu[i] = i;
            ev[i] = i + 1;
        }
        var mekIdle = MekHeatSolverBridge.stepNetwork(temps, ones, ones, ones, temps, eu, ev);
        assertEquals(0, mekIdle.activeNodes());

        assertEquals(0, TickRustNative.nativeArenaFree(radWorld));
        double elapsedMs = (System.nanoTime() - t0) / 1_000_000.0;
        System.out.printf("[TickRust Sandbox] Idle World Profile (128 rad chunks x50t + 500 FNV hashes + 256 ambient heat): %.2f ms%n", elapsedMs);
        assertTrue(elapsedMs < 500.0, "Idle world profile took unexpectedly long: " + elapsedMs + " ms");
        assertEquals(0, TickRustNative.nativeActiveHandles());
    }

    @Test
    void megabaseExtremeStressProfileAndMemoryCap() {
        Random rng = new Random(0x3E6A_BA5EL);
        long startAll = System.nanoTime();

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

        long tNuke0 = System.nanoTime();
        int sx = 32, sy = 32, sz = 32;
        int totalCells = sx * sy * sz;
        int radius = 15;
        int rayCount = 50_000;
        int classCount = 2;
        int tableLen = radius + 1;
        double[] blockAtten = HbmFastCaches.buildAttenuationTableExact(1.5f, radius);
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

        long tRbmk0 = System.nanoTime();
        int rW = 15, rH = 15, rN = rW * rH;
        int rbmkInBytes = 16 + rN * 8;
        int rbmkOutBytes = rN * 8;
        try (DirectBufferPool.Lease inL = DirectBufferPool.acquire(rbmkInBytes);
             DirectBufferPool.Lease outL = DirectBufferPool.acquire(rbmkOutBytes)) {
            ByteBuffer in = inL.buffer();
            ByteBuffer out = outL.buffer();
            in.putInt(0, rW);
            in.putInt(4, rH);
            in.putDouble(8, 0.5);
            double initHeatSum = 0.0;
            for (int i = 0; i < rN; i++) {
                double h = (i == 112) ? 1400.0 : 20.0;
                initHeatSum += h;
                in.putDouble(16 + i * 8, h);
            }
            for (int step = 0; step < 100; step++) {
                int active = TickRustNative.nativeHbmRbmkHeat2D(in, rbmkInBytes, out, rbmkOutBytes);
                assertTrue(active > 0);
                for (int i = 0; i < rN; i++) {
                    in.putDouble(16 + i * 8, out.getDouble(i * 8));
                }
            }
            double finalHeatSum = 0.0;
            for (int i = 0; i < rN; i++) {
                finalHeatSum += out.getDouble(i * 8);
            }
            assertEquals(initHeatSum, finalHeatSum, 1e-6, "RBMK 100-tick thermal conservation violated");
        }
        double rbmkMs = (System.nanoTime() - tRbmk0) / 1_000_000.0;

        long tFlood0 = System.nanoTime();
        int fs = 24;
        byte[] fGrid = new byte[fs * fs * fs];
        int fStrideY = fs * fs;
        for (int y = 0; y < fs; y++) {
            for (int z = 0; z < fs; z++) {
                for (int x = 0; x < fs; x++) {
                    if (x == 0 || x == fs - 1 || y == 0 || y == fs - 1 || z == 0 || z == fs - 1) {
                        fGrid[x + fs * z + fStrideY * y] = 1;
                    }
                }
            }
        }
        var flood = FloodFill3DEngine.run(fs, fs, fs, 12, 12, 12, 12_000, 0, 0, fGrid);
        assertFalse(flood.leaked());
        assertEquals(22 * 22 * 22, flood.count());
        double floodMs = (System.nanoTime() - tFlood0) / 1_000_000.0;

        long tTier12 = System.nanoTime();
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

        int sn = 256;
        int[] sxs = new int[sn], szs = new int[sn];
        float[] sVals = new float[sn], sAbs = new float[sn];
        for (int i = 0; i < sn; i++) {
            sxs[i] = i & 15;
            szs[i] = i >>> 4;
            sVals[i] = (i % 7 == 0) ? 80.0f : 5.0f;
            sAbs[i] = 0.2f;
        }
        for (int t = 0; t < 20; t++) {
            sVals = SmogStencilBridge.step2D(sxs, szs, sVals, sAbs, 0.15f, 0.04f, 0.02f, 0.01f);
        }
        double tier12Ms = (System.nanoTime() - tTier12) / 1_000_000.0;

        long tCore0 = System.nanoTime();
        int ec = 500, pc = 8;
        try (DirectBufferPool.Lease eIn = DirectBufferPool.acquire(ec * 56);
             DirectBufferPool.Lease eOut = DirectBufferPool.acquire(ec * 28);
             DirectBufferPool.Lease tEnt = DirectBufferPool.acquire(ec * 32);
             DirectBufferPool.Lease tPlr = DirectBufferPool.acquire(pc * 24);
             DirectBufferPool.Lease tBit = DirectBufferPool.acquire(ec * pc);
             DirectBufferPool.Lease tDel = DirectBufferPool.acquire(ec * pc * 12)) {
            ByteBuffer eb = eIn.buffer();
            ByteBuffer te = tEnt.buffer();
            for (int i = 0; i < ec; i++) {
                double x = (rng.nextDouble() - 0.5) * 20.0;
                double y = 64.0;
                double z = (rng.nextDouble() - 0.5) * 20.0;
                int off = i * 56;
                eb.putDouble(off, x);
                eb.putDouble(off + 8, y);
                eb.putDouble(off + 16, z);
                eb.putDouble(off + 24, 0.3);
                eb.putDouble(off + 32, 1.8);
                eb.putInt(off + 40, i);
                eb.putInt(off + 44, 1);
                eb.putInt(off + 48, 0);
                eb.putInt(off + 52, 0);

                te.putDouble(i * 32, x);
                te.putDouble(i * 32 + 8, z);
                te.putDouble(i * 32 + 16, 64.0 * 64.0);
                te.putInt(i * 32 + 24, i);
                te.putInt(i * 32 + 28, 0);
            }
            ByteBuffer tp = tPlr.buffer();
            for (int p = 0; p < pc; p++) {
                tp.putDouble(p * 24, (p - 4) * 10.0);
                tp.putDouble(p * 24 + 8, (p - 4) * 10.0);
                tp.putInt(p * 24 + 16, p);
                tp.putInt(p * 24 + 20, 0);
            }
            for (int i = 0; i < ec * pc; i++) {
                tBit.buffer().put(i, (byte) 0);
            }
            assertTrue(TickRustNative.nativeCoreEntitySpatialPush(ec, eb, eOut.buffer()) >= 0);
            assertTrue(TickRustNative.nativeCoreTrackerDiff(ec, pc, te, tp, tBit.buffer(), tDel.buffer(), ec * pc * 12) >= 0);
        }
        double coreMs = (System.nanoTime() - tCore0) / 1_000_000.0;
        double totalMs = (System.nanoTime() - startAll) / 1_000_000.0;

        System.out.printf(
                "[TickRust Megabase Stress] Total=%.2fms | HBM Rad(256c x20t)=%.2fms | MK5(50k rays)=%.2fms | RBMK(15x15 x100t)=%.2fms | Flood3D(10.6k vox)=%.2fms | Pipes128+Smog256=%.2fms | Core(500e)=%.2fms%n",
                totalMs, radMs, nukeMs, rbmkMs, floodMs, tier12Ms, coreMs
        );

        assertTrue(DirectBufferPool.pooledBytesEstimate() <= 16L * 1024L * 1024L,
                "DirectBufferPool exceeded 16 MiB cap: " + DirectBufferPool.pooledBytesEstimate());
        TickRustNative.shutdownAllSafe();
        assertEquals(0, TickRustNative.nativeActiveHandles());
        assertEquals(0L, TickRustNative.nativeEstimatedOffheapBytes());
    }

    @Test
    void pathologicalEdgeCasesNeverCrashJvm() {
        ByteBuffer heapBuf = ByteBuffer.allocate(64);
        assertTrue(TickRustNative.nativeCoreSolveAStar(null, 64, null, 64) < 0);
        assertTrue(TickRustNative.nativeCoreSolveAStar(heapBuf, 64, heapBuf, 64) < 0);
        assertTrue(TickRustNative.nativeCoreExplosionDda(heapBuf, 64, heapBuf, 64) < 0);
        assertTrue(TickRustNative.nativeCompatPipesGaussianSolve(4, heapBuf, heapBuf, heapBuf) < 0);
        assertTrue(TickRustNative.nativeCompatNrBatchDda(heapBuf, 64, heapBuf, 64) < 0);
        assertTrue(TickRustNative.nativeCompatSmogStep2D(heapBuf, 64, heapBuf, 64) < 0);
        assertTrue(TickRustNative.nativeCompatSweptAabbVoxels(1, heapBuf, heapBuf, heapBuf) < 0);
        assertTrue(TickRustNative.nativeCompatMekHeatStep(heapBuf, 64, heapBuf, 64) < 0);

        long h = TickRustNative.nativeHbmRadCreateWorld();
        TickRustNative.nativeHbmRadLoadChunk(h, -1_875_000, 1_875_000);
        TickRustNative.nativeHbmRadSet(h, -30_000_000, 64, 30_000_000, Double.NaN, 200_000.0, 1e-5);
        TickRustNative.nativeHbmRadSet(h, -30_000_000, 64, 30_000_000, Double.POSITIVE_INFINITY, 200_000.0, 1e-5);
        TickRustNative.nativeHbmRadSet(h, -30_000_000, 64, 30_000_000, -999.0, 200_000.0, 1e-5);
        double radVal = TickRustNative.nativeHbmRadGet(h, -30_000_000, 64, 30_000_000);
        assertTrue(Double.isFinite(radVal) && radVal >= 0.0, "Rad value must remain finite & non-negative: " + radVal);
        assertEquals(0, TickRustNative.nativeArenaFree(h));
        assertTrue(TickRustNative.nativeArenaFree(h) < 0, "Double free must return error code");

        assertEquals(0L, TickRustNative.nativeHbmWeightedShareU128(0L, Long.MAX_VALUE, 0L, Long.MAX_VALUE));
        assertEquals(0L, TickRustNative.nativeHbmWeightedShareU128(-100L, 50L, 100L, 1000L));
        assertEquals(Long.MAX_VALUE, TickRustNative.nativeHbmWeightedShareU128(Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE));

        double[][] nanMat = {{Double.NaN, 0, 0, 0}, {0, 1, 0, 0}, {0, 0, 1, 0}, {0, 0, 0, 1}};
        assertNull(PipesSolverBridge.trySolveGaussianRust(nanMat, new double[]{1, 2, 3, 4}));
        double[] nanSwept = ObbVoxelBridge.solveSweptAabb(0, 0, 0, 1, 1, 1, Double.NaN, 0, 0, new double[6], 1);
        assertEquals(3, nanSwept.length);

        for (int i = 0; i < 1000; i++) {
            long dh = TickRustNative.nativeArenaCreateDummy(1024);
            assertTrue(dh > 0);
            assertEquals(0, TickRustNative.nativeArenaFree(dh));
        }
        assertEquals(0, TickRustNative.nativeActiveHandles());
        assertEquals(0L, TickRustNative.nativeEstimatedOffheapBytes());
    }

    @Test
    void trueDisableProofAll45ModulesAndNativeFallback(@TempDir Path tempDir) throws Exception {
        assertEquals(45, TickRustModuleId.ALL.length);
        assertFalse(TickRustModuleId.CORE_ADAPTIVE_MSPT_GOVERNOR.defaultEnabled());
        assertFalse(RuntimeFlags.isEnabled(TickRustModuleId.CORE_ADAPTIVE_MSPT_GOVERNOR));
        assertFalse(RuntimeFlags.isGovernorEnabled());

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
        assertTrue(callbackCount.get() >= TickRustModuleId.ALL.length,
                "Every module disable callback must have fired");

        RuntimeFlags.setNativeEnabled(false);
        assertEquals(NativeStatus.FALLBACK_DISABLED_BY_CONFIG, NativeBridgeLoader.status());
        assertFalse(NativeBridgeLoader.isNativeActive());
        assertTrue(NativeBridgeLoader.isLibraryLoaded());

        float[] smogFallback = SmogStencilBridge.step2D(
                new int[]{0, 1}, new int[]{0, 0}, new float[]{50f, 0f}, new float[]{0f, 0f}, 0.2f, 0f, 0f, 0f);
        assertTrue(smogFallback[1] > 0f);
        double[] nrFallback = NrDdaBridge.evaluateBatch(0, 0, 0, 4, 4, 4,
                new double[]{0, 1.0}, new double[]{0, 0.5},
                new double[]{0.5, 1.5, 1.5, 3.5, 1.5, 1.5}, new byte[64]);
        assertEquals(1.0, nrFallback[0], 1e-12);
        var mekFallback = MekHeatSolverBridge.stepNetwork(
                new double[]{500.0, 300.0}, new double[]{1.0, 1.0}, new double[]{2.0, 2.0},
                new double[]{1e12, 1e12}, new double[]{300.0, 300.0}, new int[]{0}, new int[]{1});
        assertTrue(mekFallback.temps()[1] > 300.0);
        RuntimeFlags.setNativeEnabled(true);
        assertTrue(NativeBridgeLoader.isNativeActive());

        Path toml = tempDir.resolve("tickrust-startup.toml");
        TickRustStartupConfig cfg = TickRustStartupConfig.forPath(toml);
        String ratsHarvest = "me.thanhtnt2.tickrust.mixin.compat.mobs.RatsRebornHarvestMixin";
        assertTrue(TickRustMixinPlugin.evaluateRuleForTest(
                ratsHarvest, cfg, Set.of("rats"),
                Set.of("com.github.alexthe666.rats.server.entity.ai.goal.harvest.BaseRatHarvestGoal")),
                "RatsRebornHarvestMixin must apply on create-only (rats@9.0.0)");
        assertFalse(TickRustMixinPlugin.evaluateRuleForTest(
                ratsHarvest, cfg, Set.of("rats"), Set.of()),
                "RatsRebornHarvestMixin must skip cleanly on ind/ntm (rats@8.3.0)");

        cfg.setMasterEnabled(false);
        Set<String> sampleMods = Set.of("hbm", "ntmspace", "create", "sable", "mekanism", "rats",
                "hydrakernel", "sarosslopes", "cable_facades", "adchimneys", "fastleafdecay", "treeharvester");
        for (String mixin : TickRustMixinPlugin.registeredMixins()) {
            assertFalse(TickRustMixinPlugin.evaluateRuleForTest(mixin, cfg, sampleMods, Set.of()),
                    "master_enabled=false must block mixin " + mixin);
        }
    }
}
