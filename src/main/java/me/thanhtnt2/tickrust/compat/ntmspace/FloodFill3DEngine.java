package me.thanhtnt2.tickrust.compat.ntmspace;

import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;

import java.nio.ByteBuffer;

public final class FloodFill3DEngine {
    public record FloodResult(int count, boolean leaked, int[] packedCoords) {
    }

    private FloodFill3DEngine() {
    }

    public static FloodResult run(
            int sx, int sy, int sz,
            int ox, int oy, int oz,
            int maxBlocks,
            int maxRadiusSq,
            int mode,
            byte[] grid
    ) {
        if (NativeBridgeLoader.isNativeActive()) {
            int inBytes = 36 + grid.length;
            int outBytes = 8 + Math.min(maxBlocks, sx * sy * sz) * 4;
            try (DirectBufferPool.Lease inL = DirectBufferPool.acquire(inBytes);
                 DirectBufferPool.Lease outL = DirectBufferPool.acquire(outBytes)) {
                ByteBuffer in = inL.buffer();
                ByteBuffer out = outL.buffer();
                in.putInt(0, sx);
                in.putInt(4, sy);
                in.putInt(8, sz);
                in.putInt(12, ox);
                in.putInt(16, oy);
                in.putInt(20, oz);
                in.putInt(24, maxBlocks);
                in.putInt(28, maxRadiusSq);
                in.putInt(32, mode);
                in.position(36);
                in.put(grid);

                int count = TickRustNative.nativeCompatFloodFill3D(in, inBytes, out, outBytes);
                if (count >= 0) {
                    boolean leaked = out.getInt(4) != 0;
                    int[] coords = new int[count];
                    for (int i = 0; i < count; i++) {
                        coords[i] = out.getInt(8 + i * 4);
                    }
                    return new FloodResult(count, leaked, coords);
                }
            }
        }
        return runJava(sx, sy, sz, ox, oy, oz, maxBlocks, maxRadiusSq, mode, grid);
    }

    public static FloodResult runJava(
            int sx, int sy, int sz,
            int ox, int oy, int oz,
            int maxBlocks,
            int maxRadiusSq,
            int mode,
            byte[] grid
    ) {
        int total = sx * sy * sz;
        int strideY = sx * sz;
        int startIdx = ox + sx * oz + strideY * oy;
        int startCell = grid[startIdx] & 0xFF;
        if ((mode == 0 && startCell == 1) || (mode == 1 && (startCell & 0x40) != 0)) {
            return new FloodResult(0, false, new int[0]);
        }
        boolean[] visited = new boolean[total];
        int[] queue = new int[Math.min(total, maxBlocks + 1)];
        int head = 0, tail = 0;
        visited[startIdx] = true;
        queue[tail++] = startIdx;
        boolean leaked = false;

        int[][] dirs = {
                {1, 0, 0, 1, 2},
                {-1, 0, 0, 2, 1},
                {0, 1, 0, 4, 8},
                {0, -1, 0, 8, 4},
                {0, 0, 1, 16, 32},
                {0, 0, -1, 32, 16}
        };

        while (head < tail) {
            int cur = queue[head++];
            int curCell = grid[cur] & 0xFF;
            if ((mode == 0 && curCell == 2) || (mode == 1 && (curCell & 0x80) != 0)) {
                leaked = true;
                break;
            }
            int cy = cur / strideY;
            int rem = cur % strideY;
            int cz = rem / sx;
            int cx = rem % sx;
            for (int[] d : dirs) {
                if (mode == 1 && (curCell & d[3]) != 0) {
                    continue;
                }
                int nx = cx + d[0];
                int ny = cy + d[1];
                int nz = cz + d[2];
                if (nx < 0 || nx >= sx || ny < 0 || ny >= sy || nz < 0 || nz >= sz) {
                    leaked = true;
                    break;
                }
                if (maxRadiusSq > 0) {
                    int rx = nx - ox, ry = ny - oy, rz = nz - oz;
                    if (rx * rx + ry * ry + rz * rz > maxRadiusSq) {
                        leaked = true;
                        break;
                    }
                }
                int nidx = nx + sx * nz + strideY * ny;
                if (visited[nidx]) {
                    continue;
                }
                int ncell = grid[nidx] & 0xFF;
                if (mode == 0) {
                    if (ncell == 1) continue;
                } else if ((ncell & 0x40) != 0 || (ncell & d[4]) != 0) {
                    continue;
                }
                visited[nidx] = true;
                if (tail > maxBlocks) {
                    leaked = true;
                    break;
                }
                queue[tail++] = nidx;
            }
            if (leaked) {
                break;
            }
        }
        if (leaked) {
            return new FloodResult(0, true, new int[0]);
        }
        int[] packed = new int[tail];
        for (int i = 0; i < tail; i++) {
            int cidx = queue[i];
            int cy = cidx / strideY;
            int rem = cidx % strideY;
            int cz = rem / sx;
            int cx = rem % sx;
            packed[i] = cx | (cy << 10) | (cz << 20);
        }
        return new FloodResult(tail, false, packed);
    }
}
