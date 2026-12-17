package me.thanhtnt2.tickrust.compat.nr;

import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;

import java.nio.ByteBuffer;

public final class NrDdaBridge {
    private NrDdaBridge() {
    }

    public static double[] evaluateBatch(
            int minX, int minY, int minZ,
            int sx, int sy, int sz,
            double[] xrayMuLut,
            double[] neutronMuLut,
            double[] rays6,
            byte[] classGrid
    ) {
        int classCount = xrayMuLut.length;
        int rayCount = rays6.length / 6;
        if (NativeBridgeLoader.isNativeActive() && rayCount > 0 && classCount > 0 && classCount <= 255) {
            int lutBytes = classCount * 16;
            int raysOff = 32 + lutBytes;
            int gridOff = raysOff + rayCount * 48;
            int inBytes = gridOff + classGrid.length;
            int outBytes = rayCount * 16;
            try (DirectBufferPool.Lease inL = DirectBufferPool.acquire(inBytes);
                 DirectBufferPool.Lease outL = DirectBufferPool.acquire(outBytes)) {
                ByteBuffer in = inL.buffer();
                ByteBuffer out = outL.buffer();
                in.putInt(0, minX);
                in.putInt(4, minY);
                in.putInt(8, minZ);
                in.putInt(12, sx);
                in.putInt(16, sy);
                in.putInt(20, sz);
                in.putInt(24, classCount);
                in.putInt(28, rayCount);
                for (int c = 0; c < classCount; c++) {
                    in.putDouble(32 + c * 16, xrayMuLut[c]);
                    in.putDouble(32 + c * 16 + 8, neutronMuLut[c]);
                }
                for (int r = 0; r < rayCount; r++) {
                    int ro = raysOff + r * 48;
                    int b = r * 6;
                    in.putDouble(ro, rays6[b]);
                    in.putDouble(ro + 8, rays6[b + 1]);
                    in.putDouble(ro + 16, rays6[b + 2]);
                    in.putDouble(ro + 24, rays6[b + 3]);
                    in.putDouble(ro + 32, rays6[b + 4]);
                    in.putDouble(ro + 40, rays6[b + 5]);
                }
                in.position(gridOff);
                in.put(classGrid);
                in.position(0);

                int solved = TickRustNative.nativeCompatNrBatchDda(in, inBytes, out, outBytes);
                if (solved == rayCount) {
                    double[] res = new double[rayCount * 2];
                    for (int r = 0; r < rayCount; r++) {
                        res[r * 2] = out.getDouble(r * 16);
                        res[r * 2 + 1] = out.getDouble(r * 16 + 8);
                    }
                    return res;
                }
            }
        }
        return evaluateBatchJava(minX, minY, minZ, sx, sy, sz, xrayMuLut, neutronMuLut, rays6, classGrid);
    }

    public static double[] evaluateBatchJava(
            int minX, int minY, int minZ,
            int sx, int sy, int sz,
            double[] xrayMuLut,
            double[] neutronMuLut,
            double[] rays6,
            byte[] classGrid
    ) {
        int classCount = xrayMuLut.length;
        int rayCount = rays6.length / 6;
        double[] res = new double[rayCount * 2];
        int strideY = sx * sz;
        for (int r = 0; r < rayCount; r++) {
            int b = r * 6;
            double ox = rays6[b], oy = rays6[b + 1], oz = rays6[b + 2];
            double tx = rays6[b + 3], ty = rays6[b + 4], tz = rays6[b + 5];
            double dx = tx - ox, dy = ty - oy, dz = tz - oz;
            double totalDist = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (!Double.isFinite(totalDist) || totalDist < 1e-9) {
                res[r * 2] = 1.0;
                res[r * 2 + 1] = 1.0;
                continue;
            }
            double dirX = dx / totalDist, dirY = dy / totalDist, dirZ = dz / totalDist;
            int vx = (int) Math.floor(ox), vy = (int) Math.floor(oy), vz = (int) Math.floor(oz);
            int stepX = dirX >= 0.0 ? 1 : -1;
            int stepY = dirY >= 0.0 ? 1 : -1;
            int stepZ = dirZ >= 0.0 ? 1 : -1;
            double tDeltaX = Math.abs(dirX) > 1e-12 ? Math.abs(1.0 / dirX) : Double.POSITIVE_INFINITY;
            double tDeltaY = Math.abs(dirY) > 1e-12 ? Math.abs(1.0 / dirY) : Double.POSITIVE_INFINITY;
            double tDeltaZ = Math.abs(dirZ) > 1e-12 ? Math.abs(1.0 / dirZ) : Double.POSITIVE_INFINITY;
            double tMaxX = dirX > 1e-12 ? ((vx + 1) - ox) / dirX : (dirX < -1e-12 ? (ox - vx) / (-dirX) : Double.POSITIVE_INFINITY);
            double tMaxY = dirY > 1e-12 ? ((vy + 1) - oy) / dirY : (dirY < -1e-12 ? (oy - vy) / (-dirY) : Double.POSITIVE_INFINITY);
            double tMaxZ = dirZ > 1e-12 ? ((vz + 1) - oz) / dirZ : (dirZ < -1e-12 ? (oz - vz) / (-dirZ) : Double.POSITIVE_INFINITY);

            double tCur = 0.0, sumX = 0.0, sumN = 0.0;
            for (int iter = 0; iter < 512; iter++) {
                double tNext = Math.min(Math.min(tMaxX, tMaxY), Math.min(tMaxZ, totalDist));
                double segLen = Math.max(0.0, tNext - tCur);
                int lx = vx - minX, ly = vy - minY, lz = vz - minZ;
                if (lx >= 0 && lx < sx && ly >= 0 && ly < sy && lz >= 0 && lz < sz) {
                    int cls = classGrid[lx + sx * lz + strideY * ly] & 0xFF;
                    if (cls > 0 && cls < classCount) {
                        sumX += Math.max(0.0, xrayMuLut[cls]) * segLen;
                        sumN += Math.max(0.0, neutronMuLut[cls]) * segLen;
                        if (sumX > 25.0 && sumN > 25.0) {
                            break;
                        }
                    }
                }
                if (tNext >= totalDist - 1e-9) {
                    break;
                }
                tCur = tNext;
                if (tMaxX <= tMaxY && tMaxX <= tMaxZ) {
                    vx += stepX;
                    tMaxX += tDeltaX;
                } else if (tMaxY <= tMaxZ) {
                    vy += stepY;
                    tMaxY += tDeltaY;
                } else {
                    vz += stepZ;
                    tMaxZ += tDeltaZ;
                }
            }
            res[r * 2] = Math.exp(-sumX);
            res[r * 2 + 1] = Math.exp(-sumN);
        }
        return res;
    }
}
