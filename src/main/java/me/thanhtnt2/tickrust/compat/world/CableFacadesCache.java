package me.thanhtnt2.tickrust.compat.world;

import com.portingdeadmods.cable_facades.data.CableFacadeSavedData;
import com.portingdeadmods.cable_facades.data.FacadeData;
import com.portingdeadmods.cable_facades.data.helper.ChunkFacadeMap;
import com.portingdeadmods.cable_facades.data.helper.LevelFacadeMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

public final class CableFacadesCache {
    public static final Object CACHE_MISS = new Object();

    private static final Map<ServerLevel, CachedIndex> BY_LEVEL = new WeakHashMap<>();
    private static final Map<CableFacadeSavedData, CachedIndex> BY_DATA = new WeakHashMap<>();
    private static WeakReference<ServerLevel> lastLevelRef;
    private static CachedIndex lastIndex;

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_CABLE_FACADES, CableFacadesCache::clearAll);
        TickRust.registerLevelUnloadHook(CableFacadesCache::onLevelUnload);
        TickRust.registerUnloadHook(CableFacadesCache::clearAll);
    }

    private CableFacadesCache() {
    }

    public static void clearAll() {
        synchronized (BY_LEVEL) {
            BY_LEVEL.clear();
            BY_DATA.clear();
            lastLevelRef = null;
            lastIndex = null;
        }
    }

    public static void onLevelUnload(ServerLevel level) {
        if (level == null) {
            return;
        }
        synchronized (BY_LEVEL) {
            CachedIndex removed = BY_LEVEL.remove(level);
            if (removed != null) {
                BY_DATA.remove(removed.savedData);
            }
            WeakReference<ServerLevel> ref = lastLevelRef;
            if (ref != null && ref.get() == level) {
                lastLevelRef = null;
                lastIndex = null;
            }
        }
    }

    public static CableFacadeSavedData getCachedSavedData(ServerLevel level) {
        if (level == null) {
            return null;
        }
        CachedIndex idx = getIndexIfPresent(level);
        return idx == null ? null : idx.savedData;
    }

    public static void registerIfAbsent(ServerLevel level, CableFacadeSavedData data) {
        if (level == null || data == null) {
            return;
        }
        WeakReference<ServerLevel> ref = lastLevelRef;
        if (ref != null && ref.get() == level) {
            CachedIndex cur = lastIndex;
            if (cur != null && cur.savedData == data) {
                return;
            }
        }
        synchronized (BY_LEVEL) {
            CachedIndex existing = BY_LEVEL.get(level);
            if (existing != null && existing.savedData == data) {
                lastLevelRef = new WeakReference<>(level);
                lastIndex = existing;
                return;
            }
            CachedIndex created = new CachedIndex(data);
            created.rebuild();
            BY_LEVEL.put(level, created);
            BY_DATA.put(data, created);
            lastLevelRef = new WeakReference<>(level);
            lastIndex = created;
        }
    }

    public static void onAddFacade(CableFacadeSavedData data, BlockPos pos) {
        if (data == null || pos == null) {
            return;
        }
        CachedIndex idx = findByData(data);
        if (idx != null) {
            idx.occupiedChunks.add(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
            idx.empty = false;
        }
    }

    public static void onRemoveFacade(CableFacadeSavedData data) {
        if (data == null) {
            return;
        }
        CachedIndex idx = findByData(data);
        if (idx != null) {
            idx.dirty = true;
        }
    }

    public static Object tryFastGetFacadeData(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) {
            return CACHE_MISS;
        }
        CachedIndex idx = getIndexIfPresent(level);
        if (idx == null) {
            return CACHE_MISS;
        }
        if (idx.dirty) {
            idx.rebuild();
        }
        if (idx.empty) {
            return null;
        }
        long ck = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
        if (!idx.occupiedChunks.contains(ck)) {
            return null;
        }
        FacadeData res = idx.savedData.getFacadeData(pos);
        return res;
    }

    private static CachedIndex getIndexIfPresent(ServerLevel level) {
        WeakReference<ServerLevel> ref = lastLevelRef;
        if (ref != null && ref.get() == level) {
            return lastIndex;
        }
        synchronized (BY_LEVEL) {
            CachedIndex idx = BY_LEVEL.get(level);
            if (idx != null) {
                lastLevelRef = new WeakReference<>(level);
                lastIndex = idx;
            }
            return idx;
        }
    }

    private static CachedIndex findByData(CableFacadeSavedData data) {
        CachedIndex cur = lastIndex;
        if (cur != null && cur.savedData == data) {
            return cur;
        }
        synchronized (BY_LEVEL) {
            return BY_DATA.get(data);
        }
    }

    private static final class CachedIndex {
        final CableFacadeSavedData savedData;
        final LongOpenHashSet occupiedChunks = new LongOpenHashSet(16);
        boolean empty = true;
        boolean dirty = false;

        CachedIndex(CableFacadeSavedData savedData) {
            this.savedData = savedData;
        }

        void rebuild() {
            occupiedChunks.clear();
            LevelFacadeMap lfm = savedData.getLevelFacadeMap();
            if (lfm != null) {
                Map<ChunkPos, ChunkFacadeMap> maps = lfm.getChunkFacadeMaps();
                if (maps != null && !maps.isEmpty()) {
                    for (Map.Entry<ChunkPos, ChunkFacadeMap> entry : maps.entrySet()) {
                        ChunkFacadeMap cfm = entry.getValue();
                        if (cfm != null && !cfm.isEmpty()) {
                            occupiedChunks.add(entry.getKey().toLong());
                        }
                    }
                }
            }
            empty = occupiedChunks.isEmpty();
            dirty = false;
        }
    }
}
