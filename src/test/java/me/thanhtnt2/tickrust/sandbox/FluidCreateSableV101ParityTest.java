package me.thanhtnt2.tickrust.sandbox;

import com.simibubi.create.foundation.collision.CollisionList;
import com.simibubi.create.foundation.collision.ContinuousOBBCollider;
import com.simibubi.create.foundation.collision.Matrix3d;
import com.simibubi.create.foundation.collision.OrientedBB;
import de.devin.pipesnphysics.engine.solve.NetworkSolver;
import me.thanhtnt2.tickrust.api.NativeStatus;
import me.thanhtnt2.tickrust.compat.create.CreateObbBridge;
import me.thanhtnt2.tickrust.compat.create.CreateOxidizedCache;
import me.thanhtnt2.tickrust.compat.flowingfluids.FFFluidCaches;
import me.thanhtnt2.tickrust.compat.flowingfluids.FFRustWorldBridge;
import me.thanhtnt2.tickrust.compat.pipes.PipesSolverBridge;
import me.thanhtnt2.tickrust.compat.sable.SableIdleCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

final class FluidCreateSableV101ParityTest {
    private static final int VOXEL_AIR = FFRustWorldBridge.VOXEL_AIR;
    private static final int VOXEL_SOLID = FFRustWorldBridge.VOXEL_FULL_SOLID;
    private static final int VOXEL_LIQUID = FFRustWorldBridge.VOXEL_SIMPLE_LIQUID;
    private static final int VOXEL_FALLBACK = FFRustWorldBridge.VOXEL_FALLBACK;
    private static final int VOXEL_FOREIGN = FFRustWorldBridge.VOXEL_FOREIGN_FLUID;

    @BeforeAll
    static void initNative() {
        RuntimeFlags.resetToDefaults();
        assertEquals(NativeStatus.ACTIVE, NativeBridgeLoader.init());
        assertTrue(NativeBridgeLoader.isNativeActive());
    }

    @AfterEach
    void cleanup() {
        FFRustWorldBridge.clearAll();
        FFFluidCaches.clearAll();
        SableIdleCaches.clearAll();
        CreateOxidizedCache.clearAll();
        TickRustNative.shutdownAllSafe();
        RuntimeFlags.resetToDefaults();
        assertEquals(0, TickRustNative.nativeActiveHandles());
    }

    private static int voxIdx(int lx, int ly, int lz) {
        return ((ly & 15) << 8) | ((lz & 15) << 4) | (lx & 15);
    }

    private static byte[] filledSection(int voxel) {
        byte[] arr = new byte[4096];
        Arrays.fill(arr, (byte) voxel);
        return arr;
    }

    private static int uploadSection(long handle, int cx, int sy, int cz, int fluidId, int epoch, byte[] data) {
        try (DirectBufferPool.Lease lease = DirectBufferPool.acquire(4096);
             DirectBufferPool.Lease evictLease = DirectBufferPool.acquire(16)) {
            ByteBuffer buf = lease.buffer();
            buf.clear();
            buf.put(data, 0, 4096);
            buf.flip();
            return TickRustNative.nativeCompatFFUploadSection(handle, cx, sy, cz, fluidId, epoch, buf, evictLease.buffer());
        }
    }

    private static int patchSingle(long handle, int bx, int by, int bz, int fluidId, int voxel) {
        try (DirectBufferPool.Lease patchL = DirectBufferPool.acquire(32)) {
            ByteBuffer pb = patchL.buffer();
            pb.putInt(0, bx);
            pb.putInt(4, by);
            pb.putInt(8, bz);
            pb.putInt(12, fluidId);
            pb.putInt(16, voxel);
            return TickRustNative.nativeCompatFFPatchBatch(handle, pb, 1);
        }
    }

    private static int solveSlopeStatus(long handle, int ox, int oy, int oz, int fluidId, int amt, int maxDist, int mustDrop, int perm) {
        long packed = TickRustNative.nativeCompatFFSolveSlopePacked(handle, ox, oy, oz, fluidId, amt, maxDist, mustDrop, perm);
        assertFalse(TickRustNative.isPackedNeedSection(packed), "Unexpected STATUS_NEED_SECTION");
        return TickRustNative.decodePackedStatus(packed);
    }

    @Test
    void flowingFluidsRustJniSlopeConnectedPlacePatchEvictAndLifecycle() {
        long handle = TickRustNative.nativeCompatFFCreateWorld();
        assertTrue(handle > 0L);
        assertEquals(1, TickRustNative.nativeActiveHandles());
        assertEquals(0, TickRustNative.nativeCompatFFBeginTick(handle, 1));

        byte[] sec = filledSection(VOXEL_SOLID);
        for (int z = 4; z <= 12; z++) {
            for (int x = 4; x <= 12; x++) {
                sec[voxIdx(x, 4, z)] = (byte) (VOXEL_LIQUID | 4);
            }
        }
        sec[voxIdx(8, 4, 8)] = (byte) (VOXEL_LIQUID | 5);
        sec[voxIdx(10, 3, 8)] = (byte) VOXEL_AIR;
        sec[voxIdx(8, 4, 9)] = (byte) VOXEL_SOLID;
        assertEquals(0, uploadSection(handle, 0, 0, 0, 1, 1, sec));

        try (DirectBufferPool.Lease outLease = DirectBufferPool.acquire(64 * 16)) {
            ByteBuffer out = outLease.buffer();

            int dirEast = solveSlopeStatus(handle, 8, 4, 8, 1, 5, 4, 0, 0);
            assertEquals(1, dirEast, "Expected EAST drop at dist 2");

            assertEquals(1, patchSingle(handle, 8, 3, 7, 1, VOXEL_AIR));
            assertEquals(0, solveSlopeStatus(handle, 8, 4, 8, 1, 5, 4, 0, 0),
                    "Closer immediate NORTH drop must beat dist-2 EAST drop");

            assertEquals(1, patchSingle(handle, 9, 3, 8, 1, VOXEL_AIR));
            assertEquals(0, solveSlopeStatus(handle, 8, 4, 8, 1, 5, 4, 0, 0));
            assertEquals(1, solveSlopeStatus(handle, 8, 4, 8, 1, 5, 4, 0, 16));
            assertEquals(1, solveSlopeStatus(handle, 8, 4, 8, 1, 5, 4, 0, 22));
            assertEquals(0, solveSlopeStatus(handle, 8, 4, 8, 1, 5, 4, 0, 8));
            int northWins = 0;
            int eastWins = 0;
            for (int perm = 0; perm < 24; perm++) {
                int d = solveSlopeStatus(handle, 8, 4, 8, 1, 5, 4, 0, perm);
                assertTrue(d == 0 || d == 1, "Tie between N and E must resolve to 0 or 1, got " + d);
                if (d == 0) northWins++;
                else eastWins++;
            }
            assertEquals(12, northWins);
            assertEquals(12, eastWins);

            assertEquals(1, patchSingle(handle, 8, 4, 7, 1, VOXEL_LIQUID | 2));
            for (int perm = 0; perm < 24; perm++) {
                assertEquals(0, solveSlopeStatus(handle, 8, 4, 8, 1, 5, 4, 0, perm),
                        "Lower neighbor amount must sort first regardless of permIndex=" + perm);
            }

            assertEquals(1, patchSingle(handle, 7, 4, 8, 1, VOXEL_FALLBACK));
            assertEquals(TickRustNative.STATUS_FALLBACK_JAVA, solveSlopeStatus(handle, 8, 4, 8, 1, 5, 4, 0, 0));

            assertEquals(1, patchSingle(handle, 7, 4, 8, 1, VOXEL_FOREIGN));
            assertEquals(TickRustNative.STATUS_FALLBACK_JAVA, solveSlopeStatus(handle, 8, 4, 8, 1, 5, 4, 0, 0));

            assertEquals(1, patchSingle(handle, 7, 4, 8, 1, VOXEL_LIQUID | 4));
            assertEquals(0, solveSlopeStatus(handle, 8, 4, 8, 1, 5, 4, 0, 0));

            long need = TickRustNative.nativeCompatFFSolveSlopePacked(handle, 15, 4, 8, 1, 5, 4, 0, 0);
            assertTrue(TickRustNative.isPackedNeedSection(need));
            assertEquals(1, TickRustNative.decodePackedSectionX(need));
            assertEquals(0, TickRustNative.decodePackedSectionY(need));
            assertEquals(0, TickRustNative.decodePackedSectionZ(need));

            assertEquals(0, uploadSection(handle, 1, 0, 0, 1, 1, filledSection(VOXEL_SOLID)));
            int afterUpload = solveSlopeStatus(handle, 15, 4, 8, 1, 5, 4, 0, 0);
            assertTrue(afterUpload >= -1 && afterUpload <= 3);

            assertTrue(TickRustNative.nativeCompatFFEvictSection(handle, 1, 0, 0) >= 0);
            long afterEvict = TickRustNative.nativeCompatFFSolveSlopePacked(handle, 15, 4, 8, 1, 5, 4, 0, 0);
            assertTrue(TickRustNative.isPackedNeedSection(afterEvict));
            assertEquals(1, TickRustNative.decodePackedSectionX(afterEvict));
            assertEquals(0, TickRustNative.decodePackedSectionY(afterEvict));
            assertEquals(0, TickRustNative.decodePackedSectionZ(afterEvict));

            assertEquals(0, TickRustNative.nativeCompatFFBeginTick(handle, 10));
            byte[] ocean = filledSection(VOXEL_LIQUID | 8);
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    for (int ly = 0; ly < 4; ly++) {
                        ocean[voxIdx(lx, ly, lz)] = (byte) VOXEL_SOLID;
                    }
                    ocean[voxIdx(lx, 15, lz)] = (byte) VOXEL_AIR;
                }
            }
            assertEquals(0, uploadSection(handle, 0, 0, 0, 1, 10, ocean));
            int oceanReject = TickRustNative.nativeCompatFFSolveConnectedPlace(
                    handle, 8, 10, 8, 1, 4, 40, 2, 12345L, out, 64
            );
            assertEquals(0, oceanReject, "Saturated ocean layers must fast-reject with 0 records");

            byte[] corridor = filledSection(VOXEL_SOLID);
            corridor[voxIdx(5, 5, 5)] = (byte) (VOXEL_LIQUID | 8);
            corridor[voxIdx(6, 5, 5)] = (byte) (VOXEL_LIQUID | 8);
            corridor[voxIdx(7, 5, 5)] = (byte) (VOXEL_LIQUID | 5);
            corridor[voxIdx(8, 5, 5)] = (byte) (VOXEL_LIQUID | 6);
            corridor[voxIdx(9, 5, 5)] = (byte) VOXEL_AIR;
            assertEquals(0, uploadSection(handle, 0, 0, 0, 1, 10, corridor));

            int placedCount = TickRustNative.nativeCompatFFSolveConnectedPlace(
                    handle, 5, 5, 5, 1, 9, 40, 0, 42L, out, 64
            );
            assertEquals(3, placedCount);
            int sumPlaced = 0;
            for (int i = 0; i < placedCount; i++) {
                int off = i << 4;
                sumPlaced += (out.get(off + 14) & 0xFF);
                assertEquals(5, out.get(off + 13) & 0xFF, "Corridor entry dir must be MC EAST (5)");
            }
            assertEquals(9, sumPlaced);
            assertEquals(7, out.getInt(0));
            assertEquals(8, out.get(12) & 0xFF);
            assertEquals(3, out.get(14) & 0xFF);
            assertEquals(8, out.getInt(16));
            assertEquals(8, out.get(28) & 0xFF);
            assertEquals(2, out.get(30) & 0xFF);
            assertEquals(9, out.getInt(32));
            assertEquals(4, out.get(44) & 0xFF);
            assertEquals(4, out.get(46) & 0xFF);

            int partialCount = TickRustNative.nativeCompatFFSolveConnectedPlace(
                    handle, 5, 5, 5, 1, 20, 40, 0, 42L, out, 64
            );
            assertEquals(3, partialCount);
            int partialSum = 0;
            for (int i = 0; i < partialCount; i++) {
                partialSum += (out.get((i << 4) + 14) & 0xFF);
            }
            assertEquals(13, partialSum, "Exact partial fill sum across capacity 3+2+8");

            int recordDirsCount = TickRustNative.nativeCompatFFSolveConnectedPlace(
                    handle, 5, 5, 5, 1, 9, 40, 8, 42L, out, 64
            );
            assertEquals(5, recordDirsCount);
            int dirsSum = 0;
            for (int i = 0; i < recordDirsCount; i++) {
                int off = i << 4;
                assertEquals(5 + i, out.getInt(off));
                assertEquals(5, out.getInt(off + 4));
                assertEquals(5, out.getInt(off + 8));
                dirsSum += (out.get(off + 14) & 0xFF);
            }
            assertEquals(9, dirsSum);
            assertEquals(0, out.get(14) & 0xFF);
            assertEquals(0, out.get(30) & 0xFF);

            assertEquals(1, patchSingle(handle, 7, 5, 5, 1, VOXEL_FALLBACK));
            assertEquals(TickRustNative.STATUS_FALLBACK_JAVA,
                    TickRustNative.nativeCompatFFSolveConnectedPlace(handle, 5, 5, 5, 1, 9, 40, 0, 42L, out, 64));

            byte[] negSec = filledSection(VOXEL_SOLID);
            negSec[voxIdx(15, 14, 0)] = (byte) (VOXEL_LIQUID | 4);
            negSec[voxIdx(15, 15, 0)] = (byte) VOXEL_AIR;
            assertEquals(0, uploadSection(handle, -2, -1, -1, 1, 10, negSec));
            assertEquals(0, uploadSection(handle, -1, -1, -1, 1, 10, filledSection(VOXEL_SOLID)));
            assertEquals(0, uploadSection(handle, -2, -1, -2, 1, 10, filledSection(VOXEL_SOLID)));
            int negCount = TickRustNative.nativeCompatFFSolveConnectedPlace(
                    handle, -17, -2, -16, 1, 3, 20, 1 | 4 | 8, 7L, out, 64
            );
            assertEquals(2, negCount);
            assertEquals(-17, out.getInt(0));
            assertEquals(-2, out.getInt(4));
            assertEquals(-16, out.getInt(8));
            assertEquals(0, out.get(14) & 0xFF);
            assertEquals(-17, out.getInt(16));
            assertEquals(-1, out.getInt(20));
            assertEquals(-16, out.getInt(24));
            assertEquals(3, out.get(28) & 0xFF);
            assertEquals(1, out.get(29) & 0xFF);
            assertEquals(3, out.get(30) & 0xFF);
        }

        assertEquals(0, TickRustNative.nativeArenaFree(handle));
        assertTrue(TickRustNative.nativeArenaFree(handle) < 0);
        assertEquals(0, TickRustNative.nativeActiveHandles());
        assertEquals(0L, TickRustNative.nativeEstimatedOffheapBytes());
    }

    private static void assertPipesResultParity(
            String label,
            NetworkSolver.Result expected,
            NetworkSolver.Result actual,
            double tol
    ) {
        assertNotNull(actual, label + ": Rust solver returned null");
        assertEquals(expected.heads().length, actual.heads().length, label + ": heads len");
        assertEquals(expected.flows().length, actual.flows().length, label + ": flows len");
        assertEquals(expected.netInflow().length, actual.netInflow().length, label + ": netInflow len");
        for (int i = 0; i < expected.heads().length; i++) {
            assertEquals(expected.heads()[i], actual.heads()[i], tol, label + ": head mismatch at node=" + i);
            assertEquals(expected.netInflow()[i], actual.netInflow()[i], tol, label + ": netInflow mismatch at node=" + i);
            assertEquals(expected.saturation()[i], actual.saturation()[i], label + ": saturation mismatch at node=" + i);
        }
        for (int j = 0; j < expected.flows().length; j++) {
            assertEquals(expected.flows()[j], actual.flows()[j], tol, label + ": flow mismatch at branch=" + j);
            assertEquals(expected.active()[j], actual.active()[j], label + ": active mismatch at branch=" + j);
            assertEquals(expected.crestBlocked()[j], actual.crestBlocked()[j], label + ": crestBlocked mismatch at branch=" + j);
            assertEquals(expected.backflowBlocked()[j], actual.backflowBlocked()[j], label + ": backflowBlocked mismatch at branch=" + j);
        }
    }

    @Test
    void pipesNPhysics340FullActiveSetParityAgainstRealSolver() {
        List<NetworkSolver.NodeSpec> gradNodes = List.of(
                new NetworkSolver.NodeSpec(2.0, 20.0, 0.0, 30.0, 20.0),
                new NetworkSolver.NodeSpec(0.0, 10.0, 0.0, 30.0, 10.0),
                new NetworkSolver.NodeSpec(1.5, 5.0, 0.0, 30.0, 5.0),
                new NetworkSolver.NodeSpec(3.0, 2.0, 0.0, 30.0, 2.0),
                new NetworkSolver.NodeSpec(1.0, 12.0, 0.0, 30.0, 12.0)
        );
        List<NetworkSolver.BranchSpec> gradBranches = List.of(
                NetworkSolver.BranchSpec.passive(0, 1, 1.8),
                new NetworkSolver.BranchSpec(1, 2, 1.2, 4.0, 0, Double.NaN, Double.NaN, 0.5, true, 0.0),
                NetworkSolver.BranchSpec.passive(1, 3, 0.9),
                NetworkSolver.BranchSpec.passive(4, 3, 1.4),
                new NetworkSolver.BranchSpec(2, 4, 0.7, -1.5, 0, Double.NaN, Double.NaN, 0.5, true, 0.0)
        );
        assertPipesResultParity(
                "pressure_gradient",
                NetworkSolver.solve(gradNodes, gradBranches, 0.05, 9.81),
                PipesSolverBridge.trySolveNetworkRust(gradNodes, gradBranches, 0.05, 9.81),
                1e-9
        );

        List<NetworkSolver.NodeSpec> valveNodes = List.of(
                new NetworkSolver.NodeSpec(1.0, 10.0, 0.0, 10.0, 10.0),
                new NetworkSolver.NodeSpec(1.0, 2.0, 2.0, 20.0, 2.0),
                new NetworkSolver.NodeSpec(1.0, 14.0, 0.0, 20.0, 14.0),
                new NetworkSolver.NodeSpec(1.0, 6.0, 0.0, 20.0, 6.0)
        );
        List<NetworkSolver.BranchSpec> valveBranches = List.of(
                new NetworkSolver.BranchSpec(0, 1, 1.5, 0.0, -1, Double.NaN, Double.NaN, 0.5, true, 0.0),
                new NetworkSolver.BranchSpec(2, 3, 1.0, 0.0, -1, Double.NaN, Double.NaN, 0.5, true, 0.0),
                new NetworkSolver.BranchSpec(1, 3, 1.0, 0.0, 0, Double.NaN, Double.NaN, 0.5, true, 0.0),
                new NetworkSolver.BranchSpec(0, 2, 1.2, 0.0, 0, Double.NaN, Double.NaN, 0.5, true, 0.0)
        );
        NetworkSolver.Result valveRef = NetworkSolver.solve(valveNodes, valveBranches, 1.0, 10.0);
        NetworkSolver.Result valveRust = PipesSolverBridge.trySolveNetworkRust(valveNodes, valveBranches, 1.0, 10.0);
        assertPipesResultParity("check_valve_and_saturation", valveRef, valveRust, 1e-9);
        assertEquals(0.0, valveRust.flows()[0], 1e-12);
        assertTrue(valveRust.backflowBlocked()[1]);
        assertEquals(1, valveRust.saturation()[0]);
        assertEquals(-1, valveRust.saturation()[1]);

        List<NetworkSolver.NodeSpec> crestNodes = List.of(
                new NetworkSolver.NodeSpec(1.0, 10.0, 0.0, 20.0, 10.0),
                new NetworkSolver.NodeSpec(1.0, 2.0, 0.0, 20.0, 2.0),
                new NetworkSolver.NodeSpec(1.0, 10.0, 0.0, 20.0, 10.0),
                new NetworkSolver.NodeSpec(1.0, 1.0, 0.0, 20.0, 1.0)
        );
        List<NetworkSolver.BranchSpec> crestBranches = List.of(
                new NetworkSolver.BranchSpec(0, 1, 1.0, 0.0, 0, 19.0, 18.0, 0.5, true, 0.0),
                new NetworkSolver.BranchSpec(2, 3, 1.0, 0.0, 0, 25.0, 24.0, 0.5, false, 0.5),
                new NetworkSolver.BranchSpec(0, 2, 0.8, 3.0, 1, 15.0, 14.0, 0.5, false, 2.0),
                new NetworkSolver.BranchSpec(1, 3, 0.5, 0.0, 0, Double.NaN, Double.NaN, 0.5, true, 0.0)
        );
        NetworkSolver.Result crestRef = NetworkSolver.solve(crestNodes, crestBranches, 1.0, 10.0);
        NetworkSolver.Result crestRust = PipesSolverBridge.trySolveNetworkRust(crestNodes, crestBranches, 1.0, 10.0);
        assertPipesResultParity("crest_taper_and_dry_block", crestRef, crestRust, 1e-9);
        assertTrue(crestRust.crestBlocked()[1]);
        assertFalse(crestRust.active()[1]);
        assertTrue(crestRust.flows()[0] > 0.0);

        List<NetworkSolver.NodeSpec> pruneNodes = List.of(
                new NetworkSolver.NodeSpec(2.0, 12.0, 0.0, 20.0, 12.0),
                new NetworkSolver.NodeSpec(0.0, 6.0, 0.0, 20.0, 6.0),
                new NetworkSolver.NodeSpec(2.0, 2.0, 0.0, 20.0, 2.0),
                new NetworkSolver.NodeSpec(0.0, 8.0, 0.0, 20.0, 8.0),
                new NetworkSolver.NodeSpec(0.0, 3.0, 0.0, 20.0, 3.0),
                new NetworkSolver.NodeSpec(0.0, 5.0, 0.0, 20.0, 5.0)
        );
        List<NetworkSolver.BranchSpec> pruneBranches = List.of(
                NetworkSolver.BranchSpec.passive(0, 1, 1.0),
                NetworkSolver.BranchSpec.passive(1, 2, 1.0),
                NetworkSolver.BranchSpec.passive(3, 4, 2.0),
                new NetworkSolver.BranchSpec(4, 5, 1.5, 5.0, 0, Double.NaN, Double.NaN, 0.5, true, 0.0),
                new NetworkSolver.BranchSpec(0, 0, 1.0, 0.0, 0, Double.NaN, Double.NaN, 0.5, true, 0.0),
                NetworkSolver.BranchSpec.passive(0, 2, 0.0)
        );
        NetworkSolver.Result pruneRef = NetworkSolver.solve(pruneNodes, pruneBranches, 0.5, 9.81);
        NetworkSolver.Result pruneRust = PipesSolverBridge.trySolveNetworkRust(pruneNodes, pruneBranches, 0.5, 9.81);
        assertPipesResultParity("cap_free_pruning_and_singular", pruneRef, pruneRust, 1e-9);
        assertTrue(pruneRust.active()[0]);
        assertTrue(pruneRust.active()[1]);
        assertFalse(pruneRust.active()[2]);
        assertFalse(pruneRust.active()[3]);
        assertEquals(0.0, pruneRust.flows()[2], 1e-12);
        assertEquals(0.0, pruneRust.flows()[3], 1e-12);

        int bigN = 160;
        List<NetworkSolver.NodeSpec> bigNodes = new ArrayList<>(bigN);
        List<NetworkSolver.BranchSpec> bigBranches = new ArrayList<>(bigN);
        for (int i = 0; i < bigN - 4; i++) {
            double cap = (i % 5 == 0) ? 2.5 : ((i % 3 == 0) ? 0.0 : 1.0);
            double h = 5.0 + (i % 13) * 1.2;
            bigNodes.add(new NetworkSolver.NodeSpec(cap, h, 0.0, 40.0, h));
        }
        for (int i = bigN - 4; i < bigN; i++) {
            bigNodes.add(new NetworkSolver.NodeSpec(0.0, 7.0, 0.0, 40.0, 7.0));
        }
        for (int i = 0; i < bigN - 5; i++) {
            int sign = (i % 11 == 0) ? 1 : ((i % 17 == 0) ? -1 : 0);
            double emf = (i % 9 == 0) ? 2.0 : 0.0;
            double crestH = (i % 23 == 0) ? 18.0 : Double.NaN;
            double crestF = (i % 23 == 0) ? 16.0 : Double.NaN;
            bigBranches.add(new NetworkSolver.BranchSpec(i, i + 1, 1.0 + (i % 4) * 0.25, emf, sign, crestH, crestF, 0.5, true, 0.0));
            if (i + 8 < bigN - 4 && i % 6 == 0) {
                bigBranches.add(NetworkSolver.BranchSpec.passive(i, i + 8, 0.6));
            }
        }
        bigBranches.add(NetworkSolver.BranchSpec.passive(bigN - 4, bigN - 3, 1.0));
        bigBranches.add(NetworkSolver.BranchSpec.passive(bigN - 3, bigN - 2, 1.0));
        bigBranches.add(NetworkSolver.BranchSpec.passive(bigN - 2, bigN - 1, 1.0));
        NetworkSolver.Result bigRef = NetworkSolver.solve(bigNodes, bigBranches, 0.1, 10.0);
        NetworkSolver.Result bigRust = PipesSolverBridge.trySolveNetworkRust(bigNodes, bigBranches, 0.1, 10.0);
        assertPipesResultParity("large_pcg_n160", bigRef, bigRust, 1e-4);
        assertFalse(bigRust.active()[bigBranches.size() - 1]);

        Random rng = new Random(0x3400_917EL);
        for (int trial = 0; trial < 25; trial++) {
            int n = 4 + rng.nextInt(16);
            int m = n + rng.nextInt(n);
            List<NetworkSolver.NodeSpec> rNodes = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                double cap = rng.nextInt(5) == 0 ? 0.0 : (0.5 + rng.nextDouble() * 3.0);
                double floor = 0.0;
                double ceil = 20.0;
                double h = rng.nextInt(7) == 0 ? floor : (rng.nextInt(7) == 0 ? ceil : (1.0 + rng.nextDouble() * 18.0));
                rNodes.add(new NetworkSolver.NodeSpec(cap, h, floor, ceil, h));
            }
            List<NetworkSolver.BranchSpec> rBranches = new ArrayList<>(m);
            for (int j = 0; j < m; j++) {
                int a = rng.nextInt(n);
                int b = rng.nextInt(n);
                double cond = 0.2 + rng.nextDouble() * 2.5;
                double emf = rng.nextInt(4) == 0 ? (rng.nextDouble() - 0.5) * 8.0 : 0.0;
                int sign = rng.nextInt(4) == 0 ? (rng.nextBoolean() ? 1 : -1) : 0;
                boolean hasCrest = rng.nextInt(3) == 0;
                double crestH = hasCrest ? (8.0 + rng.nextDouble() * 16.0) : Double.NaN;
                double crestF = hasCrest ? (crestH - 1.5) : Double.NaN;
                boolean wet = rng.nextBoolean();
                rBranches.add(new NetworkSolver.BranchSpec(a, b, cond, emf, sign, crestH, crestF, 0.5, wet, 1.0));
            }
            assertPipesResultParity(
                    "fuzz_" + trial,
                    NetworkSolver.solve(rNodes, rBranches, 0.25, 9.81),
                    PipesSolverBridge.trySolveNetworkRust(rNodes, rBranches, 0.25, 9.81),
                    1e-7
            );
        }
    }

    private static CollisionList buildCollisionList(double[][] boxes) {
        CollisionList list = new CollisionList();
        int n = boxes.length;
        list.centerX = new double[n];
        list.centerY = new double[n];
        list.centerZ = new double[n];
        list.extentsX = new double[n];
        list.extentsY = new double[n];
        list.extentsZ = new double[n];
        list.size = n;
        for (int i = 0; i < n; i++) {
            list.centerX[i] = boxes[i][0];
            list.centerY[i] = boxes[i][1];
            list.centerZ[i] = boxes[i][2];
            list.extentsX[i] = boxes[i][3];
            list.extentsY[i] = boxes[i][4];
            list.extentsZ[i] = boxes[i][5];
        }
        return list;
    }

    private static void assertVec3Parity(String label, Vec3 expected, Vec3 actual, double tol) {
        assertEquals(expected.x, actual.x, tol, label + ".x");
        assertEquals(expected.y, actual.y, tol, label + ".y");
        assertEquals(expected.z, actual.z, tol, label + ".z");
    }

    private static void assertObbParity(
            String label,
            double[][] boxes,
            OrientedBB obb,
            Vec3 motion,
            float maxUpStep,
            boolean checkSurface
    ) {
        CollisionList inJava = buildCollisionList(boxes);
        CollisionList outJava = new CollisionList();
        ContinuousOBBCollider.CollisionResponse ref = ContinuousOBBCollider.collideMany(
                inJava, outJava, obb.copy(), motion, maxUpStep, checkSurface
        );

        CollisionList inRust = buildCollisionList(boxes);
        CollisionList outRust = new CollisionList();
        outRust.size = 5;
        ContinuousOBBCollider.CollisionResponse rust = CreateObbBridge.tryCollideManyRust(
                inRust, outRust, obb.copy(), motion, maxUpStep, checkSurface
        );
        assertNotNull(rust, label + ": expected Rust path (count=" + boxes.length + ")");
        assertEquals(0, outRust.size, label + ": outList.size must be reset to 0");
        assertEquals(ref.surfaceCollision, rust.surfaceCollision, label + ": surfaceCollision");
        assertEquals(ref.temporalResponse, rust.temporalResponse, 1e-12, label + ": temporalResponse");
        assertVec3Parity(label + ": collisionResponse", ref.collisionResponse, rust.collisionResponse, 1e-12);
        assertVec3Parity(label + ": normal", ref.normal, rust.normal, 1e-12);
        assertVec3Parity(label + ": location", ref.location, rust.location, 1e-12);
    }

    @Test
    void create6010ContinuousObbColliderParityAgainstRealCreate() {
        double[][] smallBoxes = new double[8][6];
        for (int i = 0; i < 8; i++) {
            smallBoxes[i] = new double[]{i * 3.0, 0.0, 0.0, 0.5, 0.5, 0.5};
        }
        assertNull(CreateObbBridge.tryCollideManyRust(
                buildCollisionList(smallBoxes),
                new CollisionList(),
                new OrientedBB(new Vec3(0, 1, 0), new Vec3(0.3, 0.9, 0.3), new Matrix3d().asIdentity()),
                new Vec3(0, -0.5, 0),
                0.6f,
                true
        ), "count < 16 must fall back to Java");

        double[][] farBoxes = new double[20][6];
        for (int i = 0; i < 20; i++) {
            farBoxes[i] = new double[]{50.0 + i * 2.0, 0.0, 0.0, 0.5, 0.5, 0.5};
        }
        assertObbParity(
                "broadphase_miss",
                farBoxes,
                new OrientedBB(new Vec3(0.0, 1.0, 0.0), new Vec3(0.3, 0.9, 0.3), new Matrix3d().asIdentity()),
                new Vec3(0.1, -0.2, 0.0),
                0.6f,
                true
        );

        double[][] hitBoxes = new double[20][6];
        hitBoxes[0] = new double[]{0.0, 0.0, 0.0, 0.5, 0.5, 0.5};
        for (int i = 1; i < 20; i++) {
            hitBoxes[i] = new double[]{20.0 + i * 2.0, 0.0, 0.0, 0.5, 0.5, 0.5};
        }
        assertObbParity(
                "head_on_continuous_hit",
                hitBoxes,
                new OrientedBB(new Vec3(0.0, 2.0, 0.0), new Vec3(0.3, 0.9, 0.3), new Matrix3d().asIdentity()),
                new Vec3(0.0, -1.2, 0.0),
                0.6f,
                true
        );
        assertObbParity(
                "head_on_continuous_no_surface",
                hitBoxes,
                new OrientedBB(new Vec3(0.0, 2.0, 0.0), new Vec3(0.3, 0.9, 0.3), new Matrix3d().asIdentity()),
                new Vec3(0.0, -1.2, 0.0),
                0.6f,
                false
        );

        assertObbParity(
                "discrete_step_up",
                hitBoxes,
                new OrientedBB(new Vec3(0.0, 1.2, 0.0), new Vec3(0.3, 0.9, 0.3), new Matrix3d().asIdentity()),
                Vec3.ZERO,
                0.6f,
                true
        );

        double[][] tallWallBoxes = new double[20][6];
        tallWallBoxes[0] = new double[]{0.7, 1.0, 0.0, 0.5, 2.0, 0.5};
        for (int i = 1; i < 20; i++) {
            tallWallBoxes[i] = new double[]{-30.0 - i * 2.0, 0.0, 0.0, 0.5, 0.5, 0.5};
        }
        assertObbParity(
                "tall_wall_no_step_up",
                tallWallBoxes,
                new OrientedBB(new Vec3(0.0, 1.0, 0.0), new Vec3(0.3, 0.9, 0.3), new Matrix3d().asIdentity()),
                Vec3.ZERO,
                0.6f,
                true
        );

        double[][] surfacePair = new double[20][6];
        surfacePair[0] = new double[]{0.0, 0.0, 0.0, 0.5, 0.5, 0.5};
        surfacePair[1] = new double[]{0.65, 1.0, 0.0, 0.5, 1.5, 0.5};
        for (int i = 2; i < 20; i++) {
            surfacePair[i] = new double[]{30.0 + i * 2.0, 0.0, 0.0, 0.5, 0.5, 0.5};
        }
        assertObbParity(
                "two_pass_check_surface_bias",
                surfacePair,
                new OrientedBB(new Vec3(0.0, 1.2, 0.0), new Vec3(0.3, 0.9, 0.3), new Matrix3d().asIdentity()),
                new Vec3(0.1, -0.05, 0.0),
                0.6f,
                true
        );

        Matrix3d rot = new Matrix3d().asYRotation(45.0f).multiply(new Matrix3d().asXRotation(18.0f));
        assertObbParity(
                "rotated_obb_collision",
                surfacePair,
                new OrientedBB(new Vec3(0.1, 1.15, -0.05), new Vec3(0.35, 0.85, 0.35), rot),
                new Vec3(0.2, -0.6, 0.15),
                0.6f,
                true
        );

        Random rng = new Random(0xC601_00BBL);
        for (int trial = 0; trial < 50; trial++) {
            int count = 16 + rng.nextInt(33);
            double[][] boxes = new double[count][6];
            for (int i = 0; i < count; i++) {
                boxes[i][0] = (rng.nextInt(5) - 2) * 0.85;
                boxes[i][1] = (rng.nextInt(4) - 1) * 0.85;
                boxes[i][2] = (rng.nextInt(5) - 2) * 0.85;
                boxes[i][3] = 0.25 + rng.nextDouble() * 0.5;
                boxes[i][4] = 0.25 + rng.nextDouble() * 0.5;
                boxes[i][5] = 0.25 + rng.nextDouble() * 0.5;
            }
            Matrix3d r = new Matrix3d().asYRotation(rng.nextFloat() * 360.0f)
                    .multiply(new Matrix3d().asXRotation((rng.nextFloat() - 0.5f) * 60.0f))
                    .multiply(new Matrix3d().asZRotation((rng.nextFloat() - 0.5f) * 60.0f));
            OrientedBB obb = new OrientedBB(
                    new Vec3((rng.nextDouble() - 0.5) * 2.0, rng.nextDouble() * 2.0, (rng.nextDouble() - 0.5) * 2.0),
                    new Vec3(0.25 + rng.nextDouble() * 0.4, 0.3 + rng.nextDouble() * 0.7, 0.25 + rng.nextDouble() * 0.4),
                    r
            );
            Vec3 motion = new Vec3(
                    (rng.nextDouble() - 0.5) * 1.5,
                    (rng.nextDouble() - 0.5) * 1.5,
                    (rng.nextDouble() - 0.5) * 1.5
            );
            float step = (trial % 3 == 0) ? 0.0f : 0.6f;
            boolean surface = (trial & 1) == 0;
            assertObbParity("fuzz_obb_" + trial, boxes, obb, motion, step, surface);
        }
    }

    @Test
    void chaosTrueDisableCachesAndBadBuffersLeaveZeroHandles() {
        long h = TickRustNative.nativeCompatFFCreateWorld();
        assertTrue(h > 0L);
        assertEquals(0, uploadSection(h, 0, 0, 0, 1, 1, filledSection(VOXEL_AIR)));
        assertTrue(TickRustNative.nativeActiveHandles() >= 1);
        assertEquals(0, TickRustNative.nativeArenaFree(h));
        assertEquals(0, TickRustNative.nativeActiveHandles());

        SableIdleCaches.onBoxAdded(100L, 1);
        SableIdleCaches.onRopeAdded(100L, 42L);
        assertEquals(2, SableIdleCaches.activeDynamicHandles(100L));
        SableIdleCaches.clearAll();
        assertEquals(0, SableIdleCaches.activeDynamicHandles(100L));

        CreateOxidizedCache.clearAll();
        assertNull(CreateOxidizedCache.tryHasProperties(null));
        FFRustWorldBridge.clearAll();
        FFFluidCaches.clearAll();

        RuntimeFlags.setModuleEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS, false);
        RuntimeFlags.setModuleEnabled(TickRustModuleId.COMPAT_CREATE, false);
        RuntimeFlags.setModuleEnabled(TickRustModuleId.COMPAT_SABLE, false);
        RuntimeFlags.setModuleEnabled(TickRustModuleId.COMPAT_PIPESNPHYSICS_RUST, false);
        assertFalse(RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS));
        assertFalse(RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_CREATE));
        assertFalse(RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_SABLE));
        assertFalse(RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_PIPESNPHYSICS_RUST));

        RuntimeFlags.setNativeEnabled(false);
        assertFalse(NativeBridgeLoader.isNativeActive());
        List<NetworkSolver.NodeSpec> nodes = List.of(
                new NetworkSolver.NodeSpec(1.0, 10.0),
                new NetworkSolver.NodeSpec(1.0, 2.0),
                new NetworkSolver.NodeSpec(1.0, 5.0),
                new NetworkSolver.NodeSpec(1.0, 1.0)
        );
        List<NetworkSolver.BranchSpec> branches = List.of(
                NetworkSolver.BranchSpec.passive(0, 1, 1.0),
                NetworkSolver.BranchSpec.passive(1, 2, 1.0),
                NetworkSolver.BranchSpec.passive(2, 3, 1.0)
        );
        assertNull(PipesSolverBridge.trySolveNetworkRust(nodes, branches, 0.5, 10.0));
        double[][] boxes = new double[16][6];
        for (int i = 0; i < 16; i++) {
            boxes[i] = new double[]{i * 2.0, 0.0, 0.0, 0.5, 0.5, 0.5};
        }
        assertNull(CreateObbBridge.tryCollideManyRust(
                buildCollisionList(boxes),
                new CollisionList(),
                new OrientedBB(new Vec3(0, 1, 0), new Vec3(0.3, 0.9, 0.3), new Matrix3d().asIdentity()),
                Vec3.ZERO,
                0.6f,
                true
        ));
        assertEquals(FFRustWorldBridge.STATUS_FALLBACK_JAVA,
                FFRustWorldBridge.solveSlope(null, null, null, 4, 4, false, 0));

        RuntimeFlags.setNativeEnabled(true);
        assertTrue(NativeBridgeLoader.isNativeActive());

        ByteBuffer heap = ByteBuffer.allocate(64);
        assertTrue(TickRustNative.nativeCompatPipesSolveNetwork(heap, 64, heap, 64) < 0);
        assertTrue(TickRustNative.nativeCompatCreateCollideMany(heap, 160, heap, 88) < 0);
        assertTrue(TickRustNative.nativeCompatFFUploadSection(-1L, 0, 0, 0, 1, 1, heap, heap) < 0);
        assertTrue(TickRustNative.decodePackedStatus(
                TickRustNative.nativeCompatFFSolveSlopePacked(-1L, 0, 0, 0, 1, 4, 4, 0, 0)) < 0);
        assertTrue(TickRustNative.nativeCompatFFSolveConnectedPlace(-1L, 0, 0, 0, 1, 4, 40, 0, 1L, heap, 4) < 0);
        assertEquals(0, TickRustNative.nativeActiveHandles());
        assertEquals(0L, TickRustNative.nativeEstimatedOffheapBytes());
    }
}
