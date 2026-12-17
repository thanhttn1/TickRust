package me.thanhtnt2.tickrust.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;

import java.nio.ByteBuffer;

public final class CoreTrackerDiffEngine {
    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_TRACKER_DIFF, () -> {
        });
    }

    private CoreTrackerDiffEngine() {
    }

    public static int computeVisibilityDeltas(
            int entityCount,
            int playerCount,
            double[] entityX,
            double[] entityZ,
            double[] entityRangeSq,
            double[] playerX,
            double[] playerZ,
            double[] playerViewSq,
            byte[] prevBitset,
            int[] outTriples
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_TRACKER_DIFF)) {
            return -1;
        }
        if (entityCount <= 0 || playerCount <= 0) {
            return 0;
        }
        int bitBytes = (entityCount * playerCount + 7) >>> 3;
        if (NativeBridgeLoader.isNativeActive() && entityCount * playerCount >= 64) {
            int eBytes = entityCount * 24;
            int pBytes = playerCount * 24;
            int outBytes = (outTriples.length / 3) * 12;
            try (DirectBufferPool.Lease eL = DirectBufferPool.acquire(eBytes);
                 DirectBufferPool.Lease pL = DirectBufferPool.acquire(pBytes);
                 DirectBufferPool.Lease bL = DirectBufferPool.acquire(Math.max(16, bitBytes));
                 DirectBufferPool.Lease oL = DirectBufferPool.acquire(Math.max(16, outBytes))) {
                ByteBuffer eb = eL.buffer();
                ByteBuffer pb = pL.buffer();
                ByteBuffer bb = bL.buffer();
                ByteBuffer ob = oL.buffer();
                for (int e = 0; e < entityCount; e++) {
                    int off = e * 24;
                    eb.putDouble(off, entityX[e]);
                    eb.putDouble(off + 8, entityZ[e]);
                    eb.putDouble(off + 16, entityRangeSq[e]);
                }
                for (int p = 0; p < playerCount; p++) {
                    int off = p * 24;
                    pb.putDouble(off, playerX[p]);
                    pb.putDouble(off + 8, playerZ[p]);
                    pb.putDouble(off + 16, playerViewSq[p]);
                }
                bb.position(0);
                bb.put(prevBitset, 0, bitBytes);

                int deltas = TickRustNative.nativeCoreTrackerDiff(entityCount, playerCount, eb, pb, bb, ob, outBytes);
                if (deltas >= 0) {
                    bb.position(0);
                    bb.get(prevBitset, 0, bitBytes);
                    for (int i = 0; i < deltas; i++) {
                        int off = i * 12;
                        outTriples[i * 3] = ob.getInt(off);
                        outTriples[i * 3 + 1] = ob.getInt(off + 4);
                        outTriples[i * 3 + 2] = ob.getInt(off + 8);
                    }
                    return deltas;
                }
            }
        }
        return computeVisibilityDeltasJava(
                entityCount, playerCount, entityX, entityZ, entityRangeSq,
                playerX, playerZ, playerViewSq, prevBitset, outTriples
        );
    }

    public static int computeVisibilityDeltasJava(
            int entityCount,
            int playerCount,
            double[] entityX,
            double[] entityZ,
            double[] entityRangeSq,
            double[] playerX,
            double[] playerZ,
            double[] playerViewSq,
            byte[] prevBitset,
            int[] outTriples
    ) {
        int maxDeltas = outTriples.length / 3;
        int written = 0;
        for (int e = 0; e < entityCount; e++) {
            double ex = entityX[e];
            double ez = entityZ[e];
            double er = entityRangeSq[e];
            int base = e * playerCount;
            for (int p = 0; p < playerCount; p++) {
                double dx = playerX[p] - ex;
                double dz = playerZ[p] - ez;
                double maxSq = Math.min(er, playerViewSq[p]);
                boolean nowVis = (dx * dx + dz * dz) <= maxSq;
                int bitIdx = base + p;
                int byteIdx = bitIdx >>> 3;
                int mask = 1 << (bitIdx & 7);
                boolean prevVis = (prevBitset[byteIdx] & mask) != 0;
                if (nowVis != prevVis) {
                    if (written >= maxDeltas) {
                        return TickRustNative.ERR_OUTPUT_CAPACITY;
                    }
                    if (nowVis) {
                        prevBitset[byteIdx] |= (byte) mask;
                    } else {
                        prevBitset[byteIdx] &= (byte) ~mask;
                    }
                    outTriples[written * 3] = e;
                    outTriples[written * 3 + 1] = p;
                    outTriples[written * 3 + 2] = nowVis ? 1 : 0;
                    written++;
                }
            }
        }
        return written;
    }
}
