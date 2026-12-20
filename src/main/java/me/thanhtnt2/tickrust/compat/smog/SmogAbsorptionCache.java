package me.thanhtnt2.tickrust.compat.smog;

import it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.level.ServerLevel;

import java.util.Map;
import java.util.WeakHashMap;

public final class SmogAbsorptionCache {
    private static final class AbsorptionEntryMap {
        final Long2LongOpenHashMap ticks = new Long2LongOpenHashMap(256);
        final Long2FloatOpenHashMap values = new Long2FloatOpenHashMap(256);

        AbsorptionEntryMap() {
            ticks.defaultReturnValue(Long.MIN_VALUE);
            values.defaultReturnValue(Float.NaN);
        }

        void clear() {
            ticks.clear();
            values.clear();
        }
    }

    private static final Map<ServerLevel, AbsorptionEntryMap> CACHE = new WeakHashMap<>();

    static {
        TickRust.registerLevelUnloadHook(SmogAbsorptionCache::onLevelUnload);
        TickRust.registerUnloadHook(SmogAbsorptionCache::clearAll);
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_ADPOTHER_AND_SMOG, SmogAbsorptionCache::clearAll);
    }

    private SmogAbsorptionCache() {
    }

    public static void onLevelUnload(ServerLevel level) {
        if (level == null) {
            return;
        }
        synchronized (CACHE) {
            CACHE.remove(level);
        }
    }

    public static void clearAll() {
        synchronized (CACHE) {
            CACHE.clear();
        }
    }

    public static float lookup(ServerLevel level, long chunkKey) {
        long now = level.getGameTime();
        synchronized (CACHE) {
            AbsorptionEntryMap map = CACHE.get(level);
            if (map != null) {
                long tick = map.ticks.get(chunkKey);
                if (tick != Long.MIN_VALUE) {
                    long dt = now - tick;
                    if (dt >= 0L && dt < 100L) {
                        return map.values.get(chunkKey);
                    }
                }
            }
        }
        return Float.NaN;
    }

    public static void store(ServerLevel level, long chunkKey, float value) {
        long now = level.getGameTime();
        synchronized (CACHE) {
            AbsorptionEntryMap map = CACHE.computeIfAbsent(level, k -> new AbsorptionEntryMap());
            if (map.ticks.size() > 4096) {
                map.clear();
            }
            map.ticks.put(chunkKey, now);
            map.values.put(chunkKey, value);
        }
    }
}
