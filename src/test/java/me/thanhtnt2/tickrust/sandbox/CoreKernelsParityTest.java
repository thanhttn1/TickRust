package me.thanhtnt2.tickrust.sandbox;

import me.thanhtnt2.tickrust.api.NativeStatus;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.CoreBlockEntityClusterEngine;
import me.thanhtnt2.tickrust.core.CoreEntitySpatialEngine;
import me.thanhtnt2.tickrust.core.CoreExplosionDdaEngine;
import me.thanhtnt2.tickrust.core.CorePotentialEngine;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class CoreKernelsParityTest {
    private static final int MOB_CAN_FLOAT = 1 << 1;
    private static final int MOB_TALL_2 = 1 << 4;

    @BeforeAll
    static void init() {
        RuntimeFlags.resetToDefaults();
        assertEquals(NativeStatus.ACTIVE, NativeBridgeLoader.init());
        assertEquals(2, TickRustNative.nativeAbiVersion());
    }

    @AfterEach
    void tearDown() {
        CoreBlockEntityClusterEngine.shutdownTelemetry();
        CoreBlockEntityClusterEngine.resetModuleStats();
        CorePotentialEngine.releaseBuffers();
        CoreExplosionDdaEngine.releaseBuffers();
        TickRustNative.shutdownAllSafe();
        RuntimeFlags.resetToDefaults();
    }

    private static void setBit(long[] plane64, int lx, int ly, int lz) {
        int word = (ly << 2) | (lz >> 2);
        long bit = 1L << (((lz & 3) << 4) | lx);
        plane64[word] |= bit;
    }

    private static boolean hasBit(long[] plane64, int lx, int ly, int lz) {
        int word = (ly << 2) | (lz >> 2);
        long bit = 1L << (((lz & 3) << 4) | lx);
        return (plane64[word] & bit) != 0L;
    }

    private static void uploadBitSection(long handle, int cx, int sy, int cz, long[] solid, long[] complex, long[] fluid, long[] rtick) {
        try (DirectBufferPool.Lease lease = DirectBufferPool.acquire(2048)) {
            ByteBuffer buf = lease.buffer();
            for (int i = 0; i < 64; i++) {
                buf.putLong(i * 8, solid[i]);
                buf.putLong(512 + i * 8, complex[i]);
                buf.putLong(1024 + i * 8, fluid[i]);
                buf.putLong(1536 + i * 8, rtick[i]);
            }
            long rc = TickRustNative.nativeCoreBitVoxelUploadSection(handle, cx, sy, cz, 0, buf);
            assertFalse(TickRustNative.isPackedNeedSection(rc));
            assertEquals(0, TickRustNative.decodePackedStatus(rc));
        }
    }

    @Test
    void bitAStarFindsValidLegalRoutesAcrossRandomPillarMazes() {
        Random rng = new Random(0xC0DE_1234L);
        long[] zeros = new long[64];
        for (int trial = 0; trial < 20; trial++) {
            long world = TickRustNative.nativeCoreBitVoxelCreateWorld();
            assertTrue(world > 0L);

            long[] solid = new long[64];
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    setBit(solid, x, 3, z); // floor y=3
                    boolean border = x == 0 || x == 15 || z == 0 || z == 15;
                    boolean pillar = !border && rng.nextDouble() < 0.20
                            && !(x == 2 && z == 2) && !(x == 13 && z == 13);
                    if (border || pillar) {
                        setBit(solid, x, 4, z);
                        setBit(solid, x, 5, z);
                    }
                }
            }
            uploadBitSection(world, 0, 0, 0, solid, zeros, zeros, zeros);
            for (int dcx = -1; dcx <= 1; dcx++) {
                for (int dcz = -1; dcz <= 1; dcz++) {
                    for (int sy = -1; sy <= 1; sy++) {
                        if (dcx == 0 && sy == 0 && dcz == 0) {
                            continue;
                        }
                        uploadBitSection(world, dcx, sy, dcz, zeros, zeros, zeros, zeros);
                    }
                }
            }

            // Independent BFS reachability ground truth on the 2D floor (y=4)
            boolean[][] reachable = new boolean[16][16];
            int[] qx = new int[256], qz = new int[256];
            int head = 0, tail = 0;
            reachable[2][2] = true;
            qx[tail] = 2;
            qz[tail++] = 2;
            int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            while (head < tail) {
                int cx = qx[head], cz = qz[head++];
                for (int[] d : dirs) {
                    int nx = cx + d[0], nz = cz + d[1];
                    if (nx >= 0 && nx < 16 && nz >= 0 && nz < 16 && !reachable[nx][nz]
                            && !hasBit(solid, nx, 4, nz) && !hasBit(solid, nx, 5, nz)) {
                        reachable[nx][nz] = true;
                        qx[tail] = nx;
                        qz[tail++] = nz;
                    }
                }
            }
            boolean bfsCanReach = reachable[13][13];

            try (DirectBufferPool.Lease tgtL = DirectBufferPool.acquire(12);
                 DirectBufferPool.Lease outL = DirectBufferPool.acquire(16_384)) {
                ByteBuffer tgt = tgtL.buffer();
                tgt.putInt(0, 13);
                tgt.putInt(4, 4);
                tgt.putInt(8, 13);
                long packed = TickRustNative.nativeCoreBitAStarSolve(
                        world, 2, 4, 2, tgt, 1, 2048, 32, 0, 3, MOB_CAN_FLOAT | MOB_TALL_2, outL.buffer(), 16_384
                );
                assertFalse(TickRustNative.isPackedNeedSection(packed));
                int status = TickRustNative.decodePackedStatus(packed);
                boolean rustReached = status > 0 && (status & 0x4000_0000) != 0;
                assertEquals(bfsCanReach, rustReached, "Reachability mismatch vs independent BFS on trial " + trial);
                if (rustReached) {
                    int count = status & 0xFFFF;
                    assertTrue(count >= 12);
                    ByteBuffer out = outL.buffer();
                    assertEquals(2, out.getInt(0));
                    assertEquals(4, out.getInt(4));
                    assertEquals(2, out.getInt(8));
                    int last = (count - 1) * 16;
                    assertEquals(13, out.getInt(last));
                    assertEquals(4, out.getInt(last + 4));
                    assertEquals(13, out.getInt(last + 8));
                    for (int i = 0; i < count; i++) {
                        int nx = out.getInt(i * 16);
                        int ny = out.getInt(i * 16 + 4);
                        int nz = out.getInt(i * 16 + 8);
                        assertEquals(4, ny);
                        assertTrue(hasBit(solid, nx, 3, nz), "Node lacks solid floor at " + nx + "," + nz);
                        assertFalse(hasBit(solid, nx, 4, nz), "Path walked into solid feet block at " + nx + "," + nz);
                        assertFalse(hasBit(solid, nx, 5, nz), "Path walked into solid head block at " + nx + "," + nz);
                        if (i > 0) {
                            int px = out.getInt((i - 1) * 16);
                            int pz = out.getInt((i - 1) * 16 + 8);
                            int dx = Math.abs(nx - px);
                            int dz = Math.abs(nz - pz);
                            assertTrue(dx <= 1 && dz <= 1 && (dx + dz) >= 1, "Invalid step jump");
                            if (dx == 1 && dz == 1) {
                                // Vanilla diagonal legality: both orthogonal shoulders must be open!
                                assertFalse(hasBit(solid, nx, 4, pz), "Diagonal cut through solid corner");
                                assertFalse(hasBit(solid, px, 4, nz), "Diagonal cut through solid corner");
                            }
                        }
                    }
                }
            }
            assertEquals(0, TickRustNative.nativeArenaFree(world));
        }
    }

    @Test
    void spatialPushMatchesIndependentVanillaEntityPushFormula() {
        Random rng = new Random(0x5A1A_71AL);
        int n = 96;
        double[] minX = new double[n], minY = new double[n], minZ = new double[n];
        double[] maxX = new double[n], maxY = new double[n], maxZ = new double[n];
        int[] flags = new int[n];
        for (int i = 0; i < n; i++) {
            double cx = -3.0 + rng.nextDouble() * 6.0;
            double cy = rng.nextDouble() * 1.5;
            double cz = -3.0 + rng.nextDouble() * 6.0;
            minX[i] = cx - 0.35;
            maxX[i] = cx + 0.35;
            minY[i] = cy;
            maxY[i] = cy + 1.8;
            minZ[i] = cz - 0.35;
            maxZ[i] = cz + 0.35;
            flags[i] = (i % 9 == 0) ? 0
                    : (i % 5 == 0 ? CoreEntitySpatialEngine.FLAG_PUSHABLE
                    : (CoreEntitySpatialEngine.FLAG_PUSHABLE | CoreEntitySpatialEngine.FLAG_LIVING));
        }

        double[] actualDx = new double[n], actualDz = new double[n];
        int[] actualCram = new int[n];
        CoreEntitySpatialEngine.solvePushJava(n, minX, minY, minZ, maxX, maxY, maxZ, flags, actualDx, actualDz, actualCram);

        // Independent Vanilla 1.21.1 Entity.push(Entity) symmetric pairwise simulation
        double[] refDx = new double[n], refDz = new double[n];
        int[] refCram = new int[n];
        for (int i = 0; i < n; i++) {
            if ((flags[i] & CoreEntitySpatialEngine.FLAG_PUSHABLE) == 0) continue;
            double ix = (minX[i] + maxX[i]) * 0.5;
            double iz = (minZ[i] + maxZ[i]) * 0.5;
            for (int j = 0; j < n; j++) {
                if (i == j || (flags[j] & CoreEntitySpatialEngine.FLAG_PUSHABLE) == 0) continue;
                if (minX[i] < maxX[j] && maxX[i] > minX[j]
                        && minY[i] < maxY[j] && maxY[i] > minY[j]
                        && minZ[i] < maxZ[j] && maxZ[i] > minZ[j]) {
                    refCram[i]++;
                    double jx = (minX[j] + maxX[j]) * 0.5;
                    double jz = (minZ[j] + maxZ[j]) * 0.5;
                    double d0 = jx - ix;
                    double d1 = jz - iz;
                    double d2 = Math.max(Math.abs(d0), Math.abs(d1));
                    if (d2 >= 0.01) {
                        d2 = Math.sqrt(d2);
                        d0 /= d2;
                        d1 /= d2;
                        double d3 = Math.min(1.0, 1.0 / d2);
                        d0 *= d3 * 0.05;
                        d1 *= d3 * 0.05;
                        // i's own push(j) applies -d0, -d1 to i; if j is also living, j's push(i) applies another -d0, -d1 to i
                        double mult = (flags[j] & CoreEntitySpatialEngine.FLAG_LIVING) != 0 ? 2.0 : 1.0;
                        refDx[i] -= d0 * mult;
                        refDz[i] -= d1 * mult;
                    }
                }
            }
        }
        int nonZeroCount = 0;
        for (int i = 0; i < n; i++) {
            assertEquals(refCram[i], actualCram[i], "cram mismatch at " + i);
            assertEquals(refDx[i], actualDx[i], 1e-12, "dx mismatch at " + i);
            assertEquals(refDz[i], actualDz[i], 1e-12, "dz mismatch at " + i);
            if (actualCram[i] > 0) nonZeroCount++;
        }
        assertTrue(nonZeroCount > 20, "Test must exercise non-trivial overlaps");
    }

    @Test
    void explosionDdaAvx2MatchesIndependentVanilla1352RayAlgorithm() {
        Random rng = new Random(0xE105_10AL);
        int sx = 21, sy = 21, sz = 21;
        int total = sx * sy * sz;
        float[] energies = new float[CoreExplosionDdaEngine.RAY_COUNT];
        for (int i = 0; i < energies.length; i++) {
            energies[i] = 4.0f * (0.7f + rng.nextFloat() * 0.6f);
        }
        // Include NaN air sentinel, obsidian (1200), dirt (0.5), stone (6.0), unloaded (+Inf), negative-resistance (-0.2)
        float[] atten = new float[total];
        for (int i = 0; i < total; i++) {
            double roll = rng.nextDouble();
            if (roll < 0.25) atten[i] = Float.NaN;
            else if (roll < 0.30) atten[i] = Float.POSITIVE_INFINITY;
            else if (roll < 0.40) atten[i] = (1200.0f + 0.3f) * 0.3f;
            else if (roll < 0.45) atten[i] = (-0.2f + 0.3f) * 0.3f;
            else atten[i] = (1.5f + 0.3f) * 0.3f;
        }

        int[] vanillaPacked = new int[total];
        int vanillaCount = CoreExplosionDdaEngine.marchRaysJava(10.5, 10.5, 10.5, 0, 0, 0, sx, sy, sz, energies, atten, vanillaPacked);
        assertTrue(vanillaCount > 50, "Explosion must destroy >50 blocks");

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
            assertEquals(vanillaCount, rustCount, "AVX2 Rust ExplosionDDA destroyed count must match bit-for-bit");
            for (int i = 0; i < rustCount; i++) {
                int packed = out.getInt(i * 4);
                assertEquals(vanillaPacked[i], packed);
                int lx = packed & 0xFF;
                int ly = (packed >>> 8) & 0xFF;
                int lz = (packed >>> 16) & 0xFF;
                int idx = lx + sx * lz + (sx * sz) * ly;
                assertFalse(Float.isNaN(atten[idx]), "Air (NaN) must never be emitted as blown block");
                assertFalse(Float.isInfinite(atten[idx]), "Unloaded (+Inf) must never be emitted as blown block");
            }
        }
    }

    @Test
    void potentialSoaAvx2MatchesDirectCoulombSumAndPureJavaHdrCleansUp() {
        Random rng = new Random(0x907E_123L);
        int count = 128;
        double[] xs = new double[count], ys = new double[count], zs = new double[count], charges = new double[count];
        for (int i = 0; i < count; i++) {
            xs[i] = -50 + rng.nextDouble() * 100;
            ys[i] = rng.nextDouble() * 64;
            zs[i] = -50 + rng.nextDouble() * 100;
            charges[i] = 0.5 + rng.nextDouble() * 5.0;
        }
        double qx = 3.0, qy = 12.0, qz = -7.0, qc = 1.4;
        double expected = 0.0;
        for (int i = 0; i < count; i++) {
            double dx = xs[i] - qx, dy = ys[i] - qy, dz = zs[i] - qz;
            expected += charges[i] / Math.sqrt(dx * dx + dy * dy + dz * dz);
        }
        expected *= qc;

        Object owner = new Object();
        double rustFirst = CorePotentialEngine.evaluateSoa(owner, 64, xs, ys, zs, charges, qx, qy, qz, qc);
        double rustAppend = CorePotentialEngine.evaluateSoa(owner, count, xs, ys, zs, charges, qx, qy, qz, qc);
        assertEquals(expected, rustAppend, 1e-11, "Persistent incremental SoA append must match exact Coulomb sum");
        assertTrue(rustFirst < rustAppend);

        // Pure-Java HDR + BE clustering check (0 native handles)
        for (int i = 0; i < 150; i++) {
            CoreBlockEntityClusterEngine.recordTiming("hbm:rbmk", 120_000L);
            CoreBlockEntityClusterEngine.recordTiming("vanilla:furnace", 3_000L);
            CoreBlockEntityClusterEngine.recordHdrSample(0, 1_000L + i * 100L);
        }
        var top = CoreBlockEntityClusterEngine.topReportLines(5);
        assertFalse(top.isEmpty());
        assertTrue(top.get(0).contains("hbm:rbmk"), "Highest EWMA bucket must rank #1: " + top.get(0));
        assertEquals(150L, CoreBlockEntityClusterEngine.exportHdrSlots()[0].count());

        List<TickingBlockEntity> tickers = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            BlockPos pos = new BlockPos(((i * 7) % 5) * 16 + 2, 64, ((i * 3) % 4) * 16 + 1);
            tickers.add(new TickingBlockEntity() {
                @Override public void tick() {}
                @Override public boolean isRemoved() { return false; }
                @Override public BlockPos getPos() { return pos; }
                @Override public String getType() { return "test:be"; }
            });
        }
        CoreBlockEntityClusterEngine.clusterIfWorthwhile(tickers);
        // Verify chunk keys are monotonically non-decreasing after clustering
        long prevKey = Long.MIN_VALUE;
        for (TickingBlockEntity tbe : tickers) {
            long key = (((long) (tbe.getPos().getX() >> 4)) << 32) ^ ((tbe.getPos().getZ() >> 4) & 0xFFFF_FFFFL);
            assertTrue(key >= prevKey, "BE tickers must be sorted by chunk key");
            prevKey = key;
        }

        RuntimeFlags.setModuleEnabled(TickRustModuleId.CORE_CHUNK_CLUSTER_BE, false);
        assertEquals(0, TickRustNative.nativeActiveHandles());
        assertTrue(CoreBlockEntityClusterEngine.topReportLines(5).get(0).contains("No timing samples"));
    }
}
