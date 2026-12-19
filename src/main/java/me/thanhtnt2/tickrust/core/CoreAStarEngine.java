package me.thanhtnt2.tickrust.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.PinnedDirectBuffer;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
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
    private static final int MAX_OUTPUT_NODES = 1024;
    private static final int OUTPUT_BYTES = MAX_OUTPUT_NODES * 12;
    private static final int HDR_SLOT_ASTAR = 0;

    private static final ThreadLocal<PinnedDirectBuffer> OUT_BUF =
            ThreadLocal.withInitial(() -> new PinnedDirectBuffer(OUTPUT_BYTES));

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_ASTAR_PATHFINDING, CoreAStarEngine::releaseBuffers);
        RuntimeFlags.registerNativeDisableCallback(CoreAStarEngine::releaseBuffers);
    }

    private CoreAStarEngine() {
    }

    public static void releaseBuffers() {
        OUT_BUF.get().release();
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
        if (targets == null || targets.size() != 1) {
            return null;
        }
        if (mob.getBbWidth() > 1.0f || mob.getBbHeight() > 2.1f || maxRange <= 0.0f || maxRange > 48.0f) {
            return null;
        }
        if (!(mob.level() instanceof ServerLevel serverLevel) || !NativeBridgeLoader.isNativeActive()) {
            return null;
        }
        if (mob.getPathfindingMalus(PathType.WALKABLE) != 0.0f) {
            return null;
        }

        BlockPos start = mob.blockPosition();
        BlockPos target = targets.iterator().next();
        if (target == null) {
            return null;
        }
        int dx = Math.abs(target.getX() - start.getX());
        int dy = Math.abs(target.getY() - start.getY());
        int dz = Math.abs(target.getZ() - start.getZ());
        int rangeInt = Math.max(4, (int) Math.ceil(maxRange));
        if (dx > rangeInt || dz > rangeInt || dy > 24) {
            return null;
        }

        int mobFlags = 0;
        if (evaluator.canOpenDoors()) {
            mobFlags |= 1 << 0;
        }
        float waterMalus = mob.getPathfindingMalus(PathType.WATER);
        if (evaluator.canFloat() && waterMalus >= 0.0f) {
            mobFlags |= 1 << 1;
        }
        if (mob.getBbHeight() > 1.0f) {
            mobFlags |= 1 << 4;
        }
        if (mob.fireImmune()) {
            mobFlags |= 1 << 5;
        }

        boolean telemetry = RuntimeFlags.isTelemetryEnabled();
        long t0 = telemetry ? System.nanoTime() : 0L;

        ByteBuffer out = OUT_BUF.get().ensureCapacity(OUTPUT_BYTES);
        int count = CoreVoxelGridBridge.solveAStar(
                serverLevel,
                start.getX(),
                start.getY(),
                start.getZ(),
                target.getX(),
                target.getY(),
                target.getZ(),
                Math.max(64, maxVisitedNodes),
                rangeInt,
                mobFlags,
                out,
                OUTPUT_BYTES
        );
        if (telemetry) {
            long dt = System.nanoTime() - t0;
            CoreBlockEntityClusterEngine.recordModuleCall(
                    TickRustModuleId.CORE_ASTAR_PATHFINDING,
                    count > 0,
                    count == TickRustNative.STATUS_FALLBACK_JAVA,
                    false,
                    dt,
                    HDR_SLOT_ASTAR
            );
        }
        if (count <= 0) {
            return null;
        }
        List<Node> nodes = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int off = i * 12;
            Node node = new Node(out.getInt(off), out.getInt(off + 4), out.getInt(off + 8));
            node.type = PathType.WALKABLE;
            nodes.add(node);
        }
        Node last = nodes.get(count - 1);
        boolean reached = Math.abs(last.x - target.getX()) <= accuracy
                && Math.abs(last.y - target.getY()) <= accuracy
                && Math.abs(last.z - target.getZ()) <= accuracy;
        return new Path(nodes, target, reached);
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
