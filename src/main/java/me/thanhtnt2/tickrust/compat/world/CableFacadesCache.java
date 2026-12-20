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

    private record LastEntry(WeakReference<ServerLevel> levelRef, CachedIndex index) {
    }

    private static final Map<ServerLevel, CachedIndex> BY_LEVEL = new WeakHashMap<>();
    private static final Map<CableFacadeSavedData, CachedIndex> BY_DATA = new WeakHashMap<>();
    private static volatile LastEntry lastEntry;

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
            lastEntry = null;
        }
    }

    public static void onLevelUnload(ServerLevel level) {
        if (level == null) {
            return;
        }
        synchronized (BY_LEVEL) {
            CachedIndex removed = BY_LEVEL.remove(level);
            if (removed != null) {
                CableFacadeSavedData oldData = removed.savedDataRef.get();
                if (oldData != null) {
                    BY_DATA.remove(oldData);
                }
            }
            LastEntry cur = lastEntry;
            if (cur != null && cur.levelRef().get() == level) {
                lastEntry = null;
            }
        }
    }

    public static CableFacadeSavedData getCachedSavedData(ServerLevel level) {
        if (level == null) {
            return null;
        }
        CachedIndex idx = getIndexIfPresent(level);
        return idx == null ? null : idx.savedDataRef.get();
    }

    public static void registerIfAbsent(ServerLevel level, CableFacadeSavedData data) {
        if (level == null || data == null) {
            return;
        }
        LastEntry cur = lastEntry;
        if (cur != null && cur.levelRef().get() == level && cur.index().savedDataRef.get() == data) {
            return;
        }
        synchronized (BY_LEVEL) {
            CachedIndex existing = BY_LEVEL.get(level);
            if (existing != null) {
                CableFacadeSavedData existingData = existing.savedDataRef.get();
                if (existingData == data) {
                    lastEntry = new LastEntry(new WeakReference<>(level), existing);
                    return;
                }
                if (existingData != null) {
                    BY_DATA.remove(existingData);
                }
            }
            CachedIndex created = new CachedIndex(data);
            created.rebuild(data);
            BY_LEVEL.put(level, created);
            BY_DATA.put(data, created);
            lastEntry = new LastEntry(new WeakReference<>(level), created);
        }
    }

    public static void onAddFacade(CableFacadeSavedData data, BlockPos pos) {
        if (data == null || pos == null) {
            return;
        }
        CachedIndex idx = findByData(data);
        if (idx != null) {
            synchronized (idx) {
                idx.occupiedChunks.add(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
                idx.empty = false;
            }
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
        CableFacadeSavedData data = idx.savedDataRef.get();
        if (data == null) {
            return CACHE_MISS;
        }
        synchronized (idx) {
            if (idx.dirty) {
                idx.rebuild(data);
            }
            if (idx.empty) {
                return null;
            }
            long ck = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
            if (!idx.occupiedChunks.contains(ck)) {
                return null;
            }
        }
        FacadeData res = data.getFacadeData(pos);
        return res;
    }

    private static CachedIndex getIndexIfPresent(ServerLevel level) {
        LastEntry cur = lastEntry;
        if (cur != null && cur.levelRef().get() == level) {
            return cur.index();
        }
        synchronized (BY_LEVEL) {
            CachedIndex idx = BY_LEVEL.get(level);
            if (idx != null) {
                lastEntry = new LastEntry(new WeakReference<>(level), idx);
            }
            return idx;
        }
    }

    private static CachedIndex findByData(CableFacadeSavedData data) {
        LastEntry cur = lastEntry;
        if (cur != null && cur.index().savedDataRef.get() == data) {
            return cur.index();
        }
        synchronized (BY_LEVEL) {
            return BY_DATA.get(data);
        }
    }

    private static final class CachedIndex {
        final WeakReference<CableFacadeSavedData> savedDataRef;
        final LongOpenHashSet occupiedChunks = new LongOpenHashSet(16);
        volatile boolean empty = true;
        volatile boolean dirty = false;

        CachedIndex(CableFacadeSavedData savedData) {
            this.savedDataRef = new WeakReference<>(savedData);
        }

        void rebuild(CableFacadeSavedData savedData) {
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
