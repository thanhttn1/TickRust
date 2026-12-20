package me.thanhtnt2.tickrust.core;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicLong;

public final class CoreSymmetricLosCache {
    public static final byte UNKNOWN = 0;
    public static final byte VISIBLE = 1;
    public static final byte BLOCKED = 2;

    private static final double EYE_Y_SYMMETRY_EPSILON = 0.05;
    private static final double MAX_LOS_DIST_SQ = 128.0 * 128.0;
    private static final int HDR_SLOT_LOS = 1;
    private static final boolean IMPROVED_MOBS_LOADED = TickRustModuleId.isModLoadedSafe("improvedmobs");

    private static final ClassValue<Boolean> OVERRIDES_HAS_LOS = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            if (type == LivingEntity.class) {
                return Boolean.FALSE;
            }
            Class<?> cur = type;
            while (cur != null && cur != LivingEntity.class && cur != Object.class) {
                try {
                    cur.getDeclaredMethod("hasLineOfSight", Entity.class);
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

    private record LastTable(WeakReference<ServerLevel> levelRef, TickLosTable table) {
    }

    private static final Map<ServerLevel, TickLosTable> TABLES = new WeakHashMap<>();
    private static volatile LastTable lastTableCache;
    private static final AtomicLong GLOBAL_BLOCK_EPOCH = new AtomicLong(0L);

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_SYMMETRIC_LOS, CoreSymmetricLosCache::clearAll);
    }

    private CoreSymmetricLosCache() {
    }

    public static void notifyBlockChanged(ServerLevel level) {
        long nextEpoch = GLOBAL_BLOCK_EPOCH.incrementAndGet();
        if (level == null) {
            return;
        }
        TickLosTable table = getExistingTable(level);
        if (table != null) {
            table.blockEpoch = nextEpoch;
        }
    }

    public static void clearAll() {
        synchronized (TABLES) {
            TABLES.clear();
            lastTableCache = null;
        }
    }

    public static void onLevelUnload(ServerLevel level) {
        synchronized (TABLES) {
            TABLES.remove(level);
            LastTable cached = lastTableCache;
            if (cached != null && cached.levelRef().get() == level) {
                lastTableCache = null;
            }
        }
    }

    public static byte lookup(Mob observer, Entity target) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_SYMMETRIC_LOS) || IMPROVED_MOBS_LOADED) {
            return UNKNOWN;
        }
        if (observer == null || target == null || observer.level() != target.level()) {
            return UNKNOWN;
        }
        if (!(observer.level() instanceof ServerLevel level) || isSableSubLevel(level)) {
            return UNKNOWN;
        }
        if (OVERRIDES_HAS_LOS.get(observer.getClass()) || OVERRIDES_HAS_LOS.get(target.getClass())) {
            return UNKNOWN;
        }
        if (Math.abs(observer.getEyeY() - target.getEyeY()) > EYE_Y_SYMMETRY_EPSILON) {
            return UNKNOWN;
        }
        TickLosTable table = getTable(level);
        long now = level.getGameTime();
        long epoch = GLOBAL_BLOCK_EPOCH.get();
        if (table.tick != now || table.cachedEpoch != epoch) {
            table.reset(now, epoch);
            return UNKNOWN;
        }
        long packed = table.map.get(pairKey(observer.getId(), target.getId()));
        if (packed == 0L) {
            return UNKNOWN;
        }
        long expectedTag = quantizeEndpointsTag(observer, target);
        if ((packed & ~0x3L) != expectedTag) {
            return UNKNOWN;
        }
        return (byte) (packed & 0x3L);
    }

    public static void store(Mob observer, Entity target, boolean canSee) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_SYMMETRIC_LOS) || IMPROVED_MOBS_LOADED) {
            return;
        }
        if (observer == null || target == null || observer.level() != target.level()) {
            return;
        }
        if (!(observer.level() instanceof ServerLevel level) || isSableSubLevel(level)) {
            return;
        }
        if (OVERRIDES_HAS_LOS.get(observer.getClass()) || OVERRIDES_HAS_LOS.get(target.getClass())) {
            return;
        }
        if (Math.abs(observer.getEyeY() - target.getEyeY()) > EYE_Y_SYMMETRY_EPSILON) {
            return;
        }
        TickLosTable table = getTable(level);
        long now = level.getGameTime();
        long epoch = GLOBAL_BLOCK_EPOCH.get();
        if (table.tick != now || table.cachedEpoch != epoch) {
            table.reset(now, epoch);
        }
        if (table.map.size() < 8192) {
            long tag = quantizeEndpointsTag(observer, target);
            table.map.put(pairKey(observer.getId(), target.getId()), tag | (canSee ? VISIBLE : BLOCKED));
        }
    }

    public static byte tryFastLineOfSight(LivingEntity observer, Entity target) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_SYMMETRIC_LOS) || IMPROVED_MOBS_LOADED) {
            return -1;
        }
        if (target == null || target.level() != observer.level() || !(observer.level() instanceof ServerLevel level)) {
            return -1;
        }
        if (isSableSubLevel(level) || OVERRIDES_HAS_LOS.get(observer.getClass())) {
            return -1;
        }
        double x0 = observer.getX();
        double y0 = observer.getEyeY();
        double z0 = observer.getZ();
        double x1 = target.getX();
        double y1 = target.getEyeY();
        double z1 = target.getZ();
        double dx = x1 - x0;
        double dy = y1 - y0;
        double dz = z1 - z0;
        if (dx * dx + dy * dy + dz * dz > MAX_LOS_DIST_SQ) {
            return 0;
        }
        boolean telemetry = RuntimeFlags.isTelemetryEnabled();
        long t0 = telemetry ? System.nanoTime() : 0L;
        byte result = CoreVoxelGridBridge.raycastLosJava(level, x0, y0, z0, x1, y1, z1);
        if (telemetry) {
            long dt = System.nanoTime() - t0;
            CoreBlockEntityClusterEngine.recordModuleCall(
                    TickRustModuleId.CORE_SYMMETRIC_LOS,
                    result >= 0,
                    result < 0,
                    false,
                    dt,
                    HDR_SLOT_LOS
            );
        }
        return result;
    }

    public static long pairKey(int idA, int idB) {
        int lo = Math.min(idA, idB);
        int hi = Math.max(idA, idB);
        return (((long) lo) << 32) | (hi & 0xFFFF_FFFFL);
    }

    private static long quantizeEndpointsTag(Entity a, Entity b) {
        Entity first = a.getId() <= b.getId() ? a : b;
        Entity second = a.getId() <= b.getId() ? b : a;
        long h = 0x9E37_79B9_7F4A_7C15L;
        h = mix(h, (long) Math.floor(first.getX() * 4.0));
        h = mix(h, (long) Math.floor(first.getEyeY() * 4.0));
        h = mix(h, (long) Math.floor(first.getZ() * 4.0));
        h = mix(h, (long) Math.floor(second.getX() * 4.0));
        h = mix(h, (long) Math.floor(second.getEyeY() * 4.0));
        h = mix(h, (long) Math.floor(second.getZ() * 4.0));
        return h & ~0x3L;
    }

    private static long mix(long h, long v) {
        h ^= v * 0xBF58_476D_1CE4_E5B9L;
        return Long.rotateLeft(h, 27) * 0x94D0_49BB_1331_11EBL;
    }

    private static boolean isSableSubLevel(ServerLevel level) {
        return level.getClass().getName().contains("SubLevel");
    }

    private static TickLosTable getExistingTable(ServerLevel level) {
        LastTable cached = lastTableCache;
        if (cached != null && cached.levelRef().get() == level) {
            return cached.table();
        }
        synchronized (TABLES) {
            return TABLES.get(level);
        }
    }

    private static TickLosTable getTable(ServerLevel level) {
        LastTable cached = lastTableCache;
        if (cached != null && cached.levelRef().get() == level) {
            return cached.table();
        }
        synchronized (TABLES) {
            TickLosTable t = TABLES.computeIfAbsent(level, k -> new TickLosTable());
            lastTableCache = new LastTable(new WeakReference<>(level), t);
            return t;
        }
    }

    private static final class TickLosTable {
        long tick = Long.MIN_VALUE;
        long cachedEpoch = Long.MIN_VALUE;
        volatile long blockEpoch = 0L;
        final Long2LongOpenHashMap map = new Long2LongOpenHashMap(256);

        TickLosTable() {
            map.defaultReturnValue(0L);
        }

        void reset(long newTick, long newEpoch) {
            this.tick = newTick;
            this.cachedEpoch = newEpoch;
            if (map.size() > 2048) {
                map.clear();
                map.trim(512);
            } else {
                map.clear();
            }
        }
    }
}
