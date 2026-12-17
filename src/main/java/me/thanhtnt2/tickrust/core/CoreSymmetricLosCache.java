package me.thanhtnt2.tickrust.core;

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;

import java.util.Map;
import java.util.WeakHashMap;

public final class CoreSymmetricLosCache {
    private static final byte UNKNOWN = 0;
    private static final byte VISIBLE = 1;
    private static final byte BLOCKED = 2;
    private static final double EYE_Y_SYMMETRY_EPSILON = 0.05;

    private static final Map<ServerLevel, TickLosTable> TABLES = new WeakHashMap<>();

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_SYMMETRIC_LOS, CoreSymmetricLosCache::clearAll);
    }

    private CoreSymmetricLosCache() {
    }

    public static void clearAll() {
        synchronized (TABLES) {
            TABLES.clear();
        }
    }

    public static void onLevelUnload(ServerLevel level) {
        synchronized (TABLES) {
            TABLES.remove(level);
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

    public static long pairKey(int idA, int idB) {
        int lo = Math.min(idA, idB);
        int hi = Math.max(idA, idB);
        return (((long) lo) << 32) | (hi & 0xFFFF_FFFFL);
    }

    private static TickLosTable getTable(ServerLevel level) {
        synchronized (TABLES) {
            return TABLES.computeIfAbsent(level, k -> new TickLosTable());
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
