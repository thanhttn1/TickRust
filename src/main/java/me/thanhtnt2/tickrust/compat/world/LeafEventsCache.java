package me.thanhtnt2.tickrust.compat.world;

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.CoreVoxelGridBridge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HugeMushroomBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.material.MapColor;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Predicate;

public final class LeafEventsCache {
    private static final byte FLAG_SCANNED = 0x01;
    private static final byte FLAG_TAG_LEAVES = 0x02;
    private static final byte FLAG_HARVESTER_LEAVES = 0x04;

    private static final Predicate<BlockState> TAG_LEAVES_PRED = bs -> bs.is(BlockTags.LEAVES);
    private static final Predicate<BlockState> HARVESTER_EXTRA_PRED = LeafEventsCache::isHarvesterExtraLeaf;

    private static final Map<ServerLevel, Long2ByteOpenHashMap> LEVEL_SECTIONS = new WeakHashMap<>();
    private static WeakReference<ServerLevel> lastLevelRef;
    private static Long2ByteOpenHashMap lastMap;

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_LEAF_EVENTS, LeafEventsCache::clearAll);
        CoreVoxelGridBridge.registerBlockChangeListener(LeafEventsCache::onBlockStateChanged);
        TickRust.registerLevelUnloadHook(LeafEventsCache::onLevelUnload);
        TickRust.registerChunkUnloadHook(LeafEventsCache::onChunkUnload);
        TickRust.registerTagsUpdatedHook(LeafEventsCache::clearAll);
        TickRust.registerUnloadHook(LeafEventsCache::clearAll);
    }

    private LeafEventsCache() {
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
        int newBits = leafFlagsForState(newState);
        int oldBits = oldState == null ? 0 : leafFlagsForState(oldState);
        if (newBits == 0 && oldBits == 0) {
            return;
        }
        Long2ByteOpenHashMap map = getMapIfPresent(level);
        if (map == null) {
            return;
        }
        long secKey = SectionPos.asLong(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
        byte existing = map.get(secKey);
        if (existing == 0) {
            return;
        }
        if ((oldBits & ~newBits) != 0) {
            map.remove(secKey);
        } else if (newBits != 0) {
            map.put(secKey, (byte) (existing | newBits));
        }
    }

    public static boolean hasNearbyTagLeaves(ServerLevel level, BlockPos pos) {
        return hasNearbyFlag(level, pos, FLAG_TAG_LEAVES);
    }

    public static boolean hasNearbyHarvesterLeaves(ServerLevel level, BlockPos pos) {
        return hasNearbyFlag(level, pos, FLAG_HARVESTER_LEAVES);
    }

    private static boolean hasNearbyFlag(ServerLevel level, BlockPos pos, byte mask) {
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

        if ((sectionFlags(level, map, sx, sy, sz) & mask) != 0) {
            return true;
        }
        int lx = bx & 15;
        int ly = by & 15;
        int lz = bz & 15;
        if (lx == 0 && (sectionFlags(level, map, sx - 1, sy, sz) & mask) != 0) {
            return true;
        }
        if (lx == 15 && (sectionFlags(level, map, sx + 1, sy, sz) & mask) != 0) {
            return true;
        }
        if (ly == 0 && (sectionFlags(level, map, sx, sy - 1, sz) & mask) != 0) {
            return true;
        }
        if (ly == 15 && (sectionFlags(level, map, sx, sy + 1, sz) & mask) != 0) {
            return true;
        }
        if (lz == 0 && (sectionFlags(level, map, sx, sy, sz - 1) & mask) != 0) {
            return true;
        }
        return lz == 15 && (sectionFlags(level, map, sx, sy, sz + 1) & mask) != 0;
    }

    private static byte sectionFlags(ServerLevel level, Long2ByteOpenHashMap map, int sx, int sy, int sz) {
        if (sy < level.getMinSection() || sy >= level.getMaxSection()) {
            return FLAG_SCANNED;
        }
        long key = SectionPos.asLong(sx, sy, sz);
        byte cached = map.get(key);
        if (cached != 0) {
            return cached;
        }
        LevelChunk chunk = level.getChunkSource().getChunkNow(sx, sz);
        if (chunk == null) {
            return FLAG_SCANNED;
        }
        int idx = chunk.getSectionIndexFromSectionY(sy);
        if (idx < 0 || idx >= chunk.getSectionsCount()) {
            return FLAG_SCANNED;
        }
        LevelChunkSection sec = chunk.getSection(idx);
        byte flags = FLAG_SCANNED;
        if (sec != null && !sec.hasOnlyAir()) {
            if (sec.maybeHas(TAG_LEAVES_PRED)) {
                flags |= (FLAG_TAG_LEAVES | FLAG_HARVESTER_LEAVES);
            } else if (sec.maybeHas(HARVESTER_EXTRA_PRED)) {
                flags |= FLAG_HARVESTER_LEAVES;
            }
        }
        if (map.size() < 65536) {
            map.put(key, flags);
        }
        return flags;
    }

    private static int leafFlagsForState(BlockState bs) {
        if (bs.is(BlockTags.LEAVES)) {
            return FLAG_TAG_LEAVES | FLAG_HARVESTER_LEAVES;
        }
        return isHarvesterExtraLeaf(bs) ? FLAG_HARVESTER_LEAVES : 0;
    }

    private static boolean isHarvesterExtraLeaf(BlockState bs) {
        Block block = bs.getBlock();
        if (block instanceof LeavesBlock || block == Blocks.SHROOMLIGHT) {
            return true;
        }
        if (bs.is(BlockTags.WART_BLOCKS)) {
            return true;
        }
        return block instanceof HugeMushroomBlock && block.defaultMapColor() != MapColor.WOOL;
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
                map.defaultReturnValue((byte) 0);
                LEVEL_SECTIONS.put(level, map);
            }
            lastLevelRef = new WeakReference<>(level);
            lastMap = map;
            return map;
        }
    }
}
