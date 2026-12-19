package me.thanhtnt2.tickrust.core;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.PinnedDirectBuffer;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.phys.AABB;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

public final class CoreEntitySpatialEngine {
    public static final int ENTITY_RECORD_BYTES = 56;
    public static final int PUSH_RESULT_BYTES = 20;
    public static final int MERGE_RECORD_BYTES = 32;
    public static final int MERGE_PAIR_BYTES = 8;
    public static final int FLAG_PUSHABLE = 1 << 0;
    public static final int FLAG_LIVING = 1 << 1;

    private static final int MIN_ENTITIES_FOR_BATCH = 64;
    private static final int MIN_ITEMS_FOR_MERGE = 32;
    private static final int MIN_XP_ORBS_FOR_MERGE = 32;
    private static final int HDR_SLOT_SPATIAL_PUSH = 2;
    private static final int HDR_SLOT_ITEM_XP_MERGE = 3;

    private static final boolean CLUMPS_LOADED = TickRustModuleId.isModLoadedSafe("clumps");
    private static final boolean SERVERCORE_LOADED = TickRustModuleId.isModLoadedSafe("servercore");

    private static volatile boolean serverCoreProbed = false;
    private static Method scGetSafe;
    private static Method scFeatures;
    private static Method scItemMergeRadius;
    private static Method scXpMergeRadius;
    private static Method scXpMergeFraction;

    private static final Map<ServerLevel, LevelSpatialSnapshot> LEVELS = new WeakHashMap<>();
    private static final WeakReference<ServerLevel> EMPTY_LEVEL_REF = new WeakReference<>(null);
    private static WeakReference<ServerLevel> lastLevelRef = EMPTY_LEVEL_REF;
    private static LevelSpatialSnapshot lastSnap;

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH, CoreEntitySpatialEngine::onModuleDisabled);
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_ITEM_XP_MERGE, CoreEntitySpatialEngine::onModuleDisabled);
        RuntimeFlags.registerNativeDisableCallback(CoreEntitySpatialEngine::releasePinnedBuffers);
    }

    private CoreEntitySpatialEngine() {
    }

    private static void onModuleDisabled() {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH)
                && !RuntimeFlags.isEnabled(TickRustModuleId.CORE_ITEM_XP_MERGE)) {
            clearAll();
        }
    }

    private static void releasePinnedBuffers() {
        synchronized (LEVELS) {
            for (LevelSpatialSnapshot snap : LEVELS.values()) {
                snap.releaseBuffers();
            }
        }
    }

    public static void clearAll() {
        synchronized (LEVELS) {
            for (LevelSpatialSnapshot snap : LEVELS.values()) {
                snap.releaseBuffers();
            }
            LEVELS.clear();
            lastLevelRef = EMPTY_LEVEL_REF;
            lastSnap = null;
        }
    }

    public static void onLevelUnload(ServerLevel level) {
        LevelSpatialSnapshot removed;
        synchronized (LEVELS) {
            removed = LEVELS.remove(level);
            if (lastLevelRef.get() == level) {
                lastLevelRef = EMPTY_LEVEL_REF;
                lastSnap = null;
            }
        }
        if (removed != null) {
            removed.releaseBuffers();
        }
    }

    public static void onLevelPreTick(ServerLevel level) {
        boolean pushEnabled = RuntimeFlags.isEnabled(TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH);
        boolean mergeEnabled = RuntimeFlags.isEnabled(TickRustModuleId.CORE_ITEM_XP_MERGE);
        if (!pushEnabled && !mergeEnabled) {
            return;
        }
        if (level.players().isEmpty()) {
            return;
        }
        long gameTime = level.getGameTime();
        LevelSpatialSnapshot snap = getOrCreateSnapshot(level);
        snap.rebuild(level, gameTime, pushEnabled, mergeEnabled);
    }

    public static boolean tryApplyPrecomputedPush(LivingEntity entity) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH)) {
            return false;
        }
        if (!(entity.level() instanceof ServerLevel level)) {
            return false;
        }
        if (entity.isPassenger() || entity.isVehicle() || entity instanceof Player || !entity.isPushable()) {
            return false;
        }
        LevelSpatialSnapshot snap = getExistingSnapshot(level);
        if (snap == null || snap.tick != level.getGameTime() || !snap.valid) {
            return false;
        }
        int idx = snap.idToIndex.getOrDefault(entity.getId(), -1);
        if (idx < 0 || idx >= snap.count) {
            return false;
        }
        int cram = snap.cramCounts[idx];
        if (cram > 0) {
            int maxCram = level.getGameRules().getInt(GameRules.RULE_MAX_ENTITY_CRAMMING);
            if (maxCram > 0 && cram >= maxCram - 1 && entity.getRandom().nextInt(4) == 0) {
                entity.hurt(level.damageSources().cramming(), 6.0f);
            }
            double dx = snap.pushDx[idx];
            double dz = snap.pushDz[idx];
            if (dx != 0.0 || dz != 0.0) {
                entity.push(dx, 0.0, dz);
            }
        }
        return true;
    }

    public static boolean wasItemHandledThisTick(ItemEntity item) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_ITEM_XP_MERGE)) {
            return false;
        }
        if (!(item.level() instanceof ServerLevel level)) {
            return false;
        }
        LevelSpatialSnapshot snap = getExistingSnapshot(level);
        return snap != null && snap.tick == level.getGameTime() && snap.handledItemIds.contains(item.getId());
    }

    public static boolean wasXpHandledThisTick(ExperienceOrb orb) {
        if (CLUMPS_LOADED || !RuntimeFlags.isEnabled(TickRustModuleId.CORE_ITEM_XP_MERGE)) {
            return false;
        }
        if (!(orb.level() instanceof ServerLevel level)) {
            return false;
        }
        LevelSpatialSnapshot snap = getExistingSnapshot(level);
        return snap != null && snap.tick == level.getGameTime() && snap.handledXpIds.contains(orb.getId());
    }

    public static List<LivingEntity> tryQueryNearestLiving(ServerLevel level, LivingEntity self, int radiusXZ, int radiusY) {
        return null;
    }

    public static void solvePushJava(
            int count,
            double[] minX, double[] minY, double[] minZ,
            double[] maxX, double[] maxY, double[] maxZ,
            int[] flags,
            double[] outDx, double[] outDz, int[] outCram
    ) {
        for (int i = 0; i < count; i++) {
            outDx[i] = 0.0;
            outDz[i] = 0.0;
            outCram[i] = 0;
            if ((flags[i] & FLAG_PUSHABLE) == 0) {
                continue;
            }
            double ix = (minX[i] + maxX[i]) * 0.5;
            double iz = (minZ[i] + maxZ[i]) * 0.5;
            double accDx = 0.0;
            double accDz = 0.0;
            int cram = 0;
            for (int j = 0; j < count; j++) {
                if (i == j || (flags[j] & FLAG_PUSHABLE) == 0) {
                    continue;
                }
                if (minX[i] < maxX[j] && maxX[i] > minX[j]
                        && minY[i] < maxY[j] && maxY[i] > minY[j]
                        && minZ[i] < maxZ[j] && maxZ[i] > minZ[j]) {
                    cram++;
                    double jx = (minX[j] + maxX[j]) * 0.5;
                    double jz = (minZ[j] + maxZ[j]) * 0.5;
                    double d0 = jx - ix;
                    double d1 = jz - iz;
                    double d2 = Math.max(Math.abs(d0), Math.abs(d1));
                    if (d2 >= 0.01) {
                        d2 = Math.sqrt(d2);
                        d0 /= d2;
                        d1 /= d2;
                        double d3 = 1.0 / d2;
                        if (d3 > 1.0) {
                            d3 = 1.0;
                        }
                        d0 *= d3;
                        d1 *= d3;
                        d0 *= 0.05;
                        d1 *= 0.05;
                        accDx -= d0;
                        accDz -= d1;
                    }
                }
            }
            outDx[i] = accDx;
            outDz[i] = accDz;
            outCram[i] = cram;
        }
    }

    public static int solveMergeJava(
            int count,
            double[] xs,
            double[] ys,
            double[] zs,
            long[] groupKeys,
            double radiusXZ,
            double radiusY,
            int[] outPairs
    ) {
        if (count < 2 || outPairs == null || outPairs.length < 2) {
            return 0;
        }
        int maxPairs = outPairs.length / 2;
        boolean[] consumed = new boolean[count];
        int pairs = 0;
        for (int i = 0; i < count && pairs < maxPairs; i++) {
            if (consumed[i]) {
                continue;
            }
            double ix = xs[i];
            double iy = ys[i];
            double iz = zs[i];
            long key = groupKeys[i];
            for (int j = i + 1; j < count && pairs < maxPairs; j++) {
                if (consumed[j] || groupKeys[j] != key) {
                    continue;
                }
                if (Math.abs(xs[j] - ix) <= radiusXZ
                        && Math.abs(zs[j] - iz) <= radiusXZ
                        && Math.abs(ys[j] - iy) <= radiusY) {
                    consumed[j] = true;
                    outPairs[pairs * 2] = i;
                    outPairs[pairs * 2 + 1] = j;
                    pairs++;
                }
            }
        }
        return pairs;
    }

    private static LevelSpatialSnapshot getExistingSnapshot(ServerLevel level) {
        if (lastLevelRef.get() == level) {
            return lastSnap;
        }
        synchronized (LEVELS) {
            LevelSpatialSnapshot s = LEVELS.get(level);
            if (s != null) {
                lastLevelRef = new WeakReference<>(level);
                lastSnap = s;
            }
            return s;
        }
    }

    private static LevelSpatialSnapshot getOrCreateSnapshot(ServerLevel level) {
        if (lastLevelRef.get() == level && lastSnap != null) {
            return lastSnap;
        }
        synchronized (LEVELS) {
            LevelSpatialSnapshot s = LEVELS.computeIfAbsent(level, k -> new LevelSpatialSnapshot());
            lastLevelRef = new WeakReference<>(level);
            lastSnap = s;
            return s;
        }
    }

    private static void probeServerCoreOnce() {
        if (serverCoreProbed || !SERVERCORE_LOADED) {
            return;
        }
        serverCoreProbed = true;
        try {
            Class<?> cfgCls = Class.forName("me.wesley1808.servercore.common.config.Config");
            scGetSafe = cfgCls.getMethod("getSafe");
            Class<?> mainCfgCls = Class.forName("me.wesley1808.servercore.common.config.MainConfig");
            scFeatures = mainCfgCls.getMethod("features");
            Class<?> featCls = Class.forName("me.wesley1808.servercore.common.config.data.FeatureConfig");
            scItemMergeRadius = featCls.getMethod("itemMergeRadius");
            scXpMergeRadius = featCls.getMethod("xpMergeRadius");
            scXpMergeFraction = featCls.getMethod("xpMergeFraction");
        } catch (Throwable ignored) {
            scGetSafe = null;
        }
    }

    private static double readServerCoreItemRadius() {
        if (!SERVERCORE_LOADED) {
            return 0.5;
        }
        probeServerCoreOnce();
        if (scGetSafe == null) {
            return 0.5;
        }
        try {
            Object main = scGetSafe.invoke(null);
            if (main != null) {
                Object feat = scFeatures.invoke(main);
                if (feat != null) {
                    double r = ((Number) scItemMergeRadius.invoke(feat)).doubleValue();
                    if (Double.isFinite(r) && r >= 0.5 && r <= 8.0) {
                        return r;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return 0.5;
    }

    private static double readServerCoreXpRadius() {
        if (!SERVERCORE_LOADED) {
            return 0.5;
        }
        probeServerCoreOnce();
        if (scGetSafe == null) {
            return 0.5;
        }
        try {
            Object main = scGetSafe.invoke(null);
            if (main != null) {
                Object feat = scFeatures.invoke(main);
                if (feat != null) {
                    double r = ((Number) scXpMergeRadius.invoke(feat)).doubleValue();
                    if (Double.isFinite(r) && r >= 0.5 && r <= 8.0) {
                        return r;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return 0.5;
    }

    private static int readServerCoreXpFraction() {
        if (!SERVERCORE_LOADED) {
            return 40;
        }
        probeServerCoreOnce();
        if (scGetSafe == null) {
            return 40;
        }
        try {
            Object main = scGetSafe.invoke(null);
            if (main != null) {
                Object feat = scFeatures.invoke(main);
                if (feat != null) {
                    int f = ((Number) scXpMergeFraction.invoke(feat)).intValue();
                    if (f >= 1 && f <= 256) {
                        return f;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return 40;
    }

    private static final class LevelSpatialSnapshot {
        long tick = Long.MIN_VALUE;
        boolean valid = false;
        int count = 0;
        final Int2IntOpenHashMap idToIndex = new Int2IntOpenHashMap(256);
        final List<Entity> scratchEntities = new ArrayList<>(256);
        final List<ItemEntity> scratchItems = new ArrayList<>(128);
        final List<ExperienceOrb> scratchXp = new ArrayList<>(64);
        final IntOpenHashSet handledItemIds = new IntOpenHashSet(128);
        final IntOpenHashSet handledXpIds = new IntOpenHashSet(64);
        double[] pushDx = new double[256];
        double[] pushDz = new double[256];
        int[] cramCounts = new int[256];

        double[] mergeX = new double[128];
        double[] mergeY = new double[128];
        double[] mergeZ = new double[128];
        long[] mergeKey = new long[128];
        int[] mergeOutPairs = new int[256];
        boolean[] mergeFailed = new boolean[128];

        final PinnedDirectBuffer pushInBuf = new PinnedDirectBuffer(1024 * 1024);
        final PinnedDirectBuffer pushOutBuf = new PinnedDirectBuffer(512 * 1024);
        final PinnedDirectBuffer mergeInBuf = new PinnedDirectBuffer(512 * 1024);
        final PinnedDirectBuffer mergeOutBuf = new PinnedDirectBuffer(256 * 1024);

        long lastRadiusRefreshTick = Long.MIN_VALUE;
        double cachedItemRadius = 0.5;
        double cachedXpRadius = 0.5;
        int cachedXpFraction = 40;

        void releaseBuffers() {
            pushInBuf.release();
            pushOutBuf.release();
            mergeInBuf.release();
            mergeOutBuf.release();
            idToIndex.clear();
            scratchEntities.clear();
            scratchItems.clear();
            scratchXp.clear();
            handledItemIds.clear();
            handledXpIds.clear();
            valid = false;
            count = 0;
        }

        void rebuild(ServerLevel level, long gameTime, boolean pushEnabled, boolean mergeEnabled) {
            this.tick = gameTime;
            this.valid = false;
            this.count = 0;
            idToIndex.clear();
            scratchEntities.clear();
            scratchItems.clear();
            scratchXp.clear();
            handledItemIds.clear();
            handledXpIds.clear();

            boolean runItemMerge = mergeEnabled;
            boolean runXpMerge = mergeEnabled && !CLUMPS_LOADED;

            for (Entity e : level.getAllEntities()) {
                if (e == null || !e.isAlive() || e.isRemoved()) {
                    continue;
                }
                if (runItemMerge && e instanceof ItemEntity item) {
                    if (item instanceof CoreItemEntityAccess acc && acc.tickrust$isMergable()) {
                        scratchItems.add(item);
                    }
                    continue;
                }
                if (runXpMerge && e instanceof ExperienceOrb orb) {
                    if (orb instanceof CoreExperienceOrbAccess) {
                        scratchXp.add(orb);
                    }
                    continue;
                }
                if (pushEnabled && e.isPushable() && !e.isSpectator() && !e.isPassenger() && !e.isVehicle()) {
                    idToIndex.put(e.getId(), scratchEntities.size());
                    scratchEntities.add(e);
                }
            }

            if (pushEnabled) {
                runSpatialPush();
            }
            if (runItemMerge && scratchItems.size() >= MIN_ITEMS_FOR_MERGE) {
                refreshServerCoreRadiiIfDue(gameTime);
                runBatchItemMerge();
            }
            if (runXpMerge && scratchXp.size() >= MIN_XP_ORBS_FOR_MERGE) {
                refreshServerCoreRadiiIfDue(gameTime);
                runBatchXpMerge();
            }
        }

        private void refreshServerCoreRadiiIfDue(long gameTime) {
            if (!SERVERCORE_LOADED) {
                return;
            }
            if (gameTime - lastRadiusRefreshTick >= 100L) {
                lastRadiusRefreshTick = gameTime;
                cachedItemRadius = readServerCoreItemRadius();
                cachedXpRadius = readServerCoreXpRadius();
                cachedXpFraction = readServerCoreXpFraction();
            }
        }

        private void runSpatialPush() {
            int n = scratchEntities.size();
            this.count = n;
            if (n < MIN_ENTITIES_FOR_BATCH || !NativeBridgeLoader.isNativeActive()) {
                return;
            }
            if (pushDx.length < n) {
                int cap = Math.max(n, pushDx.length * 2);
                pushDx = new double[cap];
                pushDz = new double[cap];
                cramCounts = new int[cap];
            }
            boolean telemetry = RuntimeFlags.isTelemetryEnabled();
            long t0 = telemetry ? System.nanoTime() : 0L;

            ByteBuffer in = pushInBuf.ensureCapacity(n * ENTITY_RECORD_BYTES);
            ByteBuffer out = pushOutBuf.ensureCapacity(n * PUSH_RESULT_BYTES);
            for (int i = 0; i < n; i++) {
                Entity e = scratchEntities.get(i);
                AABB bb = e.getBoundingBox();
                int off = i * ENTITY_RECORD_BYTES;
                in.putDouble(off, bb.minX);
                in.putDouble(off + 8, bb.minY);
                in.putDouble(off + 16, bb.minZ);
                in.putDouble(off + 24, bb.maxX);
                in.putDouble(off + 32, bb.maxY);
                in.putDouble(off + 40, bb.maxZ);
                int fl = FLAG_PUSHABLE | (e instanceof LivingEntity ? FLAG_LIVING : 0);
                in.putInt(off + 48, fl);
                in.putInt(off + 52, 0);
            }
            int solved = TickRustNative.nativeCoreEntitySpatialPush(n, in, out);
            if (telemetry) {
                CoreBlockEntityClusterEngine.recordModuleCall(
                        TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH,
                        solved == n,
                        solved != n,
                        false,
                        System.nanoTime() - t0,
                        HDR_SLOT_SPATIAL_PUSH
                );
            }
            if (solved != n) {
                return;
            }
            for (int i = 0; i < n; i++) {
                int off = i * PUSH_RESULT_BYTES;
                pushDx[i] = out.getDouble(off);
                pushDz[i] = out.getDouble(off + 8);
                cramCounts[i] = out.getInt(off + 16);
            }
            this.valid = true;
        }

        private void ensureMergeScratch(int n) {
            if (mergeX.length < n) {
                int cap = Math.max(n, mergeX.length * 2);
                mergeX = new double[cap];
                mergeY = new double[cap];
                mergeZ = new double[cap];
                mergeKey = new long[cap];
                mergeOutPairs = new int[cap * 2];
                mergeFailed = new boolean[cap];
            }
        }

        private void ensureMergeFailedFlags(int n) {
            if (mergeFailed.length < n) {
                mergeFailed = new boolean[Math.max(n, mergeFailed.length * 2)];
            }
            java.util.Arrays.fill(mergeFailed, 0, n, false);
        }

        private static long itemGroupKey(ItemEntity item) {
            ItemStack stack = item.getItem();
            int itemId = BuiltInRegistries.ITEM.getId(stack.getItem());
            int compHash = stack.getComponentsPatch().hashCode();
            UUID target = item.getTarget();
            int targetHash = target != null ? target.hashCode() : 0;
            return (((long) itemId) << 32) | ((compHash ^ (targetHash * 31)) & 0xFFFF_FFFFL);
        }

        private void runBatchItemMerge() {
            int n = scratchItems.size();
            ensureMergeFailedFlags(n);
            boolean telemetry = RuntimeFlags.isTelemetryEnabled();
            long t0 = telemetry ? System.nanoTime() : 0L;
            double radius = cachedItemRadius;
            double searchXZ = radius + 0.25;
            double searchY = 0.25;

            int pairCount;
            boolean nativeHit = false;
            if (NativeBridgeLoader.isNativeActive()) {
                ByteBuffer in = mergeInBuf.ensureCapacity(n * MERGE_RECORD_BYTES);
                ByteBuffer out = mergeOutBuf.ensureCapacity(n * MERGE_PAIR_BYTES);
                for (int i = 0; i < n; i++) {
                    ItemEntity item = scratchItems.get(i);
                    int off = i * MERGE_RECORD_BYTES;
                    in.putDouble(off, item.getX());
                    in.putDouble(off + 8, item.getY());
                    in.putDouble(off + 16, item.getZ());
                    in.putLong(off + 24, itemGroupKey(item));
                }
                pairCount = TickRustNative.nativeCoreEntitySpatialMerge(in, n, searchXZ, searchY, out, n);
                if (pairCount >= 0) {
                    nativeHit = true;
                    for (int p = 0; p < pairCount; p++) {
                        int off = p * MERGE_PAIR_BYTES;
                        int dstIdx = out.getInt(off);
                        int srcIdx = out.getInt(off + 4);
                        applyItemMergePair(dstIdx, srcIdx, n, radius);
                    }
                } else {
                    pairCount = runItemMergeJava(n, searchXZ, searchY, radius);
                }
            } else {
                pairCount = runItemMergeJava(n, searchXZ, searchY, radius);
            }

            for (int i = 0; i < n; i++) {
                if (!mergeFailed[i]) {
                    handledItemIds.add(scratchItems.get(i).getId());
                }
            }
            if (telemetry) {
                CoreBlockEntityClusterEngine.recordModuleCall(
                        TickRustModuleId.CORE_ITEM_XP_MERGE,
                        nativeHit,
                        !nativeHit,
                        pairCount == 0,
                        System.nanoTime() - t0,
                        HDR_SLOT_ITEM_XP_MERGE
                );
            }
        }

        private int runItemMergeJava(int n, double searchXZ, double searchY, double radius) {
            ensureMergeScratch(n);
            for (int i = 0; i < n; i++) {
                ItemEntity item = scratchItems.get(i);
                mergeX[i] = item.getX();
                mergeY[i] = item.getY();
                mergeZ[i] = item.getZ();
                mergeKey[i] = itemGroupKey(item);
            }
            int pairCount = solveMergeJava(n, mergeX, mergeY, mergeZ, mergeKey, searchXZ, searchY, mergeOutPairs);
            for (int p = 0; p < pairCount; p++) {
                applyItemMergePair(mergeOutPairs[p * 2], mergeOutPairs[p * 2 + 1], n, radius);
            }
            return pairCount;
        }

        private void applyItemMergePair(int dstIdx, int srcIdx, int n, double radius) {
            if (dstIdx < 0 || dstIdx >= n || srcIdx < 0 || srcIdx >= n || dstIdx == srcIdx) {
                return;
            }
            ItemEntity dst = scratchItems.get(dstIdx);
            ItemEntity src = scratchItems.get(srcIdx);
            if (dst.isRemoved() || src.isRemoved()) {
                mergeFailed[dstIdx] = true;
                mergeFailed[srcIdx] = true;
                return;
            }
            CoreItemEntityAccess dstAcc = (CoreItemEntityAccess) dst;
            CoreItemEntityAccess srcAcc = (CoreItemEntityAccess) src;
            if (!dstAcc.tickrust$isMergable() || !srcAcc.tickrust$isMergable()) {
                mergeFailed[dstIdx] = true;
                mergeFailed[srcIdx] = true;
                return;
            }
            if (dst.getBoundingBox().inflate(radius, 0.0, radius).intersects(src.getBoundingBox())) {
                dstAcc.tickrust$tryToMerge(src);
                if (!dst.isRemoved() && !src.isRemoved()) {
                    mergeFailed[dstIdx] = true;
                    mergeFailed[srcIdx] = true;
                }
            } else {
                mergeFailed[dstIdx] = true;
                mergeFailed[srcIdx] = true;
            }
        }

        private void runBatchXpMerge() {
            int n = scratchXp.size();
            ensureMergeFailedFlags(n);
            boolean telemetry = RuntimeFlags.isTelemetryEnabled();
            long t0 = telemetry ? System.nanoTime() : 0L;
            double radius = cachedXpRadius;
            double search = radius + 0.5;
            int fraction = cachedXpFraction;

            int pairCount;
            boolean nativeHit = false;
            if (NativeBridgeLoader.isNativeActive()) {
                ByteBuffer in = mergeInBuf.ensureCapacity(n * MERGE_RECORD_BYTES);
                ByteBuffer out = mergeOutBuf.ensureCapacity(n * MERGE_PAIR_BYTES);
                for (int i = 0; i < n; i++) {
                    ExperienceOrb orb = scratchXp.get(i);
                    long key = (((long) orb.value) << 16) | (Math.floorMod(orb.getId(), fraction) & 0xFFFFL);
                    int off = i * MERGE_RECORD_BYTES;
                    in.putDouble(off, orb.getX());
                    in.putDouble(off + 8, orb.getY());
                    in.putDouble(off + 16, orb.getZ());
                    in.putLong(off + 24, key);
                }
                pairCount = TickRustNative.nativeCoreEntitySpatialMerge(in, n, search, search, out, n);
                if (pairCount >= 0) {
                    nativeHit = true;
                    for (int p = 0; p < pairCount; p++) {
                        int off = p * MERGE_PAIR_BYTES;
                        applyXpMergePair(out.getInt(off), out.getInt(off + 4), n, radius);
                    }
                } else {
                    pairCount = runXpMergeJava(n, search, radius, fraction);
                }
            } else {
                pairCount = runXpMergeJava(n, search, radius, fraction);
            }

            for (int i = 0; i < n; i++) {
                if (!mergeFailed[i]) {
                    handledXpIds.add(scratchXp.get(i).getId());
                }
            }
            if (telemetry) {
                CoreBlockEntityClusterEngine.recordModuleCall(
                        TickRustModuleId.CORE_ITEM_XP_MERGE,
                        nativeHit,
                        !nativeHit,
                        pairCount == 0,
                        System.nanoTime() - t0,
                        HDR_SLOT_ITEM_XP_MERGE
                );
            }
        }

        private int runXpMergeJava(int n, double search, double radius, int fraction) {
            ensureMergeScratch(n);
            for (int i = 0; i < n; i++) {
                ExperienceOrb orb = scratchXp.get(i);
                mergeX[i] = orb.getX();
                mergeY[i] = orb.getY();
                mergeZ[i] = orb.getZ();
                mergeKey[i] = (((long) orb.value) << 16) | (Math.floorMod(orb.getId(), fraction) & 0xFFFFL);
            }
            int pairCount = solveMergeJava(n, mergeX, mergeY, mergeZ, mergeKey, search, search, mergeOutPairs);
            for (int p = 0; p < pairCount; p++) {
                applyXpMergePair(mergeOutPairs[p * 2], mergeOutPairs[p * 2 + 1], n, radius);
            }
            return pairCount;
        }

        private void applyXpMergePair(int dstIdx, int srcIdx, int n, double radius) {
            if (dstIdx < 0 || dstIdx >= n || srcIdx < 0 || srcIdx >= n || dstIdx == srcIdx) {
                return;
            }
            ExperienceOrb dst = scratchXp.get(dstIdx);
            ExperienceOrb src = scratchXp.get(srcIdx);
            if (dst.isRemoved() || src.isRemoved()) {
                mergeFailed[dstIdx] = true;
                mergeFailed[srcIdx] = true;
                return;
            }
            CoreExperienceOrbAccess dstAcc = (CoreExperienceOrbAccess) dst;
            if (dstAcc.tickrust$canMerge(src) && dst.getBoundingBox().inflate(radius).intersects(src.getBoundingBox())) {
                dstAcc.tickrust$merge(src);
                if (!src.isRemoved()) {
                    mergeFailed[dstIdx] = true;
                    mergeFailed[srcIdx] = true;
                }
            } else {
                mergeFailed[dstIdx] = true;
                mergeFailed[srcIdx] = true;
            }
        }
    }
}
