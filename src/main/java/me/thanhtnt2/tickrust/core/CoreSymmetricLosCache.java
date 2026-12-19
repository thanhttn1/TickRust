package me.thanhtnt2.tickrust.core;

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

public final class CoreSymmetricLosCache {
    public static final byte UNKNOWN = 0;
    public static final byte VISIBLE = 1;
    public static final byte BLOCKED = 2;

    private static final double EYE_Y_SYMMETRY_EPSILON = 0.05;
    private static final double MAX_LOS_DIST_SQ = 128.0 * 128.0;
    private static final int HDR_SLOT_LOS = 1;

    private static final Map<ServerLevel, TickLosTable> TABLES = new WeakHashMap<>();
    private static final WeakReference<ServerLevel> EMPTY_LEVEL_REF = new WeakReference<>(null);
    private static WeakReference<ServerLevel> lastLevelRef = EMPTY_LEVEL_REF;
    private static TickLosTable lastTable;

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_SYMMETRIC_LOS, CoreSymmetricLosCache::clearAll);
    }

    private CoreSymmetricLosCache() {
    }

    public static void clearAll() {
        synchronized (TABLES) {
            TABLES.clear();
            lastLevelRef = EMPTY_LEVEL_REF;
            lastTable = null;
        }
    }

    public static void onLevelUnload(ServerLevel level) {
        synchronized (TABLES) {
            TABLES.remove(level);
            if (lastLevelRef.get() == level) {
                lastLevelRef = EMPTY_LEVEL_REF;
                lastTable = null;
            }
        }
    }

    public static byte lookup(Mob observer, Entity target) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_SYMMETRIC_LOS)) {
            return UNKNOWN;
        }
        if (!(observer.level() instanceof ServerLevel level)) {
            return UNKNOWN;
        }
        if (Math.abs(observer.getEyeY() - target.getEyeY()) > EYE_Y_SYMMETRY_EPSILON) {
            return UNKNOWN;
        }
        TickLosTable table = getTable(level);
        long now = level.getGameTime();
        if (table.tick != now) {
            table.reset(now);
            return UNKNOWN;
        }
        return table.map.get(pairKey(observer.getId(), target.getId()));
    }

    public static void store(Mob observer, Entity target, boolean canSee) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_SYMMETRIC_LOS)) {
            return;
        }
        if (!(observer.level() instanceof ServerLevel level)) {
            return;
        }
        if (Math.abs(observer.getEyeY() - target.getEyeY()) > EYE_Y_SYMMETRY_EPSILON) {
            return;
        }
        TickLosTable table = getTable(level);
        long now = level.getGameTime();
        if (table.tick != now) {
            table.reset(now);
        }
        if (table.map.size() < 8192) {
            table.map.put(pairKey(observer.getId(), target.getId()), canSee ? VISIBLE : BLOCKED);
        }
    }

    public static byte tryFastLineOfSight(LivingEntity observer, Entity target) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_SYMMETRIC_LOS)) {
            return -1;
        }
        if (target == null || target.level() != observer.level() || !(observer.level() instanceof ServerLevel level)) {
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
        byte result = CoreVoxelGridBridge.raycastLos(level, x0, y0, z0, x1, y1, z1);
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

    private static TickLosTable getTable(ServerLevel level) {
        if (lastLevelRef.get() == level && lastTable != null) {
            return lastTable;
        }
        synchronized (TABLES) {
            TickLosTable t = TABLES.computeIfAbsent(level, k -> new TickLosTable());
            lastLevelRef = new WeakReference<>(level);
            lastTable = t;
            return t;
        }
    }

    private static final class TickLosTable {
        long tick = Long.MIN_VALUE;
        final Long2ByteOpenHashMap map = new Long2ByteOpenHashMap(256);

        TickLosTable() {
            map.defaultReturnValue(UNKNOWN);
        }

        void reset(long newTick) {
            this.tick = newTick;
            if (map.size() > 2048) {
                map.clear();
                map.trim(512);
            } else {
                map.clear();
            }
        }
    }
}
