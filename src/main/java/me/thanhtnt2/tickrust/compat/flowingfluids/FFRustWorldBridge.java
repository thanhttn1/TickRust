package me.thanhtnt2.tickrust.compat.flowingfluids;

import it.unimi.dsi.fastutil.Pair;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.CoreVoxelGridBridge;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.PinnedDirectBuffer;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import traben.flowing_fluids.FFFluidUtils;

import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

public final class FFRustWorldBridge {
    public static final int STATUS_FALLBACK_JAVA = -10;
    public static final int STATUS_NEED_SECTION = -11;

    public static final int VOXEL_AIR = 0x10;
    public static final int VOXEL_FULL_SOLID = 0x20;
    public static final int VOXEL_SIMPLE_LIQUID = 0x40;
    public static final int VOXEL_FALLBACK = 0x80;
    public static final int VOXEL_FOREIGN_FLUID = 0x80 | 9;

    private static final int MAX_DIRTY_PATCHES = 256;
    private static final int MAX_SLOPE_UPLOADS = 8;
    private static final int MAX_PLACE_UPLOADS = 12;
    private static final long OVERFLOW_FLUID_BIT = 1L << 63;

    private static final boolean FLUIDLOGGED_LOADED = TickRustModuleId.isModLoadedSafe("fluidlogged");
    private static final byte[] ALL_AIR_SECTION = new byte[4096];
    private static final Map<ServerLevel, WorldSlot> WORLDS = new WeakHashMap<>();

    private record LastWorldSlot(WeakReference<ServerLevel> levelRef, WorldSlot slot) {
    }

    private static volatile LastWorldSlot lastSlotCache;
    private static boolean blockChangeListenerRegistered;

    static {
        Arrays.fill(ALL_AIR_SECTION, (byte) VOXEL_AIR);
        TickRust.registerLevelPreTickHook(FFRustWorldBridge::onLevelPreTick);
        TickRust.registerLevelUnloadHook(FFRustWorldBridge::onLevelUnload);
        TickRust.registerChunkUnloadHook(FFRustWorldBridge::onChunkUnload);
        TickRust.registerUnloadHook(FFRustWorldBridge::clearAll);
        RuntimeFlags.registerDisableCallback(
                TickRustModuleId.COMPAT_FLOWING_FLUIDS,
                () -> RuntimeFlags.enqueueServerCleanup(FFRustWorldBridge::clearAll)
        );
        RuntimeFlags.registerNativeDisableCallback(
                () -> RuntimeFlags.enqueueServerCleanup(FFRustWorldBridge::clearAll)
        );
    }

    private FFRustWorldBridge() {
    }

    public static boolean isForeignSubLevel(ServerLevel level) {
        if (level.getClass() == ServerLevel.class) {
            return false;
        }
        String name = level.getClass().getName();
        return name.contains("sable") || name.contains("SubLevel") || name.contains("valkyrienskies");
    }

    private static boolean isServerThread(ServerLevel level) {
        return level != null && level.getServer() != null && level.getServer().isSameThread();
    }

    public static void onLevelPreTick(ServerLevel level) {
        if (FLUIDLOGGED_LOADED
                || level == null
                || !RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS)
                || !NativeBridgeLoader.isNativeActive()) {
            return;
        }
        WorldSlot slot = getExistingSlot(level);
        if (slot == null) {
            return;
        }
        synchronized (slot) {
            if (slot.handle > 0L) {
                slot.tickEpoch++;
                TickRustNative.nativeCompatFFBeginTick(slot.handle, slot.tickEpoch);
            }
        }
    }

    public static void onLevelUnload(ServerLevel level) {
        if (level == null) {
            return;
        }
        WorldSlot slot;
        synchronized (WORLDS) {
            slot = WORLDS.remove(level);
            LastWorldSlot cached = lastSlotCache;
            if (cached != null && cached.levelRef().get() == level) {
                lastSlotCache = null;
            }
        }
        freeSlot(slot);
    }

    public static void onChunkUnload(ServerLevel level, ChunkPos chunkPos) {
        if (level == null || chunkPos == null) {
            return;
        }
        WorldSlot slot = getExistingSlot(level);
        if (slot == null) {
            return;
        }
        synchronized (slot) {
            if (slot.handle <= 0L) {
                return;
            }
            flushDirtyPatchesLocked(slot);
            boolean nativeActive = NativeBridgeLoader.isNativeActive();
            int minSy = level.getMinSection();
            int maxSy = level.getMaxSection();
            for (int sy = minSy; sy < maxSy; sy++) {
                long secKey = SectionPos.asLong(chunkPos.x, sy, chunkPos.z);
                if (slot.evictLocalSection(secKey) && nativeActive) {
                    TickRustNative.nativeCompatFFEvictSection(slot.handle, chunkPos.x, sy, chunkPos.z);
                }
            }
        }
    }

    public static void clearAll() {
        WorldSlot[] toFree;
        synchronized (WORLDS) {
            lastSlotCache = null;
            if (WORLDS.isEmpty()) {
                return;
            }
            toFree = WORLDS.values().toArray(new WorldSlot[0]);
            WORLDS.clear();
        }
        for (WorldSlot slot : toFree) {
            freeSlot(slot);
        }
    }

    public static void onBlockStateChanged(ServerLevel level, BlockPos pos, BlockState newState) {
        onBlockStateChanged(level, pos, null, newState);
    }

    public static void onBlockStateChanged(ServerLevel level, BlockPos pos, BlockState oldState, BlockState newState) {
        if (FLUIDLOGGED_LOADED
                || level == null
                || pos == null
                || newState == null
                || !RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS)
                || !NativeBridgeLoader.isNativeActive()) {
            return;
        }
        WorldSlot slot = getExistingSlot(level);
        if (slot == null) {
            return;
        }
        int cx = pos.getX() >> 4;
        int sy = pos.getY() >> 4;
        int cz = pos.getZ() >> 4;
        long secKey = SectionPos.asLong(cx, sy, cz);
        synchronized (slot) {
            if (slot.handle <= 0L || slot.residentSections.isEmpty()) {
                return;
            }
            long mask = slot.residentSections.get(secKey);
            if (mask == 0L) {
                return;
            }
            if (!isServerThread(level)) {
                flushDirtyPatchesLocked(slot);
                slot.evictLocalSection(secKey);
                TickRustNative.nativeCompatFFEvictSection(slot.handle, cx, sy, cz);
                return;
            }
            if (slot.lastDirtySecKey == secKey) {
                if (++slot.lastDirtySecStreak > MAX_DIRTY_PATCHES) {
                    flushDirtyPatchesLocked(slot);
                    slot.evictLocalSection(secKey);
                    TickRustNative.nativeCompatFFEvictSection(slot.handle, cx, sy, cz);
                    slot.lastDirtySecStreak = 0;
                    return;
                }
            } else {
                slot.lastDirtySecKey = secKey;
                slot.lastDirtySecStreak = 1;
            }

            long lowMask = mask & ~OVERFLOW_FLUID_BIT;
            IntOpenHashSet overflow = (mask & OVERFLOW_FLUID_BIT) != 0L ? slot.overflowResidentFluids.get(secKey) : null;
            int needed = Long.bitCount(lowMask) + (overflow == null ? 0 : overflow.size());
            if (needed <= 0) {
                slot.evictLocalSection(secKey);
                return;
            }
            if (slot.dirtyCount + needed > MAX_DIRTY_PATCHES) {
                flushDirtyPatchesLocked(slot);
            }
            int bx = pos.getX();
            int by = pos.getY();
            int bz = pos.getZ();

            long rem = lowMask;
            while (rem != 0L) {
                int bit = Long.numberOfTrailingZeros(rem);
                rem &= rem - 1L;
                int fluidId = bit + 1;
                if (!enqueueFluidPatchLocked(slot, secKey, cx, sy, cz, bx, by, bz, fluidId, newState)) {
                    return;
                }
            }
            if (overflow != null && !overflow.isEmpty()) {
                IntIterator it = overflow.iterator();
                while (it.hasNext()) {
                    int fluidId = it.nextInt();
                    if (!enqueueFluidPatchLocked(slot, secKey, cx, sy, cz, bx, by, bz, fluidId, newState)) {
                        return;
                    }
                }
            }
        }
    }

    private static boolean enqueueFluidPatchLocked(
            WorldSlot slot,
            long secKey,
            int cx,
            int sy,
            int cz,
            int bx,
            int by,
            int bz,
            int fluidId,
            BlockState newState
    ) {
        Fluid canonical = FFFluidCaches.getCanonicalFluidById(fluidId);
        if (canonical == null) {
            flushDirtyPatchesLocked(slot);
            slot.evictLocalSection(secKey);
            TickRustNative.nativeCompatFFEvictSection(slot.handle, cx, sy, cz);
            return false;
        }
        byte[] lut = FFFluidCaches.getVoxelLut(fluidId);
        int encoded = FFFluidCaches.encodeVoxelCached(newState, canonical, fluidId, lut) & 0xFF;
        slot.enqueuePatchLocked(bx, by, bz, fluidId, encoded);
        return true;
    }

    public static byte encodeVoxel(BlockState bs, Fluid canonicalFluid) {
        int fluidId = FFFluidCaches.getExistingFluidId(canonicalFluid);
        if (fluidId > 0) {
            return FFFluidCaches.encodeVoxelCached(bs, canonicalFluid, fluidId, FFFluidCaches.getVoxelLut(fluidId));
        }
        return FFFluidCaches.encodeVoxelSlow(bs, canonicalFluid);
    }

    public static int solveSlope(
            ServerLevel level,
            BlockPos pos,
            Fluid canonicalFluid,
            int myAmount,
            int maxDist,
            boolean onlyFindDrops,
            int permIndex
    ) {
        if (FLUIDLOGGED_LOADED
                || !NativeBridgeLoader.isNativeActive()
                || !isServerThread(level)
                || maxDist < 1
                || maxDist > 8) {
            return STATUS_FALLBACK_JAVA;
        }
        int fluidId = FFFluidCaches.getOrAssignFluidId(canonicalFluid);
        if (fluidId <= 0) {
            return STATUS_FALLBACK_JAVA;
        }
        WorldSlot slot = getOrCreateSlot(level);
        if (slot == null) {
            return STATUS_FALLBACK_JAVA;
        }
        int ox = pos.getX();
        int oy = pos.getY();
        int oz = pos.getZ();
        int mustFind = onlyFindDrops ? 1 : 0;
        synchronized (slot) {
            if (slot.handle <= 0L) {
                return STATUS_FALLBACK_JAVA;
            }
            flushDirtyPatchesLocked(slot);
            try {
                for (int attempt = 0; attempt <= MAX_SLOPE_UPLOADS; attempt++) {
                    long packed = TickRustNative.nativeCompatFFSolveSlopePacked(
                            slot.handle, ox, oy, oz, fluidId, myAmount, maxDist, mustFind, permIndex
                    );
                    if (TickRustNative.isPackedNeedSection(packed)) {
                        if (attempt == MAX_SLOPE_UPLOADS) {
                            return STATUS_FALLBACK_JAVA;
                        }
                        int cx = TickRustNative.decodePackedSectionX(packed);
                        int sy = TickRustNative.decodePackedSectionY(packed);
                        int cz = TickRustNative.decodePackedSectionZ(packed);
                        if (!uploadSectionLocked(level, slot, cx, sy, cz, canonicalFluid, fluidId)) {
                            return STATUS_FALLBACK_JAVA;
                        }
                        continue;
                    }
                    int rc = TickRustNative.decodePackedStatus(packed);
                    if (rc >= -1 && rc <= 3) {
                        return rc;
                    }
                    return STATUS_FALLBACK_JAVA;
                }
                return STATUS_FALLBACK_JAVA;
            } catch (Throwable ignored) {
                return STATUS_FALLBACK_JAVA;
            }
        }
    }

    public static Pair<Integer, Runnable> trySolveConnectedPlace(
            LevelAccessor levelAccessor,
            BlockPos startPos,
            int amountToPlace,
            FlowingFluid fluid,
            int maxDepth,
            boolean doUp,
            boolean doDown,
            List<BlockPos> ignorePositions,
            boolean notifyListeners,
            BlockState startState
    ) {
        if (FLUIDLOGGED_LOADED
                || !RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS)
                || !NativeBridgeLoader.isNativeActive()
                || !(levelAccessor instanceof ServerLevel level)
                || !isServerThread(level)
                || startState != null
                || startPos == null
                || fluid == null
                || amountToPlace <= 0
                || maxDepth <= 0
                || isForeignSubLevel(level)
                || !FFFluidCaches.isStandardFlowingFluid(fluid)) {
            return null;
        }
        boolean ignoreStart = false;
        if (ignorePositions != null && !ignorePositions.isEmpty()) {
            if (ignorePositions.size() == 1 && startPos.equals(ignorePositions.get(0))) {
                ignoreStart = true;
            } else {
                return null;
            }
        }
        Fluid canonical = FFFluidUtils.sourceOf(fluid);
        int fluidId = FFFluidCaches.getOrAssignFluidId(canonical);
        if (fluidId <= 0) {
            return null;
        }
        WorldSlot slot = getOrCreateSlot(level);
        if (slot == null) {
            return null;
        }
        int flags = (doUp ? 1 : 0) | (doDown ? 2 : 0) | (ignoreStart ? 4 : 0) | (notifyListeners ? 8 : 0);
        int outCap = notifyListeners ? Math.max(16, maxDepth + 8) : Math.max(16, amountToPlace + 4);
        int outBytes = outCap * 16;
        long rngSeed = level.getRandom().nextLong();

        synchronized (slot) {
            if (slot.handle <= 0L) {
                return null;
            }
            flushDirtyPatchesLocked(slot);
            try (PinnedDirectBuffer.Lease outLease = slot.placeOutBuf.acquire(outBytes)) {
                ByteBuffer outBuf = outLease.buffer();
                int ox = startPos.getX();
                int oy = startPos.getY();
                int oz = startPos.getZ();
                for (int attempt = 0; attempt <= MAX_PLACE_UPLOADS; attempt++) {
                    int rc = TickRustNative.nativeCompatFFSolveConnectedPlace(
                            slot.handle, ox, oy, oz, fluidId, amountToPlace, maxDepth, flags, rngSeed, outBuf, outCap
                    );
                    if (rc == STATUS_NEED_SECTION) {
                        if (attempt == MAX_PLACE_UPLOADS) {
                            return null;
                        }
                        int cx = outBuf.getInt(0);
                        int sy = outBuf.getInt(4);
                        int cz = outBuf.getInt(8);
                        if (!uploadSectionLocked(level, slot, cx, sy, cz, canonical, fluidId)) {
                            return null;
                        }
                        continue;
                    }
                    if (rc < 0 || rc > outCap) {
                        return null;
                    }
                    if (rc == 0) {
                        return Pair.of(amountToPlace, null);
                    }
                    int[] xs = new int[rc];
                    int[] ys = new int[rc];
                    int[] zs = new int[rc];
                    byte[] newAmts = new byte[rc];
                    byte[] dirs = notifyListeners ? new byte[rc] : null;
                    byte[] addedAmts = new byte[rc];
                    int totalAdded = 0;
                    for (int i = 0; i < rc; i++) {
                        int off = i << 4;
                        xs[i] = outBuf.getInt(off);
                        ys[i] = outBuf.getInt(off + 4);
                        zs[i] = outBuf.getInt(off + 8);
                        newAmts[i] = outBuf.get(off + 12);
                        if (notifyListeners) {
                            dirs[i] = outBuf.get(off + 13);
                        }
                        byte added = outBuf.get(off + 14);
                        addedAmts[i] = added;
                        totalAdded += (added & 0xFF);
                    }
                    if (totalAdded <= 0) {
                        return Pair.of(amountToPlace, null);
                    }
                    int remaining = Math.max(0, amountToPlace - totalAdded);
                    return Pair.of(remaining, new ConnectedPlaceAction(
                            level, fluid, xs, ys, zs, newAmts, dirs, addedAmts, rc, notifyListeners
                    ));
                }
                return null;
            } catch (Throwable ignored) {
                return null;
            }
        }
    }

    private static boolean uploadSectionLocked(
            ServerLevel level,
            WorldSlot slot,
            int cx,
            int sy,
            int cz,
            Fluid canonicalFluid,
            int fluidId
    ) {
        if (sy < level.getMinSection() || sy >= level.getMaxSection()) {
            return false;
        }
        LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
        if (chunk == null) {
            return false;
        }
        int sectionIdx = chunk.getSectionIndexFromSectionY(sy);
        if (sectionIdx < 0 || sectionIdx >= chunk.getSectionsCount()) {
            return false;
        }
        flushDirtyPatchesLocked(slot);
        LevelChunkSection section = chunk.getSection(sectionIdx);
        try (PinnedDirectBuffer.Lease upLease = slot.uploadBuf.acquire(4096);
             PinnedDirectBuffer.Lease evLease = slot.evictedBuf.acquire(16)) {
            ByteBuffer buf = upLease.buffer();
            if (section == null || section.hasOnlyAir()) {
                buf.put(ALL_AIR_SECTION, 0, 4096);
            } else {
                byte[] scratch = slot.sectionScratch;
                byte[] lut = FFFluidCaches.getVoxelLut(fluidId);
                int idx = 0;
                for (int ly = 0; ly < 16; ly++) {
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            BlockState bs = section.getBlockState(lx, ly, lz);
                            int sid = Block.BLOCK_STATE_REGISTRY.getId(bs);
                            byte v = (lut != null && sid >= 0 && sid < lut.length) ? lut[sid] : 0;
                            if (v == 0) {
                                v = FFFluidCaches.encodeVoxelCached(bs, canonicalFluid, fluidId, lut);
                                if (lut != null && sid >= lut.length) {
                                    lut = FFFluidCaches.getVoxelLut(fluidId);
                                }
                            }
                            scratch[idx++] = v;
                        }
                    }
                }
                buf.put(scratch, 0, 4096);
            }
            buf.flip();
            ByteBuffer evBuf = evLease.buffer();
            int rc = TickRustNative.nativeCompatFFUploadSection(
                    slot.handle, cx, sy, cz, fluidId, slot.tickEpoch, buf, evBuf
            );
            if (rc < 0) {
                return false;
            }
            if (rc == 1) {
                int evCx = evBuf.getInt(0);
                int evSy = evBuf.getInt(4);
                int evCz = evBuf.getInt(8);
                int evFluid = evBuf.getInt(12);
                slot.untrackResidentSection(SectionPos.asLong(evCx, evSy, evCz), evFluid);
            }
            slot.trackResidentSection(SectionPos.asLong(cx, sy, cz), fluidId);
            return true;
        }
    }

    private static void flushDirtyPatchesLocked(WorldSlot slot) {
        int n = slot.dirtyCount;
        if (n <= 0) {
            return;
        }
        slot.dirtyCount = 0;
        slot.lastDirtySecStreak = 0;
        if (slot.handle <= 0L || !NativeBridgeLoader.isNativeActive()) {
            return;
        }
        try (PinnedDirectBuffer.Lease lease = slot.patchBuf.acquire(n * 20)) {
            ByteBuffer buf = lease.buffer();
            for (int i = 0; i < n; i++) {
                int off = i * 20;
                buf.putInt(off, slot.dirtyX[i]);
                buf.putInt(off + 4, slot.dirtyY[i]);
                buf.putInt(off + 8, slot.dirtyZ[i]);
                buf.putInt(off + 12, slot.dirtyFluid[i]);
                buf.putInt(off + 16, slot.dirtyVoxel[i]);
            }
            TickRustNative.nativeCompatFFPatchBatch(slot.handle, buf, n);
        }
    }

    private static WorldSlot getExistingSlot(ServerLevel level) {
        LastWorldSlot cached = lastSlotCache;
        if (cached != null && cached.levelRef().get() == level) {
            WorldSlot s = cached.slot();
            if (s != null && s.handle > 0L) {
                return s;
            }
        }
        synchronized (WORLDS) {
            WorldSlot existing = WORLDS.get(level);
            if (existing != null && existing.handle > 0L) {
                lastSlotCache = new LastWorldSlot(new WeakReference<>(level), existing);
            }
            return existing;
        }
    }

    private static WorldSlot getOrCreateSlot(ServerLevel level) {
        WorldSlot existing = getExistingSlot(level);
        if (existing != null && existing.handle > 0L) {
            return existing;
        }
        synchronized (WORLDS) {
            WorldSlot again = WORLDS.get(level);
            if (again != null && again.handle > 0L) {
                lastSlotCache = new LastWorldSlot(new WeakReference<>(level), again);
                return again;
            }
            if (!NativeBridgeLoader.isNativeActive()) {
                return null;
            }
            long handle = TickRustNative.nativeCompatFFCreateWorld();
            if (handle <= 0L) {
                return null;
            }
            WorldSlot created = new WorldSlot(handle);
            WORLDS.put(level, created);
            lastSlotCache = new LastWorldSlot(new WeakReference<>(level), created);
            if (!blockChangeListenerRegistered && !FLUIDLOGGED_LOADED) {
                blockChangeListenerRegistered = true;
                CoreVoxelGridBridge.registerBlockChangeListener(FFRustWorldBridge::onBlockStateChanged);
            }
            return created;
        }
    }

    private static void freeSlot(WorldSlot slot) {
        if (slot == null) {
            return;
        }
        long h;
        synchronized (slot) {
            h = slot.handle;
            slot.handle = 0L;
            slot.dirtyCount = 0;
            slot.residentSections.clear();
            slot.overflowResidentFluids.clear();
            slot.uploadBuf.release();
            slot.patchBuf.release();
            slot.placeOutBuf.release();
            slot.evictedBuf.release();
        }
        if (h > 0L && NativeBridgeLoader.isLibraryLoaded()) {
            try {
                TickRustNative.nativeArenaFree(h);
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class WorldSlot {
        volatile long handle;
        int tickEpoch = 1;
        final Long2LongOpenHashMap residentSections = new Long2LongOpenHashMap(256);
        final Long2ObjectOpenHashMap<IntOpenHashSet> overflowResidentFluids = new Long2ObjectOpenHashMap<>(8);
        final byte[] sectionScratch = new byte[4096];

        final int[] dirtyX = new int[MAX_DIRTY_PATCHES];
        final int[] dirtyY = new int[MAX_DIRTY_PATCHES];
        final int[] dirtyZ = new int[MAX_DIRTY_PATCHES];
        final int[] dirtyFluid = new int[MAX_DIRTY_PATCHES];
        final int[] dirtyVoxel = new int[MAX_DIRTY_PATCHES];
        int dirtyCount = 0;
        long lastDirtySecKey = Long.MIN_VALUE;
        int lastDirtySecStreak = 0;

        final PinnedDirectBuffer uploadBuf = new PinnedDirectBuffer(4096);
        final PinnedDirectBuffer patchBuf = new PinnedDirectBuffer(8192);
        final PinnedDirectBuffer placeOutBuf = new PinnedDirectBuffer(65536);
        final PinnedDirectBuffer evictedBuf = new PinnedDirectBuffer(4096);

        WorldSlot(long handle) {
            this.handle = handle;
            this.residentSections.defaultReturnValue(0L);
        }

        void enqueuePatchLocked(int bx, int by, int bz, int fluidId, int encodedVoxel) {
            if (dirtyCount >= MAX_DIRTY_PATCHES) {
                flushDirtyPatchesLocked(this);
            }
            int i = dirtyCount++;
            dirtyX[i] = bx;
            dirtyY[i] = by;
            dirtyZ[i] = bz;
            dirtyFluid[i] = fluidId;
            dirtyVoxel[i] = encodedVoxel;
        }

        void trackResidentSection(long secKey, int fluidId) {
            long prev = residentSections.get(secKey);
            if (fluidId >= 1 && fluidId <= 63) {
                residentSections.put(secKey, prev | (1L << (fluidId - 1)));
            } else if (fluidId >= 64) {
                IntOpenHashSet set = overflowResidentFluids.get(secKey);
                if (set == null) {
                    set = new IntOpenHashSet(4);
                    overflowResidentFluids.put(secKey, set);
                }
                set.add(fluidId);
                residentSections.put(secKey, prev | OVERFLOW_FLUID_BIT);
            }
        }

        void untrackResidentSection(long secKey, int fluidId) {
            long prev = residentSections.get(secKey);
            if (prev == 0L) {
                return;
            }
            long next = prev;
            if (fluidId >= 1 && fluidId <= 63) {
                next = prev & ~(1L << (fluidId - 1));
            } else if (fluidId >= 64) {
                IntOpenHashSet set = overflowResidentFluids.get(secKey);
                if (set != null) {
                    set.remove(fluidId);
                    if (set.isEmpty()) {
                        overflowResidentFluids.remove(secKey);
                        next = prev & ~OVERFLOW_FLUID_BIT;
                    }
                } else {
                    next = prev & ~OVERFLOW_FLUID_BIT;
                }
            }
            if (next == 0L) {
                residentSections.remove(secKey);
            } else {
                residentSections.put(secKey, next);
            }
        }

        boolean evictLocalSection(long secKey) {
            overflowResidentFluids.remove(secKey);
            return residentSections.remove(secKey) != 0L;
        }
    }

    private static final class ConnectedPlaceAction implements Runnable {
        private final ServerLevel level;
        private final FlowingFluid fluid;
        private final int[] xs;
        private final int[] ys;
        private final int[] zs;
        private final byte[] newAmts;
        private final byte[] dirs;
        private final byte[] addedAmts;
        private final int count;
        private final boolean notifyListeners;

        ConnectedPlaceAction(
                ServerLevel level,
                FlowingFluid fluid,
                int[] xs,
                int[] ys,
                int[] zs,
                byte[] newAmts,
                byte[] dirs,
                byte[] addedAmts,
                int count,
                boolean notifyListeners
        ) {
            this.level = level;
            this.fluid = fluid;
            this.xs = xs;
            this.ys = ys;
            this.zs = zs;
            this.newAmts = newAmts;
            this.dirs = dirs;
            this.addedAmts = addedAmts;
            this.count = count;
            this.notifyListeners = notifyListeners;
        }

        @Override
        public void run() {
            for (int i = 0; i < count; i++) {
                if ((addedAmts[i] & 0xFF) > 0) {
                    FFFluidUtils.setFluidStateAtPosToNewAmount(
                            level, new BlockPos(xs[i], ys[i], zs[i]), fluid, newAmts[i] & 0xFF
                    );
                }
            }
            if (notifyListeners && dirs != null) {
                for (int i = 0; i < count; i++) {
                    FFFluidUtils.notifyListeners(
                            level,
                            new BlockPos(xs[i], ys[i], zs[i]),
                            Direction.from3DDataValue(dirs[i] & 0xFF),
                            fluid,
                            false
                    );
                }
            }
        }
    }
}
