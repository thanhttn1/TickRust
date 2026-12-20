package me.thanhtnt2.tickrust.compat.nr;

import igentuman.nr.radiation.shielding.world.AttenuationResult;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.WeakHashMap;

public final class NrRaycastCache {
    private record RayEntry(int ax, int ay, int az, int bx, int by, int bz, AttenuationResult result) {
        boolean matches(int ax, int ay, int az, int bx, int by, int bz) {
            return this.ax == ax && this.ay == ay && this.az == az
                    && this.bx == bx && this.by == by && this.bz == bz;
        }
    }

    private static final class LevelRayCache {
        long bucket = Long.MIN_VALUE;
        final Long2ObjectOpenHashMap<RayEntry> map = new Long2ObjectOpenHashMap<>(256);
    }

    private static final Map<ServerLevel, LevelRayCache> RAY_CACHE = new WeakHashMap<>();

    static {
        TickRust.registerLevelUnloadHook(NrRaycastCache::onLevelUnload);
        TickRust.registerUnloadHook(NrRaycastCache::clearAll);
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_NUCLEAR_RADIATION_RUST, NrRaycastCache::clearAll);
    }

    private NrRaycastCache() {
    }

    public static void onLevelUnload(ServerLevel level) {
        if (level == null) {
            return;
        }
        synchronized (RAY_CACHE) {
            RAY_CACHE.remove(level);
        }
    }

    public static void clearAll() {
        synchronized (RAY_CACHE) {
            RAY_CACHE.clear();
        }
    }

    public static AttenuationResult lookup(ServerLevel level, Vec3 from, Vec3 to) {
        long bucket = level.getGameTime() >>> 3;
        int ax = Mth.floor(from.x);
        int ay = Mth.floor(from.y);
        int az = Mth.floor(from.z);
        int bx = Mth.floor(to.x);
        int by = Mth.floor(to.y);
        int bz = Mth.floor(to.z);
        long key = rayKey(ax, ay, az, bx, by, bz);
        synchronized (RAY_CACHE) {
            LevelRayCache cache = RAY_CACHE.get(level);
            if (cache != null && cache.bucket == bucket) {
                RayEntry entry = cache.map.get(key);
                if (entry != null && entry.matches(ax, ay, az, bx, by, bz)) {
                    return entry.result();
                }
            }
        }
        return null;
    }

    public static void store(ServerLevel level, Vec3 from, Vec3 to, AttenuationResult res) {
        long bucket = level.getGameTime() >>> 3;
        int ax = Mth.floor(from.x);
        int ay = Mth.floor(from.y);
        int az = Mth.floor(from.z);
        int bx = Mth.floor(to.x);
        int by = Mth.floor(to.y);
        int bz = Mth.floor(to.z);
        long key = rayKey(ax, ay, az, bx, by, bz);
        synchronized (RAY_CACHE) {
            LevelRayCache cache = RAY_CACHE.computeIfAbsent(level, k -> new LevelRayCache());
            if (cache.bucket != bucket) {
                cache.bucket = bucket;
                if (cache.map.size() > 2048) {
                    cache.map.clear();
                    cache.map.trim(256);
                } else {
                    cache.map.clear();
                }
            }
            if (cache.map.size() < 4096) {
                cache.map.put(key, new RayEntry(ax, ay, az, bx, by, bz, res));
            }
        }
    }

    private static long rayKey(int ax, int ay, int az, int bx, int by, int bz) {
        long h = ((long) ax) * 0x9E37_79B9_7F4A_7C15L;
        h ^= ((long) ay) * 0xBF58_476D_1CE4_E5B9L;
        h ^= ((long) az) * 0x94D0_49BB_1331_11EBL;
        h = Long.rotateLeft(h, 19);
        h ^= ((long) bx) * 0x517C_C1B7_2722_0A95L;
        h ^= ((long) by) * 0x2545_F491_4F6C_DD1DL;
        h ^= ((long) bz) * 0xD6E8_FEB8_6659_FD93L;
        return h;
    }
}
