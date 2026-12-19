package me.thanhtnt2.tickrust.core;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.PinnedDirectBuffer;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.MagmaBlock;
import net.minecraft.world.level.block.PowderSnowBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.WebBlock;
import net.minecraft.world.level.block.WitherRoseBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Map;
import java.util.WeakHashMap;

public final class CoreVoxelGridBridge {
    private static final Logger LOGGER = LoggerFactory.getLogger("TickRust/VoxelGrid");

    public static final int VOXEL_OPEN = 0;
    public static final int VOXEL_FULL_SOLID = 1;
    public static final int VOXEL_NON_FULL_FALLBACK = 2;
    public static final int VOXEL_WATER = 3;
    public static final int VOXEL_LAVA = 4;
    public static final int VOXEL_DANGER = 5;
    public static final int VOXEL_LEAVES = 6;
    public static final int VOXEL_SLOPE = 7;

    public static final int FLAG_HAS_LEAVES = 1 << 0;
    public static final int FLAG_HAS_SLOPE = 1 << 1;
    public static final int FLAG_HAS_FALLBACK = 1 << 2;

    private static final int MAX_DIRTY_BATCH = 256;
    private static final int MAX_SECTIONS_PER_WORLD = 4096;
    private static final int MAX_LOS_RETRIES = 10;
    private static final int MAX_ASTAR_RETRIES = 16;
    private static final byte LUT_UNKNOWN = -1;
    private static final byte[] ALL_OPEN_2048 = new byte[2048];

    private static final Map<ServerLevel, WorldGridSlot> WORLDS = new WeakHashMap<>();
    private static volatile BlockChangeListener[] blockChangeListeners = new BlockChangeListener[0];
    private static final Object LISTENER_LOCK = new Object();

    private static final WeakReference<ServerLevel> EMPTY_LEVEL_REF = new WeakReference<>(null);
    private static WeakReference<ServerLevel> lastLevelRef = EMPTY_LEVEL_REF;
    private static WorldGridSlot lastSlot;

    private static byte[] stateCodeLut = new byte[16384];

    static {
        Arrays.fill(stateCodeLut, LUT_UNKNOWN);
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_ASTAR_PATHFINDING, CoreVoxelGridBridge::onCoreVoxelConsumerDisabled);
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_SYMMETRIC_LOS, CoreVoxelGridBridge::onCoreVoxelConsumerDisabled);
        RuntimeFlags.registerNativeDisableCallback(CoreVoxelGridBridge::releaseAllNativeHandles);
    }

    @FunctionalInterface
    public interface BlockChangeListener {
        void onBlockStateChanged(ServerLevel level, BlockPos pos, BlockState oldState, BlockState newState);
    }

    private CoreVoxelGridBridge() {
    }

    public static void registerBlockChangeListener(BlockChangeListener listener) {
        if (listener == null) {
            return;
        }
        synchronized (LISTENER_LOCK) {
            BlockChangeListener[] cur = blockChangeListeners;
            for (BlockChangeListener existing : cur) {
                if (existing == listener) {
                    return;
                }
            }
            BlockChangeListener[] next = Arrays.copyOf(cur, cur.length + 1);
            next[cur.length] = listener;
            blockChangeListeners = next;
        }
    }

    public static void unregisterBlockChangeListener(BlockChangeListener listener) {
        if (listener == null) {
            return;
        }
        synchronized (LISTENER_LOCK) {
            BlockChangeListener[] cur = blockChangeListeners;
            int idx = -1;
            for (int i = 0; i < cur.length; i++) {
                if (cur[i] == listener) {
                    idx = i;
                    break;
                }
            }
            if (idx < 0) {
                return;
            }
            BlockChangeListener[] next = new BlockChangeListener[cur.length - 1];
            System.arraycopy(cur, 0, next, 0, idx);
            System.arraycopy(cur, idx + 1, next, idx, cur.length - idx - 1);
            blockChangeListeners = next;
        }
    }

    public static void invalidateStateLut() {
        Arrays.fill(stateCodeLut, LUT_UNKNOWN);
    }

    public static void onBlockStateChanged(ServerLevel level, BlockPos pos, BlockState oldState, BlockState newState) {
        if (!RuntimeFlags.isMasterEnabled()) {
            return;
        }
        BlockChangeListener[] listeners = blockChangeListeners;
        for (int i = 0; i < listeners.length; i++) {
            listeners[i].onBlockStateChanged(level, pos, oldState, newState);
        }
        WorldGridSlot slot = getExistingSlot(level);
        if (slot == null) {
            return;
        }
        long secKey = SectionPos.asLong(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
        int existingFlags = slot.sectionFlags.get(secKey);
        boolean resident = slot.residentSections.contains(secKey);
        if (existingFlags < 0 && !resident) {
            return;
        }
        int newCode = encodeStateFast(newState);
        if (existingFlags >= 0) {
            int updated = existingFlags;
            if (newCode == VOXEL_LEAVES) {
                updated |= FLAG_HAS_LEAVES;
            } else if (newCode == VOXEL_SLOPE) {
                updated |= FLAG_HAS_SLOPE;
            } else if (newCode == VOXEL_NON_FULL_FALLBACK) {
                updated |= FLAG_HAS_FALLBACK;
            }
            if (updated != existingFlags) {
                slot.sectionFlags.put(secKey, updated);
            }
        }
        if (resident && slot.handle > 0L) {
            slot.enqueuePatch(pos.getX(), pos.getY(), pos.getZ(), newCode);
        }
    }

    public static boolean hasSectionFlag(ServerLevel level, long sectionPosLong, int flagMask) {
        if (level == null || flagMask == 0) {
            return true;
        }
        WorldGridSlot slot = getOrCreateSlot(level, false);
        int flags = slot.sectionFlags.get(sectionPosLong);
        if (flags >= 0) {
            return (flags & flagMask) != 0;
        }
        int cx = SectionPos.x(sectionPosLong);
        int sy = SectionPos.y(sectionPosLong);
        int cz = SectionPos.z(sectionPosLong);
        flags = scanAndCacheSectionFlags(level, slot, cx, sy, cz, sectionPosLong);
        if (flags < 0) {
            return true;
        }
        return (flags & flagMask) != 0;
    }

    public static byte raycastLos(
            ServerLevel level,
            double x0,
            double y0,
            double z0,
            double x1,
            double y1,
            double z1
    ) {
        if (!NativeBridgeLoader.isNativeActive()) {
            return -1;
        }
        WorldGridSlot slot = getOrCreateSlot(level, true);
        if (slot == null || slot.handle <= 0L) {
            return -1;
        }
        flushDirtyPatches(slot);
        for (int attempt = 0; attempt < MAX_LOS_RETRIES; attempt++) {
            long packed = TickRustNative.nativeCoreVoxelRaycastLos(slot.handle, x0, y0, z0, x1, y1, z1);
            if (TickRustNative.isPackedNeedSection(packed)) {
                int cx = TickRustNative.decodePackedSectionX(packed);
                int sy = TickRustNative.decodePackedSectionY(packed);
                int cz = TickRustNative.decodePackedSectionZ(packed);
                if (!uploadSection(level, slot, cx, sy, cz)) {
                    return -1;
                }
                continue;
            }
            int status = TickRustNative.decodePackedStatus(packed);
            if (status == 1) {
                return 1;
            }
            if (status == 0) {
                return 0;
            }
            return -1;
        }
        return -1;
    }

    public static int solveAStar(
            ServerLevel level,
            int sx,
            int sy,
            int sz,
            int tx,
            int ty,
            int tz,
            int maxNodes,
            int maxRange,
            int mobFlags,
            ByteBuffer outBuf,
            int outBytes
    ) {
        if (!NativeBridgeLoader.isNativeActive()) {
            return TickRustNative.STATUS_FALLBACK_JAVA;
        }
        WorldGridSlot slot = getOrCreateSlot(level, true);
        if (slot == null || slot.handle <= 0L) {
            return TickRustNative.STATUS_FALLBACK_JAVA;
        }
        flushDirtyPatches(slot);
        for (int attempt = 0; attempt < MAX_ASTAR_RETRIES; attempt++) {
            long packed = TickRustNative.nativeCoreVoxelSolveAStar(
                    slot.handle, sx, sy, sz, tx, ty, tz, maxNodes, maxRange, mobFlags, outBuf, outBytes
            );
            if (TickRustNative.isPackedNeedSection(packed)) {
                int cx = TickRustNative.decodePackedSectionX(packed);
                int secY = TickRustNative.decodePackedSectionY(packed);
                int cz = TickRustNative.decodePackedSectionZ(packed);
                if (!uploadSection(level, slot, cx, secY, cz)) {
                    return TickRustNative.STATUS_FALLBACK_JAVA;
                }
                continue;
            }
            return TickRustNative.decodePackedStatus(packed);
        }
        return TickRustNative.STATUS_FALLBACK_JAVA;
    }

    public static void onChunkUnload(ServerLevel level, ChunkPos pos) {
        WorldGridSlot slot = getExistingSlot(level);
        if (slot == null) {
            return;
        }
        int cx = pos.x;
        int cz = pos.z;
        int minSy = level.getMinSection();
        int maxSy = level.getMaxSection();
        if (slot.dirtyCount > 0) {
            flushDirtyPatches(slot);
        }
        for (int sy = minSy; sy < maxSy; sy++) {
            long secKey = SectionPos.asLong(cx, sy, cz);
            slot.sectionFlags.remove(secKey);
            if (slot.residentSections.remove(secKey) && slot.handle > 0L && NativeBridgeLoader.isNativeActive()) {
                TickRustNative.nativeCoreVoxelEvictSection(slot.handle, cx, sy, cz);
            }
        }
    }

    public static void onLevelUnload(ServerLevel level) {
        WorldGridSlot removed;
        synchronized (WORLDS) {
            removed = WORLDS.remove(level);
            if (lastLevelRef.get() == level) {
                lastLevelRef = EMPTY_LEVEL_REF;
                lastSlot = null;
            }
        }
        freeSlot(removed);
    }

    public static void clearAll() {
        synchronized (WORLDS) {
            for (WorldGridSlot slot : WORLDS.values()) {
                freeSlot(slot);
            }
            WORLDS.clear();
            lastLevelRef = EMPTY_LEVEL_REF;
            lastSlot = null;
        }
    }

    private static void onCoreVoxelConsumerDisabled() {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_ASTAR_PATHFINDING)
                && !RuntimeFlags.isEnabled(TickRustModuleId.CORE_SYMMETRIC_LOS)) {
            releaseAllNativeHandles();
        }
    }

    public static void releaseAllNativeHandles() {
        synchronized (WORLDS) {
            for (WorldGridSlot slot : WORLDS.values()) {
                freeNativeOnly(slot);
            }
        }
    }

    private static WorldGridSlot getExistingSlot(ServerLevel level) {
        if (lastLevelRef.get() == level) {
            return lastSlot;
        }
        synchronized (WORLDS) {
            WorldGridSlot slot = WORLDS.get(level);
            if (slot != null) {
                lastLevelRef = new WeakReference<>(level);
                lastSlot = slot;
            }
            return slot;
        }
    }

    private static WorldGridSlot getOrCreateSlot(ServerLevel level, boolean needNativeHandle) {
        WorldGridSlot slot = getExistingSlot(level);
        if (slot == null) {
            synchronized (WORLDS) {
                slot = WORLDS.get(level);
                if (slot == null) {
                    slot = new WorldGridSlot();
                    WORLDS.put(level, slot);
                }
                lastLevelRef = new WeakReference<>(level);
                lastSlot = slot;
            }
        }
        if (needNativeHandle && slot.handle <= 0L && NativeBridgeLoader.isNativeActive()) {
            long h = TickRustNative.nativeCoreVoxelCreateWorld();
            if (h > 0L) {
                slot.handle = h;
            }
        }
        return slot;
    }

    private static int scanAndCacheSectionFlags(
            ServerLevel level,
            WorldGridSlot slot,
            int cx,
            int sy,
            int cz,
            long secKey
    ) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
        if (chunk == null) {
            return -1;
        }
        int secIdx = chunk.getSectionIndexFromSectionY(sy);
        if (secIdx < 0 || secIdx >= chunk.getSectionsCount()) {
            slot.sectionFlags.put(secKey, 0);
            return 0;
        }
        LevelChunkSection section = chunk.getSection(secIdx);
        if (section == null || section.hasOnlyAir()) {
            slot.sectionFlags.put(secKey, 0);
            return 0;
        }
        int flags = 0;
        byte[] nibbles = slot.handle > 0L ? slot.nibbleScratch : null;
        int idx = 0;
        for (int ly = 0; ly < 16; ly++) {
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx += 2) {
                    int c0 = encodeStateFast(section.getBlockState(lx, ly, lz));
                    int c1 = encodeStateFast(section.getBlockState(lx + 1, ly, lz));
                    flags |= flagForCode(c0) | flagForCode(c1);
                    if (nibbles != null) {
                        nibbles[idx++] = (byte) ((c0 & 0xF) | ((c1 & 0xF) << 4));
                    }
                }
            }
        }
        slot.sectionFlags.put(secKey, flags);
        if (nibbles != null && slot.handle > 0L && NativeBridgeLoader.isNativeActive()) {
            ByteBuffer buf = slot.uploadBuf.ensureCapacity(2048);
            buf.put(nibbles, 0, 2048);
            buf.flip();
            int rc = TickRustNative.nativeCoreVoxelUploadSection(slot.handle, cx, sy, cz, buf);
            if (rc >= 0) {
                slot.trackResidentSection(secKey);
            }
        }
        return flags;
    }

    private static boolean uploadSection(ServerLevel level, WorldGridSlot slot, int cx, int sy, int cz) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
        if (chunk == null) {
            return false;
        }
        long secKey = SectionPos.asLong(cx, sy, cz);
        int secIdx = chunk.getSectionIndexFromSectionY(sy);
        ByteBuffer buf = slot.uploadBuf.ensureCapacity(2048);
        int flags = 0;
        if (secIdx < 0 || secIdx >= chunk.getSectionsCount()) {
            buf.put(ALL_OPEN_2048, 0, 2048);
        } else {
            LevelChunkSection section = chunk.getSection(secIdx);
            if (section == null || section.hasOnlyAir()) {
                buf.put(ALL_OPEN_2048, 0, 2048);
            } else {
                byte[] nibbles = slot.nibbleScratch;
                int idx = 0;
                for (int ly = 0; ly < 16; ly++) {
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx += 2) {
                            int c0 = encodeStateFast(section.getBlockState(lx, ly, lz));
                            int c1 = encodeStateFast(section.getBlockState(lx + 1, ly, lz));
                            flags |= flagForCode(c0) | flagForCode(c1);
                            nibbles[idx++] = (byte) ((c0 & 0xF) | ((c1 & 0xF) << 4));
                        }
                    }
                }
                buf.put(nibbles, 0, 2048);
            }
        }
        buf.flip();
        int rc = TickRustNative.nativeCoreVoxelUploadSection(slot.handle, cx, sy, cz, buf);
        if (rc < 0) {
            if (RuntimeFlags.isLogVerbose()) {
                LOGGER.info("[TickRust] Voxel uploadSection failed (rc={}, sec={},{},{})", rc, cx, sy, cz);
            }
            return false;
        }
        slot.sectionFlags.put(secKey, flags);
        slot.trackResidentSection(secKey);
        return true;
    }

    private static void flushDirtyPatches(WorldGridSlot slot) {
        int n = slot.dirtyCount;
        if (n <= 0) {
            return;
        }
        slot.dirtyCount = 0;
        if (slot.handle <= 0L || !NativeBridgeLoader.isNativeActive()) {
            return;
        }
        ByteBuffer buf = slot.patchBuf.ensureCapacity(n * 16);
        for (int i = 0; i < n; i++) {
            int off = i * 16;
            buf.putInt(off, slot.dirtyX[i]);
            buf.putInt(off + 4, slot.dirtyY[i]);
            buf.putInt(off + 8, slot.dirtyZ[i]);
            buf.putInt(off + 12, slot.dirtyCode[i]);
        }
        TickRustNative.nativeCoreVoxelPatchBatch(slot.handle, buf, n);
    }

    public static int encodeStateFast(BlockState state) {
        if (state == null || state.isAir()) {
            return VOXEL_OPEN;
        }
        int id = Block.BLOCK_STATE_REGISTRY.getId(state);
        if (id >= 0) {
            byte[] lut = stateCodeLut;
            if (id < lut.length) {
                byte cached = lut[id];
                if (cached != LUT_UNKNOWN) {
                    return cached & 0xFF;
                }
            } else {
                int newLen = Math.max(id + 1024, lut.length * 2);
                byte[] grown = Arrays.copyOf(lut, newLen);
                Arrays.fill(grown, lut.length, newLen, LUT_UNKNOWN);
                stateCodeLut = grown;
                lut = grown;
            }
            int code = classifyStateSlow(state);
            lut[id] = (byte) code;
            return code;
        }
        return classifyStateSlow(state);
    }

    private static int classifyStateSlow(BlockState state) {
        if (state.isAir()) {
            return VOXEL_OPEN;
        }
        Block block = state.getBlock();
        ResourceLocation key = BuiltInRegistries.BLOCK.getKey(block);
        if (key != null && "sarosslopes".equals(key.getNamespace())) {
            return VOXEL_SLOPE;
        }
        if (block instanceof LeavesBlock || state.is(BlockTags.LEAVES)) {
            return VOXEL_LEAVES;
        }
        if (block.hasDynamicShape()) {
            return VOXEL_NON_FULL_FALLBACK;
        }
        VoxelShape shape = state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        FluidState fs = state.getFluidState();
        if (shape.isEmpty()) {
            if (!fs.isEmpty()) {
                if (fs.is(FluidTags.LAVA)) {
                    return VOXEL_LAVA;
                }
                if (fs.is(FluidTags.WATER)) {
                    return VOXEL_WATER;
                }
                return VOXEL_NON_FULL_FALLBACK;
            }
            if (block instanceof BaseFireBlock
                    || block instanceof SweetBerryBushBlock
                    || block instanceof WitherRoseBlock
                    || state.is(BlockTags.FIRE)) {
                return VOXEL_DANGER;
            }
            if (block instanceof WebBlock
                    || block instanceof PowderSnowBlock
                    || block instanceof DoorBlock
                    || block instanceof TrapDoorBlock
                    || block instanceof FenceGateBlock
                    || !state.isPathfindable(PathComputationType.LAND)) {
                return VOXEL_NON_FULL_FALLBACK;
            }
            return VOXEL_OPEN;
        }
        if (!fs.isEmpty() || block instanceof MagmaBlock) {
            return VOXEL_NON_FULL_FALLBACK;
        }
        if (state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) {
            return VOXEL_FULL_SOLID;
        }
        return VOXEL_NON_FULL_FALLBACK;
    }

    private static int flagForCode(int code) {
        if (code == VOXEL_LEAVES) {
            return FLAG_HAS_LEAVES;
        }
        if (code == VOXEL_SLOPE) {
            return FLAG_HAS_SLOPE;
        }
        if (code == VOXEL_NON_FULL_FALLBACK) {
            return FLAG_HAS_FALLBACK;
        }
        return 0;
    }

    private static void freeNativeOnly(WorldGridSlot slot) {
        if (slot == null) {
            return;
        }
        long h = slot.handle;
        slot.handle = 0L;
        slot.dirtyCount = 0;
        slot.residentSections.clear();
        slot.uploadBuf.release();
        slot.patchBuf.release();
        if (h > 0L && NativeBridgeLoader.isLibraryLoaded()) {
            try {
                TickRustNative.nativeArenaFree(h);
            } catch (Throwable ignored) {
            }
        }
    }

    private static void freeSlot(WorldGridSlot slot) {
        if (slot == null) {
            return;
        }
        freeNativeOnly(slot);
        slot.sectionFlags.clear();
    }

    private static final class WorldGridSlot {
        long handle;
        final LongOpenHashSet residentSections = new LongOpenHashSet(256);
        final Long2IntOpenHashMap sectionFlags = new Long2IntOpenHashMap(256);
        final long[] evictionRing = new long[MAX_SECTIONS_PER_WORLD];
        int ringCursor = 0;
        final byte[] nibbleScratch = new byte[2048];
        final int[] dirtyX = new int[MAX_DIRTY_BATCH];
        final int[] dirtyY = new int[MAX_DIRTY_BATCH];
        final int[] dirtyZ = new int[MAX_DIRTY_BATCH];
        final int[] dirtyCode = new int[MAX_DIRTY_BATCH];
        int dirtyCount = 0;
        final PinnedDirectBuffer uploadBuf = new PinnedDirectBuffer(4096);
        final PinnedDirectBuffer patchBuf = new PinnedDirectBuffer(MAX_DIRTY_BATCH * 16);

        WorldGridSlot() {
            sectionFlags.defaultReturnValue(-1);
        }

        void enqueuePatch(int bx, int by, int bz, int code) {
            if (dirtyCount >= MAX_DIRTY_BATCH) {
                flushDirtyPatches(this);
            }
            int i = dirtyCount++;
            dirtyX[i] = bx;
            dirtyY[i] = by;
            dirtyZ[i] = bz;
            dirtyCode[i] = code;
        }

        void trackResidentSection(long secKey) {
            if (residentSections.add(secKey)) {
                if (residentSections.size() > MAX_SECTIONS_PER_WORLD) {
                    long victim = evictionRing[ringCursor];
                    if (victim != secKey && residentSections.remove(victim) && handle > 0L) {
                        TickRustNative.nativeCoreVoxelEvictSection(
                                handle, SectionPos.x(victim), SectionPos.y(victim), SectionPos.z(victim)
                        );
                    }
                }
                evictionRing[ringCursor] = secKey;
                ringCursor = (ringCursor + 1) & (MAX_SECTIONS_PER_WORLD - 1);
            }
        }
    }
}
