package me.thanhtnt2.tickrust.sandbox;

import me.thanhtnt2.tickrust.api.NativeStatus;
import me.thanhtnt2.tickrust.compat.industrial.MekHeatSolverBridge;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

final class Tier23CompatParityTest {
    @BeforeAll
    static void initNative() {
        RuntimeFlags.resetToDefaults();
        assertEquals(NativeStatus.ACTIVE, NativeBridgeLoader.init());
    }

    @Test
    void mekanismHeatNetworkRustMatchesJavaAndConservesEnergy() {
        Random rng = new Random(0x3E1C_7EA7L);
        int n = 64;
        int e = 120;
        double[] temps = new double[n];
        double[] invCap = new double[n];
        double[] invCond = new double[n];
        double[] invIns = new double[n];
        double[] ambient = new double[n];
        for (int i = 0; i < n; i++) {
            ambient[i] = 300.0;
            temps[i] = i < 8 ? (900.0 + rng.nextDouble() * 500.0) : (300.0 + rng.nextDouble() * 40.0);
            invCap[i] = 0.5 + rng.nextDouble() * 1.5;
            invCond[i] = 1.0 + rng.nextDouble() * 8.0;
            invIns[i] = 1e14;
        }
        int[] edgeU = new int[e];
        int[] edgeV = new int[e];
        for (int k = 0; k < e; k++) {
            edgeU[k] = k % n;
            edgeV[k] = (k + 1 + rng.nextInt(5)) % n;
        }

        double energyBefore = 0.0;
        for (int i = 0; i < n; i++) {
            energyBefore += temps[i] / invCap[i];
        }

        MekHeatSolverBridge.HeatResult rustRes = MekHeatSolverBridge.stepNetwork(temps, invCap, invCond, invIns, ambient, edgeU, edgeV);
        MekHeatSolverBridge.HeatResult javaRes = MekHeatSolverBridge.stepNetworkJava(temps, invCap, invCond, invIns, ambient, edgeU, edgeV);

        assertEquals(javaRes.activeNodes(), rustRes.activeNodes());
        assertEquals(javaRes.adjacentTransfer(), rustRes.adjacentTransfer(), 1e-9);
        assertEquals(javaRes.environmentTransfer(), rustRes.environmentTransfer(), 1e-9);

        double energyAfter = 0.0;
        for (int i = 0; i < n; i++) {
            assertEquals(javaRes.temps()[i], rustRes.temps()[i], 1e-9, "Mek heat temp mismatch at node=" + i);
            energyAfter += rustRes.temps()[i] / invCap[i];
        }
        assertEquals(energyBefore, energyAfter, 1e-5, "Insulated Mekanism heat graph must conserve thermal energy");

        double[] ambTemps = new double[n];
        java.util.Arrays.fill(ambTemps, 300.0);
        MekHeatSolverBridge.HeatResult idleRes = MekHeatSolverBridge.stepNetwork(ambTemps, invCap, invCond, invIns, ambient, edgeU, edgeV);
        assertEquals(0, idleRes.activeNodes());
        assertEquals(0.0, idleRes.adjacentTransfer(), 1e-12);
        assertEquals(0.0, idleRes.environmentTransfer(), 1e-12);
    }
}
