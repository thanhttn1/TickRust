package me.thanhtnt2.tickrust.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.PinnedDirectBuffer;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;

import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;

public final class CorePotentialEngine {
    public static final int NATIVE_THRESHOLD = 32;
    private static final int MAX_PINNED_BYTES = 128 * 1024;
    private static final int HDR_SLOT_POTENTIAL = 5;
    private static final WeakReference<Object> EMPTY_OWNER = new WeakReference<>(null);

    private static final ThreadLocal<SoaTlsState> TLS_STATE = ThreadLocal.withInitial(SoaTlsState::new);

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_POTENTIAL_SIMD, CorePotentialEngine::releaseBuffers);
        RuntimeFlags.registerNativeDisableCallback(CorePotentialEngine::releaseBuffers);
    }

    private CorePotentialEngine() {
    }

    public static void releaseBuffers() {
        SoaTlsState st = TLS_STATE.get();
        st.release();
    }

    public static double evaluateSoa(
            Object owner,
            int count,
            double[] xs,
            double[] ys,
            double[] zs,
            double[] charges,
            double qx,
            double qy,
            double qz,
            double queryCharge
    ) {
        if (queryCharge == 0.0 || count <= 0) {
            return 0.0;
        }
        if (RuntimeFlags.isEnabled(TickRustModuleId.CORE_POTENTIAL_SIMD)
                && NativeBridgeLoader.isNativeActive()
                && count >= NATIVE_THRESHOLD) {
            boolean telemetry = RuntimeFlags.isTelemetryEnabled();
            long t0 = telemetry ? System.nanoTime() : 0L;
            SoaTlsState st = TLS_STATE.get();

            boolean sameOwner = owner != null
                    && st.activeOwner.get() == owner
                    && count <= st.strideCap
                    && count >= st.syncedCount
                    && st.lastPinnedBuf != null;
            int strideCap = sameOwner ? st.strideCap : nextStrideCap(count);
            int neededBytes = strideCap * 32;

            double res;
            try (PinnedDirectBuffer.Lease lease = st.buf.acquire(neededBytes)) {
                ByteBuffer bb = lease.buffer();
                boolean pinned = lease.isPinned();
                boolean canReuse = sameOwner && pinned && bb == st.lastPinnedBuf;
                int yBase = strideCap * 8;
                int zBase = strideCap * 16;
                int cBase = strideCap * 24;
                int startIdx = canReuse ? st.syncedCount : 0;
                for (int i = startIdx; i < count; i++) {
                    int off = i * 8;
                    bb.putDouble(off, xs[i]);
                    bb.putDouble(yBase + off, ys[i]);
                    bb.putDouble(zBase + off, zs[i]);
                    bb.putDouble(cBase + off, charges[i]);
                }
                if (pinned) {
                    if (!canReuse) {
                        st.activeOwner = owner != null ? new WeakReference<>(owner) : EMPTY_OWNER;
                        st.strideCap = strideCap;
                        st.lastPinnedBuf = bb;
                    }
                    st.syncedCount = count;
                }
                TickRustNative.checkReadableDirect(bb);
                res = TickRustNative.nativeCorePotentialEvalSoa(count, strideCap, qx, qy, qz, queryCharge, bb);
            }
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
        return evaluateJavaSoa(count, xs, ys, zs, charges, qx, qy, qz, queryCharge);
    }

    public static double evaluateJavaSoa(
            int count,
            double[] xs,
            double[] ys,
            double[] zs,
            double[] charges,
            double qx,
            double qy,
            double qz,
            double queryCharge
    ) {
        double acc = 0.0;
        for (int i = 0; i < count; i++) {
            double dx = xs[i] - qx;
            double dy = ys[i] - qy;
            double dz = zs[i] - qz;
            double distSq = dx * dx + dy * dy + dz * dz;
            double c = charges[i];
            acc += (distSq == 0.0)
                    ? (c >= 0.0 ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY)
                    : (c / Math.sqrt(distSq));
        }
        return acc * queryCharge;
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
            SoaTlsState st = TLS_STATE.get();
            int strideCap = nextStrideCap(count);
            double res;
            try (PinnedDirectBuffer.Lease lease = st.buf.acquire(strideCap * 32)) {
                ByteBuffer bb = lease.buffer();
                int yBase = strideCap * 8;
                int zBase = strideCap * 16;
                int cBase = strideCap * 24;
                for (int i = 0; i < count; i++) {
                    int s = i * 4;
                    int off = i * 8;
                    bb.putDouble(off, flatXyzCharge[s]);
                    bb.putDouble(yBase + off, flatXyzCharge[s + 1]);
                    bb.putDouble(zBase + off, flatXyzCharge[s + 2]);
                    bb.putDouble(cBase + off, flatXyzCharge[s + 3]);
                }
                if (lease.isPinned()) {
                    st.activeOwner = EMPTY_OWNER;
                    st.strideCap = strideCap;
                    st.syncedCount = 0;
                    st.lastPinnedBuf = null;
                }
                TickRustNative.checkReadableDirect(bb);
                res = TickRustNative.nativeCorePotentialEvalSoa(count, strideCap, qx, qy, qz, queryCharge, bb);
            }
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
            acc += (distSq == 0.0)
                    ? (c >= 0.0 ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY)
                    : (c / Math.sqrt(distSq));
        }
        return acc * queryCharge;
    }

    private static int nextStrideCap(int count) {
        int n = Integer.highestOneBit(Math.max(64, count) - 1) << 1;
        return n > 0 ? n : count;
    }

    private static final class SoaTlsState {
        final PinnedDirectBuffer buf = new PinnedDirectBuffer(MAX_PINNED_BYTES);
        WeakReference<Object> activeOwner = EMPTY_OWNER;
        ByteBuffer lastPinnedBuf = null;
        int syncedCount = 0;
        int strideCap = 0;

        void release() {
            buf.release();
            activeOwner = EMPTY_OWNER;
            lastPinnedBuf = null;
            syncedCount = 0;
            strideCap = 0;
        }
    }
}
