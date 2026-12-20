package me.thanhtnt2.tickrust.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.PinnedDirectBuffer;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.NodeEvaluator;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;

import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

public final class CoreAStarEngine {
    private static final int MAX_OUTPUT_NODES = 1024;
    private static final int NODE_RECORD_BYTES = 16;
    private static final int OUTPUT_BYTES = MAX_OUTPUT_NODES * NODE_RECORD_BYTES;
    private static final int MAX_TARGETS = 8;
    private static final int TARGETS_BYTES = MAX_TARGETS * 12;
    private static final float MAX_RANGE = 64.0f;
    private static final int MAX_DY = 32;
    private static final int HDR_SLOT_ASTAR = 0;

    private static final int MEMO_SLOTS = 512;
    private static final int MEMO_MASK = MEMO_SLOTS - 1;
    private static final long MEMO_TTL_TICKS = 20L;

    private static final ThreadLocal<PinnedDirectBuffer> OUT_BUF =
            ThreadLocal.withInitial(() -> new PinnedDirectBuffer(OUTPUT_BYTES));
    private static final ThreadLocal<PinnedDirectBuffer> TARGETS_BUF =
            ThreadLocal.withInitial(() -> new PinnedDirectBuffer(4096));

    private record LastMemo(WeakReference<ServerLevel> levelRef, LevelPathMemo memo) {
    }

    private static final Map<ServerLevel, LevelPathMemo> LEVEL_MEMOS = new WeakHashMap<>();
    private static volatile LastMemo lastMemoCache;

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_ASTAR_PATHFINDING, CoreAStarEngine::clearAll);
        RuntimeFlags.registerNativeDisableCallback(CoreAStarEngine::releaseBuffers);
    }

    private CoreAStarEngine() {
    }

    public static void releaseBuffers() {
        OUT_BUF.get().release();
        TARGETS_BUF.get().release();
    }

    public static void onLevelUnload(ServerLevel level) {
        synchronized (LEVEL_MEMOS) {
            LEVEL_MEMOS.remove(level);
            LastMemo cached = lastMemoCache;
            if (cached != null && cached.levelRef().get() == level) {
                lastMemoCache = null;
            }
        }
    }

    public static void clearAll() {
        releaseBuffers();
        synchronized (LEVEL_MEMOS) {
            LEVEL_MEMOS.clear();
            lastMemoCache = null;
        }
    }

    public static boolean isMemoizedNegativePath(
            Level level,
            Mob mob,
            Set<BlockPos> targets,
            float maxRange,
            int accuracy,
            NodeEvaluator evaluator
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_ASTAR_PATHFINDING)) {
            return false;
        }
        if (!(level instanceof ServerLevel serverLevel) || mob == null || targets == null || targets.size() != 1) {
            return false;
        }
        if (evaluator == null || evaluator.getClass() != WalkNodeEvaluator.class) {
            return false;
        }
        if (mob.getBbWidth() >= 1.0f || mob.getBbHeight() >= 2.0f || maxRange <= 0.0f || maxRange > MAX_RANGE) {
            return false;
        }
        BlockPos target = targets.iterator().next();
        if (target == null) {
            return false;
        }
        LevelPathMemo memo = getExistingMemo(serverLevel);
        if (memo == null) {
            return false;
        }
        BlockPos start = mob.blockPosition();
        int mobFlags = buildMobFlags(mob, evaluator);
        int rangeInt = Math.max(4, Math.min(64, (int) Math.ceil(maxRange)));
        long epochHash = CoreVoxelGridBridge.computeRegionEpochHash(
                serverLevel, start.getX(), start.getY(), start.getZ(),
                target.getX(), target.getY(), target.getZ()
        );
        return memo.isNegativeHit(
                serverLevel.getGameTime(),
                mobFlags,
                start.asLong(),
                target.asLong(),
                Math.max(0, accuracy),
                rangeInt,
                epochHash
        );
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
        if (targets == null || targets.isEmpty() || targets.size() > MAX_TARGETS) {
            return null;
        }
        if (mob.getBbWidth() >= 1.0f || mob.getBbHeight() >= 2.0f || maxRange <= 0.0f || maxRange > MAX_RANGE) {
            return null;
        }
        if (!(mob.level() instanceof ServerLevel serverLevel) || !NativeBridgeLoader.isNativeActive()) {
            return null;
        }
        if (mob.getPathfindingMalus(PathType.WALKABLE) != 0.0f) {
            return null;
        }

        BlockPos start = mob.blockPosition();
        int rangeInt = Math.max(4, Math.min(64, (int) Math.ceil(maxRange)));
        int targetCount = targets.size();
        BlockPos[] targetArr = new BlockPos[targetCount];
        int ti = 0;
        for (BlockPos t : targets) {
            if (t == null) {
                return null;
            }
            int dx = Math.abs(t.getX() - start.getX());
            int dy = Math.abs(t.getY() - start.getY());
            int dz = Math.abs(t.getZ() - start.getZ());
            if (dx > rangeInt || dz > rangeInt || dy > MAX_DY) {
                return null;
            }
            targetArr[ti++] = t;
        }

        int mobFlags = buildMobFlags(mob, evaluator);
        int clampedAccuracy = Math.max(0, accuracy);
        int maxFallDist = Math.max(0, Math.min(16, mob.getMaxFallDistance()));
        long epochHash = targetCount == 1
                ? CoreVoxelGridBridge.computeRegionEpochHash(
                        serverLevel, start.getX(), start.getY(), start.getZ(),
                        targetArr[0].getX(), targetArr[0].getY(), targetArr[0].getZ())
                : 0L;

        if (targetCount == 1) {
            LevelPathMemo memo = getExistingMemo(serverLevel);
            if (memo != null && memo.isNegativeHit(
                    serverLevel.getGameTime(), mobFlags, start.asLong(), targetArr[0].asLong(),
                    clampedAccuracy, rangeInt, epochHash)) {
                return null;
            }
        }

        boolean telemetry = RuntimeFlags.isTelemetryEnabled();
        long t0 = telemetry ? System.nanoTime() : 0L;

        int status;
        List<Node> nodes = null;
        BlockPos chosenTarget = targetArr[0];
        boolean reached = false;

        try (PinnedDirectBuffer.Lease targetsLease = TARGETS_BUF.get().acquire(TARGETS_BYTES);
             PinnedDirectBuffer.Lease outLease = OUT_BUF.get().acquire(OUTPUT_BYTES)) {
            ByteBuffer tBuf = targetsLease.buffer();
            for (int i = 0; i < targetCount; i++) {
                int off = i * 12;
                tBuf.putInt(off, targetArr[i].getX());
                tBuf.putInt(off + 4, targetArr[i].getY());
                tBuf.putInt(off + 8, targetArr[i].getZ());
            }
            ByteBuffer out = outLease.buffer();
            status = CoreVoxelGridBridge.solveBitAStar(
                    serverLevel,
                    start.getX(),
                    start.getY(),
                    start.getZ(),
                    tBuf,
                    targetCount,
                    Math.max(64, maxVisitedNodes),
                    rangeInt,
                    clampedAccuracy,
                    maxFallDist,
                    mobFlags,
                    out,
                    OUTPUT_BYTES
            );

            if (status > 0) {
                int count = status & 0xFFFF;
                int bestIdx = (status >>> 24) & 0x7;
                reached = (status & 0x4000_0000) != 0;
                if (bestIdx < targetCount) {
                    chosenTarget = targetArr[bestIdx];
                }
                if (count > 0 && count <= MAX_OUTPUT_NODES) {
                    nodes = new ArrayList<>(count);
                    for (int i = 0; i < count; i++) {
                        int off = i * NODE_RECORD_BYTES;
                        Node node = new Node(out.getInt(off), out.getInt(off + 4), out.getInt(off + 8));
                        node.type = decodeNodeType(out.getInt(off + 12));
                        nodes.add(node);
                    }
                }
            }
        }

        if (telemetry) {
            long dt = System.nanoTime() - t0;
            CoreBlockEntityClusterEngine.recordModuleCall(
                    TickRustModuleId.CORE_ASTAR_PATHFINDING,
                    status > 0 || status == -1,
                    status == TickRustNative.STATUS_FALLBACK_JAVA,
                    status == -1,
                    dt,
                    HDR_SLOT_ASTAR
            );
        }

        if (status == -1 && targetCount == 1) {
            getOrCreateMemo(serverLevel).recordNegative(
                    serverLevel.getGameTime(), mobFlags, start.asLong(), targetArr[0].asLong(),
                    clampedAccuracy, rangeInt, epochHash
            );
            return null;
        }
        if (nodes == null || nodes.isEmpty()) {
            return null;
        }
        return new Path(nodes, chosenTarget, reached);
    }

    private static int buildMobFlags(Mob mob, NodeEvaluator evaluator) {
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
        return mobFlags;
    }

    private static PathType decodeNodeType(int code) {
        return switch (code) {
            case 1 -> PathType.WATER;
            case 2 -> PathType.DANGER_FIRE;
            case 3 -> PathType.OPEN;
            default -> PathType.WALKABLE;
        };
    }

    private static LevelPathMemo getExistingMemo(ServerLevel level) {
        LastMemo cached = lastMemoCache;
        if (cached != null && cached.levelRef().get() == level) {
            return cached.memo();
        }
        synchronized (LEVEL_MEMOS) {
            LevelPathMemo m = LEVEL_MEMOS.get(level);
            if (m != null) {
                lastMemoCache = new LastMemo(new WeakReference<>(level), m);
            }
            return m;
        }
    }

    private static LevelPathMemo getOrCreateMemo(ServerLevel level) {
        LevelPathMemo existing = getExistingMemo(level);
        if (existing != null) {
            return existing;
        }
        synchronized (LEVEL_MEMOS) {
            LevelPathMemo m = LEVEL_MEMOS.computeIfAbsent(level, k -> new LevelPathMemo());
            lastMemoCache = new LastMemo(new WeakReference<>(level), m);
            return m;
        }
    }

    private static final class LevelPathMemo {
        private final long[] startPos = new long[MEMO_SLOTS];
        private final long[] targetPos = new long[MEMO_SLOTS];
        private final long[] epochHashes = new long[MEMO_SLOTS];
        private final long[] ticks = new long[MEMO_SLOTS];
        private final int[] packedParams = new int[MEMO_SLOTS];

        LevelPathMemo() {
            Arrays.fill(ticks, Long.MIN_VALUE);
        }

        private static int slotIndex(int params, long start, long target) {
            long h = start * 0x9E37_79B9_7F4A_7C15L ^ target * 0xBF58_476D_1CE4_E5B9L ^ ((long) params * 0x94D0_49BB_1331_11EBL);
            return (int) ((h ^ (h >>> 32)) & MEMO_MASK);
        }

        private static int packParams(int mobFlags, int accuracy, int rangeInt) {
            return (mobFlags & 0xFF) | ((accuracy & 0xFF) << 8) | ((rangeInt & 0xFF) << 16);
        }

        boolean isNegativeHit(
                long nowTick, int mobFlags, long start, long target, int accuracy, int rangeInt, long epochHash
        ) {
            int params = packParams(mobFlags, accuracy, rangeInt);
            int idx = slotIndex(params, start, target);
            long t = ticks[idx];
            if (t == Long.MIN_VALUE || nowTick - t > MEMO_TTL_TICKS || nowTick < t) {
                return false;
            }
            return packedParams[idx] == params
                    && startPos[idx] == start
                    && targetPos[idx] == target
                    && epochHashes[idx] == epochHash;
        }

        void recordNegative(
                long nowTick, int mobFlags, long start, long target, int accuracy, int rangeInt, long epochHash
        ) {
            int params = packParams(mobFlags, accuracy, rangeInt);
            int idx = slotIndex(params, start, target);
            startPos[idx] = start;
            targetPos[idx] = target;
            epochHashes[idx] = epochHash;
            packedParams[idx] = params;
            ticks[idx] = nowTick;
        }
    }
}
