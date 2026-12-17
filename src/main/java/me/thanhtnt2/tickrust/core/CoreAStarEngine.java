package me.thanhtnt2.tickrust.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.NodeEvaluator;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

public final class CoreAStarEngine {
    private static final PathType[] PATH_TYPES = PathType.values();
    private static final int MAX_LOCAL_XZ = 64;
    private static final int MAX_LOCAL_Y = 24;
    private static final int MAX_OUTPUT_NODES = 1024;

    private CoreAStarEngine() {
    }

    public static Path tryFindPath(
            PathNavigationRegion region,
            Mob mob,
            Set<BlockPos> targets,
            float maxRange,
            int accuracy,
            int maxVisitedNodes,
            NodeEvaluator evaluator
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_ASTAR_PATHFINDING)) {
            return null;
        }
        if (evaluator == null || evaluator.getClass() != WalkNodeEvaluator.class) {
            return null;
        }
        if (targets == null || targets.isEmpty() || targets.size() > 64) {
            return null;
        }
        if (mob.getBbWidth() > 1.0f || mob.getBbHeight() > 2.1f || maxRange <= 0.0f || maxRange > 32.0f) {
            return null;
        }
        if (!NativeBridgeLoader.isNativeActive()) {
            return null;
        }

        BlockPos start = mob.blockPosition();
        int minX = start.getX();
        int maxX = start.getX();
        int minY = start.getY();
        int maxY = start.getY();
        int minZ = start.getZ();
        int maxZ = start.getZ();
        BlockPos primaryTarget = null;
        for (BlockPos t : targets) {
            if (primaryTarget == null) {
                primaryTarget = t;
            }
            if (t.getX() < minX) minX = t.getX();
            if (t.getX() > maxX) maxX = t.getX();
            if (t.getY() < minY) minY = t.getY();
            if (t.getY() > maxY) maxY = t.getY();
            if (t.getZ() < minZ) minZ = t.getZ();
            if (t.getZ() > maxZ) maxZ = t.getZ();
        }
        if (primaryTarget == null) {
            return null;
        }

        int padXZ = 4;
        int padY = 3;
        minX -= padXZ;
        maxX += padXZ;
        minY -= padY;
        maxY += padY;
        minZ -= padXZ;
        maxZ += padXZ;

        int sx = maxX - minX + 1;
        int sy = maxY - minY + 1;
        int sz = maxZ - minZ + 1;
        if (sx > MAX_LOCAL_XZ || sy > MAX_LOCAL_Y || sz > MAX_LOCAL_XZ) {
            return null;
        }
        int totalCells = sx * sy * sz;
        int targetCount = targets.size();
        int headerAndTargets = 144 + targetCount * 12;
        int inBytes = headerAndTargets + totalCells;
        int outBytes = 8 + MAX_OUTPUT_NODES * 12;

        evaluator.prepare(region, mob);
        try (DirectBufferPool.Lease inLease = DirectBufferPool.acquire(inBytes);
             DirectBufferPool.Lease outLease = DirectBufferPool.acquire(outBytes)) {
            ByteBuffer in = inLease.buffer();
            ByteBuffer out = outLease.buffer();

            in.putInt(0, sx);
            in.putInt(4, sy);
            in.putInt(8, sz);
            in.putInt(12, start.getX() - minX);
            in.putInt(16, start.getY() - minY);
            in.putInt(20, start.getZ() - minZ);
            in.putInt(24, targetCount);
            in.putInt(28, Math.max(64, maxVisitedNodes));
            in.putFloat(32, maxRange);
            int flags = 0;
            if (evaluator.canOpenDoors()) flags |= 1;
            if (evaluator.canFloat()) flags |= 2;
            in.putInt(36, flags);

            int malusCount = Math.min(26, PATH_TYPES.length);
            for (int i = 0; i < 26; i++) {
                float m = i < malusCount ? mob.getPathfindingMalus(PATH_TYPES[i]) : -1.0f;
                in.putFloat(40 + i * 4, m);
            }

            int ti = 0;
            for (BlockPos t : targets) {
                int off = 144 + ti * 12;
                in.putInt(off, t.getX() - minX);
                in.putInt(off + 4, t.getY() - minY);
                in.putInt(off + 8, t.getZ() - minZ);
                ti++;
            }

            int strideY = sx * sz;
            for (int ly = 0; ly < sy; ly++) {
                int wy = minY + ly;
                int yBase = headerAndTargets + ly * strideY;
                for (int lz = 0; lz < sz; lz++) {
                    int wz = minZ + lz;
                    int zBase = yBase + lz * sx;
                    for (int lx = 0; lx < sx; lx++) {
                        int wx = minX + lx;
                        PathType pt = evaluator.getPathType(mob, new BlockPos(wx, wy, wz));
                        in.put(zBase + lx, (byte) (pt != null ? pt.ordinal() : 0));
                    }
                }
            }

            int count = TickRustNative.nativeCoreSolveAStar(in, inBytes, out, outBytes);
            if (count <= 0) {
                return null;
            }
            boolean reached = out.getInt(4) != 0;
            List<Node> nodes = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                int off = 8 + i * 12;
                int nx = minX + out.getInt(off);
                int ny = minY + out.getInt(off + 4);
                int nz = minZ + out.getInt(off + 8);
                Node node = new Node(nx, ny, nz);
                node.type = PathType.WALKABLE;
                nodes.add(node);
            }
            return new Path(nodes, primaryTarget, reached);
        } finally {
            evaluator.done();
        }
    }

    public static int solveFlatGridJava(
            int sx, int sy, int sz,
            int startX, int startY, int startZ,
            int targetX, int targetY, int targetZ,
            float[] malus,
            byte[] grid,
            int maxVisited,
            float maxRange,
            int[] outCoords
    ) {
        int total = sx * sy * sz;
        int strideY = sx * sz;
        int startIdx = startX + sx * startZ + strideY * startY;
        float[] g = new float[total];
        Arrays.fill(g, Float.POSITIVE_INFINITY);
        int[] parent = new int[total];
        Arrays.fill(parent, -1);
        boolean[] closed = new boolean[total];

        g[startIdx] = 0.0f;
        int[] openIdx = new int[total];
        float[] openF = new float[total];
        int openSize = 0;
        float startH = Math.abs(startX - targetX) + Math.abs(startY - targetY) + Math.abs(startZ - targetZ);
        openIdx[openSize] = startIdx;
        openF[openSize] = startH * 1.5f;
        openSize++;

        int bestIdx = startIdx;
        float bestH = startH;
        int visited = 0;
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

        while (openSize > 0) {
            int minPos = 0;
            float minVal = openF[0];
            for (int i = 1; i < openSize; i++) {
                if (openF[i] < minVal) {
                    minVal = openF[i];
                    minPos = i;
                }
            }
            int cidx = openIdx[minPos];
            openSize--;
            openIdx[minPos] = openIdx[openSize];
            openF[minPos] = openF[openSize];
            if (closed[cidx]) continue;
            closed[cidx] = true;
            visited++;

            int cy = cidx / strideY;
            int rem = cidx % strideY;
            int cz = rem / sx;
            int cx = rem % sx;
            float ch = Math.abs(cx - targetX) + Math.abs(cy - targetY) + Math.abs(cz - targetZ);
            if (ch < bestH) {
                bestH = ch;
                bestIdx = cidx;
            }
            if (ch <= 0.001f || visited >= maxVisited) {
                break;
            }

            float curG = g[cidx];
            for (int[] d : dirs) {
                int nx = cx + d[0];
                int nz = cz + d[1];
                if (nx < 0 || nx >= sx || nz < 0 || nz >= sz) continue;
                int nidx = nx + sx * nz + strideY * cy;
                if (closed[nidx]) continue;
                int pt = grid[nidx] & 0xFF;
                if (pt == 0 || pt >= malus.length || malus[pt] < 0.0f) continue;
                float dist = (float) Math.hypot(nx - startX, Math.hypot(cy - startY, nz - startZ));
                if (dist > maxRange) continue;
                float tg = curG + 1.0f + malus[pt];
                if (tg < g[nidx]) {
                    g[nidx] = tg;
                    parent[nidx] = cidx;
                    float h = Math.abs(nx - targetX) + Math.abs(cy - targetY) + Math.abs(nz - targetZ);
                    openIdx[openSize] = nidx;
                    openF[openSize] = tg + h * 1.5f;
                    openSize++;
                }
            }
        }

        int[] rev = new int[total];
        int len = 0;
        int cur = bestIdx;
        while (cur != -1 && len < total) {
            rev[len++] = cur;
            if (cur == startIdx) break;
            cur = parent[cur];
        }
        int outLen = Math.min(len, outCoords.length / 3);
        for (int i = 0; i < outLen; i++) {
            int cidx = rev[len - 1 - i];
            int cy = cidx / strideY;
            int rem = cidx % strideY;
            int cz = rem / sx;
            int cx = rem % sx;
            outCoords[i * 3] = cx;
            outCoords[i * 3 + 1] = cy;
            outCoords[i * 3 + 2] = cz;
        }
        return outLen;
    }
}
