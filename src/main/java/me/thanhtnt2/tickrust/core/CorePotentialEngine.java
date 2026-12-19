package me.thanhtnt2.tickrust.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.PinnedDirectBuffer;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;

import java.nio.ByteBuffer;

public final class CorePotentialEngine {
    public static final int NATIVE_THRESHOLD = 64;
    private static final int HDR_SLOT_POTENTIAL = 5;

    private static final ThreadLocal<PinnedDirectBuffer> CHARGE_BUF =
            ThreadLocal.withInitial(() -> new PinnedDirectBuffer(128 * 1024));

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_POTENTIAL_SIMD, CorePotentialEngine::releaseBuffers);
        RuntimeFlags.registerNativeDisableCallback(CorePotentialEngine::releaseBuffers);
    }

    private CorePotentialEngine() {
    }

    public static void releaseBuffers() {
        CHARGE_BUF.get().release();
    }

    public static double evaluate(int count, double[] flatXyzCharge, double qx, double qy, double qz, double queryCharge) {
        if (queryCharge == 0.0 || count <= 0) {
            return 0.0;
        }
        if (RuntimeFlags.isEnabled(TickRustModuleId.CORE_POTENTIAL_SIMD)
                && NativeBridgeLoader.isNativeActive()
                && count >= NATIVE_THRESHOLD) {
            boolean telemetry = RuntimeFlags.isTelemetryEnabled();
            long t0 = telemetry ? System.nanoTime() : 0L;
            ByteBuffer buf = CHARGE_BUF.get().ensureCapacity(count * 32);
            for (int i = 0; i < count; i++) {
                int s = i * 4;
                int d = i * 32;
                buf.putDouble(d, flatXyzCharge[s]);
                buf.putDouble(d + 8, flatXyzCharge[s + 1]);
                buf.putDouble(d + 16, flatXyzCharge[s + 2]);
                buf.putDouble(d + 24, flatXyzCharge[s + 3]);
            }
            double res = TickRustNative.nativeCorePotentialEval(count, qx, qy, qz, queryCharge, buf);
            boolean hit = !Double.isNaN(res);
            if (telemetry) {
                CoreBlockEntityClusterEngine.recordModuleCall(
                        TickRustModuleId.CORE_POTENTIAL_SIMD,
                        hit,
                        !hit,
                        false,
                        System.nanoTime() - t0,
                        HDR_SLOT_POTENTIAL
                );
            }
            if (hit) {
                return res;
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
