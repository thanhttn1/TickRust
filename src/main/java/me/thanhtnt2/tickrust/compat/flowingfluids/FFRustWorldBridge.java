package me.thanhtnt2.tickrust.compat.flowingfluids;

import it.unimi.dsi.fastutil.Pair;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import me.thanhtnt2.tickrust.api.NativeStatus;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import traben.flowing_fluids.FFFluidUtils;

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

    private static final int MAX_SECTIONS_PER_WORLD = 2048;
    private static final int MAX_SLOPE_UPLOADS = 8;
    private static final int MAX_PLACE_UPLOADS = 12;

    private static final byte[] ALL_AIR_SECTION = new byte[4096];
    private static final Map<ServerLevel, WorldSlot> WORLDS = new WeakHashMap<>();

    static {
        Arrays.fill(ALL_AIR_SECTION, (byte) VOXEL_AIR);
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_FLOWING_FLUIDS, FFRustWorldBridge::clearAll);
        RuntimeFlags.registerNativeDisableCallback(FFRustWorldBridge::clearAll);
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

    public static void onLevelPreTick(ServerLevel level) {
        if (level == null
                || !RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS)
                || !NativeBridgeLoader.isNativeActive()) {
            return;
        }
        WorldSlot slot;
        synchronized (WORLDS) {
            slot = WORLDS.get(level);
        }
        if (slot != null && slot.handle > 0L) {
            slot.tickEpoch++;
            slot.residentSections.clear();
            slot.ringCursor = 0;
            TickRustNative.nativeCompatFFBeginTick(slot.handle, slot.tickEpoch);
        }
    }

    public static void onLevelUnload(ServerLevel level) {
        if (level == null) {
            return;
        }
        WorldSlot slot;
        synchronized (WORLDS) {
            slot = WORLDS.remove(level);
        }
        freeSlot(slot);
    }

    public static void onChunkUnload(ServerLevel level, ChunkPos chunkPos) {
        if (level == null || chunkPos == null) {
            return;
        }
        WorldSlot slot;
        synchronized (WORLDS) {
            slot = WORLDS.get(level);
        }
        if (slot == null || slot.handle <= 0L) {
            return;
        }
        boolean nativeActive = NativeBridgeLoader.isNativeActive();
        int minSy = level.getMinSection();
        int maxSy = level.getMaxSection();
        for (int sy = minSy; sy < maxSy; sy++) {
            long secKey = SectionPos.asLong(chunkPos.x, sy, chunkPos.z);
            if (slot.residentSections.remove(secKey) != 0 && nativeActive) {
                TickRustNative.nativeCompatFFEvictSection(slot.handle, chunkPos.x, sy, chunkPos.z);
            }
        }
    }

    public static void clearAll() {
        WorldSlot[] toFree;
        synchronized (WORLDS) {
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
        if (level == null
                || pos == null
                || newState == null
                || !RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS)
                || !NativeBridgeLoader.isNativeActive()) {
            return;
        }
        WorldSlot slot;
        synchronized (WORLDS) {
            slot = WORLDS.get(level);
        }
        if (slot == null || slot.handle <= 0L || slot.residentSections.isEmpty()) {
            return;
        }
        int cx = pos.getX() >> 4;
        int sy = pos.getY() >> 4;
        int cz = pos.getZ() >> 4;
        long secKey = SectionPos.asLong(cx, sy, cz);
        int fluidId = slot.residentSections.get(secKey);
        if (fluidId == 0) {
            return;
        }
        Fluid canonical = FFFluidCaches.getCanonicalFluidById(fluidId);
        if (canonical == null) {
            slot.residentSections.remove(secKey);
            TickRustNative.nativeCompatFFEvictSection(slot.handle, cx, sy, cz);
            return;
        }
        int encoded = encodeVoxel(newState, canonical) & 0xFF;
        TickRustNative.nativeCompatFFPatchVoxel(slot.handle, pos.getX(), pos.getY(), pos.getZ(), fluidId, encoded);
    }

    public static byte encodeVoxel(BlockState bs, Fluid canonicalFluid) {
        if (bs.isAir()) {
            return bs.is(Blocks.VOID_AIR) ? (byte) VOXEL_FALLBACK : (byte) VOXEL_AIR;
        }
        if (bs.getBlock() instanceof LiquidBlock) {
            if (bs.hasBlockEntity()) {
                return (byte) VOXEL_FALLBACK;
            }
            FluidState fs = bs.getFluidState();
            if (fs.isEmpty()) {
                return (byte) VOXEL_FALLBACK;
            }
            if (FFFluidUtils.isSame(fs.getType(), canonicalFluid)) {
                int amt = fs.getAmount();
                return (amt >= 1 && amt <= 8) ? (byte) (VOXEL_SIMPLE_LIQUID | amt) : (byte) VOXEL_FALLBACK;
            }
            return (byte) VOXEL_FOREIGN_FLUID;
        }
        return FFFluidCaches.getStaticSolidVoxelClass(bs);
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
        if (!NativeBridgeLoader.isNativeActive() || maxDist < 1 || maxDist > 8) {
            return STATUS_FALLBACK_JAVA;
        }
        int fluidId = FFFluidCaches.getOrAssignFluidId(canonicalFluid);
        if (fluidId <= 0) {
            return STATUS_FALLBACK_JAVA;
        }
        WorldSlot slot = getOrCreateSlot(level);
        if (slot == null || slot.handle <= 0L) {
            return STATUS_FALLBACK_JAVA;
        }
        try (DirectBufferPool.Lease metaLease = DirectBufferPool.acquire(16)) {
            ByteBuffer meta = metaLease.buffer();
            int ox = pos.getX();
            int oy = pos.getY();
            int oz = pos.getZ();
            int mustFind = onlyFindDrops ? 1 : 0;
            for (int attempt = 0; attempt <= MAX_SLOPE_UPLOADS; attempt++) {
                int rc = TickRustNative.nativeCompatFFSolveSlope(
                        slot.handle, ox, oy, oz, fluidId, myAmount, maxDist, mustFind, permIndex, meta
                );
                if (rc == STATUS_NEED_SECTION) {
                    if (attempt == MAX_SLOPE_UPLOADS) {
                        return STATUS_FALLBACK_JAVA;
                    }
                    int cx = meta.getInt(0);
                    int sy = meta.getInt(4);
                    int cz = meta.getInt(8);
                    if (!uploadSection(level, slot, cx, sy, cz, canonicalFluid, fluidId)) {
                        return STATUS_FALLBACK_JAVA;
                    }
                    continue;
                }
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
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS)
                || !NativeBridgeLoader.isNativeActive()
                || !(levelAccessor instanceof ServerLevel level)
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
        if (slot == null || slot.handle <= 0L) {
            return null;
        }
        int flags = (doUp ? 1 : 0) | (doDown ? 2 : 0) | (ignoreStart ? 4 : 0) | (notifyListeners ? 8 : 0);
        int outCap = notifyListeners ? Math.max(16, maxDepth + 8) : Math.max(16, amountToPlace + 4);
        int outBytes = outCap * 16;
        long rngSeed = level.getRandom().nextLong();

        try (DirectBufferPool.Lease outLease = DirectBufferPool.acquire(outBytes)) {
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
                    if (!uploadSection(level, slot, cx, sy, cz, canonical, fluidId)) {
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

    private static boolean uploadSection(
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
        LevelChunkSection section = chunk.getSection(sectionIdx);
        try (DirectBufferPool.Lease lease = DirectBufferPool.acquire(4096)) {
            ByteBuffer buf = lease.buffer();
            buf.clear();
            if (section == null || section.hasOnlyAir()) {
                buf.put(ALL_AIR_SECTION, 0, 4096);
            } else {
                byte[] scratch = slot.sectionScratch;
                int idx = 0;
                for (int ly = 0; ly < 16; ly++) {
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            BlockState bs = section.getBlockState(lx, ly, lz);
                            scratch[idx++] = encodeVoxel(bs, canonicalFluid);
                        }
                    }
                }
                buf.put(scratch, 0, 4096);
            }
            buf.flip();
            int rc = TickRustNative.nativeCompatFFUploadSection(slot.handle, cx, sy, cz, fluidId, slot.tickEpoch, buf);
            if (rc < 0) {
                return false;
            }
            slot.trackResidentSection(SectionPos.asLong(cx, sy, cz), fluidId);
            return true;
        }
    }

    private static WorldSlot getOrCreateSlot(ServerLevel level) {
        synchronized (WORLDS) {
            WorldSlot existing = WORLDS.get(level);
            if (existing != null && existing.handle > 0L) {
                return existing;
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
            return created;
        }
    }

    private static void freeSlot(WorldSlot slot) {
        if (slot == null) {
            return;
        }
        long h = slot.handle;
        slot.handle = 0L;
        slot.residentSections.clear();
        if (h > 0L && NativeBridgeLoader.status() == NativeStatus.ACTIVE) {
            try {
                TickRustNative.nativeArenaFree(h);
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class WorldSlot {
        long handle;
        int tickEpoch = 1;
        final Long2IntOpenHashMap residentSections = new Long2IntOpenHashMap(256);
        final long[] evictionRing = new long[MAX_SECTIONS_PER_WORLD];
        int ringCursor = 0;
        final byte[] sectionScratch = new byte[4096];

        WorldSlot(long handle) {
            this.handle = handle;
            this.residentSections.defaultReturnValue(0);
        }

        void trackResidentSection(long secKey, int fluidId) {
            int prev = residentSections.put(secKey, fluidId);
            if (prev == 0) {
                if (residentSections.size() > MAX_SECTIONS_PER_WORLD) {
                    long victim = evictionRing[ringCursor];
                    if (victim != secKey && residentSections.remove(victim) != 0 && handle > 0L) {
                        TickRustNative.nativeCompatFFEvictSection(
                                handle, SectionPos.x(victim), SectionPos.y(victim), SectionPos.z(victim)
                        );
                    }
                }
                evictionRing[ringCursor] = secKey;
                ringCursor = (ringCursor + 1) & (MAX_SECTIONS_PER_WORLD - 1);
            }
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
