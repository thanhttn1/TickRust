package me.thanhtnt2.tickrust.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;

import java.nio.ByteBuffer;

public final class CorePotentialEngine {
    private static final int NATIVE_THRESHOLD = 8;

    private CorePotentialEngine() {
    }

    public static double evaluate(int count, double[] flatXyzCharge, double qx, double qy, double qz, double queryCharge) {
        if (queryCharge == 0.0 || count <= 0) {
            return 0.0;
        }
        if (RuntimeFlags.isEnabled(TickRustModuleId.CORE_POTENTIAL_SIMD)
                && NativeBridgeLoader.isNativeActive()
                && count >= NATIVE_THRESHOLD) {
            int bytes = count * 32;
            try (DirectBufferPool.Lease lease = DirectBufferPool.acquire(bytes)) {
                ByteBuffer buf = lease.buffer();
                for (int i = 0; i < count; i++) {
                    int s = i * 4;
                    int d = i * 32;
                    buf.putDouble(d, flatXyzCharge[s]);
                    buf.putDouble(d + 8, flatXyzCharge[s + 1]);
                    buf.putDouble(d + 16, flatXyzCharge[s + 2]);
                    buf.putDouble(d + 24, flatXyzCharge[s + 3]);
                }
                double res = TickRustNative.nativeCorePotentialEval(count, qx, qy, qz, queryCharge, buf);
                if (!Double.isNaN(res)) {
                    return res;
                }
            }
        }
        return evaluateJava(count, flatXyzCharge, qx, qy, qz, queryCharge);
    }

    public static double evaluateJava(int count, double[] flatXyzCharge, double qx, double qy, double qz, double queryCharge) {
        double acc = 0.0;
        for (int i = 0; i < count; i++) {
            int s = i * 4;
            double dx = flatXyzCharge[s] - qx;
            double dy = flatXyzCharge[s + 1] - qy;
            double dz = flatXyzCharge[s + 2] - qz;
            double distSq = dx * dx + dy * dy + dz * dz;
            double c = flatXyzCharge[s + 3];
            acc += (distSq == 0.0) ? c : (c / Math.sqrt(distSq));
        }
        return acc * queryCharge;
    }
}
