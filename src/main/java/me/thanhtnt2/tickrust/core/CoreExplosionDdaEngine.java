package me.thanhtnt2.tickrust.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.PinnedDirectBuffer;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.EntityBasedExplosionDamageCalculator;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Optional;

public final class CoreExplosionDdaEngine {
    public static final int RAY_COUNT = 1352;
    private static final int MAX_DIM = 64;
    private static final int HDR_SLOT_EXPLOSION = 4;

    private static final ThreadLocal<PinnedDirectBuffer> IN_BUF =
            ThreadLocal.withInitial(() -> new PinnedDirectBuffer(1024 * 1024));
    private static final ThreadLocal<PinnedDirectBuffer> OUT_BUF =
            ThreadLocal.withInitial(() -> new PinnedDirectBuffer(1024 * 1024));

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_EXPLOSION_DDA, CoreExplosionDdaEngine::releaseBuffers);
        RuntimeFlags.registerNativeDisableCallback(CoreExplosionDdaEngine::releaseBuffers);
    }

    private CoreExplosionDdaEngine() {
    }

    public static void releaseBuffers() {
        IN_BUF.get().release();
        OUT_BUF.get().release();
    }

    public static boolean tryCollectDestroyedBlocks(
            Level level,
            Explosion explosion,
            ExplosionDamageCalculator calculator,
            double originX,
            double originY,
            double originZ,
            float radius,
            List<BlockPos> outToBlow
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_EXPLOSION_DDA)) {
            return false;
        }
        if (!NativeBridgeLoader.isNativeActive() || level == null) {
            return false;
        }
        if (level.getClass().getName().contains("SubLevel")) {
            return false;
        }
        if (calculator == null
                || (calculator.getClass() != ExplosionDamageCalculator.class
                && calculator.getClass() != EntityBasedExplosionDamageCalculator.class)) {
            return false;
        }
        if (radius < 3.0f || radius > 16.0f
                || !Double.isFinite(originX) || !Double.isFinite(originY) || !Double.isFinite(originZ)) {
            return false;
        }

        int maxReach = (int) Math.ceil(radius * 1.3f / 0.22500001f * 0.3f) + 2;
        int oxI = (int) Math.floor(originX);
        int oyI = (int) Math.floor(originY);
        int ozI = (int) Math.floor(originZ);
        int minX = oxI - maxReach;
        int minY = Math.max(level.getMinBuildHeight(), oyI - maxReach);
        int minZ = ozI - maxReach;
        int maxX = oxI + maxReach;
        int maxY = Math.min(level.getMaxBuildHeight() - 1, oyI + maxReach);
        int maxZ = ozI + maxReach;

        int sx = maxX - minX + 1;
        int sy = maxY - minY + 1;
        int sz = maxZ - minZ + 1;
        if (sx <= 0 || sy <= 0 || sz <= 0 || sx > MAX_DIM || sy > MAX_DIM || sz > MAX_DIM) {
            return false;
        }

        boolean telemetry = RuntimeFlags.isTelemetryEnabled();
        long t0 = telemetry ? System.nanoTime() : 0L;

        int total = sx * sy * sz;
        int resOff = 48 + RAY_COUNT * 4;
        int inBytes = resOff + total * 4;
        int outBytes = total * 4;

        int minCx = minX >> 4;
        int maxCx = maxX >> 4;
        int minCz = minZ >> 4;
        int maxCz = maxZ >> 4;
        int chunkSpanX = maxCx - minCx + 1;
        int chunkSpanZ = maxCz - minCz + 1;
        LevelChunk[] chunkCache = new LevelChunk[chunkSpanX * chunkSpanZ];
        for (int cz = minCz; cz <= maxCz; cz++) {
            int row = (cz - minCz) * chunkSpanX;
            for (int cx = minCx; cx <= maxCx; cx++) {
                chunkCache[row + (cx - minCx)] = level.getChunkSource().getChunkNow(cx, cz);
            }
        }

        int destroyed;
        try (PinnedDirectBuffer.Lease inLease = IN_BUF.get().acquire(inBytes);
             PinnedDirectBuffer.Lease outLease = OUT_BUF.get().acquire(outBytes)) {
            ByteBuffer in = inLease.buffer();
            ByteBuffer out = outLease.buffer();

            in.putDouble(0, originX);
            in.putDouble(8, originY);
            in.putDouble(16, originZ);
            in.putInt(24, minX);
            in.putInt(28, minY);
            in.putInt(32, minZ);
            in.putInt(36, sx);
            in.putInt(40, sy);
            in.putInt(44, sz);

            RandomSource rng = level.random;
            for (int i = 0; i < RAY_COUNT; i++) {
                in.putFloat(48 + i * 4, radius * (0.7f + rng.nextFloat() * 0.6f));
            }

            BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
            int strideY = sx * sz;
            for (int ly = 0; ly < sy; ly++) {
                int wy = minY + ly;
                int yBase = resOff + ly * strideY * 4;
                for (int lz = 0; lz < sz; lz++) {
                    int wz = minZ + lz;
                    int zBase = yBase + lz * sx * 4;
                    int cRow = ((wz >> 4) - minCz) * chunkSpanX;
                    for (int lx = 0; lx < sx; lx++) {
                        int wx = minX + lx;
                        LevelChunk chunk = chunkCache[cRow + ((wx >> 4) - minCx)];
                        if (chunk == null) {
                            in.putFloat(zBase + lx * 4, Float.POSITIVE_INFINITY);
                            continue;
                        }
                        cursor.set(wx, wy, wz);
                        BlockState bs = chunk.getBlockState(cursor);
                        FluidState fs = bs.getFluidState();
                        if (bs.isAir() && fs.isEmpty()) {
                            in.putFloat(zBase + lx * 4, Float.NaN);
                        } else {
                            Optional<Float> res = calculator.getBlockExplosionResistance(explosion, level, cursor, bs, fs);
                            if (res.isPresent()) {
                                float att = (res.get() + 0.3f) * 0.3f;
                                if (att == Float.NEGATIVE_INFINITY) {
                                    att = -Float.MAX_VALUE;
                                }
                                in.putFloat(zBase + lx * 4, att);
                            } else {
                                in.putFloat(zBase + lx * 4, Float.NaN);
                            }
                        }
                    }
                }
            }

            TickRustNative.checkReadableDirect(in);
            TickRustNative.checkWritableDirect(out);
            destroyed = TickRustNative.nativeCoreExplosionDda(in, inBytes, out, outBytes);
            if (telemetry) {
                CoreBlockEntityClusterEngine.recordModuleCall(
                        TickRustModuleId.CORE_EXPLOSION_DDA,
                        destroyed >= 0,
                        destroyed < 0,
                        false,
                        System.nanoTime() - t0,
                        HDR_SLOT_EXPLOSION
                );
            }
            if (destroyed < 0) {
                return false;
            }
            for (int i = 0; i < destroyed; i++) {
                int packed = out.getInt(i * 4);
                int lx = packed & 0xFF;
                int ly = (packed >>> 8) & 0xFF;
                int lz = (packed >>> 16) & 0xFF;
                int wx = minX + lx;
                int wy = minY + ly;
                int wz = minZ + lz;
                LevelChunk chunk = chunkCache[((wz >> 4) - minCz) * chunkSpanX + ((wx >> 4) - minCx)];
                if (chunk == null) {
                    continue;
                }
                BlockPos pos = new BlockPos(wx, wy, wz);
                BlockState bs = chunk.getBlockState(pos);
                if (calculator.shouldBlockExplode(explosion, level, pos, bs, radius)) {
                    outToBlow.add(pos);
                }
            }
        }
        return true;
    }

    public static int marchRaysJava(
            double ox, double oy, double oz,
            int minX, int minY, int minZ,
            int sx, int sy, int sz,
            float[] rayEnergies,
            float[] atten,
            int[] outPacked
    ) {
        int total = sx * sy * sz;
        int strideY = sx * sz;
        boolean[] blown = new boolean[total];
        int rayIdx = 0;
        for (int j = 0; j < 16; j++) {
            for (int k = 0; k < 16; k++) {
                for (int l = 0; l < 16; l++) {
                    if (j != 0 && j != 15 && k != 0 && k != 15 && l != 0 && l != 15) {
                        continue;
                    }
                    double d0 = (double) j / 15.0 * 2.0 - 1.0;
                    double d1 = (double) k / 15.0 * 2.0 - 1.0;
                    double d2 = (double) l / 15.0 * 2.0 - 1.0;
                    double d3 = Math.sqrt(d0 * d0 + d1 * d1 + d2 * d2);
                    d0 /= d3;
                    d1 /= d3;
                    d2 /= d3;
                    float f = rayEnergies[rayIdx++];
                    double d4 = ox;
                    double d6 = oy;
                    double d8 = oz;
                    while (f > 0.0f) {
                        int lx = (int) Math.floor(d4) - minX;
                        int ly = (int) Math.floor(d6) - minY;
                        int lz = (int) Math.floor(d8) - minZ;
                        if (lx < 0 || lx >= sx || ly < 0 || ly >= sy || lz < 0 || lz >= sz) {
                            break;
                        }
                        int idx = lx + sx * lz + strideY * ly;
                        float a = atten[idx];
                        if (!Float.isNaN(a)) {
                            f -= a;
                            if (f > 0.0f) {
                                blown[idx] = true;
                            }
                        }
                        d4 += d0 * 0.3;
                        d6 += d1 * 0.3;
                        d8 += d2 * 0.3;
                        f -= 0.22500001f;
                    }
                }
            }
        }
        int written = 0;
        for (int ly = 0; ly < sy; ly++) {
            for (int lz = 0; lz < sz; lz++) {
                int base = ly * strideY + lz * sx;
                for (int lx = 0; lx < sx; lx++) {
                    if (blown[base + lx]) {
                        outPacked[written++] = lx | (ly << 8) | (lz << 16);
                    }
                }
            }
        }
        return written;
    }
}
