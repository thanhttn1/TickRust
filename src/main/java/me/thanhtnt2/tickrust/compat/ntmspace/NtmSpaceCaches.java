package me.thanhtnt2.tickrust.compat.ntmspace;

import com.ntmspace.trait.CBT_Atmosphere;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2FloatOpenHashMap;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;

import java.util.Map;
import java.util.WeakHashMap;

public final class NtmSpaceCaches {
    public static final float NEUTRON_MISS = Float.NEGATIVE_INFINITY;

    public record CachedAtmo(long tick, CBT_Atmosphere atmo) {
    }

    private static final Map<Level, CachedAtmo> PLANET_ATMO = new WeakHashMap<>();
    private static final Reference2FloatOpenHashMap<Item> NEUTRON_CACHE = new Reference2FloatOpenHashMap<>(512);
    private static final Map<Level, Long2LongOpenHashMap> DYSON_OCCLUSION = new WeakHashMap<>();
    private static volatile int lastSatellitePlayerCount = -1;

    static {
        NEUTRON_CACHE.defaultReturnValue(NEUTRON_MISS);
        RuntimeFlags.registerDisableCallback(TickRustModuleId.NTMSPACE_ATMOSPHERE_RUST, () -> {
            synchronized (PLANET_ATMO) {
                PLANET_ATMO.clear();
            }
        });
        RuntimeFlags.registerDisableCallback(TickRustModuleId.NTMSPACE_BREATHING_AND_NEUTRON, () -> {
            synchronized (NEUTRON_CACHE) {
                NEUTRON_CACHE.clear();
            }
        });
        RuntimeFlags.registerDisableCallback(TickRustModuleId.NTMSPACE_ORBITAL_AND_MACHINES, () -> {
            lastSatellitePlayerCount = -1;
            synchronized (DYSON_OCCLUSION) {
                DYSON_OCCLUSION.clear();
            }
        });
    }

    private NtmSpaceCaches() {
    }

    public static CachedAtmo getPlanetAtmo(Level level) {
        synchronized (PLANET_ATMO) {
            return PLANET_ATMO.get(level);
        }
    }

    public static void putPlanetAtmo(Level level, long tick, CBT_Atmosphere atmo) {
        synchronized (PLANET_ATMO) {
            PLANET_ATMO.put(level, new CachedAtmo(tick, atmo));
        }
    }

    public static float getNeutron(Item item) {
        synchronized (NEUTRON_CACHE) {
            return NEUTRON_CACHE.getFloat(item);
        }
    }

    public static void putNeutron(Item item, float value) {
        synchronized (NEUTRON_CACHE) {
            if (NEUTRON_CACHE.size() < 8192) {
                NEUTRON_CACHE.put(item, value);
            }
        }
    }

    public static long getDysonOcclusion(Level level, long posLong) {
        synchronized (DYSON_OCCLUSION) {
            Long2LongOpenHashMap map = DYSON_OCCLUSION.get(level);
            return map == null ? Long.MIN_VALUE : map.getOrDefault(posLong, Long.MIN_VALUE);
        }
    }

    public static void putDysonOcclusion(Level level, long posLong, long packed) {
        synchronized (DYSON_OCCLUSION) {
            Long2LongOpenHashMap map = DYSON_OCCLUSION.computeIfAbsent(level, k -> new Long2LongOpenHashMap(32));
            if (map.size() > 1024) {
                map.clear();
            }
            map.put(posLong, packed);
        }
    }

    public static boolean shouldSkipSatelliteSkyTick(int playerCount, int tickCount) {
        if (playerCount == 0) {
            lastSatellitePlayerCount = 0;
            return true;
        }
        if (playerCount != lastSatellitePlayerCount) {
            lastSatellitePlayerCount = playerCount;
            return false;
        }
        return (tickCount % 20) != 0;
    }
}
