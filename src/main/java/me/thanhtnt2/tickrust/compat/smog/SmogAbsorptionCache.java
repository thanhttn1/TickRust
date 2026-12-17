package me.thanhtnt2.tickrust.compat.smog;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.level.ServerLevel;

import java.util.Map;
import java.util.WeakHashMap;

public final class SmogAbsorptionCache {
    private static final class AbsorptionEntryMap {
        final Long2LongOpenHashMap entries = new Long2LongOpenHashMap(256);

        AbsorptionEntryMap() {
            entries.defaultReturnValue(Long.MIN_VALUE);
        }
    }

    private static final Map<ServerLevel, AbsorptionEntryMap> CACHE = new WeakHashMap<>();

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_ADPOTHER_AND_SMOG, () -> {
            synchronized (CACHE) {
                CACHE.clear();
            }
        });
    }

    private SmogAbsorptionCache() {
    }

    public static float lookup(ServerLevel level, long chunkKey) {
        long now = level.getGameTime();
        synchronized (CACHE) {
            AbsorptionEntryMap map = CACHE.get(level);
            if (map != null) {
                long packed = map.entries.get(chunkKey);
                if (packed != Long.MIN_VALUE) {
                    long tick = packed >>> 32;
                    if (now - tick < 100L && now >= tick) {
                        return Float.intBitsToFloat((int) packed);
                    }
                }
            }
        }
        return Float.NaN;
    }

    public static void store(ServerLevel level, long chunkKey, float value) {
        long now = level.getGameTime();
        long packed = (now << 32) | (Float.floatToRawIntBits(value) & 0xFFFF_FFFFL);
        synchronized (CACHE) {
            AbsorptionEntryMap map = CACHE.computeIfAbsent(level, k -> new AbsorptionEntryMap());
            if (map.entries.size() > 4096) {
                map.entries.clear();
            }
            map.entries.put(chunkKey, packed);
        }
    }
}
