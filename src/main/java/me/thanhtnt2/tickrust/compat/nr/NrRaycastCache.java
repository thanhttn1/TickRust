package me.thanhtnt2.tickrust.compat.nr;

import igentuman.nr.radiation.shielding.world.AttenuationResult;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.WeakHashMap;

public final class NrRaycastCache {
    private static final class LevelRayCache {
        long bucket = Long.MIN_VALUE;
        final Long2ObjectOpenHashMap<AttenuationResult> map = new Long2ObjectOpenHashMap<>(256);
    }

    private static final Map<ServerLevel, LevelRayCache> RAY_CACHE = new WeakHashMap<>();

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_NUCLEAR_RADIATION_RUST, () -> {
            synchronized (RAY_CACHE) {
                RAY_CACHE.clear();
            }
        });
    }

    private NrRaycastCache() {
    }

    public static AttenuationResult lookup(ServerLevel level, Vec3 from, Vec3 to) {
        long bucket = level.getGameTime() >>> 3;
        long key = rayKey(from, to);
        synchronized (RAY_CACHE) {
            LevelRayCache cache = RAY_CACHE.get(level);
            if (cache != null && cache.bucket == bucket) {
                return cache.map.get(key);
            }
        }
        return null;
    }

    public static void store(ServerLevel level, Vec3 from, Vec3 to, AttenuationResult res) {
        long bucket = level.getGameTime() >>> 3;
        long key = rayKey(from, to);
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
                cache.map.put(key, res);
            }
        }
    }

    private static long rayKey(Vec3 a, Vec3 b) {
        long h = ((long) (int) Math.floor(a.x)) * 0x9E37_79B9_7F4A_7C15L;
        h ^= ((long) (int) Math.floor(a.y)) * 0xBF58_476D_1CE4_E5B9L;
        h ^= ((long) (int) Math.floor(a.z)) * 0x94D0_49BB_1331_11EBL;
        h = Long.rotateLeft(h, 19);
        h ^= ((long) (int) Math.floor(b.x)) * 0x517C_C1B7_2722_0A95L;
        h ^= ((long) (int) Math.floor(b.y)) * 0x2545_F491_4F6C_DD1DL;
        h ^= ((long) (int) Math.floor(b.z)) * 0xD6E8_FEB8_6659_FD93L;
        return h;
    }
}
