package me.thanhtnt2.tickrust.compat.industrial;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.IdentityHashMap;
import java.util.Map;

public final class AdAstraGravityCache {
    private static final Map<ResourceKey<Level>, Float> DIM_GRAVITY_CACHE = new IdentityHashMap<>(16);

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_AD_ASTRA, () -> {
            synchronized (DIM_GRAVITY_CACHE) {
                DIM_GRAVITY_CACHE.clear();
            }
        });
    }

    private AdAstraGravityCache() {
    }

    public static Float get(ResourceKey<Level> key) {
        synchronized (DIM_GRAVITY_CACHE) {
            return DIM_GRAVITY_CACHE.get(key);
        }
    }

    public static void put(ResourceKey<Level> key, float value) {
        synchronized (DIM_GRAVITY_CACHE) {
            if (DIM_GRAVITY_CACHE.size() < 256) {
                DIM_GRAVITY_CACHE.put(key, value);
            }
        }
    }
}
