package me.thanhtnt2.tickrust.compat.flowingfluids;

import it.unimi.dsi.fastutil.Pair;
import it.unimi.dsi.fastutil.shorts.Short2BooleanOpenHashMap;
import it.unimi.dsi.fastutil.shorts.Short2IntOpenHashMap;
import it.unimi.dsi.fastutil.shorts.Short2ObjectOpenHashMap;
import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DirectionalBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import traben.flowing_fluids.FFChunkCachedReader;
import traben.flowing_fluids.FFFlowListenerLevel;
import traben.flowing_fluids.FFFluidUtils;
import traben.flowing_fluids.FFWaterlogging;
import traben.flowing_fluids.FlowingFluids;
import traben.flowing_fluids.config.FFConfig;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class FFTickFastPath {
    private static final Direction[] HORIZONTAL_DIRS = new Direction[] {
            Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST
    };
    private static final int[] DX = new int[] { 0, 1, 0, -1 };
    private static final int[] DZ = new int[] { -1, 0, 1, 0 };
    private static final byte[][] HORIZONTAL_PERMS = buildHorizontalPerms();

    private static final MethodHandle NRT_IS_BLOCKED = resolveNoRandomTicks();
    private static final MethodHandle SPREAD_TO = resolveSpreadTo();
    private static final ThreadLocal<PureJavaScratch> SCRATCH = ThreadLocal.withInitial(PureJavaScratch::new);

    static {
        TickRust.registerUnloadHook(SCRATCH::remove);
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_FLOWING_FLUIDS, SCRATCH::remove);
    }

    private FFTickFastPath() {
    }

    public static boolean tryFastTick(
            FlowingFluid fluid,
            Level level,
            BlockPos pos,
            FluidState fluidState,
            int dropOff,
            int slopeFindDist
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS)) {
            return false;
        }
        if (!(level instanceof ServerLevel serverLevel) || FFRustWorldBridge.isForeignSubLevel(serverLevel)) {
            return false;
        }
        if (isBlockedByNoRandomTicks(fluid)) {
            return false;
        }
        FFConfig cfg = FlowingFluids.config;
        if (!cfg.enableMod || !cfg.isFluidAllowed(fluidState)) {
            return false;
        }
        if (FlowingFluids.pistonTick || FlowingFluids.debug_killFluidUpdatesUntilTime > 0L) {
            return false;
        }
        if (cfg.dontTickAtLocation(pos, serverLevel)) {
            serverLevel.scheduleTick(pos, fluid, 200 + serverLevel.random.nextInt(200));
            return true;
        }
        if (SPREAD_TO == null || !FFFluidCaches.isStandardFlowingFluid(fluid)) {
            return false;
        }

        int origAmount = fluidState.getAmount();
        if (origAmount <= 0) {
            return false;
        }
        BlockState currentState = serverLevel.getBlockState(pos);
        if (!(currentState.getBlock() instanceof LiquidBlock) || currentState.hasBlockEntity()) {
            return false;
        }

        BlockPos belowPos = pos.below();
        BlockState belowState = serverLevel.getBlockState(belowPos);
        Fluid canonical = FFFluidUtils.sourceOf(fluid);
        int belowVoxel = FFRustWorldBridge.encodeVoxel(belowState, canonical) & 0xFF;
        if ((belowVoxel & FFRustWorldBridge.VOXEL_FALLBACK) != 0) {
            return false;
        }
        int belowAmt = (belowVoxel & FFRustWorldBridge.VOXEL_SIMPLE_LIQUID) != 0 ? (belowVoxel & 0x0F) : 0;
        boolean canFlowDown = (belowVoxel == FFRustWorldBridge.VOXEL_AIR)
                || ((belowVoxel & FFRustWorldBridge.VOXEL_SIMPLE_LIQUID) != 0 && belowAmt < 8);
        if (canFlowDown && cfg.easyPistonPump && cfg.enablePistonPushing) {
            BlockState below2 = serverLevel.getBlockState(belowPos.below());
            if (below2.is(Blocks.MOVING_PISTON) && below2.getValue(DirectionalBlock.FACING) == Direction.UP) {
                return false;
            }
        }

        // Pre-solve sideways slope before any world mutation so 0x80 partial blocks can fall through cleanly.
        int preSolvedDir = Integer.MIN_VALUE;
        BlockState aboveStateCached = null;
        boolean checkedAbove = false;
        if (!canFlowDown) {
            boolean maybePressure = (origAmount == 8 && currentState.liquid());
            if (maybePressure) {
                aboveStateCached = serverLevel.getBlockState(pos.above());
                checkedAbove = true;
                maybePressure = aboveStateCached.liquid();
            }
            if (!maybePressure && (origAmount > dropOff || cfg.flowToEdges)) {
                boolean onlyFindDrops = origAmount <= dropOff;
                int queryAmt = onlyFindDrops ? 1 : origAmount;
                int permIndex = serverLevel.random.nextInt(24);
                preSolvedDir = solveSlopeFast(serverLevel, pos, canonical, queryAmt, slopeFindDist, onlyFindDrops, permIndex);
                if (preSolvedDir == FFRustWorldBridge.STATUS_FALLBACK_JAVA) {
                    return false;
                }
            }
        }

        int seaLevel = FFFluidUtils.seaLevel(serverLevel);
        boolean inInfiniteBiome = false;
        if (isWaterTagged(fluidState)
                && FFFluidUtils.isWithinInfiniteBiomeHeights(seaLevel, pos.getY())
                && serverLevel.getBrightness(LightLayer.SKY, pos) > 0) {
            inInfiniteBiome = FFFluidUtils.matchInfiniteBiomes(serverLevel.getBiome(pos));
        }
        boolean infiniteNonConsume = inInfiniteBiome
                && seaLevel != pos.getY()
                && serverLevel.getRandom().nextFloat() < cfg.infiniteWaterBiomeNonConsumeChance;

        boolean hasListeners = !((FFFlowListenerLevel) serverLevel).ff$getFlowListenerPositions().isEmpty();
        List<Pair<BlockPos, Direction>> listenerEvents = hasListeners ? new ArrayList<>(2) : null;
        boolean flowedDown = false;
        int remainingAmount = origAmount;

        FlowingFluids.isManeuveringFluids = true;
        try {
            if (canFlowDown) {
                int transfer = Math.min(8 - belowAmt, origAmount);
                if (transfer > 0) {
                    int newBelow = belowAmt + transfer;
                    int newSelf = origAmount - transfer;
                    setOrRemoveFluid(fluid, serverLevel, pos, newSelf, currentState, Direction.DOWN);
                    spreadToSimple(fluid, serverLevel, belowPos, belowState, Direction.DOWN, newBelow);
                    remainingAmount = newSelf;
                    if (hasListeners) {
                        listenerEvents.add(Pair.of(pos, Direction.DOWN));
                    }
                    flowedDown = true;
                }
            }

            if (remainingAmount > 0) {
                if (remainingAmount == 8 && currentState.liquid()) {
                    BlockPos abovePos = pos.above();
                    BlockState aboveState = checkedAbove ? aboveStateCached : serverLevel.getBlockState(abovePos);
                    if (aboveState.liquid()) {
                        FluidState aboveFs = aboveState.getFluidState();
                        int aboveAmt = aboveFs.getAmount();
                        if (aboveAmt > 0 && aboveFs.getType() instanceof FlowingFluid aboveFlowing) {
                            boolean fitOk = (aboveState.getBlock() instanceof LiquidBlock
                                    && !aboveState.hasBlockEntity()
                                    && FFFluidCaches.isStandardFlowingFluid(aboveFlowing))
                                    || FFFluidUtils.canFluidFlowFromPosToDirectionFitOverride(
                                    aboveFlowing, serverLevel, abovePos, aboveState, Direction.DOWN, pos, currentState);
                            if (fitOk) {
                                Pair<Integer, Runnable> placed = FFFluidUtils.placeConnectedFluidAmountAndPlaceActionAndNotify(
                                        serverLevel, pos, aboveAmt, aboveFlowing, 40, false, true, hasListeners
                                );
                                int leftOver = placed.first().intValue();
                                if (leftOver < aboveAmt) {
                                    Runnable action = placed.second();
                                    if (action != null) {
                                        action.run();
                                    }
                                    if (!infiniteNonConsume) {
                                        FFFluidUtils.setFluidStateAtPosToNewAmount(serverLevel, abovePos, aboveFlowing, leftOver);
                                    }
                                }
                            }
                        }
                    }
                }

                if (remainingAmount > dropOff) {
                    Direction dir = resolveFlowDirection(
                            serverLevel, fluid, pos, fluidState, canonical, remainingAmount, slopeFindDist, false, preSolvedDir
                    );
                    if (dir != null) {
                        applyFlowToSide(serverLevel, pos, fluidState, remainingAmount, currentState, dir);
                        if (hasListeners) {
                            listenerEvents.add(Pair.of(pos, dir));
                        }
                    }
                } else if (cfg.flowToEdges) {
                    Direction dir = resolveFlowDirection(
                            serverLevel, fluid, pos, fluidState, canonical, 1, slopeFindDist, true, preSolvedDir
                    );
                    if (dir != null) {
                        BlockPos targetPos = pos.relative(dir);
                        FFFluidUtils.removeAllFluidAtPos(serverLevel, pos, fluid);
                        spreadToSimple(fluid, serverLevel, targetPos, serverLevel.getBlockState(targetPos), dir, remainingAmount);
                        if (hasListeners) {
                            listenerEvents.add(Pair.of(pos, dir));
                        }
                    }
                }
            }
        } finally {
            try {
                if (inInfiniteBiome) {
                    if (seaLevel == pos.getY()) {
                        int curAmt = serverLevel.getFluidState(pos).getAmount();
                        if (curAmt > 0 && (curAmt <= dropOff
                                || serverLevel.getRandom().nextFloat() < cfg.infiniteWaterBiomeDrainSurfaceChance)) {
                            FluidState belowFs = serverLevel.getFluidState(belowPos);
                            if (belowFs.getAmount() == 8 && belowFs.is(FluidTags.WATER)) {
                                FFFluidUtils.setFluidAmountInPlace(serverLevel, pos, fluid, curAmt - 1);
                            }
                        }
                    } else if (infiniteNonConsume) {
                        serverLevel.setBlock(pos, currentState, 0);
                    }
                }
            } finally {
                FlowingFluids.isManeuveringFluids = false;
                FlowingFluids.pistonTick = false;
            }
        }

        boolean hadListeners = hasListeners && !listenerEvents.isEmpty();
        if (origAmount > 4 && (hadListeners || serverLevel.getFluidState(pos).getAmount() != origAmount)) {
            FFFluidUtils.playFlowSound(serverLevel, pos, fluid);
        }
        if (hadListeners) {
            for (int i = 0; i < listenerEvents.size(); i++) {
                Pair<BlockPos, Direction> ev = listenerEvents.get(i);
                BlockPos evPos = ev.left();
                FFFluidUtils.notifyListeners(
                        serverLevel, evPos, ev.right(), fluid, flowedDown && evPos.equals(pos)
                );
            }
        }
        return true;
    }

    private static Direction resolveFlowDirection(
            ServerLevel level,
            FlowingFluid fluid,
            BlockPos pos,
            FluidState fluidState,
            Fluid canonical,
            int queryAmt,
            int slopeFindDist,
            boolean onlyFindDrops,
            int preSolvedDir
    ) {
        int dirIdx;
        if (preSolvedDir != Integer.MIN_VALUE) {
            dirIdx = preSolvedDir;
        } else {
            int permIndex = level.random.nextInt(24);
            dirIdx = solveSlopeFast(level, pos, canonical, queryAmt, slopeFindDist, onlyFindDrops, permIndex);
        }
        if (dirIdx >= 0 && dirIdx < 4) {
            return HORIZONTAL_DIRS[dirIdx];
        }
        if (dirIdx == -1) {
            return null;
        }
        return findLowestSpreadableFullFallback(level, fluid, pos, fluidState, queryAmt, onlyFindDrops, slopeFindDist);
    }

    private static int solveSlopeFast(
            ServerLevel level,
            BlockPos pos,
            Fluid canonical,
            int myAmount,
            int maxDist,
            boolean onlyFindDrops,
            int permIndex
    ) {
        if (NativeBridgeLoader.isNativeActive()) {
            return FFRustWorldBridge.solveSlope(level, pos, canonical, myAmount, maxDist, onlyFindDrops, permIndex);
        }
        return solveSlopePureJava(level, pos, canonical, myAmount, maxDist, onlyFindDrops, permIndex);
    }

    private static void applyFlowToSide(
            ServerLevel level,
            BlockPos pos,
            FluidState fluidState,
            int myAmount,
            BlockState currentState,
            Direction dir
    ) {
        BlockPos targetPos = pos.relative(dir);
        BlockState targetState = level.getBlockState(targetPos);
        int targetAmt = targetState.getFluidState().getAmount();
        if (FFWaterlogging.isLegacyWaterloggable(targetState)) {
            FFConfig.WaterLogFlowMode mode = FlowingFluids.config.waterLogFlowModeV2.legacyFallback();
            if (mode.blocksFlowIn(false)) {
                return;
            }
            int sum = targetAmt + myAmount;
            if (sum < 8) {
                return;
            }
            FFFluidUtils.setFluidStateAtPosToNewAmount(level, pos, fluidState.getType(), sum - 8);
            FFFluidUtils.setFluidStateAtPosToNewAmount(level, targetPos, fluidState.getType(), 8);
            return;
        }
        int diff = myAmount - targetAmt;
        int half = targetAmt + (diff / 2);
        int newSelfAmt = half;
        int newTargetAmt = (diff % 2 != 0) ? (half + 1) : half;
        FFFluidUtils.setFluidStateAtPosToNewAmount(level, pos, fluidState.getType(), newSelfAmt);
        FFFluidUtils.setFluidStateAtPosToNewAmount(level, targetPos, fluidState.getType(), newTargetAmt);
    }

    private static void setOrRemoveFluid(
            FlowingFluid fluid,
            ServerLevel level,
            BlockPos pos,
            int newAmount,
            BlockState currentState,
            Direction dir
    ) {
        if (newAmount > 0) {
            spreadToSimple(fluid, level, pos, currentState, dir, newAmount);
        } else {
            FFFluidUtils.removeAllFluidAtPos(level, pos, fluid);
        }
    }

    private static void spreadToSimple(
            FlowingFluid fluid,
            ServerLevel level,
            BlockPos pos,
            BlockState state,
            Direction dir,
            int amount
    ) {
        if (FFWaterlogging.isLeveled(state)) {
            FFFluidUtils.setFluidStateAtPosToNewAmount(level, pos, fluid, amount);
            return;
        }
        FluidState fs = FFFluidUtils.getStateForFluidByAmount(fluid, amount);
        try {
            SPREAD_TO.invokeExact(fluid, (LevelAccessor) level, pos, state, dir, fs);
        } catch (Throwable ignored) {
            FFFluidUtils.setFluidStateAtPosToNewAmount(level, pos, fluid, amount);
        }
    }

    private static boolean isWaterTagged(FluidState fluidState) {
        Fluid type = fluidState.getType();
        if (type == Fluids.WATER || type == Fluids.FLOWING_WATER) {
            return true;
        }
        return fluidState.is(FluidTags.WATER);
    }

    private static int solveSlopePureJava(
            ServerLevel level,
            BlockPos origin,
            Fluid canonical,
            int myAmount,
            int maxDist,
            boolean onlyFindDrops,
            int permIndex
    ) {
        if (maxDist > 8) {
            return FFRustWorldBridge.STATUS_FALLBACK_JAVA;
        }
        PureJavaScratch sc = SCRATCH.get();
        int ox = origin.getX();
        int oy = origin.getY();
        int oz = origin.getZ();
        BlockPos.MutableBlockPos mpos = sc.mpos;

        byte[] perm = HORIZONTAL_PERMS[Math.floorMod(permIndex, 24)];
        int[] sortDirs = sc.sortDirs;
        int[] sortAmts = sc.sortAmts;
        int spreadCount = 0;

        for (int i = 0; i < 4; i++) {
            int d = perm[i];
            int nx = ox + DX[d];
            int nz = oz + DZ[d];
            int v = readVoxel(level, mpos, nx, oy, nz, canonical);
            if ((v & FFRustWorldBridge.VOXEL_FALLBACK) != 0) {
                return FFRustWorldBridge.STATUS_FALLBACK_JAVA;
            }
            if (v == FFRustWorldBridge.VOXEL_FULL_SOLID) {
                continue;
            }
            int nAmt = (v == FFRustWorldBridge.VOXEL_AIR) ? 0 : (v & 0x0F);
            if (nAmt >= myAmount) {
                continue;
            }
            int j = spreadCount - 1;
            while (j >= 0 && sortAmts[j] > nAmt) {
                sortDirs[j + 1] = sortDirs[j];
                sortAmts[j + 1] = sortAmts[j];
                j--;
            }
            sortDirs[j + 1] = d;
            sortAmts[j + 1] = nAmt;
            spreadCount++;
        }

        if (spreadCount == 0) {
            return -1;
        }

        boolean hasTwoDrop = onlyFindDrops;
        if (!hasTwoDrop) {
            int threshold = myAmount - 1;
            for (int i = 0; i < spreadCount; i++) {
                if (sortAmts[i] < threshold) {
                    hasTwoDrop = true;
                    break;
                }
            }
        }
        boolean searchMustFindDrop = onlyFindDrops || !hasTwoDrop;
        if (maxDist < 1) {
            return searchMustFindDrop ? -1 : sortDirs[0];
        }

        Arrays.fill(sc.voxelCache, (byte) 0);
        Arrays.fill(sc.downCache, (byte) -1);
        sc.voxelCache[8 * 17 + 8] = (byte) (FFRustWorldBridge.VOXEL_SIMPLE_LIQUID | myAmount);
        sc.downCache[8 * 17 + 8] = 0;

        int bestDir = -1;
        int bestDist = Integer.MAX_VALUE;
        int dropThreshold = myAmount - 1;

        for (int i = 0; i < spreadCount; i++) {
            int d = sortDirs[i];
            int nAmt = sortAmts[i];
            int rx = 8 + DX[d];
            int rz = 8 + DZ[d];
            int dist;
            if (nAmt < dropThreshold) {
                dist = 0;
            } else {
                int down = checkFlowDownCached(level, sc, ox, oy, oz, rx, rz, canonical);
                if (down < 0) {
                    return FFRustWorldBridge.STATUS_FALLBACK_JAVA;
                }
                if (down == 1) {
                    dist = 0;
                } else {
                    dist = bfsSlopePureJava(level, sc, ox, oy, oz, rx, rz, canonical, myAmount, maxDist, bestDist);
                    if (dist == FFRustWorldBridge.STATUS_FALLBACK_JAVA) {
                        return FFRustWorldBridge.STATUS_FALLBACK_JAVA;
                    }
                }
            }
            if ((!searchMustFindDrop || dist <= maxDist) && dist < bestDist) {
                bestDist = dist;
                bestDir = d;
                if (bestDist == 0) {
                    return bestDir;
                }
            }
        }

        if (bestDir == -1 && !searchMustFindDrop) {
            return sortDirs[0];
        }
        return bestDir;
    }

    private static int bfsSlopePureJava(
            ServerLevel level,
            PureJavaScratch sc,
            int ox,
            int oy,
            int oz,
            int startRx,
            int startRz,
            Fluid canonical,
            int myAmount,
            int maxDist,
            int bestDist
    ) {
        int limit = Math.min(maxDist, bestDist - 1);
        if (limit < 2) {
            return 1000;
        }
        int stamp = ++sc.visitStamp;
        if (stamp == 0) {
            Arrays.fill(sc.visited, 0);
            stamp = ++sc.visitStamp;
        }
        int[] visited = sc.visited;
        int[] queue = sc.queue;
        int[] qDist = sc.qDist;

        int startCell = startRz * 17 + startRx;
        visited[8 * 17 + 8] = stamp;
        visited[startCell] = stamp;
        int head = 0;
        int tail = 0;
        queue[tail] = startCell;
        qDist[tail] = 1;
        tail++;

        int dropThreshold = myAmount - 1;

        while (head < tail) {
            int cell = queue[head];
            int curDist = qDist[head];
            head++;
            int nextDist = curDist + 1;
            if (nextDist > limit) {
                continue;
            }
            int crx = cell % 17;
            int crz = cell / 17;
            for (int d = 0; d < 4; d++) {
                int nrx = crx + DX[d];
                int nrz = crz + DZ[d];
                if (nrx < 0 || nrx >= 17 || nrz < 0 || nrz >= 17) {
                    continue;
                }
                int ncell = nrz * 17 + nrx;
                if (visited[ncell] == stamp) {
                    continue;
                }
                int v = readVoxelCached(level, sc, ox, oy, oz, nrx, nrz, canonical);
                if ((v & FFRustWorldBridge.VOXEL_FALLBACK) != 0) {
                    return FFRustWorldBridge.STATUS_FALLBACK_JAVA;
                }
                if (v == FFRustWorldBridge.VOXEL_FULL_SOLID) {
                    visited[ncell] = stamp;
                    continue;
                }
                int nAmt = (v == FFRustWorldBridge.VOXEL_AIR) ? 0 : (v & 0x0F);
                if (nAmt > myAmount) {
                    continue;
                }
                if (nAmt < dropThreshold) {
                    return nextDist;
                }
                int down = checkFlowDownCached(level, sc, ox, oy, oz, nrx, nrz, canonical);
                if (down < 0) {
                    return FFRustWorldBridge.STATUS_FALLBACK_JAVA;
                }
                if (down == 1) {
                    return nextDist;
                }
                visited[ncell] = stamp;
                if (nextDist < limit) {
                    queue[tail] = ncell;
                    qDist[tail] = nextDist;
                    tail++;
                }
            }
        }
        return 1000;
    }

    private static int readVoxelCached(
            ServerLevel level,
            PureJavaScratch sc,
            int ox,
            int oy,
            int oz,
            int rx,
            int rz,
            Fluid canonical
    ) {
        int idx = rz * 17 + rx;
        int cached = sc.voxelCache[idx] & 0xFF;
        if (cached != 0) {
            return cached;
        }
        int v = readVoxel(level, sc.mpos, ox + rx - 8, oy, oz + rz - 8, canonical);
        sc.voxelCache[idx] = (byte) v;
        return v;
    }

    private static int checkFlowDownCached(
            ServerLevel level,
            PureJavaScratch sc,
            int ox,
            int oy,
            int oz,
            int rx,
            int rz,
            Fluid canonical
    ) {
        int idx = rz * 17 + rx;
        byte cached = sc.downCache[idx];
        if (cached >= 0) {
            return cached;
        }
        int v = readVoxel(level, sc.mpos, ox + rx - 8, oy - 1, oz + rz - 8, canonical);
        if ((v & FFRustWorldBridge.VOXEL_FALLBACK) != 0) {
            return -1;
        }
        byte res = (v == FFRustWorldBridge.VOXEL_AIR
                || ((v & FFRustWorldBridge.VOXEL_SIMPLE_LIQUID) != 0 && (v & 0x0F) < 8)) ? (byte) 1 : (byte) 0;
        sc.downCache[idx] = res;
        return res;
    }

    private static int readVoxel(
            ServerLevel level,
            BlockPos.MutableBlockPos mpos,
            int bx,
            int by,
            int bz,
            Fluid canonical
    ) {
        if (!level.isLoaded(mpos.set(bx, by, bz))) {
            return FFRustWorldBridge.VOXEL_FALLBACK;
        }
        return FFRustWorldBridge.encodeVoxel(level.getBlockState(mpos), canonical) & 0xFF;
    }

    private static Direction findLowestSpreadableFullFallback(
            ServerLevel level,
            FlowingFluid fluid,
            BlockPos pos,
            FluidState fluidState,
            int amount,
            boolean onlyFindDrops,
            int maxDist
    ) {
        Short2ObjectOpenHashMap<BlockState> posCache = new Short2ObjectOpenHashMap<>();
        FFChunkCachedReader reader = new FFChunkCachedReader(level);
        boolean hasTwoDrop = onlyFindDrops;
        List<Direction> shuffled = FFFluidUtils.getCardinalsShuffle(level.random);

        Direction[] dirs = new Direction[4];
        BlockPos[] nPos = new BlockPos[4];
        BlockState[] nState = new BlockState[4];
        int[] nAmt = new int[4];

        for (int i = 0; i < 4; i++) {
            Direction d = shuffled.get(i);
            BlockPos np = pos.relative(d);
            BlockState ns = getCachedState(ffKey(pos, np), reader, posCache, np);
            int amt = ns.getFluidState().getAmount();
            int j = i - 1;
            while (j >= 0 && nAmt[j] > amt) {
                dirs[j + 1] = dirs[j];
                nPos[j + 1] = nPos[j];
                nState[j + 1] = nState[j];
                nAmt[j + 1] = nAmt[j];
                j--;
            }
            dirs[j + 1] = d;
            nPos[j + 1] = np;
            nState[j + 1] = ns;
            nAmt[j + 1] = amt;
        }

        List<Direction> spreadable = new ArrayList<>(4);
        int threshold = amount - 1;
        BlockState originState = reader.getBlockState(pos);
        Fluid type = fluidState.getType();

        for (int i = 0; i < 4; i++) {
            BlockState ns = nState[i];
            if (canSpreadOptionallySameOrEmpty(fluid, type, amount, level, pos, originState, dirs[i], nPos[i], ns, ns.getFluidState(), onlyFindDrops)) {
                if (!hasTwoDrop) {
                    hasTwoDrop = nAmt[i] < threshold;
                }
                spreadable.add(dirs[i]);
            }
        }
        if (spreadable.isEmpty()) {
            return null;
        }
        boolean mustFindDrop = onlyFindDrops || !hasTwoDrop;
        if (maxDist < 1) {
            return mustFindDrop ? null : spreadable.get(0);
        }

        Short2BooleanOpenHashMap downCache = new Short2BooleanOpenHashMap();
        downCache.put(ffKey(pos, pos), false);
        Short2IntOpenHashMap distCache = new Short2IntOpenHashMap();
        distCache.defaultReturnValue(Integer.MAX_VALUE);

        Direction bestDir = null;
        int bestDist = Integer.MAX_VALUE;
        for (int i = 0; i < spreadable.size(); i++) {
            Direction d = spreadable.get(i);
            BlockPos np = pos.relative(d);
            short key = ffKey(pos, np);
            BlockState ns = getCachedState(key, reader, posCache, np);
            int dist;
            if (ns.getFluidState().getAmount() < threshold
                    || getCachedFlowDown(fluid, key, level, reader, downCache, np, ns, type, mustFindDrop)) {
                dist = 0;
            } else {
                dist = getSlopeDistanceFallback(
                        fluid, level, reader, pos, 1, d.getOpposite(), type, amount + 1, np,
                        posCache, downCache, distCache, mustFindDrop, maxDist
                );
            }
            if ((!mustFindDrop || dist <= maxDist) && dist < bestDist) {
                bestDist = dist;
                bestDir = d;
            }
        }
        if (bestDir == null && !mustFindDrop) {
            return spreadable.get(0);
        }
        return bestDir;
    }

    private static int getSlopeDistanceFallback(
            FlowingFluid self,
            ServerLevel level,
            FFChunkCachedReader reader,
            BlockPos origin,
            int dist,
            Direction fromDir,
            Fluid fluidType,
            int searchAmount,
            BlockPos curPos,
            Short2ObjectOpenHashMap<BlockState> posCache,
            Short2BooleanOpenHashMap downCache,
            Short2IntOpenHashMap distCache,
            boolean mustFindDrop,
            int maxDist
    ) {
        short key = ffKey(origin, curPos);
        if (distCache.get(key) <= dist) {
            return 1000;
        }
        distCache.put(key, dist);
        int best = 1000;
        int nextDist = dist + 1;
        int dropThreshold = searchAmount - 2;
        BlockState curState = getCachedState(key, reader, posCache, curPos);

        for (int i = 0; i < 4; i++) {
            Direction d = HORIZONTAL_DIRS[i];
            if (d == fromDir) {
                continue;
            }
            BlockPos np = curPos.relative(d);
            short nKey = ffKey(origin, np);
            BlockState ns = getCachedState(nKey, reader, posCache, np);
            FluidState nfs = ns.getFluidState();
            if (canSpreadOptionallySameOrEmpty(self, fluidType, searchAmount, level, curPos, curState, d, np, ns, nfs, mustFindDrop)) {
                if (nfs.getAmount() < dropThreshold
                        || getCachedFlowDown(self, nKey, level, reader, downCache, np, ns, fluidType, mustFindDrop)) {
                    return nextDist;
                }
                if (nextDist < maxDist) {
                    int sub = getSlopeDistanceFallback(
                            self, level, reader, origin, nextDist, d.getOpposite(), fluidType, searchAmount, np,
                            posCache, downCache, distCache, mustFindDrop, maxDist
                    );
                    if (sub < best) {
                        best = sub;
                    }
                }
            }
        }
        return best;
    }

    private static boolean canSpreadOptionallySameOrEmpty(
            FlowingFluid self,
            Fluid fluidType,
            int amount,
            ServerLevel level,
            BlockPos fromPos,
            BlockState fromState,
            Direction dir,
            BlockPos toPos,
            BlockState toState,
            FluidState toFluidState,
            boolean requireSameOrEmpty
    ) {
        if (requireSameOrEmpty && !toFluidState.isEmpty() && !FFFluidUtils.isSame(toFluidState.getType(), fluidType)) {
            return false;
        }
        return FFFluidUtils.canFluidFlowFromPosToDirection(
                (FlowingFluid) fluidType, amount, level, fromPos, fromState, dir, toPos, toState, toFluidState
        );
    }

    private static BlockState getCachedState(
            short key,
            FFChunkCachedReader reader,
            Short2ObjectOpenHashMap<BlockState> cache,
            BlockPos pos
    ) {
        BlockState state = cache.get(key);
        if (state == null) {
            state = reader.getBlockState(pos);
            cache.put(key, state);
        }
        return state;
    }

    private static boolean getCachedFlowDown(
            FlowingFluid self,
            short key,
            ServerLevel level,
            FFChunkCachedReader reader,
            Short2BooleanOpenHashMap downCache,
            BlockPos pos,
            BlockState state,
            Fluid fluidType,
            boolean mustFindDrop
    ) {
        if (downCache.containsKey(key)) {
            return downCache.get(key);
        }
        BlockPos below = pos.below();
        BlockState belowState = reader.getBlockState(below);
        boolean res = canSpreadOptionallySameOrEmpty(
                self, fluidType, 8, level, pos, state, Direction.DOWN, below, belowState, belowState.getFluidState(), mustFindDrop
        );
        downCache.put(key, res);
        return res;
    }

    private static short ffKey(BlockPos origin, BlockPos target) {
        int dx = target.getX() - origin.getX();
        int dz = target.getZ() - origin.getZ();
        return (short) ((((dx + 128) & 0xFF) << 8) | ((dz + 128) & 0xFF));
    }

    private static boolean isBlockedByNoRandomTicks(FlowingFluid fluid) {
        if (NRT_IS_BLOCKED == null) {
            return false;
        }
        try {
            return !((boolean) NRT_IS_BLOCKED.invokeExact((Fluid) fluid.getFlowing()));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static MethodHandle resolveNoRandomTicks() {
        try {
            Class<?> cls = Class.forName("com.cdxx_lxix.norandomticks.NoRandomTicks");
            Method m = cls.getMethod("isTickingAllowedFluids", Fluid.class);
            return MethodHandles.publicLookup().unreflect(m);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static MethodHandle resolveSpreadTo() {
        try {
            Method m = FlowingFluid.class.getDeclaredMethod(
                    "spreadTo",
                    LevelAccessor.class,
                    BlockPos.class,
                    BlockState.class,
                    Direction.class,
                    FluidState.class
            );
            m.setAccessible(true);
            return MethodHandles.lookup().unreflect(m);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static byte[][] buildHorizontalPerms() {
        byte[][] out = new byte[24][4];
        int idx = 0;
        for (int a = 0; a < 4; a++) {
            for (int b = 0; b < 4; b++) {
                if (b == a) continue;
                for (int c = 0; c < 4; c++) {
                    if (c == a || c == b) continue;
                    int d = 6 - a - b - c;
                    out[idx][0] = (byte) a;
                    out[idx][1] = (byte) b;
                    out[idx][2] = (byte) c;
                    out[idx][3] = (byte) d;
                    idx++;
                }
            }
        }
        return out;
    }

    private static final class PureJavaScratch {
        final BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
        final int[] sortDirs = new int[4];
        final int[] sortAmts = new int[4];
        final byte[] voxelCache = new byte[289];
        final byte[] downCache = new byte[289];
        final int[] visited = new int[289];
        final int[] queue = new int[289];
        final int[] qDist = new int[289];
        int visitStamp = 1;
    }
}
