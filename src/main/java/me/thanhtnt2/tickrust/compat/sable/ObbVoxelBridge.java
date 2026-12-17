package me.thanhtnt2.tickrust.compat.sable;

import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;

import java.nio.ByteBuffer;

public final class ObbVoxelBridge {
    private static final double EPS = 1.0e-7;

    private ObbVoxelBridge() {
    }

    public static double[] solveSweptAabb(
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ,
            double dx, double dy, double dz,
            double[] boxes6,
            int boxCount
    ) {
        if (NativeBridgeLoader.isNativeActive() && boxCount >= 0 && boxes6.length >= boxCount * 6) {
            int boxBytes = Math.max(48, boxCount * 48);
            try (DirectBufferPool.Lease eL = DirectBufferPool.acquire(72);
                 DirectBufferPool.Lease bL = DirectBufferPool.acquire(boxBytes);
                 DirectBufferPool.Lease oL = DirectBufferPool.acquire(24)) {
                ByteBuffer eb = eL.buffer();
                ByteBuffer bb = bL.buffer();
                ByteBuffer ob = oL.buffer();
                eb.putDouble(0, minX);
                eb.putDouble(8, minY);
                eb.putDouble(16, minZ);
                eb.putDouble(24, maxX);
                eb.putDouble(32, maxY);
                eb.putDouble(40, maxZ);
                eb.putDouble(48, dx);
                eb.putDouble(56, dy);
                eb.putDouble(64, dz);
                for (int i = 0; i < boxCount; i++) {
                    int s = i * 6;
                    int d = i * 48;
                    bb.putDouble(d, boxes6[s]);
                    bb.putDouble(d + 8, boxes6[s + 1]);
                    bb.putDouble(d + 16, boxes6[s + 2]);
                    bb.putDouble(d + 24, boxes6[s + 3]);
                    bb.putDouble(d + 32, boxes6[s + 4]);
                    bb.putDouble(d + 40, boxes6[s + 5]);
                }
                int rc = TickRustNative.nativeCompatSweptAabbVoxels(boxCount, eb, bb, ob);
                if (rc == 1) {
                    return new double[]{ob.getDouble(0), ob.getDouble(8), ob.getDouble(16)};
                }
            }
        }
        return solveSweptAabbJava(minX, minY, minZ, maxX, maxY, maxZ, dx, dy, dz, boxes6, boxCount);
    }

    public static double[] solveSweptAabbJava(
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ,
            double dx, double dy, double dz,
            double[] boxes6,
            int boxCount
    ) {
        if (dy != 0.0) {
            for (int i = 0; i < boxCount; i++) {
                int s = i * 6;
                double bx0 = boxes6[s], by0 = boxes6[s + 1], bz0 = boxes6[s + 2];
                double bx1 = boxes6[s + 3], by1 = boxes6[s + 4], bz1 = boxes6[s + 5];
                if (maxX > bx0 + EPS && minX < bx1 - EPS && maxZ > bz0 + EPS && minZ < bz1 - EPS) {
                    if (dy > 0.0 && maxY <= by0 + EPS) {
                        dy = Math.min(dy, by0 - maxY);
                    } else if (dy < 0.0 && minY >= by1 - EPS) {
                        dy = Math.max(dy, by1 - minY);
                    }
                }
            }
            minY += dy;
            maxY += dy;
        }
        boolean zFirst = Math.abs(dx) < Math.abs(dz);
        if (zFirst) {
            if (dz != 0.0) {
                for (int i = 0; i < boxCount; i++) {
                    int s = i * 6;
                    double bx0 = boxes6[s], by0 = boxes6[s + 1], bz0 = boxes6[s + 2];
                    double bx1 = boxes6[s + 3], by1 = boxes6[s + 4], bz1 = boxes6[s + 5];
                    if (maxX > bx0 + EPS && minX < bx1 - EPS && maxY > by0 + EPS && minY < by1 - EPS) {
                        if (dz > 0.0 && maxZ <= bz0 + EPS) {
                            dz = Math.min(dz, bz0 - maxZ);
                        } else if (dz < 0.0 && minZ >= bz1 - EPS) {
                            dz = Math.max(dz, bz1 - minZ);
                        }
                    }
                }
                minZ += dz;
                maxZ += dz;
            }
            if (dx != 0.0) {
                for (int i = 0; i < boxCount; i++) {
                    int s = i * 6;
                    double bx0 = boxes6[s], by0 = boxes6[s + 1], bz0 = boxes6[s + 2];
                    double bx1 = boxes6[s + 3], by1 = boxes6[s + 4], bz1 = boxes6[s + 5];
                    if (maxY > by0 + EPS && minY < by1 - EPS && maxZ > bz0 + EPS && minZ < bz1 - EPS) {
                        if (dx > 0.0 && maxX <= bx0 + EPS) {
                            dx = Math.min(dx, bx0 - maxX);
                        } else if (dx < 0.0 && minX >= bx1 - EPS) {
                            dx = Math.max(dx, bx1 - minX);
                        }
                    }
                }
            }
        } else {
            if (dx != 0.0) {
                for (int i = 0; i < boxCount; i++) {
                    int s = i * 6;
                    double bx0 = boxes6[s], by0 = boxes6[s + 1], bz0 = boxes6[s + 2];
                    double bx1 = boxes6[s + 3], by1 = boxes6[s + 4], bz1 = boxes6[s + 5];
                    if (maxY > by0 + EPS && minY < by1 - EPS && maxZ > bz0 + EPS && minZ < bz1 - EPS) {
                        if (dx > 0.0 && maxX <= bx0 + EPS) {
                            dx = Math.min(dx, bx0 - maxX);
                        } else if (dx < 0.0 && minX >= bx1 - EPS) {
                            dx = Math.max(dx, bx1 - minX);
                        }
                    }
                }
                minX += dx;
                maxX += dx;
            }
            if (dz != 0.0) {
                for (int i = 0; i < boxCount; i++) {
                    int s = i * 6;
                    double bx0 = boxes6[s], by0 = boxes6[s + 1], bz0 = boxes6[s + 2];
                    double bx1 = boxes6[s + 3], by1 = boxes6[s + 4], bz1 = boxes6[s + 5];
                    if (maxX > bx0 + EPS && minX < bx1 - EPS && maxY > by0 + EPS && minY < by1 - EPS) {
                        if (dz > 0.0 && maxZ <= bz0 + EPS) {
                            dz = Math.min(dz, bz0 - maxZ);
                        } else if (dz < 0.0 && minZ >= bz1 - EPS) {
                            dz = Math.max(dz, bz1 - minZ);
                        }
                    }
                }
            }
        }
        return new double[]{dx, dy, dz};
    }
}
