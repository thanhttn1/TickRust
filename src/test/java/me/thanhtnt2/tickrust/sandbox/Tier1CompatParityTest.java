package me.thanhtnt2.tickrust.sandbox;

import me.thanhtnt2.tickrust.api.NativeStatus;
import me.thanhtnt2.tickrust.compat.create.CreateOxidizedCache;
import me.thanhtnt2.tickrust.compat.pipes.PipesSolverBridge;
import me.thanhtnt2.tickrust.compat.sable.SableIdleCaches;
import me.thanhtnt2.tickrust.compat.smog.SmogAbsorptionCache;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

final class Tier1CompatParityTest {
    @BeforeAll
    static void initNative() {
        RuntimeFlags.resetToDefaults();
        assertEquals(NativeStatus.ACTIVE, NativeBridgeLoader.init());
        assertTrue(NativeBridgeLoader.isNativeActive(), "Native DLL must be active for Tier 1 parity tests");
    }

    @AfterEach
    void cleanup() {
        SableIdleCaches.clearAll();
        CreateOxidizedCache.clearAll();
        SmogAbsorptionCache.clearAll();
        RuntimeFlags.resetToDefaults();
    }

    @Test
    void pipesDenseGaussianMatchesJavaAndSatisfiesLinearResidual() {
        Random rng = new Random(0x51A0_2026L);
        int n = 48;
        double[][] a = new double[n][n];
        double[] b = new double[n];
        for (int i = 0; i < n; i++) {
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
        }

        double[] rustDense = PipesSolverBridge.trySolveGaussianRust(a, b);
        double[] javaDense = PipesSolverBridge.solveGaussianJava(a, b);
        assertNotNull(rustDense);
        assertNotNull(javaDense);

        // Independent linear-algebra ground truth: ||A * x - b||_inf < 1e-9
        double maxRes = 0.0;
        for (int i = 0; i < n; i++) {
            assertEquals(javaDense[i], rustDense[i], 1e-9, "Dense Gaussian mismatch at idx=" + i);
            double ax = 0.0;
            for (int j = 0; j < n; j++) {
                ax += a[i][j] * rustDense[j];
            }
            maxRes = Math.max(maxRes, Math.abs(ax - b[i]));
        }
        assertTrue(maxRes < 1e-9, "Residual ||Ax - b||_inf too large: " + maxRes);

        double[][] singular = new double[4][4];
        double[] singularSol = PipesSolverBridge.trySolveGaussianRust(singular, new double[]{1, 2, 3, 4});
        assertNotNull(singularSol);
        assertArrayEquals(new double[]{0.0, 0.0, 0.0, 0.0}, singularSol, 1e-12);
        double[] singularJava = PipesSolverBridge.solveGaussianJava(singular, new double[]{1, 2, 3, 4});
        assertArrayEquals(singularJava, singularSol, 1e-12);
    }

    @Test
    void deletedDeadTier1BridgesAbsentAndLiveCachesWork() {
        String prop = System.getProperty("tickrust.classes.dir");
        assertNotNull(prop);
        Path root = Path.of(prop.split(java.io.File.pathSeparator)[0]);

        assertFalse(Files.exists(root.resolve("me/thanhtnt2/tickrust/compat/nr/NrDdaBridge.class")));
        assertFalse(Files.exists(root.resolve("me/thanhtnt2/tickrust/compat/smog/SmogStencilBridge.class")));
        assertFalse(Files.exists(root.resolve("me/thanhtnt2/tickrust/compat/sable/ObbVoxelBridge.class")));
        assertFalse(Files.exists(root.resolve("me/thanhtnt2/tickrust/mixin/compat/create/ChuteBlockEntityMixin.class")));

        SableIdleCaches.onBoxAdded(501L, 10);
        SableIdleCaches.onBoxAdded(501L, 11);
        SableIdleCaches.onRopeAdded(501L, 99L);
        assertEquals(3, SableIdleCaches.activeDynamicHandles(501L));
        SableIdleCaches.onBoxRemoved(501L, 10);
        assertEquals(2, SableIdleCaches.activeDynamicHandles(501L));
        // Disabling COMPAT_SABLE clears liquid caches via clearCaches() while preserving live Rapier handle tracking
        // so re-enabling mid-session never causes false-idle physics skips; unload/dispose clears SCENE_HANDLES.
        RuntimeFlags.setModuleEnabled(TickRustModuleId.COMPAT_SABLE, false);
        assertEquals(2, SableIdleCaches.activeDynamicHandles(501L));
        RuntimeFlags.setModuleEnabled(TickRustModuleId.COMPAT_SABLE, true);
        SableIdleCaches.onSceneDisposed(501L);
        assertEquals(0, SableIdleCaches.activeDynamicHandles(501L));
        SableIdleCaches.onBoxAdded(502L, 1);
        SableIdleCaches.clearAll();
        assertEquals(0, SableIdleCaches.activeDynamicHandles(502L));
    }
}
