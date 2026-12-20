package me.thanhtnt2.tickrust.compat.industrial;

import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.concurrent.ConcurrentHashMap;

public final class AdAstraGravityCache {
    private static final long TTL_NS = 10_000_000_000L; // ~200 ticks at 20 TPS

    private record GravityEntry(long storedNs, float gravity) {
    }

    private static final ConcurrentHashMap<ResourceKey<Level>, GravityEntry> DIM_GRAVITY_CACHE = new ConcurrentHashMap<>(16);

    static {
        TickRust.registerTagsUpdatedHook(AdAstraGravityCache::clearAll);
        TickRust.registerUnloadHook(AdAstraGravityCache::clearAll);
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_AD_ASTRA, AdAstraGravityCache::clearAll);
    }

    private AdAstraGravityCache() {
    }

    public static void clearAll() {
        DIM_GRAVITY_CACHE.clear();
    }

    public static Float get(ResourceKey<Level> key) {
        GravityEntry entry = DIM_GRAVITY_CACHE.get(key);
        if (entry == null) {
            return null;
        }
        long age = System.nanoTime() - entry.storedNs();
        if (age < 0L || age >= TTL_NS) {
            DIM_GRAVITY_CACHE.remove(key, entry);
            return null;
        }
        return entry.gravity();
    }

    public static void put(ResourceKey<Level> key, float value) {
        if (DIM_GRAVITY_CACHE.size() >= 256) {
            DIM_GRAVITY_CACHE.clear();
        }
        DIM_GRAVITY_CACHE.put(key, new GravityEntry(System.nanoTime(), value));
    }
}
