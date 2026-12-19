package me.thanhtnt2.tickrust.compat.world;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import me.thanhtnt2.hydrakernel.config.HydraKernelConfig;
import me.thanhtnt2.hydrakernel.kernel.graph.ChunkNodeAttachment;
import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.event.level.BlockEvent;

import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

public final class HydraKernelCache {
    private static final long ACTIVE_TTL_NS = 1_000_000_000L;
    private static final Set<String> INTEROP_PATHS = Set.of(
            "redstone_valve", "redstone_triple_valve", "copper_tap", "fluid_interface", "smart_fluid_interface"
    );

    private static final boolean FLUID_MOD_LOADED = detectFluidMod();
    private static volatile long activeNextRefreshNs;
    private static volatile boolean activeCached;

    private static final Object LUT_LOCK = new Object();
    private static volatile byte[] hydraulicStateLut = new byte[4096];
    private static final ConcurrentHashMap<Block, Boolean> INTEROP_BLOCK_CACHE = new ConcurrentHashMap<>(64);

    private static final Map<ServerLevel, LongOpenHashSet> LEVEL_CHUNKS = new WeakHashMap<>();
    private static WeakReference<ServerLevel> lastLevelRef;
    private static LongOpenHashSet lastChunkSet;
    private static volatile boolean indexTrusted = true;

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_HYDRAKERNEL, HydraKernelCache::onDisable);
        TickRust.registerLevelUnloadHook(HydraKernelCache::onLevelUnload);
        TickRust.registerUnloadHook(HydraKernelCache::onServerStopping);
    }

    private HydraKernelCache() {
    }

    private static boolean detectFluidMod() {
        try {
            ModList list = ModList.get();
            return list != null && list.isLoaded("fluid");
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void onDisable() {
        indexTrusted = false;
        clearAll();
    }

    public static void onServerStopping() {
        clearAll();
        indexTrusted = true;
    }

    public static void clearAll() {
        synchronized (LEVEL_CHUNKS) {
            LEVEL_CHUNKS.clear();
            lastLevelRef = null;
            lastChunkSet = null;
        }
        synchronized (LUT_LOCK) {
            hydraulicStateLut = new byte[4096];
        }
        INTEROP_BLOCK_CACHE.clear();
        activeNextRefreshNs = 0L;
    }

    public static void onLevelUnload(ServerLevel level) {
        if (level == null) {
            return;
        }
        synchronized (LEVEL_CHUNKS) {
            LEVEL_CHUNKS.remove(level);
            WeakReference<ServerLevel> ref = lastLevelRef;
            if (ref != null && ref.get() == level) {
                lastLevelRef = null;
                lastChunkSet = null;
            }
        }
    }

    public static boolean isCreateFluidActiveCached() {
        if (!FLUID_MOD_LOADED) {
            return false;
        }
        long now = System.nanoTime();
        if (now < activeNextRefreshNs) {
            return activeCached;
        }
        boolean enabled = HydraKernelConfig.enableCreateFluidCompat();
        activeCached = enabled;
        activeNextRefreshNs = now + ACTIVE_TTL_NS;
        return enabled;
    }

    public static void onIndexNode(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) {
            return;
        }
        getOrCreateSet(level).add(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
    }

    public static void onRemoveNode(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) {
            return;
        }
        LongOpenHashSet set = getSetIfPresent(level);
        if (set == null || set.isEmpty()) {
            return;
        }
        int cx = pos.getX() >> 4;
        int cz = pos.getZ() >> 4;
        long ck = ChunkPos.asLong(cx, cz);
        if (!set.contains(ck)) {
            return;
        }
        LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
        if (chunk == null || ChunkNodeAttachment.getNodesInChunk(chunk).isEmpty()) {
            set.remove(ck);
        }
    }

    public static void onScanChunk(LevelChunk chunk, Set<BlockPos> found) {
        if (chunk == null || !(chunk.getLevel() instanceof ServerLevel level)) {
            return;
        }
        long ck = chunk.getPos().toLong();
        if (found != null && !found.isEmpty()) {
            getOrCreateSet(level).add(ck);
        } else {
            LongOpenHashSet set = getSetIfPresent(level);
            if (set != null) {
                set.remove(ck);
            }
        }
    }

    public static void onClearChunk(LevelChunk chunk) {
        if (chunk == null || !(chunk.getLevel() instanceof ServerLevel level)) {
            return;
        }
        LongOpenHashSet set = getSetIfPresent(level);
        if (set != null) {
            set.remove(chunk.getPos().toLong());
        }
    }

    public static boolean shouldSkipNeighborNotify(BlockEvent.NeighborNotifyEvent event) {
        if (!indexTrusted || event == null || !(event.getLevel() instanceof ServerLevel level)) {
            return false;
        }
        BlockState state = event.getState();
        if (state != null && isHydraulicBlockFast(state)) {
            return false;
        }
        return !hasChunkOrBorderNode(level, event.getPos());
    }

    public static boolean shouldSkipCreateFluidNotify(BlockEvent.NeighborNotifyEvent event) {
        if (event == null) {
            return false;
        }
        if (!isCreateFluidActiveCached()) {
            return true;
        }
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return true;
        }
        BlockState state = event.getState();
        if (state == null || !isCreateFluidInteropBlockFast(state.getBlock())) {
            return true;
        }
        return indexTrusted && !hasChunkOrBorderNode(level, event.getPos());
    }

    private static boolean hasChunkOrBorderNode(ServerLevel level, BlockPos pos) {
        if (pos == null) {
            return true;
        }
        LongOpenHashSet set = getSetIfPresent(level);
        if (set == null || set.isEmpty()) {
            return false;
        }
        int cx = pos.getX() >> 4;
        int cz = pos.getZ() >> 4;
        if (set.contains(ChunkPos.asLong(cx, cz))) {
            return true;
        }
        int lx = pos.getX() & 15;
        int lz = pos.getZ() & 15;
        if (lx == 0 && set.contains(ChunkPos.asLong(cx - 1, cz))) {
            return true;
        }
        if (lx == 15 && set.contains(ChunkPos.asLong(cx + 1, cz))) {
            return true;
        }
        if (lz == 0 && set.contains(ChunkPos.asLong(cx, cz - 1))) {
            return true;
        }
        return lz == 15 && set.contains(ChunkPos.asLong(cx, cz + 1));
    }

    private static boolean isHydraulicBlockFast(BlockState state) {
        int id = Block.BLOCK_STATE_REGISTRY.getId(state);
        if (id < 0) {
            return ChunkNodeAttachment.isHydraulicBlock(state);
        }
        byte[] lut = hydraulicStateLut;
        if (id < lut.length) {
            byte v = lut[id];
            if (v != 0) {
                return v == 2;
            }
            boolean res = ChunkNodeAttachment.isHydraulicBlock(state);
            lut[id] = res ? (byte) 2 : (byte) 1;
            return res;
        }
        byte[] grown = growLut(id);
        byte v = grown[id];
        if (v != 0) {
            return v == 2;
        }
        boolean res = ChunkNodeAttachment.isHydraulicBlock(state);
        grown[id] = res ? (byte) 2 : (byte) 1;
        return res;
    }

    private static byte[] growLut(int minId) {
        synchronized (LUT_LOCK) {
            byte[] cur = hydraulicStateLut;
            if (minId < cur.length) {
                return cur;
            }
            int size = Math.max(minId + 1, Math.max(cur.length << 1, Block.BLOCK_STATE_REGISTRY.size()));
            byte[] next = Arrays.copyOf(cur, size);
            hydraulicStateLut = next;
            return next;
        }
    }

    private static boolean isCreateFluidInteropBlockFast(Block block) {
        Boolean cached = INTEROP_BLOCK_CACHE.get(block);
        if (cached != null) {
            return cached.booleanValue();
        }
        ResourceLocation key = BuiltInRegistries.BLOCK.getKey(block);
        boolean match = key != null
                && "fluid".equals(key.getNamespace())
                && INTEROP_PATHS.contains(key.getPath());
        if (INTEROP_BLOCK_CACHE.size() < 8192) {
            INTEROP_BLOCK_CACHE.putIfAbsent(block, match);
        }
        return match;
    }

    private static LongOpenHashSet getSetIfPresent(ServerLevel level) {
        WeakReference<ServerLevel> ref = lastLevelRef;
        if (ref != null && ref.get() == level) {
            return lastChunkSet;
        }
        synchronized (LEVEL_CHUNKS) {
            LongOpenHashSet set = LEVEL_CHUNKS.get(level);
            if (set != null) {
                lastLevelRef = new WeakReference<>(level);
                lastChunkSet = set;
            }
            return set;
        }
    }

    private static LongOpenHashSet getOrCreateSet(ServerLevel level) {
        WeakReference<ServerLevel> ref = lastLevelRef;
        if (ref != null && ref.get() == level) {
            LongOpenHashSet s = lastChunkSet;
            if (s != null) {
                return s;
            }
        }
        synchronized (LEVEL_CHUNKS) {
            LongOpenHashSet set = LEVEL_CHUNKS.get(level);
            if (set == null) {
                set = new LongOpenHashSet(64);
                LEVEL_CHUNKS.put(level, set);
            }
            lastLevelRef = new WeakReference<>(level);
            lastChunkSet = set;
            return set;
        }
    }
}
