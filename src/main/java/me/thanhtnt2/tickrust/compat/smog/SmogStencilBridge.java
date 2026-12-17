package me.thanhtnt2.tickrust.compat.smog;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;

import java.nio.ByteBuffer;

public final class SmogStencilBridge {
    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private SmogStencilBridge() {
    }

    public static float[] step2D(
            int[] chunkXs,
            int[] chunkZs,
            float[] smogValues,
            float[] absorptions,
            float spreadRate,
            float windX,
            float windZ,
            float rainDecay
    ) {
        int n = smogValues.length;
        if (n == 0) {
            return new float[0];
        }
        if (NativeBridgeLoader.isNativeActive()) {
            int inBytes = 20 + n * 20;
            int outBytes = n * 4;
            try (DirectBufferPool.Lease inL = DirectBufferPool.acquire(inBytes);
                 DirectBufferPool.Lease outL = DirectBufferPool.acquire(outBytes)) {
                ByteBuffer in = inL.buffer();
                ByteBuffer out = outL.buffer();
                in.putInt(0, n);
                in.putFloat(4, spreadRate);
                in.putFloat(8, windX);
                in.putFloat(12, windZ);
                in.putFloat(16, rainDecay);
                for (int i = 0; i < n; i++) {
                    int off = 20 + i * 20;
                    in.putInt(off, chunkXs[i]);
                    in.putInt(off + 4, chunkZs[i]);
                    in.putFloat(off + 8, smogValues[i]);
                    in.putFloat(off + 12, absorptions[i]);
                    in.putFloat(off + 16, 0.0f);
                }
                int active = TickRustNative.nativeCompatSmogStep2D(in, inBytes, out, outBytes);
                if (active >= 0) {
                    float[] res = new float[n];
                    for (int i = 0; i < n; i++) {
                        res[i] = out.getFloat(i * 4);
                    }
                    return res;
                }
            }
        }
        return step2DJava(chunkXs, chunkZs, smogValues, absorptions, spreadRate, windX, windZ, rainDecay);
    }

    public static float[] step2DJava(
            int[] chunkXs,
            int[] chunkZs,
            float[] smogIn,
            float[] absorbIn,
            float spreadRate,
            float windX,
            float windZ,
            float rainDecay
    ) {
        int n = smogIn.length;
        float spread = Math.max(0.0f, Math.min(0.25f, spreadRate));
        float wx = Math.max(-0.25f, Math.min(0.25f, windX));
        float wz = Math.max(-0.25f, Math.min(0.25f, windZ));
        float rain = Math.max(0.0f, Math.min(1.0f, rainDecay));

        Long2IntOpenHashMap indexMap = new Long2IntOpenHashMap(n * 2);
        indexMap.defaultReturnValue(-1);
        float[] smog = new float[n];
        float[] absorb = new float[n];
        for (int i = 0; i < n; i++) {
            smog[i] = Math.max(0.0f, smogIn[i]);
            absorb[i] = Math.max(0.0f, absorbIn[i]);
            long key = (((long) chunkXs[i]) << 32) | (chunkZs[i] & 0xFFFF_FFFFL);
            indexMap.put(key, i);
        }
        float[] delta = new float[n];
        for (int i = 0; i < n; i++) {
            float s = smog[i];
            if (s <= 1e-6f) {
                continue;
            }
            int cx = chunkXs[i], cz = chunkZs[i];
            for (int[] d : DIRS) {
                long nk = (((long) (cx + d[0])) << 32) | ((cz + d[1]) & 0xFFFF_FFFFL);
                int j = indexMap.get(nk);
                if (j >= 0) {
                    float diff = (s - smog[j]) * spread * 0.5f;
                    if (diff > 0.0f) {
                        delta[i] -= diff;
                        delta[j] += diff;
                    }
                }
            }
            if (Math.abs(wx) > 1e-6f) {
                int step = wx > 0.0f ? 1 : -1;
                long nk = (((long) (cx + step)) << 32) | (cz & 0xFFFF_FFFFL);
                int j = indexMap.get(nk);
                if (j >= 0) {
                    float adv = s * Math.abs(wx);
                    delta[i] -= adv;
                    delta[j] += adv;
                }
            }
            if (Math.abs(wz) > 1e-6f) {
                int step = wz > 0.0f ? 1 : -1;
                long nk = (((long) cx) << 32) | ((cz + step) & 0xFFFF_FFFFL);
                int j = indexMap.get(nk);
                if (j >= 0) {
                    float adv = s * Math.abs(wz);
                    delta[i] -= adv;
                    delta[j] += adv;
                }
            }
        }
        float[] out = new float[n];
        for (int i = 0; i < n; i++) {
            float next = Math.max(0.0f, (smog[i] + delta[i]) * (1.0f - rain) - absorb[i]);
            out[i] = next < 1e-5f ? 0.0f : next;
        }
        return out;
    }
}
