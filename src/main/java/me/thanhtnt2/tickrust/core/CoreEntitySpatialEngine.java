package me.thanhtnt2.tickrust.core;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.mixin.core.EntitySectionManagerAccessor;
import me.thanhtnt2.tickrust.mixin.core.ServerLevelEntityManagerAccessor;
import me.thanhtnt2.tickrust.mixinplugin.LithiumCompatProbe;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.AbortableIterationConsumer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.level.entity.EntitySectionStorage;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.phys.AABB;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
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
    private static final int FLAG_SELF_HANDLED = 1 << 2;
    private static final int FLAG_HAS_TEAM = 1 << 3;

    private static final int MIN_SECTION_ENTITIES = 16;
    private static final int MIN_ENTITIES_FOR_BATCH = 128;
    private static final int MIN_ITEMS_FOR_MERGE = 32;
    private static final int MIN_XP_ORBS_FOR_MERGE = 32;
    private static final int HDR_SLOT_SPATIAL_PUSH = 2;
    private static final int HDR_SLOT_ITEM_XP_MERGE = 3;
    private static final AABB ALL_ENTITIES_AABB = new AABB(
            Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY,
            Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY
    );
    private static final EntityTypeTest<Entity, ItemEntity> ITEM_TYPE_TEST = EntityTypeTest.forClass(ItemEntity.class);
    private static final EntityTypeTest<Entity, ExperienceOrb> XP_TYPE_TEST = EntityTypeTest.forClass(ExperienceOrb.class);

    private static final boolean CLUMPS_LOADED = TickRustModuleId.isModLoadedSafe("clumps");
    private static final boolean GET_IT_TOGETHER_LOADED = TickRustModuleId.isModLoadedSafe("getittogetherdrops");
    private static final boolean SERVERCORE_LOADED = TickRustModuleId.isModLoadedSafe("servercore");

    private static final ClassValue<Boolean> OVERRIDES_DO_PUSH = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            if (type == LivingEntity.class) {
                return Boolean.FALSE;
            }
            Class<?> cur = type;
            while (cur != null && cur != LivingEntity.class && cur != Object.class) {
                try {
                    cur.getDeclaredMethod("doPush", Entity.class);
                    return Boolean.TRUE;
                } catch (NoSuchMethodException ignored) {
                    cur = cur.getSuperclass();
                } catch (Throwable ignored) {
                    return Boolean.TRUE;
                }
            }
            return Boolean.FALSE;
        }
    };

    private static volatile boolean serverCoreProbed = false;
    private static Method scGetSafe;
    private static Method scFeatures;
    private static Method scItemMergeRadius;
    private static Method scXpMergeRadius;
    private static Method scXpMergeFraction;

    private record LastSnap(WeakReference<ServerLevel> levelRef, LevelSpatialSnapshot snap) {
    }

    private static final Map<ServerLevel, LevelSpatialSnapshot> LEVELS = new WeakHashMap<>();
    private static volatile LastSnap lastSnapCache;

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH, CoreEntitySpatialEngine::onModuleDisabled);
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_ITEM_XP_MERGE, CoreEntitySpatialEngine::onModuleDisabled);
    }

    private CoreEntitySpatialEngine() {
    }

    private static void onModuleDisabled() {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH)
                && !RuntimeFlags.isEnabled(TickRustModuleId.CORE_ITEM_XP_MERGE)) {
            clearAll();
        }
    }

    public static void clearAll() {
        synchronized (LEVELS) {
            for (LevelSpatialSnapshot snap : LEVELS.values()) {
                snap.clearState();
            }
            LEVELS.clear();
            lastSnapCache = null;
        }
    }

    public static void onLevelUnload(ServerLevel level) {
        LevelSpatialSnapshot removed;
        synchronized (LEVELS) {
            removed = LEVELS.remove(level);
            LastSnap cached = lastSnapCache;
            if (cached != null && cached.levelRef().get() == level) {
                lastSnapCache = null;
            }
        }
        if (removed != null) {
            removed.clearState();
        }
    }

    public static void onLevelPreTick(ServerLevel level) {
        boolean pushActive = RuntimeFlags.isEnabled(TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH)
                && !LithiumCompatProbe.isRuleEnabled("mixin.entity.collisions.unpushable_cramming");
        boolean mergeEnabled = RuntimeFlags.isEnabled(TickRustModuleId.CORE_ITEM_XP_MERGE);
        boolean itemMergeActive = mergeEnabled
                && !GET_IT_TOGETHER_LOADED
                && !LithiumCompatProbe.isRuleEnabled("mixin.experimental.entity.item_entity_merging");
        boolean xpMergeActive = mergeEnabled && !CLUMPS_LOADED;
        if (!pushActive && !itemMergeActive && !xpMergeActive) {
            return;
        }
        if (level == null || level.players().isEmpty()) {
            return;
        }
        long gameTime = level.getGameTime();
        LevelSpatialSnapshot snap = getOrCreateSnapshot(level);
        snap.rebuild(level, gameTime, pushActive, itemMergeActive, xpMergeActive);
    }

    public static boolean tryApplyPrecomputedPush(LivingEntity entity) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH)) {
            return false;
        }
        if (entity == null || !(entity.level() instanceof ServerLevel level)) {
            return false;
        }
        if (entity.isPassenger()
                || entity.isVehicle()
                || entity instanceof Player
                || !entity.isPushable()
                || entity.getTeam() != null
                || OVERRIDES_DO_PUSH.get(entity.getClass())) {
            return false;
        }
        LevelSpatialSnapshot snap = getExistingSnapshot(level);
        if (snap == null || snap.tick != level.getGameTime() || !snap.valid) {
            return false;
        }
        int idx = snap.idToIndex.getOrDefault(entity.getId(), -1);
        if (idx < 0 || idx >= snap.count || snap.skipFastPush[idx]) {
            return false;
        }
        int cram = snap.cramCounts[idx];
        if (cram > 0) {
            int maxCram = level.getGameRules().getInt(GameRules.RULE_MAX_ENTITY_CRAMMING);
            if (maxCram > 0 && cram > maxCram - 1 && entity.getRandom().nextInt(4) == 0) {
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
        if (GET_IT_TOGETHER_LOADED || !RuntimeFlags.isEnabled(TickRustModuleId.CORE_ITEM_XP_MERGE)) {
            return false;
        }
        if (item == null || item.getClass() != ItemEntity.class || !(item.level() instanceof ServerLevel level)) {
            return false;
        }
        LevelSpatialSnapshot snap = getExistingSnapshot(level);
        return snap != null && snap.tick == level.getGameTime() && snap.handledItemIds.contains(item.getId());
    }

    public static boolean wasXpHandledThisTick(ExperienceOrb orb) {
        if (CLUMPS_LOADED || !RuntimeFlags.isEnabled(TickRustModuleId.CORE_ITEM_XP_MERGE)) {
            return false;
        }
        if (orb == null || orb.getClass() != ExperienceOrb.class || !(orb.level() instanceof ServerLevel level)) {
            return false;
        }
        LevelSpatialSnapshot snap = getExistingSnapshot(level);
        return snap != null && snap.tick == level.getGameTime() && snap.handledXpIds.contains(orb.getId());
    }

    @SuppressWarnings("unchecked")
    public static List<LivingEntity> tryQueryNearestLiving(ServerLevel level, LivingEntity self, int radiusXZ, int radiusY) {
        if (level == null || self == null || !RuntimeFlags.isEnabled(TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH)) {
            return null;
        }
        EntitySectionStorage<Entity> storage = getSectionStorage(level);
        if (storage == null) {
            return null;
        }
        AABB box = self.getBoundingBox().inflate(radiusXZ, radiusY, radiusXZ);
        List<LivingEntity> found = new ArrayList<>(16);
        storage.forEachAccessibleNonEmptySection(box, sec -> {
            sec.getEntities(box, entity -> {
                if (entity != self && entity instanceof LivingEntity living && living.isAlive()) {
                    found.add(living);
                }
                return AbortableIterationConsumer.Continuation.CONTINUE;
            });
            return AbortableIterationConsumer.Continuation.CONTINUE;
        });
        if (found.size() > 1) {
            found.sort((a, b) -> Double.compare(self.distanceToSqr(a), self.distanceToSqr(b)));
        }
        return found;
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
                        // 2 * 0.05 matches full Vanilla symmetric tick impulse (A->B + B->A)
                        double scale = (flags[j] & FLAG_LIVING) != 0 ? 0.10 : 0.05;
                        accDx -= d0 * scale;
                        accDz -= d1 * scale;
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

    @SuppressWarnings("unchecked")
    private static EntitySectionStorage<Entity> getSectionStorage(ServerLevel level) {
        if (!(level instanceof ServerLevelEntityManagerAccessor levelAcc)) {
            return null;
        }
        PersistentEntitySectionManager<Entity> mgr = levelAcc.tickrust$getEntityManager();
        if (!(mgr instanceof EntitySectionManagerAccessor mgrAcc)) {
            return null;
        }
        return (EntitySectionStorage<Entity>) mgrAcc.tickrust$getSectionStorage();
    }

    private static LevelSpatialSnapshot getExistingSnapshot(ServerLevel level) {
        LastSnap cached = lastSnapCache;
        if (cached != null && cached.levelRef().get() == level) {
            return cached.snap();
        }
        synchronized (LEVELS) {
            LevelSpatialSnapshot s = LEVELS.get(level);
            if (s != null) {
                lastSnapCache = new LastSnap(new WeakReference<>(level), s);
            }
            return s;
        }
    }

    private static LevelSpatialSnapshot getOrCreateSnapshot(ServerLevel level) {
        LastSnap cached = lastSnapCache;
        if (cached != null && cached.levelRef().get() == level) {
            return cached.snap();
        }
        synchronized (LEVELS) {
            LevelSpatialSnapshot s = LEVELS.computeIfAbsent(level, k -> new LevelSpatialSnapshot());
            lastSnapCache = new LastSnap(new WeakReference<>(level), s);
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

    private static int hashCell(int cx, int cy, int cz, int mask) {
        int h = cx * 73856093 ^ cy * 19349663 ^ cz * 83492791;
        return (h ^ (h >>> 16)) & mask;
    }

    private static int nextPow2(int v) {
        int n = Integer.highestOneBit(Math.max(16, v) - 1) << 1;
        return n > 0 ? n : 65536;
    }

    private static int findHead(int[] parent, int x) {
        int r = x;
        while (parent[r] != r) {
            r = parent[r];
        }
        while (parent[x] != r) {
            int p = parent[x];
            parent[x] = r;
            x = p;
        }
        return r;
    }

    private static final class LevelSpatialSnapshot {
        long tick = Long.MIN_VALUE;
        boolean valid = false;
        int count = 0;

        final Int2IntOpenHashMap idToIndex = new Int2IntOpenHashMap(256);
        final ReferenceOpenHashSet<EntitySection<Entity>> visitedSections = new ReferenceOpenHashSet<>(64);
        final LongOpenHashSet visitedSectionKeys = new LongOpenHashSet(64);
        final List<Entity> scratchEntities = new ArrayList<>(256);
        final List<ItemEntity> scratchItems = new ArrayList<>(128);
        final List<ExperienceOrb> scratchXp = new ArrayList<>(64);
        final IntOpenHashSet handledItemIds = new IntOpenHashSet(128);
        final IntOpenHashSet handledXpIds = new IntOpenHashSet(64);

        double[] minX = new double[256];
        double[] minY = new double[256];
        double[] minZ = new double[256];
        double[] maxX = new double[256];
        double[] maxY = new double[256];
        double[] maxZ = new double[256];
        int[] entityFlags = new int[256];
        int[] cellHead = new int[512];
        int[] nextInCell = new int[256];
        double[] pushDx = new double[256];
        double[] pushDz = new double[256];
        int[] cramCounts = new int[256];
        boolean[] skipFastPush = new boolean[256];

        double[] mergeX = new double[128];
        double[] mergeY = new double[128];
        double[] mergeZ = new double[128];
        long[] mergeKey = new long[128];
        int[] mergeCellHead = new int[256];
        int[] mergeNext = new int[128];
        boolean[] mergeConsumed = new boolean[128];
        int[] mergeOutPairs = new int[256];
        boolean[] mergeFailed = new boolean[128];
        int[] clusterHead = new int[128];

        long lastRadiusRefreshTick = Long.MIN_VALUE;
        double cachedItemRadius = 0.5;
        double cachedXpRadius = 0.5;
        int cachedXpFraction = 40;

        void clearState() {
            idToIndex.clear();
            visitedSections.clear();
            visitedSectionKeys.clear();
            scratchEntities.clear();
            scratchItems.clear();
            scratchXp.clear();
            handledItemIds.clear();
            handledXpIds.clear();
            valid = false;
            count = 0;
        }

        void rebuild(
                ServerLevel level,
                long gameTime,
                boolean pushActive,
                boolean itemMergeActive,
                boolean xpMergeActive
        ) {
            this.tick = gameTime;
            this.valid = false;
            this.count = 0;
            idToIndex.clear();
            visitedSections.clear();
            visitedSectionKeys.clear();
            scratchEntities.clear();
            scratchItems.clear();
            scratchXp.clear();
            handledItemIds.clear();
            handledXpIds.clear();

            EntitySectionStorage<Entity> storage = getSectionStorage(level);
            if (storage == null) {
                return;
            }
            try {
                int simDist = level.getServer() != null
                        ? Math.max(4, Math.min(16, level.getServer().getPlayerList().getSimulationDistance()))
                        : 8;
                double radius = (simDist + 1) * 16.0;
                double minYWorld = level.getMinBuildHeight();
                double maxYWorld = level.getMaxBuildHeight();

                List<ServerPlayer> players = level.players();
                for (int p = 0, pLen = players.size(); p < pLen; p++) {
                    ServerPlayer sp = players.get(p);
                    AABB playerBox = new AABB(
                            sp.getX() - radius, minYWorld, sp.getZ() - radius,
                            sp.getX() + radius, maxYWorld, sp.getZ() + radius
                    );
                    storage.forEachAccessibleNonEmptySection(playerBox, sec -> {
                        if (sec.size() < MIN_SECTION_ENTITIES || !sec.getStatus().isTicking()) {
                            return AbortableIterationConsumer.Continuation.CONTINUE;
                        }
                        if (!visitedSections.add(sec)) {
                            return AbortableIterationConsumer.Continuation.CONTINUE;
                        }
                        if (pushActive) {
                            sec.getEntities(ALL_ENTITIES_AABB, e -> {
                                if (e == null || !e.isAlive() || e.isRemoved() || TickRust.isEntityExternallyFrozen(e)) {
                                    return AbortableIterationConsumer.Continuation.CONTINUE;
                                }
                                visitedSectionKeys.add(SectionPos.asLong(
                                        e.getBlockX() >> 4, e.getBlockY() >> 4, e.getBlockZ() >> 4));
                                if (itemMergeActive && e.getClass() == ItemEntity.class) {
                                    ItemEntity item = (ItemEntity) e;
                                    if (item instanceof CoreItemEntityAccess acc && acc.tickrust$isMergable()) {
                                        scratchItems.add(item);
                                    }
                                    return AbortableIterationConsumer.Continuation.CONTINUE;
                                }
                                if (xpMergeActive && e.getClass() == ExperienceOrb.class) {
                                    ExperienceOrb orb = (ExperienceOrb) e;
                                    if (orb instanceof CoreExperienceOrbAccess) {
                                        scratchXp.add(orb);
                                    }
                                    return AbortableIterationConsumer.Continuation.CONTINUE;
                                }
                                if (!e.isSpectator() && e.isPushable()) {
                                    idToIndex.put(e.getId(), scratchEntities.size());
                                    scratchEntities.add(e);
                                }
                                return AbortableIterationConsumer.Continuation.CONTINUE;
                            });
                        } else {
                            if (itemMergeActive) {
                                sec.getEntities(ITEM_TYPE_TEST, ALL_ENTITIES_AABB, item -> {
                                    if (item != null
                                            && item.getClass() == ItemEntity.class
                                            && item.isAlive()
                                            && !item.isRemoved()
                                            && !TickRust.isEntityExternallyFrozen(item)
                                            && item instanceof CoreItemEntityAccess acc
                                            && acc.tickrust$isMergable()) {
                                        scratchItems.add(item);
                                    }
                                    return AbortableIterationConsumer.Continuation.CONTINUE;
                                });
                            }
                            if (xpMergeActive) {
                                sec.getEntities(XP_TYPE_TEST, ALL_ENTITIES_AABB, orb -> {
                                    if (orb != null
                                            && orb.getClass() == ExperienceOrb.class
                                            && orb.isAlive()
                                            && !orb.isRemoved()
                                            && !TickRust.isEntityExternallyFrozen(orb)
                                            && orb instanceof CoreExperienceOrbAccess) {
                                        scratchXp.add(orb);
                                    }
                                    return AbortableIterationConsumer.Continuation.CONTINUE;
                                });
                            }
                        }
                        return AbortableIterationConsumer.Continuation.CONTINUE;
                    });
                }

                if (pushActive && scratchEntities.size() >= MIN_ENTITIES_FOR_BATCH) {
                    runSpatialPushJava(storage);
                }
                if (itemMergeActive && scratchItems.size() >= MIN_ITEMS_FOR_MERGE) {
                    refreshServerCoreRadiiIfDue(gameTime);
                    runBatchItemMerge();
                }
                if (xpMergeActive && scratchXp.size() >= MIN_XP_ORBS_FOR_MERGE) {
                    refreshServerCoreRadiiIfDue(gameTime);
                    runBatchXpMerge();
                }
            } finally {
                visitedSections.clear();
                visitedSectionKeys.clear();
                scratchEntities.clear();
                scratchItems.clear();
                scratchXp.clear();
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

        private void ensurePushArrays(int n) {
            if (minX.length < n) {
                int cap = Math.max(n, minX.length * 2);
                minX = new double[cap];
                minY = new double[cap];
                minZ = new double[cap];
                maxX = new double[cap];
                maxY = new double[cap];
                maxZ = new double[cap];
                entityFlags = new int[cap];
                nextInCell = new int[cap];
                pushDx = new double[cap];
                pushDz = new double[cap];
                cramCounts = new int[cap];
                skipFastPush = new boolean[cap];
            }
            int hashCap = nextPow2(Math.max(256, n * 2));
            if (cellHead.length < hashCap) {
                cellHead = new int[hashCap];
            }
        }

        private void runSpatialPushJava(EntitySectionStorage<Entity> storage) {
            int n = scratchEntities.size();
            this.count = n;
            ensurePushArrays(n);

            boolean telemetry = RuntimeFlags.isTelemetryEnabled();
            long t0 = telemetry ? System.nanoTime() : 0L;

            int hashCap = nextPow2(Math.max(256, n * 2));
            int hashMask = hashCap - 1;
            Arrays.fill(cellHead, 0, hashCap, -1);

            for (int i = 0; i < n; i++) {
                Entity e = scratchEntities.get(i);
                AABB bb = e.getBoundingBox();
                minX[i] = bb.minX;
                minY[i] = bb.minY;
                minZ[i] = bb.minZ;
                maxX[i] = bb.maxX;
                maxY[i] = bb.maxY;
                maxZ[i] = bb.maxZ;
                boolean isLiving = e instanceof LivingEntity;
                boolean hasTeam = e.getTeam() != null;
                boolean selfHandled = isLiving
                        && !(e instanceof Player)
                        && !e.isPassenger()
                        && !e.isVehicle()
                        && !hasTeam
                        && !OVERRIDES_DO_PUSH.get(e.getClass());
                if (selfHandled) {
                    int secMinX = Mth.floor(bb.minX - 2.0) >> 4;
                    int secMaxX = Mth.floor(bb.maxX + 2.0) >> 4;
                    int secMinY = Mth.floor(bb.minY - 4.0) >> 4;
                    int secMaxY = Mth.floor(bb.maxY + 2.0) >> 4;
                    int secMinZ = Mth.floor(bb.minZ - 2.0) >> 4;
                    int secMaxZ = Mth.floor(bb.maxZ + 2.0) >> 4;
                    if (secMinX != secMaxX || secMinY != secMaxY || secMinZ != secMaxZ) {
                        secCheck:
                        for (int sx = secMinX; sx <= secMaxX; sx++) {
                            for (int sy = secMinY; sy <= secMaxY; sy++) {
                                for (int sz = secMinZ; sz <= secMaxZ; sz++) {
                                    long key = SectionPos.asLong(sx, sy, sz);
                                    if (!visitedSectionKeys.contains(key)) {
                                        EntitySection<Entity> neighbor = storage.getSection(key);
                                        if (neighbor != null && !neighbor.isEmpty()) {
                                            selfHandled = false;
                                            break secCheck;
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                int fl = FLAG_PUSHABLE
                        | (isLiving ? FLAG_LIVING : 0)
                        | (selfHandled ? FLAG_SELF_HANDLED : 0)
                        | (hasTeam ? FLAG_HAS_TEAM : 0);
                entityFlags[i] = fl;
                skipFastPush[i] = !selfHandled;
                pushDx[i] = 0.0;
                pushDz[i] = 0.0;
                cramCounts[i] = 0;

                int cx = Mth.floor((bb.minX + bb.maxX) * 0.25);
                int cy = Mth.floor((bb.minY + bb.maxY) * 0.25);
                int cz = Mth.floor((bb.minZ + bb.maxZ) * 0.25);
                int bucket = hashCell(cx, cy, cz, hashMask);
                nextInCell[i] = cellHead[bucket];
                cellHead[bucket] = i;
            }

            for (int i = 0; i < n; i++) {
                if (skipFastPush[i]) {
                    continue;
                }
                Entity ei = scratchEntities.get(i);
                double iMinX = minX[i];
                double iMinY = minY[i];
                double iMinZ = minZ[i];
                double iMaxX = maxX[i];
                double iMaxY = maxY[i];
                double iMaxZ = maxZ[i];
                double ix = (iMinX + iMaxX) * 0.5;
                double iz = (iMinZ + iMaxZ) * 0.5;

                int minCellX = Mth.floor((iMinX - 1.0) * 0.5);
                int maxCellX = Mth.floor((iMaxX + 1.0) * 0.5);
                int minCellY = Mth.floor((iMinY - 1.0) * 0.5);
                int maxCellY = Mth.floor((iMaxY + 1.0) * 0.5);
                int minCellZ = Mth.floor((iMinZ - 1.0) * 0.5);
                int maxCellZ = Mth.floor((iMaxZ + 1.0) * 0.5);

                double accDx = 0.0;
                double accDz = 0.0;
                int cram = 0;
                boolean teamConflict = false;

                outer:
                for (int cx = minCellX; cx <= maxCellX; cx++) {
                    for (int cy = minCellY; cy <= maxCellY; cy++) {
                        for (int cz = minCellZ; cz <= maxCellZ; cz++) {
                            int j = cellHead[hashCell(cx, cy, cz, hashMask)];
                            while (j >= 0) {
                                if (j != i
                                        && iMinX < maxX[j] && iMaxX > minX[j]
                                        && iMinY < maxY[j] && iMaxY > minY[j]
                                        && iMinZ < maxZ[j] && iMaxZ > minZ[j]) {
                                    if ((entityFlags[j] & FLAG_HAS_TEAM) != 0) {
                                        teamConflict = true;
                                        break outer;
                                    }
                                    Entity ej = scratchEntities.get(j);
                                    if (!ei.isPassengerOfSameVehicle(ej)) {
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
                                            // If j's pushEntities() is also cancelled by TickRust, apply symmetric 2*0.05;
                                            // if j runs Vanilla (vehicle/passenger/player/non-living), apply 0.05 for i's side only.
                                            double scale = (entityFlags[j] & FLAG_SELF_HANDLED) != 0 ? 0.10 : 0.05;
                                            accDx -= d0 * scale;
                                            accDz -= d1 * scale;
                                        }
                                    }
                                }
                                j = nextInCell[j];
                            }
                        }
                    }
                }
                if (teamConflict) {
                    skipFastPush[i] = true;
                } else {
                    pushDx[i] = accDx;
                    pushDz[i] = accDz;
                    cramCounts[i] = cram;
                }
            }

            this.valid = true;
            if (telemetry) {
                CoreBlockEntityClusterEngine.recordModuleCall(
                        TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH,
                        true,
                        false,
                        false,
                        System.nanoTime() - t0,
                        HDR_SLOT_SPATIAL_PUSH
                );
            }
        }

        private void ensureMergeScratch(int n) {
            if (mergeX.length < n) {
                int cap = Math.max(n, mergeX.length * 2);
                mergeX = new double[cap];
                mergeY = new double[cap];
                mergeZ = new double[cap];
                mergeKey = new long[cap];
                mergeNext = new int[cap];
                mergeConsumed = new boolean[cap];
                mergeOutPairs = new int[cap * 2];
                mergeFailed = new boolean[cap];
                clusterHead = new int[cap];
            }
            int hashCap = nextPow2(Math.max(128, n * 2));
            if (mergeCellHead.length < hashCap) {
                mergeCellHead = new int[hashCap];
            }
            Arrays.fill(mergeFailed, 0, n, false);
            Arrays.fill(mergeConsumed, 0, n, false);
        }

        private int solveMergeSpatialHash(int n, double radiusXZ, double radiusY) {
            if (n < 2) {
                return 0;
            }
            int hashCap = nextPow2(Math.max(128, n * 2));
            int hashMask = hashCap - 1;
            Arrays.fill(mergeCellHead, 0, hashCap, -1);

            double cellXZ = Math.max(1.0, radiusXZ);
            double cellY = Math.max(0.5, radiusY);
            double invXZ = 1.0 / cellXZ;
            double invY = 1.0 / cellY;

            for (int i = 0; i < n; i++) {
                int cx = Mth.floor(mergeX[i] * invXZ);
                int cy = Mth.floor(mergeY[i] * invY);
                int cz = Mth.floor(mergeZ[i] * invXZ);
                int b = hashCell(cx, cy, cz, hashMask);
                mergeNext[i] = mergeCellHead[b];
                mergeCellHead[b] = i;
            }

            int maxPairs = mergeOutPairs.length / 2;
            int pairs = 0;
            for (int i = 0; i < n && pairs < maxPairs; i++) {
                if (mergeConsumed[i]) {
                    continue;
                }
                double ix = mergeX[i];
                double iy = mergeY[i];
                double iz = mergeZ[i];
                long key = mergeKey[i];
                int cx0 = Mth.floor((ix - radiusXZ) * invXZ);
                int cx1 = Mth.floor((ix + radiusXZ) * invXZ);
                int cy0 = Mth.floor((iy - radiusY) * invY);
                int cy1 = Mth.floor((iy + radiusY) * invY);
                int cz0 = Mth.floor((iz - radiusXZ) * invXZ);
                int cz1 = Mth.floor((iz + radiusXZ) * invXZ);

                for (int cx = cx0; cx <= cx1 && pairs < maxPairs; cx++) {
                    for (int cy = cy0; cy <= cy1 && pairs < maxPairs; cy++) {
                        for (int cz = cz0; cz <= cz1 && pairs < maxPairs; cz++) {
                            int j = mergeCellHead[hashCell(cx, cy, cz, hashMask)];
                            while (j >= 0 && pairs < maxPairs) {
                                if (j > i && !mergeConsumed[j] && mergeKey[j] == key
                                        && Math.abs(mergeX[j] - ix) <= radiusXZ
                                        && Math.abs(mergeZ[j] - iz) <= radiusXZ
                                        && Math.abs(mergeY[j] - iy) <= radiusY) {
                                    mergeConsumed[j] = true;
                                    mergeOutPairs[pairs * 2] = i;
                                    mergeOutPairs[pairs * 2 + 1] = j;
                                    pairs++;
                                }
                                j = mergeNext[j];
                            }
                        }
                    }
                }
            }
            return pairs;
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
            ensureMergeScratch(n);
            boolean telemetry = RuntimeFlags.isTelemetryEnabled();
            long t0 = telemetry ? System.nanoTime() : 0L;

            double radius = cachedItemRadius;
            double searchXZ = radius + 0.25;
            double searchY = 0.25;

            for (int i = 0; i < n; i++) {
                ItemEntity item = scratchItems.get(i);
                mergeX[i] = item.getX();
                mergeY[i] = item.getY();
                mergeZ[i] = item.getZ();
                mergeKey[i] = itemGroupKey(item);
                clusterHead[i] = i;
            }
            int pairCount = solveMergeSpatialHash(n, searchXZ, searchY);
            for (int p = 0; p < pairCount; p++) {
                applyItemMergePair(mergeOutPairs[p * 2], mergeOutPairs[p * 2 + 1], n, radius);
            }
            for (int i = 0; i < n; i++) {
                if (!mergeFailed[i]) {
                    handledItemIds.add(scratchItems.get(i).getId());
                }
            }
            if (telemetry) {
                CoreBlockEntityClusterEngine.recordModuleCall(
                        TickRustModuleId.CORE_ITEM_XP_MERGE,
                        true,
                        false,
                        pairCount == 0,
                        System.nanoTime() - t0,
                        HDR_SLOT_ITEM_XP_MERGE
                );
            }
        }

        private void applyItemMergePair(int rawDstIdx, int rawSrcIdx, int n, double radius) {
            if (rawDstIdx < 0 || rawDstIdx >= n || rawSrcIdx < 0 || rawSrcIdx >= n) {
                return;
            }
            int dstIdx = findHead(clusterHead, rawDstIdx);
            int srcIdx = findHead(clusterHead, rawSrcIdx);
            if (dstIdx == srcIdx) {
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
            AABB dstBb = dst.getBoundingBox();
            AABB srcBb = src.getBoundingBox();
            if (dstBb.minX - radius < srcBb.maxX && dstBb.maxX + radius > srcBb.minX
                    && dstBb.minY < srcBb.maxY && dstBb.maxY > srcBb.minY
                    && dstBb.minZ - radius < srcBb.maxZ && dstBb.maxZ + radius > srcBb.minZ) {
                dstAcc.tickrust$tryToMerge(src);
                if (dst.isRemoved() && !src.isRemoved()) {
                    clusterHead[dstIdx] = srcIdx;
                } else if (src.isRemoved() && !dst.isRemoved()) {
                    clusterHead[srcIdx] = dstIdx;
                } else if (!dst.isRemoved() && !src.isRemoved()) {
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
            ensureMergeScratch(n);
            boolean telemetry = RuntimeFlags.isTelemetryEnabled();
            long t0 = telemetry ? System.nanoTime() : 0L;

            double radius = cachedXpRadius;
            double search = radius + 0.5;
            int fraction = cachedXpFraction;

            for (int i = 0; i < n; i++) {
                ExperienceOrb orb = scratchXp.get(i);
                mergeX[i] = orb.getX();
                mergeY[i] = orb.getY();
                mergeZ[i] = orb.getZ();
                mergeKey[i] = (((long) orb.value) << 16) | (Math.floorMod(orb.getId(), fraction) & 0xFFFFL);
            }
            int pairCount = solveMergeSpatialHash(n, search, search);
            for (int p = 0; p < pairCount; p++) {
                applyXpMergePair(mergeOutPairs[p * 2], mergeOutPairs[p * 2 + 1], n, radius);
            }
            for (int i = 0; i < n; i++) {
                if (!mergeFailed[i]) {
                    handledXpIds.add(scratchXp.get(i).getId());
                }
            }
            if (telemetry) {
                CoreBlockEntityClusterEngine.recordModuleCall(
                        TickRustModuleId.CORE_ITEM_XP_MERGE,
                        true,
                        false,
                        pairCount == 0,
                        System.nanoTime() - t0,
                        HDR_SLOT_ITEM_XP_MERGE
                );
            }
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
            AABB dstBb = dst.getBoundingBox();
            AABB srcBb = src.getBoundingBox();
            if (dstAcc.tickrust$canMerge(src)
                    && dstBb.minX - radius < srcBb.maxX && dstBb.maxX + radius > srcBb.minX
                    && dstBb.minY - radius < srcBb.maxY && dstBb.maxY + radius > srcBb.minY
                    && dstBb.minZ - radius < srcBb.maxZ && dstBb.maxZ + radius > srcBb.minZ) {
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
