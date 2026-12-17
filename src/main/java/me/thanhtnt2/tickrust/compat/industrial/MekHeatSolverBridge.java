package me.thanhtnt2.tickrust.compat.industrial;

import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;

import java.nio.ByteBuffer;

public final class MekHeatSolverBridge {
    public record HeatResult(double[] temps, double adjacentTransfer, double environmentTransfer, int activeNodes) {
    }

    private MekHeatSolverBridge() {
    }

    public static HeatResult stepNetwork(
            double[] temps,
            double[] invCap,
            double[] invCond,
            double[] invIns,
            double[] ambient,
            int[] edgeU,
            int[] edgeV
    ) {
        int n = temps.length;
        int e = edgeU.length;
        if (NativeBridgeLoader.isNativeActive() && n >= 1 && n <= 16_384 && e <= 65_536) {
            int inBytes = 8 + n * 40 + e * 8;
            int outBytes = 16 + n * 8;
            try (DirectBufferPool.Lease inL = DirectBufferPool.acquire(inBytes);
                 DirectBufferPool.Lease outL = DirectBufferPool.acquire(outBytes)) {
                ByteBuffer in = inL.buffer();
                ByteBuffer out = outL.buffer();
                in.putInt(0, n);
                in.putInt(4, e);
                for (int i = 0; i < n; i++) {
                    int off = 8 + i * 40;
                    in.putDouble(off, temps[i]);
                    in.putDouble(off + 8, invCap[i]);
                    in.putDouble(off + 16, invCond[i]);
                    in.putDouble(off + 24, invIns[i]);
                    in.putDouble(off + 32, ambient[i]);
                }
                int eOff = 8 + n * 40;
                for (int k = 0; k < e; k++) {
                    in.putInt(eOff + k * 8, edgeU[k]);
                    in.putInt(eOff + k * 8 + 4, edgeV[k]);
                }
                int active = TickRustNative.nativeCompatMekHeatStep(in, inBytes, out, outBytes);
                if (active >= 0) {
                    double adj = out.getDouble(0);
                    double env = out.getDouble(8);
                    double[] next = new double[n];
                    for (int i = 0; i < n; i++) {
                        next[i] = out.getDouble(16 + i * 8);
                    }
                    return new HeatResult(next, adj, env, active);
                }
            }
        }
        return stepNetworkJava(temps, invCap, invCond, invIns, ambient, edgeU, edgeV);
    }

    public static HeatResult stepNetworkJava(
            double[] temps,
            double[] invCap,
            double[] invCond,
            double[] invIns,
            double[] ambient,
            int[] edgeU,
            int[] edgeV
    ) {
        int n = temps.length;
        int e = edgeU.length;
        boolean anyNonAmb = false;
        for (int i = 0; i < n; i++) {
            if (Math.abs(temps[i] - ambient[i]) > 1e-6) {
                anyNonAmb = true;
                break;
            }
        }
        if (!anyNonAmb) {
            return new HeatResult(temps.clone(), 0.0, 0.0, 0);
        }
        double[] heatDelta = new double[n];
        double totalAdj = 0.0;
        double totalEnv = 0.0;
        for (int k = 0; k < e; k++) {
            int u = edgeU[k], v = edgeV[k];
            if (u < 0 || v < 0 || u >= n || v >= n || u == v) {
                continue;
            }
            double dt = temps[u] - temps[v];
            if (Math.abs(dt) <= 1e-9) {
                continue;
            }
            double ikU = Math.max(1e-6, invCond[u]);
            double ikV = Math.max(1e-6, invCond[v]);
            double q = dt / (ikU + ikV);
            double capU = invCap[u] > 0.0 ? 1.0 / invCap[u] : 0.0;
            double capV = invCap[v] > 0.0 ? 1.0 / invCap[v] : 0.0;
            double maxQ = 0.25 * Math.abs(dt) * Math.max(1e-9, Math.min(capU, capV));
            double qc = Math.max(-maxQ, Math.min(maxQ, q));
            heatDelta[u] -= qc;
            heatDelta[v] += qc;
            totalAdj += Math.abs(qc);
        }
        for (int i = 0; i < n; i++) {
            double dtEnv = temps[i] - ambient[i];
            if (Math.abs(dtEnv) > 1e-9) {
                double denom = Math.max(1e-6, invCond[i]) + Math.max(0.0, invIns[i]);
                if (denom > 1e-9) {
                    double cap = invCap[i] > 0.0 ? 1.0 / invCap[i] : 0.0;
                    double lim = 0.5 * Math.abs(dtEnv) * cap;
                    double qEnv = Math.max(-lim, Math.min(lim, dtEnv / denom));
                    heatDelta[i] -= qEnv;
                    totalEnv += Math.abs(qEnv);
                }
            }
        }
        double[] next = new double[n];
        int active = 0;
        for (int i = 0; i < n; i++) {
            next[i] = Math.max(0.0, temps[i] + heatDelta[i] * Math.max(0.0, invCap[i]));
            if (Math.abs(next[i] - ambient[i]) > 1e-6) {
                active++;
            }
        }
        return new HeatResult(next, totalAdj, totalEnv, active);
    }
}
