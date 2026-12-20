package me.thanhtnt2.tickrust.compat.ntmspace;

import com.ntmspace.trait.CBT_Atmosphere;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;

import java.util.concurrent.ConcurrentHashMap;

public final class NtmSpaceCaches {
    public static final float NEUTRON_MISS = Float.NEGATIVE_INFINITY;

    public record CachedAtmo(long tick, CBT_Atmosphere atmo) {
    }

    private static final ConcurrentHashMap<Level, CachedAtmo> PLANET_ATMO = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Item, Float> NEUTRON_CACHE = new ConcurrentHashMap<>(512);
    private static final ConcurrentHashMap<Level, Long2LongOpenHashMap> DYSON_OCCLUSION = new ConcurrentHashMap<>();

    static {
        TickRust.registerLevelUnloadHook(NtmSpaceCaches::onLevelUnload);
        TickRust.registerTagsUpdatedHook(NtmSpaceCaches::clearNeutronCache);
        TickRust.registerUnloadHook(NtmSpaceCaches::clearAll);

        RuntimeFlags.registerDisableCallback(TickRustModuleId.NTMSPACE_ATMOSPHERE_RUST, PLANET_ATMO::clear);
        RuntimeFlags.registerDisableCallback(TickRustModuleId.NTMSPACE_BREATHING_AND_NEUTRON, NEUTRON_CACHE::clear);
        RuntimeFlags.registerDisableCallback(TickRustModuleId.NTMSPACE_ORBITAL_AND_MACHINES, DYSON_OCCLUSION::clear);
    }

    private NtmSpaceCaches() {
    }

    public static CachedAtmo getPlanetAtmo(Level level) {
        return PLANET_ATMO.get(level);
    }

    public static void putPlanetAtmo(Level level, long tick, CBT_Atmosphere atmo) {
        PLANET_ATMO.put(level, new CachedAtmo(tick, atmo));
    }

    public static float getNeutron(Item item) {
        Float v = NEUTRON_CACHE.get(item);
        return v == null ? NEUTRON_MISS : v.floatValue();
    }

    public static void putNeutron(Item item, float value) {
        if (NEUTRON_CACHE.size() < 8192) {
            NEUTRON_CACHE.put(item, value);
        }
    }

    public static long getDysonOcclusion(Level level, long posLong) {
        Long2LongOpenHashMap map = DYSON_OCCLUSION.get(level);
        if (map == null) {
            return Long.MIN_VALUE;
        }
        synchronized (map) {
            return map.getOrDefault(posLong, Long.MIN_VALUE);
        }
    }

    public static void putDysonOcclusion(Level level, long posLong, long packed) {
        Long2LongOpenHashMap map = DYSON_OCCLUSION.computeIfAbsent(level, k -> new Long2LongOpenHashMap(32));
        synchronized (map) {
            if (map.size() > 1024) {
                map.clear();
            }
            map.put(posLong, packed);
        }
    }

    public static void clearNeutronCache() {
        NEUTRON_CACHE.clear();
    }

    public static void onLevelUnload(ServerLevel level) {
        if (level == null) {
            return;
        }
        PLANET_ATMO.remove(level);
        DYSON_OCCLUSION.remove(level);
    }

    public static void clearAll() {
        PLANET_ATMO.clear();
        NEUTRON_CACHE.clear();
        DYSON_OCCLUSION.clear();
    }
}
