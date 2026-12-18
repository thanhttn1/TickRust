package me.thanhtnt2.tickrust.sandbox;

import me.thanhtnt2.tickrust.api.NativeStatus;
import me.thanhtnt2.tickrust.compat.nr.NrDdaBridge;
import me.thanhtnt2.tickrust.compat.pipes.PipesSolverBridge;
import me.thanhtnt2.tickrust.compat.sable.ObbVoxelBridge;
import me.thanhtnt2.tickrust.compat.smog.SmogStencilBridge;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

final class Tier1CompatParityTest {
    @BeforeAll
    static void initNative() {
        RuntimeFlags.resetToDefaults();
        assertEquals(NativeStatus.ACTIVE, NativeBridgeLoader.init());
        assertTrue(NativeBridgeLoader.isNativeActive(), "Native DLL must be active for Tier 1 parity tests");
    }

    @Test
    void pipesDenseGaussianAndSparseCgMatchJavaReference() {
        Random rng = new Random(0x51A0_2026L);
        int n = 48;
        double[][] a = new double[n][n];
        double[] b = new double[n];
        int nnz = 0;
        for (int i = 0; i < n; i++) {
            double rowSum = 0.0;
            for (int j = Math.max(0, i - 2); j <= Math.min(n - 1, i + 2); j++) {
                if (i == j) continue;
                double v = -(0.5 + ((i + j) % 5) * 0.25);
                a[i][j] = v;
                a[j][i] = v;
            }
            b[i] = (rng.nextDouble() - 0.5) * 100.0;
        }
        for (int i = 0; i < n; i++) {
            double offSum = 0.0;
            for (int j = 0; j < n; j++) {
                if (i != j) offSum += Math.abs(a[i][j]);
            }
            a[i][i] = offSum + 2.0 + (i % 4) * 0.5;
            for (int j = 0; j < n; j++) {
                if (a[i][j] != 0.0) nnz++;
            }
        }

        double[] rustDense = PipesSolverBridge.trySolveGaussianRust(a, b);
        double[] javaDense = PipesSolverBridge.solveGaussianJava(a, b);
        assertNotNull(rustDense);
        assertNotNull(javaDense);
        for (int i = 0; i < n; i++) {
            assertEquals(javaDense[i], rustDense[i], 1e-9, "Dense Gaussian mismatch at idx=" + i);
        }

        int[] rowPtr = new int[n + 1];
        int[] colIdx = new int[nnz];
        double[] vals = new double[nnz];
        int k = 0;
        for (int i = 0; i < n; i++) {
            rowPtr[i] = k;
            for (int j = 0; j < n; j++) {
                if (a[i][j] != 0.0) {
                    colIdx[k] = j;
                    vals[k] = a[i][j];
                    k++;
                }
            }
        }
        rowPtr[n] = k;

        double[] rustCg = PipesSolverBridge.solveSparseCg(n, rowPtr, colIdx, vals, b, 500, 1e-11);
        double[] javaCg = PipesSolverBridge.solveSparseCgJava(n, rowPtr, colIdx, vals, b, 500, 1e-11);
        assertNotNull(rustCg);
        assertNotNull(javaCg);
        for (int i = 0; i < n; i++) {
            assertEquals(javaDense[i], rustCg[i], 1e-7, "Sparse CG vs exact mismatch at idx=" + i);
            assertEquals(javaCg[i], rustCg[i], 1e-8, "Sparse CG Rust vs Java mismatch at idx=" + i);
        }

        double[][] singular = new double[4][4];
        double[] singularSol = PipesSolverBridge.trySolveGaussianRust(singular, new double[]{1, 2, 3, 4});
        assertNotNull(singularSol);
        assertArrayEquals(new double[]{0.0, 0.0, 0.0, 0.0}, singularSol, 1e-12);
        double[] singularJava = PipesSolverBridge.solveGaussianJava(singular, new double[]{1, 2, 3, 4});
        assertArrayEquals(singularJava, singularSol, 1e-12);
    }

    @Test
    void nuclearRadiationBatchDdaMatchesJavaExactly() {
        Random rng = new Random(0x9A01_7777L);
        int sx = 16, sy = 12, sz = 16;
        byte[] grid = new byte[sx * sy * sz];
        for (int i = 0; i < grid.length; i++) {
            int roll = rng.nextInt(10);
            grid[i] = roll == 0 ? (byte) 1 : (roll == 1 ? (byte) 2 : (byte) 0);
        }
        double[] xrayMu = {0.0, 1.8, 0.35};
        double[] neutronMu = {0.0, 0.45, 1.15};

        int rayCount = 200;
        double[] rays = new double[rayCount * 6];
        for (int r = 0; r < rayCount; r++) {
            rays[r * 6] = 0.5 + rng.nextDouble() * (sx - 1);
            rays[r * 6 + 1] = 0.5 + rng.nextDouble() * (sy - 1);
            rays[r * 6 + 2] = 0.5 + rng.nextDouble() * (sz - 1);
            rays[r * 6 + 3] = 0.5 + rng.nextDouble() * (sx - 1);
            rays[r * 6 + 4] = 0.5 + rng.nextDouble() * (sy - 1);
            rays[r * 6 + 5] = 0.5 + rng.nextDouble() * (sz - 1);
        }

        double[] rustOut = NrDdaBridge.evaluateBatch(0, 0, 0, sx, sy, sz, xrayMu, neutronMu, rays, grid);
        double[] javaOut = NrDdaBridge.evaluateBatchJava(0, 0, 0, sx, sy, sz, xrayMu, neutronMu, rays, grid);
        assertEquals(rayCount * 2, rustOut.length);
        for (int i = 0; i < rustOut.length; i++) {
            assertEquals(javaOut[i], rustOut[i], 1e-10, "NR DDA attenuation mismatch at slot=" + i);
            assertTrue(rustOut[i] >= 0.0 && rustOut[i] <= 1.0);
        }
    }

    @Test
    void smog2DStencilMatchesJavaAndConservesMass() {
        int side = 8;
        int n = side * side;
        int[] xs = new int[n];
        int[] zs = new int[n];
        float[] smog = new float[n];
        float[] abs = new float[n];
        Random rng = new Random(0x5B06_0001L);
        double totalBefore = 0.0;
        for (int z = 0; z < side; z++) {
            for (int x = 0; x < side; x++) {
                int idx = z * side + x;
                xs[idx] = x;
                zs[idx] = z;
                smog[idx] = (x >= 2 && x <= 5 && z >= 2 && z <= 5) ? (10.0f + rng.nextFloat() * 90.0f) : 0.0f;
                abs[idx] = 0.0f;
                totalBefore += smog[idx];
            }
        }
        float[] rustConserv = SmogStencilBridge.step2D(xs, zs, smog, abs, 0.18f, 0.05f, -0.04f, 0.0f);
        float[] javaConserv = SmogStencilBridge.step2DJava(xs, zs, smog, abs, 0.18f, 0.05f, -0.04f, 0.0f);
        double totalAfter = 0.0;
        for (int i = 0; i < n; i++) {
            assertEquals(javaConserv[i], rustConserv[i], 1e-4f, "Smog stencil mismatch at chunk=" + i);
            totalAfter += rustConserv[i];
        }
        assertEquals(totalBefore, totalAfter, 1e-2, "Smog diffusion+advection must conserve mass");

        for (int i = 0; i < n; i++) {
            abs[i] = 0.5f + (i % 3) * 0.25f;
        }
        float[] rustDecay = SmogStencilBridge.step2D(xs, zs, smog, abs, 0.15f, 0.08f, 0.03f, 0.1f);
        float[] javaDecay = SmogStencilBridge.step2DJava(xs, zs, smog, abs, 0.15f, 0.08f, 0.03f, 0.1f);
        for (int i = 0; i < n; i++) {
            assertEquals(javaDecay[i], rustDecay[i], 1e-4f, "Smog decay mismatch at chunk=" + i);
        }
    }

    @Test
    void sableSweptAabbMatchesJavaAcrossRandomObstacles() {
        Random rng = new Random(0x5AB1_E001L);
        int boxCount = 64;
        double[] boxes = new double[boxCount * 6];
        for (int i = 0; i < boxCount; i++) {
            double bx = rng.nextInt(8) - 4;
            double by = rng.nextInt(6) - 2;
            double bz = rng.nextInt(8) - 4;
            boxes[i * 6] = bx;
            boxes[i * 6 + 1] = by;
            boxes[i * 6 + 2] = bz;
            boxes[i * 6 + 3] = bx + 1.0;
            boxes[i * 6 + 4] = by + 1.0;
            boxes[i * 6 + 5] = bz + 1.0;
        }

        for (int trial = 0; trial < 100; trial++) {
            double x = (rng.nextDouble() - 0.5) * 6.0;
            double y = (rng.nextDouble() - 0.5) * 4.0;
            double z = (rng.nextDouble() - 0.5) * 6.0;
            double dx = (rng.nextDouble() - 0.5) * 2.5;
            double dy = (rng.nextDouble() - 0.5) * 2.5;
            double dz = (rng.nextDouble() - 0.5) * 2.5;

            double[] rustRes = ObbVoxelBridge.solveSweptAabb(x, y, z, x + 0.6, y + 1.8, z + 0.6, dx, dy, dz, boxes, boxCount);
            double[] javaRes = ObbVoxelBridge.solveSweptAabbJava(x, y, z, x + 0.6, y + 1.8, z + 0.6, dx, dy, dz, boxes, boxCount);
            for (int axis = 0; axis < 3; axis++) {
                assertEquals(javaRes[axis], rustRes[axis], 1e-12, "Swept AABB mismatch trial=" + trial + " axis=" + axis);
            }
        }
    }
}
