package me.thanhtnt2.tickrust.compat.world;

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import me.thanhtnt2.saros.slopes.core.block.SlopeBlock;
import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.CoreVoxelGridBridge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Predicate;

public final class SarosSlopesCache {
    private static final byte STATE_UNKNOWN = 0;
    private static final byte STATE_NO_SLOPE = 1;
    private static final byte STATE_HAS_SLOPE = 2;
    private static final Predicate<BlockState> IS_SLOPE = bs -> bs.getBlock() instanceof SlopeBlock;

    private static final Map<ServerLevel, Long2ByteOpenHashMap> LEVEL_SECTIONS = new WeakHashMap<>();
    private static WeakReference<ServerLevel> lastLevelRef;
    private static Long2ByteOpenHashMap lastMap;

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_SAROSSLOPES, SarosSlopesCache::clearAll);
        CoreVoxelGridBridge.registerBlockChangeListener(SarosSlopesCache::onBlockStateChanged);
        TickRust.registerLevelUnloadHook(SarosSlopesCache::onLevelUnload);
        TickRust.registerChunkUnloadHook(SarosSlopesCache::onChunkUnload);
        TickRust.registerUnloadHook(SarosSlopesCache::clearAll);
    }

    private SarosSlopesCache() {
    }

    public static void clearAll() {
        synchronized (LEVEL_SECTIONS) {
            LEVEL_SECTIONS.clear();
            lastLevelRef = null;
            lastMap = null;
        }
    }

    public static void onLevelUnload(ServerLevel level) {
        if (level == null) {
            return;
        }
        synchronized (LEVEL_SECTIONS) {
            LEVEL_SECTIONS.remove(level);
            WeakReference<ServerLevel> ref = lastLevelRef;
            if (ref != null && ref.get() == level) {
                lastLevelRef = null;
                lastMap = null;
            }
        }
    }

    public static void onChunkUnload(ServerLevel level, ChunkPos pos) {
        if (level == null || pos == null) {
            return;
        }
        Long2ByteOpenHashMap map = getMapIfPresent(level);
        if (map == null || map.isEmpty()) {
            return;
        }
        int minSy = level.getMinSection();
        int maxSy = level.getMaxSection();
        for (int sy = minSy; sy < maxSy; sy++) {
            map.remove(SectionPos.asLong(pos.x, sy, pos.z));
        }
    }

    public static void onBlockStateChanged(ServerLevel level, BlockPos pos, BlockState oldState, BlockState newState) {
        if (level == null || pos == null || newState == null) {
            return;
        }
        boolean newIsSlope = newState.getBlock() instanceof SlopeBlock;
        boolean oldIsSlope = oldState != null && oldState.getBlock() instanceof SlopeBlock;
        if (!newIsSlope && !oldIsSlope) {
            return;
        }
        Long2ByteOpenHashMap map = getMapIfPresent(level);
        if (map == null) {
            return;
        }
        long secKey = SectionPos.asLong(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
        if (newIsSlope) {
            map.put(secKey, STATE_HAS_SLOPE);
        } else {
            map.remove(secKey);
        }
    }

    public static boolean hasNearbySlope(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) {
            return true;
        }
        Long2ByteOpenHashMap map = getOrCreateMap(level);
        int bx = pos.getX();
        int by = pos.getY();
        int bz = pos.getZ();
        int sx = bx >> 4;
        int sy = by >> 4;
        int sz = bz >> 4;

        if (sectionHasSlope(level, map, sx, sy, sz)) {
            return true;
        }
        int lx = bx & 15;
        int ly = by & 15;
        int lz = bz & 15;
        boolean negY = ly == 0;
        if (negY && sectionHasSlope(level, map, sx, sy - 1, sz)) {
            return true;
        }
        if (lx == 0) {
            if (sectionHasSlope(level, map, sx - 1, sy, sz)) {
                return true;
            }
            if (negY && sectionHasSlope(level, map, sx - 1, sy - 1, sz)) {
                return true;
            }
        } else if (lx == 15) {
            if (sectionHasSlope(level, map, sx + 1, sy, sz)) {
                return true;
            }
            if (negY && sectionHasSlope(level, map, sx + 1, sy - 1, sz)) {
                return true;
            }
        }
        if (lz == 0) {
            if (sectionHasSlope(level, map, sx, sy, sz - 1)) {
                return true;
            }
            if (negY && sectionHasSlope(level, map, sx, sy - 1, sz - 1)) {
                return true;
            }
        } else if (lz == 15) {
            if (sectionHasSlope(level, map, sx, sy, sz + 1)) {
                return true;
            }
            if (negY && sectionHasSlope(level, map, sx, sy - 1, sz + 1)) {
                return true;
            }
        }
        return false;
    }

    private static boolean sectionHasSlope(ServerLevel level, Long2ByteOpenHashMap map, int sx, int sy, int sz) {
        if (sy < level.getMinSection() || sy >= level.getMaxSection()) {
            return false;
        }
        long key = SectionPos.asLong(sx, sy, sz);
        byte cached = map.get(key);
        if (cached != STATE_UNKNOWN) {
            return cached == STATE_HAS_SLOPE;
        }
        LevelChunk chunk = level.getChunkSource().getChunkNow(sx, sz);
        if (chunk == null) {
            return false;
        }
        int idx = chunk.getSectionIndexFromSectionY(sy);
        if (idx < 0 || idx >= chunk.getSectionsCount()) {
            return false;
        }
        LevelChunkSection sec = chunk.getSection(idx);
        boolean found = sec != null && !sec.hasOnlyAir() && sec.maybeHas(IS_SLOPE);
        if (map.size() < 65536) {
            map.put(key, found ? STATE_HAS_SLOPE : STATE_NO_SLOPE);
        }
        return found;
    }

    private static Long2ByteOpenHashMap getMapIfPresent(ServerLevel level) {
        WeakReference<ServerLevel> ref = lastLevelRef;
        if (ref != null && ref.get() == level) {
            return lastMap;
        }
        synchronized (LEVEL_SECTIONS) {
            Long2ByteOpenHashMap map = LEVEL_SECTIONS.get(level);
            if (map != null) {
                lastLevelRef = new WeakReference<>(level);
                lastMap = map;
            }
            return map;
        }
    }

    private static Long2ByteOpenHashMap getOrCreateMap(ServerLevel level) {
        WeakReference<ServerLevel> ref = lastLevelRef;
        if (ref != null && ref.get() == level) {
            Long2ByteOpenHashMap m = lastMap;
            if (m != null) {
                return m;
            }
        }
        synchronized (LEVEL_SECTIONS) {
            Long2ByteOpenHashMap map = LEVEL_SECTIONS.get(level);
            if (map == null) {
                map = new Long2ByteOpenHashMap(1024);
                map.defaultReturnValue(STATE_UNKNOWN);
                LEVEL_SECTIONS.put(level, map);
            }
            lastLevelRef = new WeakReference<>(level);
            lastMap = map;
            return map;
        }
    }
}
