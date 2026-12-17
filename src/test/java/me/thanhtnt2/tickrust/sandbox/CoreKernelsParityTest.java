package me.thanhtnt2.tickrust.sandbox;

import me.thanhtnt2.tickrust.api.NativeStatus;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.CoreAStarEngine;
import me.thanhtnt2.tickrust.core.CoreBlockEntityClusterEngine;
import me.thanhtnt2.tickrust.core.CoreEntitySpatialEngine;
import me.thanhtnt2.tickrust.core.CoreExplosionDdaEngine;
import me.thanhtnt2.tickrust.core.CorePotentialEngine;
import me.thanhtnt2.tickrust.core.CoreTrackerDiffEngine;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class CoreKernelsParityTest {
    @BeforeAll
    static void init() {
        RuntimeFlags.resetToDefaults();
        assertEquals(NativeStatus.ACTIVE, NativeBridgeLoader.init());
    }

    @AfterEach
    void tearDown() {
        CoreBlockEntityClusterEngine.shutdownTelemetry();
        TickRustNative.shutdownAllSafe();
        RuntimeFlags.resetToDefaults();
    }

    @Test
    void astarFindsValidRouteAndMatchesGoalAcrossSeeds() {
        Random rng = new Random(0xC0DE_1234L);
        for (int trial = 0; trial < 25; trial++) {
            int sx = 12, sy = 3, sz = 12;
            int total = sx * sy * sz;
            byte[] grid = new byte[total];
            Arrays.fill(grid, (byte) 0);
            int strideY = sx * sz;
            for (int x = 0; x < sx; x++) {
                for (int z = 0; z < sz; z++) {
                    boolean pillar = rng.nextDouble() < 0.22 && !(x == 1 && z == 1) && !(x == 10 && z == 10);
                    grid[x + sx * z + strideY] = pillar ? (byte) 0 : (byte) 2;
                }
            }
            float[] malus = new float[26];
            Arrays.fill(malus, 0.0f);
            malus[0] = -1.0f;

            int inBytes = 156 + total;
            int outBytes = 8 + 512 * 12;
            try (DirectBufferPool.Lease inL = DirectBufferPool.acquire(inBytes);
                 DirectBufferPool.Lease outL = DirectBufferPool.acquire(outBytes)) {
                ByteBuffer in = inL.buffer();
                ByteBuffer out = outL.buffer();
                in.putInt(0, sx);
                in.putInt(4, sy);
                in.putInt(8, sz);
                in.putInt(12, 1);
                in.putInt(16, 1);
                in.putInt(20, 1);
                in.putInt(24, 1);
                in.putInt(28, 2048);
                in.putFloat(32, 32.0f);
                in.putInt(36, 0);
                for (int i = 0; i < 26; i++) {
                    in.putFloat(40 + i * 4, malus[i]);
                }
                in.putInt(144, 10);
                in.putInt(148, 1);
                in.putInt(152, 10);
                for (int i = 0; i < total; i++) {
                    in.put(156 + i, grid[i]);
                }

                int rustLen = TickRustNative.nativeCoreSolveAStar(in, inBytes, out, outBytes);
                assertTrue(rustLen >= 1, "Rust A* must return >=1 node");
                int rustReached = out.getInt(4);

                int[] javaCoords = new int[512 * 3];
                int javaLen = CoreAStarEngine.solveFlatGridJava(sx, sy, sz, 1, 1, 1, 10, 1, 10, malus, grid, 2048, 32.0f, javaCoords);
                boolean javaReached = javaLen > 0
                        && javaCoords[(javaLen - 1) * 3] == 10
                        && javaCoords[(javaLen - 1) * 3 + 1] == 1
                        && javaCoords[(javaLen - 1) * 3 + 2] == 10;

                if (javaReached) {
                    assertEquals(1, rustReached, "Rust must reach every goal reachable by 4-dir Java A* (trial " + trial + ")");
                }
                for (int i = 0; i < rustLen; i++) {
                    int nx = out.getInt(8 + i * 12);
                    int ny = out.getInt(8 + i * 12 + 4);
                    int nz = out.getInt(8 + i * 12 + 8);
                    assertTrue(nx >= 0 && nx < sx && ny >= 0 && ny < sy && nz >= 0 && nz < sz);
                    assertEquals(2, grid[nx + sx * nz + strideY * ny], "Path stepped on blocked cell!");
                }
            }
        }
    }

    @Test
    void spatialPushMatchesJavaReferenceExactly() {
        Random rng = new Random(0x5A1A_71AL);
        int n = 128;
        double[] minX = new double[n], minY = new double[n], minZ = new double[n];
        double[] maxX = new double[n], maxY = new double[n], maxZ = new double[n];
        int[] flags = new int[n];
        for (int i = 0; i < n; i++) {
            double cx = -4.0 + rng.nextDouble() * 8.0;
            double cy = rng.nextDouble() * 2.0;
            double cz = -4.0 + rng.nextDouble() * 8.0;
            minX[i] = cx - 0.35;
            maxX[i] = cx + 0.35;
            minY[i] = cy;
            maxY[i] = cy + 1.8;
            minZ[i] = cz - 0.35;
            maxZ[i] = cz + 0.35;
            flags[i] = (i % 9 == 0) ? 0 : (CoreEntitySpatialEngine.FLAG_PUSHABLE | CoreEntitySpatialEngine.FLAG_LIVING);
        }

        double[] javaDx = new double[n], javaDz = new double[n];
        int[] javaCram = new int[n];
        CoreEntitySpatialEngine.solvePushJava(n, minX, minY, minZ, maxX, maxY, maxZ, flags, javaDx, javaDz, javaCram);

        int inBytes = n * CoreEntitySpatialEngine.ENTITY_RECORD_BYTES;
        int outBytes = n * CoreEntitySpatialEngine.PUSH_RESULT_BYTES;
        try (DirectBufferPool.Lease inL = DirectBufferPool.acquire(inBytes);
             DirectBufferPool.Lease outL = DirectBufferPool.acquire(outBytes)) {
            ByteBuffer in = inL.buffer();
            ByteBuffer out = outL.buffer();
            for (int i = 0; i < n; i++) {
                int off = i * CoreEntitySpatialEngine.ENTITY_RECORD_BYTES;
                in.putDouble(off, minX[i]);
                in.putDouble(off + 8, minY[i]);
                in.putDouble(off + 16, minZ[i]);
                in.putDouble(off + 24, maxX[i]);
                in.putDouble(off + 32, maxY[i]);
                in.putDouble(off + 40, maxZ[i]);
                in.putInt(off + 48, flags[i]);
                in.putInt(off + 52, 0);
            }
            assertEquals(n, TickRustNative.nativeCoreEntitySpatialPush(n, in, out));
            for (int i = 0; i < n; i++) {
                int off = i * CoreEntitySpatialEngine.PUSH_RESULT_BYTES;
                assertEquals(javaDx[i], out.getDouble(off), 1e-12, "dx mismatch at " + i);
                assertEquals(javaDz[i], out.getDouble(off + 8), 1e-12, "dz mismatch at " + i);
                assertEquals(javaCram[i], out.getInt(off + 16), "cram mismatch at " + i);
            }
        }
    }

    @Test
    void trackerDiffMatchesJavaBitForBit() {
        Random rng = new Random(0x7EAC_999L);
        int ec = 120, pc = 6;
        double[] ex = new double[ec], ez = new double[ec], er = new double[ec];
        double[] px = new double[pc], pz = new double[pc], pv = new double[pc];
        for (int e = 0; e < ec; e++) {
            ex[e] = -200 + rng.nextDouble() * 400;
            ez[e] = -200 + rng.nextDouble() * 400;
            er[e] = 64.0 * 64.0;
        }
        for (int p = 0; p < pc; p++) {
            px[p] = -150 + rng.nextDouble() * 300;
            pz[p] = -150 + rng.nextDouble() * 300;
            pv[p] = 128.0 * 128.0;
        }

        int bitBytes = (ec * pc + 7) >>> 3;
        byte[] rustBits = new byte[bitBytes];
        byte[] javaBits = new byte[bitBytes];
        int[] rustOut = new int[ec * pc * 3];
        int[] javaOut = new int[ec * pc * 3];

        for (int tick = 0; tick < 5; tick++) {
            for (int e = 0; e < ec; e++) {
                ex[e] += (rng.nextDouble() - 0.5) * 15.0;
            }
            int rn = CoreTrackerDiffEngine.computeVisibilityDeltas(ec, pc, ex, ez, er, px, pz, pv, rustBits, rustOut);
            int jn = CoreTrackerDiffEngine.computeVisibilityDeltasJava(ec, pc, ex, ez, er, px, pz, pv, javaBits, javaOut);
            assertEquals(jn, rn, "delta count mismatch on tick " + tick);
            assertArrayEquals(javaBits, rustBits);
            for (int i = 0; i < rn * 3; i++) {
                assertEquals(javaOut[i], rustOut[i]);
            }
        }
    }

    @Test
    void explosionDdaMatchesJavaBitForBit() {
        Random rng = new Random(0xE105_10AL);
        int sx = 21, sy = 21, sz = 21;
        int total = sx * sy * sz;
        float[] energies = new float[CoreExplosionDdaEngine.RAY_COUNT];
        for (int i = 0; i < energies.length; i++) {
            energies[i] = 4.0f * (0.7f + rng.nextFloat() * 0.6f);
        }
        float[] atten = new float[total];
        for (int i = 0; i < total; i++) {
            double roll = rng.nextDouble();
            if (roll < 0.2) atten[i] = -1.0f;
            else if (roll < 0.3) atten[i] = (1200.0f + 0.3f) * 0.3f;
            else atten[i] = (1.5f + 0.3f) * 0.3f;
        }

        int[] javaPacked = new int[total];
        int javaCount = CoreExplosionDdaEngine.marchRaysJava(10.5, 10.5, 10.5, 0, 0, 0, sx, sy, sz, energies, atten, javaPacked);

        int resOff = 48 + CoreExplosionDdaEngine.RAY_COUNT * 4;
        int inBytes = resOff + total * 4;
        try (DirectBufferPool.Lease inL = DirectBufferPool.acquire(inBytes);
             DirectBufferPool.Lease outL = DirectBufferPool.acquire(total * 4)) {
            ByteBuffer in = inL.buffer();
            ByteBuffer out = outL.buffer();
            in.putDouble(0, 10.5);
            in.putDouble(8, 10.5);
            in.putDouble(16, 10.5);
            in.putInt(24, 0);
            in.putInt(28, 0);
            in.putInt(32, 0);
            in.putInt(36, sx);
            in.putInt(40, sy);
            in.putInt(44, sz);
            for (int i = 0; i < energies.length; i++) {
                in.putFloat(48 + i * 4, energies[i]);
            }
            for (int i = 0; i < total; i++) {
                in.putFloat(resOff + i * 4, atten[i]);
            }
            int rustCount = TickRustNative.nativeCoreExplosionDda(in, inBytes, out, total * 4);
            assertEquals(javaCount, rustCount, "Destroyed block count must match bit-for-bit");
            for (int i = 0; i < rustCount; i++) {
                assertEquals(javaPacked[i], out.getInt(i * 4));
            }
        }
    }

    @Test
    void potentialSimdAndTelemetryWorkAndCleanUp() {
        Random rng = new Random(0x907E_123L);
        int count = 64;
        double[] flat = new double[count * 4];
        for (int i = 0; i < count; i++) {
            flat[i * 4] = -50 + rng.nextDouble() * 100;
            flat[i * 4 + 1] = rng.nextDouble() * 64;
            flat[i * 4 + 2] = -50 + rng.nextDouble() * 100;
            flat[i * 4 + 3] = 0.5 + rng.nextDouble() * 5.0;
        }
        double rustVal = CorePotentialEngine.evaluate(count, flat, 3.0, 12.0, -7.0, 1.4);
        double javaVal = CorePotentialEngine.evaluateJava(count, flat, 3.0, 12.0, -7.0, 1.4);
        assertEquals(javaVal, rustVal, 1e-11);

        for (int i = 0; i < 150; i++) {
            CoreBlockEntityClusterEngine.recordTiming("hbm:rbmk", 120_000L);
            CoreBlockEntityClusterEngine.recordTiming("vanilla:furnace", 3_000L);
        }
        var top = CoreBlockEntityClusterEngine.topReportLines(5);
        assertFalse(top.isEmpty());
        assertTrue(top.get(0).contains("hbm:rbmk"), "Highest EWMA bucket must rank #1: " + top.get(0));

        RuntimeFlags.setModuleEnabled(TickRustModuleId.CORE_CHUNK_CLUSTER_BE, false);
        assertEquals(0, TickRustNative.nativeActiveHandles(), "Disabling telemetry module must free its native handle immediately!");
    }
}
