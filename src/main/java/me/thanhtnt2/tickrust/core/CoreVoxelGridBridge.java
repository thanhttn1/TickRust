package me.thanhtnt2.tickrust.core;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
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
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CactusBlock;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.HoneyBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.MagmaBlock;
import net.minecraft.world.level.block.PowderSnowBlock;
import net.minecraft.world.level.block.SlimeBlock;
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

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

public final class CoreVoxelGridBridge {
    private static final Logger LOGGER = LoggerFactory.getLogger("TickRust/VoxelGrid");

    public static final int BIT_SOLID = 1 << 0;
    public static final int BIT_COMPLEX = 1 << 1;
    public static final int BIT_FLUID = 1 << 2;
    public static final int BIT_RANDOM_TICK = 1 << 3;

    public static final int HAZARD_NONE = 0;
    public static final int HAZARD_WATER = 1;
    public static final int HAZARD_LAVA = 2;
    public static final int HAZARD_FIRE = 3;
    public static final int HAZARD_DANGER_OTHER = 4;
    public static final int HAZARD_LEAVES = 5;

    public static final int FLAG_HAS_LEAVES = 1 << 0;
    public static final int FLAG_HAS_SLOPE = 1 << 1;
    public static final int FLAG_HAS_FALLBACK = 1 << 2;

    private static final int LUT_META_SHIFT = 8;
    private static final short LUT_UNKNOWN = -1;
    private static final int MAX_DIRTY_BATCH = 256;
    private static final int MAX_JAVA_BIT_SECTIONS = 4096;
    private static final int MAX_ASTAR_RETRIES = 24;

    private static final MethodHandle FORGERUST_IS_COMPACTED = probeForgeRustCompactedHandle();

    private record LastSlot(WeakReference<ServerLevel> levelRef, WorldGridSlot slot) {
    }

    private static final Map<ServerLevel, WorldGridSlot> WORLDS = new WeakHashMap<>();
    private static volatile BlockChangeListener[] blockChangeListeners = new BlockChangeListener[0];
    private static final Object LISTENER_LOCK = new Object();

    private static volatile LastSlot lastSlotCache;

    private static final Object STATE_LUT_LOCK = new Object();
    private static volatile short[] stateCodeLut = createEmptyLut(16384);

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_ASTAR_PATHFINDING, CoreVoxelGridBridge::onCoreVoxelConsumerDisabled);
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_SYMMETRIC_LOS, CoreVoxelGridBridge::onCoreVoxelConsumerDisabled);
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_BITMASK_SPAWNER, CoreVoxelGridBridge::onCoreVoxelConsumerDisabled);
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_INLINE_BLOCK_COLLISION, CoreVoxelGridBridge::onCoreVoxelConsumerDisabled);
        RuntimeFlags.registerNativeDisableCallback(CoreVoxelGridBridge::releaseAllNativeHandles);
    }

    @FunctionalInterface
    public interface BlockChangeListener {
        void onBlockStateChanged(ServerLevel level, BlockPos pos, BlockState oldState, BlockState newState);
    }

    public static final class JavaBitSection {
        public final long secKey;
        public final long[] solid = new long[64];
        public final long[] complex = new long[64];
        public final long[] fluid = new long[64];
        public final long[] randomTick = new long[64];
        public int rtickCount;
        public int complexCount;
        public int mutationEpoch;
        WeakReference<LevelChunkSection> chunkSectionRef;

        JavaBitSection(long secKey, LevelChunkSection section) {
            this.secKey = secKey;
            this.chunkSectionRef = section != null ? new WeakReference<>(section) : null;
        }

        void applyBlock(int lx, int ly, int lz, int packedBits) {
            int word = (ly << 2) | (lz >> 2);
            long bit = 1L << (((lz & 3) << 4) | lx);

            boolean wasComplex = (complex[word] & bit) != 0L;
            boolean wasRtick = (randomTick[word] & bit) != 0L;
            boolean isSolid = (packedBits & BIT_SOLID) != 0;
            boolean isComplex = (packedBits & BIT_COMPLEX) != 0;
            boolean isFluid = (packedBits & BIT_FLUID) != 0;
            boolean isRtick = (packedBits & BIT_RANDOM_TICK) != 0;

            if (isSolid) {
                solid[word] |= bit;
            } else {
                solid[word] &= ~bit;
            }
            if (isComplex) {
                complex[word] |= bit;
                if (!wasComplex) {
                    complexCount++;
                }
            } else {
                complex[word] &= ~bit;
                if (wasComplex && complexCount > 0) {
                    complexCount--;
                }
            }
            if (isFluid) {
                fluid[word] |= bit;
            } else {
                fluid[word] &= ~bit;
            }
            if (isRtick) {
                randomTick[word] |= bit;
                if (!wasRtick) {
                    rtickCount++;
                }
            } else {
                randomTick[word] &= ~bit;
                if (wasRtick && rtickCount > 0) {
                    rtickCount--;
                }
            }
            mutationEpoch++;
        }
    }

    private CoreVoxelGridBridge() {
    }

    private static short[] createEmptyLut(int size) {
        short[] arr = new short[size];
        Arrays.fill(arr, LUT_UNKNOWN);
        return arr;
    }

    private static MethodHandle probeForgeRustCompactedHandle() {
        try {
            Method m = LevelChunkSection.class.getMethod("forgerust$isCompacted");
            return MethodHandles.publicLookup().unreflect(m);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static boolean isSectionCompacted(LevelChunkSection section) {
        if (FORGERUST_IS_COMPACTED == null || section == null) {
            return false;
        }
        try {
            return (boolean) FORGERUST_IS_COMPACTED.invoke(section);
        } catch (Throwable ignored) {
            return false;
        }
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
        synchronized (STATE_LUT_LOCK) {
            short[] cur = stateCodeLut;
            stateCodeLut = createEmptyLut(cur.length);
        }
    }

    public static void enqueueAsyncSectionInvalidation(ServerLevel level, int cx, int sy, int cz) {
        if (level == null || !RuntimeFlags.isMasterEnabled()) {
            return;
        }
        CoreSymmetricLosCache.notifyBlockChanged(level);
        WorldGridSlot slot = getExistingSlot(level);
        if (slot != null) {
            slot.asyncInvalidations.add(SectionPos.asLong(cx, sy, cz));
        }
    }

    public static void onLevelPreTick(ServerLevel level) {
        if (level == null) {
            return;
        }
        WorldGridSlot slot = getExistingSlot(level);
        if (slot == null || slot.asyncInvalidations.isEmpty()) {
            return;
        }
        var it = slot.asyncInvalidations.iterator();
        while (it.hasNext()) {
            long secKey = it.next();
            it.remove();
            evictSectionLocallyAndNative(slot, secKey);
        }
        slot.worldMutationEpoch++;
    }

    public static void onBlockStateChanged(ServerLevel level, BlockPos pos, BlockState oldState, BlockState newState) {
        if (!RuntimeFlags.isMasterEnabled()) {
            return;
        }
        CoreSymmetricLosCache.notifyBlockChanged(level);
        BlockChangeListener[] listeners = blockChangeListeners;
        for (int i = 0; i < listeners.length; i++) {
            listeners[i].onBlockStateChanged(level, pos, oldState, newState);
        }
        WorldGridSlot slot = getExistingSlot(level);
        if (slot == null) {
            return;
        }
        slot.worldMutationEpoch++;
        long secKey = SectionPos.asLong(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
        int existingFlags = slot.sectionFlags.get(secKey);
        boolean resident = slot.residentSections.contains(secKey);
        JavaBitSection javaSec = slot.javaBitSections.get(secKey);
        if (existingFlags < 0 && !resident && javaSec == null) {
            return;
        }
        int encoded = encodeStateFull(newState);
        int packedBits = encoded & 0xFF;
        int metaFlags = (encoded >>> LUT_META_SHIFT) & 0xFF;
        if (existingFlags >= 0) {
            int updated = existingFlags | metaFlags;
            if (updated != existingFlags) {
                slot.sectionFlags.put(secKey, updated);
            }
        }
        if (javaSec != null) {
            javaSec.applyBlock(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15, packedBits);
        }
        if (resident && slot.handle > 0L) {
            slot.enqueuePatch(pos.getX(), pos.getY(), pos.getZ(), packedBits);
        }
    }

    public static long computeRegionEpochHash(ServerLevel level, int sx, int sy, int sz, int tx, int ty, int tz) {
        WorldGridSlot slot = getExistingSlot(level);
        if (slot == null) {
            return 0L;
        }
        long h = slot.worldMutationEpoch * 0x9E37_79B9_7F4A_7C15L;
        JavaBitSection startSec = slot.javaBitSections.get(SectionPos.asLong(sx >> 4, sy >> 4, sz >> 4));
        if (startSec != null) {
            h ^= ((long) startSec.mutationEpoch) * 0xBF58_476D_1CE4_E5B9L;
        }
        JavaBitSection targetSec = slot.javaBitSections.get(SectionPos.asLong(tx >> 4, ty >> 4, tz >> 4));
        if (targetSec != null) {
            h ^= ((long) targetSec.mutationEpoch) * 0x94D0_49BB_1331_11EBL;
        }
        return h;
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
        JavaBitSection sec = buildAndCacheJavaSection(level, slot, cx, sy, cz, sectionPosLong);
        if (sec == null) {
            return true;
        }
        flags = slot.sectionFlags.get(sectionPosLong);
        return flags < 0 || (flags & flagMask) != 0;
    }

    public static JavaBitSection getCachedJavaBitSection(ServerLevel level, int cx, int sy, int cz) {
        WorldGridSlot slot = getExistingSlot(level);
        if (slot == null) {
            return null;
        }
        return slot.javaBitSections.get(SectionPos.asLong(cx, sy, cz));
    }

    public static JavaBitSection getOrBuildJavaBitSection(ServerLevel level, int cx, int sy, int cz) {
        if (level == null) {
            return null;
        }
        WorldGridSlot slot = getOrCreateSlot(level, false);
        long secKey = SectionPos.asLong(cx, sy, cz);
        JavaBitSection existing = slot.javaBitSections.getAndMoveToLast(secKey);
        if (existing != null) {
            return existing;
        }
        return buildAndCacheJavaSection(level, slot, cx, sy, cz, secKey);
    }

    public static boolean canSkipRandomTick(ServerLevel level, LevelChunkSection section, int lx, int ly, int lz) {
        if (level == null || section == null) {
            return false;
        }
        WorldGridSlot slot = getExistingSlot(level);
        if (slot == null) {
            return false;
        }
        JavaBitSection sec = slot.byChunkSection.get(section);
        if (sec == null) {
            return false;
        }
        if (sec.rtickCount == 0) {
            return true;
        }
        int word = (ly << 2) | (lz >> 2);
        long bit = 1L << (((lz & 3) << 4) | lx);
        return (sec.randomTick[word] & bit) == 0L;
    }

    // Pure Java Amanatides-Woo 3D DDA over JavaBitSectionCache (3.1x faster than JNI).
    // Returns 1 = visible, 0 = blocked by full solid, -1 = fallback to Vanilla (complex/missing).
    public static byte raycastLosJava(
            ServerLevel level,
            double x0, double y0, double z0,
            double x1, double y1, double z1
    ) {
        if (level == null) {
            return -1;
        }
        double dx = x1 - x0;
        double dy = y1 - y0;
        double dz = z1 - z0;
        int vx = Mth.floor(x0);
        int vy = Mth.floor(y0);
        int vz = Mth.floor(z0);
        int ex = Mth.floor(x1);
        int ey = Mth.floor(y1);
        int ez = Mth.floor(z1);

        int stepX = dx > 0.0 ? 1 : (dx < 0.0 ? -1 : 0);
        int stepY = dy > 0.0 ? 1 : (dy < 0.0 ? -1 : 0);
        int stepZ = dz > 0.0 ? 1 : (dz < 0.0 ? -1 : 0);

        double tDeltaX = stepX == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dx);
        double tDeltaY = stepY == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dy);
        double tDeltaZ = stepZ == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dz);

        double tMaxX = stepX == 0 ? Double.POSITIVE_INFINITY : ((stepX > 0 ? (vx + 1.0 - x0) : (x0 - vx)) * tDeltaX);
        double tMaxY = stepY == 0 ? Double.POSITIVE_INFINITY : ((stepY > 0 ? (vy + 1.0 - y0) : (y0 - vy)) * tDeltaY);
        double tMaxZ = stepZ == 0 ? Double.POSITIVE_INFINITY : ((stepZ > 0 ? (vz + 1.0 - z0) : (z0 - vz)) * tDeltaZ);

        WorldGridSlot slot = getOrCreateSlot(level, false);
        long curSecKey = Long.MIN_VALUE;
        JavaBitSection curSec = null;

        for (int step = 0; step < 384; step++) {
            long secKey = SectionPos.asLong(vx >> 4, vy >> 4, vz >> 4);
            if (secKey != curSecKey) {
                curSecKey = secKey;
                curSec = slot.javaBitSections.getAndMoveToLast(secKey);
                if (curSec == null) {
                    curSec = buildAndCacheJavaSection(level, slot, vx >> 4, vy >> 4, vz >> 4, secKey);
                    if (curSec == null) {
                        return -1;
                    }
                }
            }
            int word = ((vy & 15) << 2) | ((vz & 15) >> 2);
            long bit = 1L << ((((vz & 15) & 3) << 4) | (vx & 15));
            if ((curSec.complex[word] & bit) != 0L) {
                return -1;
            }
            if ((curSec.solid[word] & bit) != 0L) {
                return 0;
            }
            if (vx == ex && vy == ey && vz == ez) {
                return 1;
            }
            if (tMaxX <= tMaxY && tMaxX <= tMaxZ) {
                vx += stepX;
                tMaxX += tDeltaX;
            } else if (tMaxY <= tMaxZ) {
                vy += stepY;
                tMaxY += tDeltaY;
            } else {
                vz += stepZ;
                tMaxZ += tDeltaZ;
            }
        }
        return -1;
    }

    public static int solveBitAStar(
            ServerLevel level,
            int sx, int sy, int sz,
            ByteBuffer targetsBuf,
            int targetCount,
            int maxNodes,
            int maxRange,
            int accuracy,
            int maxFallDist,
            int mobFlags,
            ByteBuffer outBuf,
            int outBytes
    ) {
        if (!NativeBridgeLoader.isNativeActive()) {
            return TickRustNative.STATUS_FALLBACK_JAVA;
        }
        TickRustNative.checkReadableDirect(targetsBuf);
        TickRustNative.checkWritableDirect(outBuf);
        WorldGridSlot slot = getOrCreateSlot(level, true);
        if (slot == null || slot.handle <= 0L) {
            return TickRustNative.STATUS_FALLBACK_JAVA;
        }
        flushDirtyPatches(slot);
        for (int attempt = 0; attempt < MAX_ASTAR_RETRIES; attempt++) {
            long packed = TickRustNative.nativeCoreBitAStarSolve(
                    slot.handle, sx, sy, sz, targetsBuf, targetCount,
                    maxNodes, maxRange, accuracy, maxFallDist, mobFlags, outBuf, outBytes
            );
            if (TickRustNative.isPackedNeedSection(packed)) {
                int cx = TickRustNative.decodePackedSectionX(packed);
                int secY = TickRustNative.decodePackedSectionY(packed);
                int cz = TickRustNative.decodePackedSectionZ(packed);
                if (!uploadBitSectionToRust(level, slot, cx, secY, cz)) {
                    return TickRustNative.STATUS_FALLBACK_JAVA;
                }
                continue;
            }
            return TickRustNative.decodePackedStatus(packed);
        }
        return TickRustNative.STATUS_FALLBACK_JAVA;
    }

    public static long prepareWorldHandleForNaturalSpawn(ServerLevel level, LevelChunk chunk, int[] sectionYs, int secCount) {
        if (!NativeBridgeLoader.isNativeActive() || level == null || chunk == null || secCount <= 0) {
            return 0L;
        }
        WorldGridSlot slot = getOrCreateSlot(level, true);
        if (slot == null || slot.handle <= 0L) {
            return 0L;
        }
        flushDirtyPatches(slot);
        int cx = chunk.getPos().x;
        int cz = chunk.getPos().z;
        int minSy = level.getMinSection();
        int maxSy = level.getMaxSection();
        for (int i = 0; i < secCount; i++) {
            int sy = sectionYs[i];
            if (!ensureNativeSectionResident(level, slot, chunk, cx, sy, cz)) {
                return 0L;
            }
            if (sy - 1 >= minSy && !ensureNativeSectionResident(level, slot, chunk, cx, sy - 1, cz)) {
                return 0L;
            }
            if (sy + 1 < maxSy && !ensureNativeSectionResident(level, slot, chunk, cx, sy + 1, cz)) {
                return 0L;
            }
        }
        return slot.handle;
    }

    private static boolean ensureNativeSectionResident(
            ServerLevel level, WorldGridSlot slot, LevelChunk chunk, int cx, int sy, int cz
    ) {
        long secKey = SectionPos.asLong(cx, sy, cz);
        if (slot.residentSections.contains(secKey)) {
            return true;
        }
        return uploadBitSectionFromChunk(level, slot, chunk, cx, sy, cz);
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
        boolean anyResident = false;
        for (int sy = minSy; sy < maxSy; sy++) {
            long secKey = SectionPos.asLong(cx, sy, cz);
            slot.sectionFlags.remove(secKey);
            if (slot.residentSections.remove(secKey)) {
                anyResident = true;
            }
            removeJavaSection(slot, secKey);
        }
        if (anyResident && slot.handle > 0L && NativeBridgeLoader.isNativeActive()) {
            TickRustNative.nativeCoreBitVoxelEvictChunk(slot.handle, cx, cz);
        }
    }

    public static void onLevelUnload(ServerLevel level) {
        WorldGridSlot removed;
        synchronized (WORLDS) {
            removed = WORLDS.remove(level);
            LastSlot cached = lastSlotCache;
            if (cached != null && cached.levelRef().get() == level) {
                lastSlotCache = null;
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
            lastSlotCache = null;
        }
    }

    private static void onCoreVoxelConsumerDisabled() {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_ASTAR_PATHFINDING)
                && !RuntimeFlags.isEnabled(TickRustModuleId.CORE_SYMMETRIC_LOS)
                && !RuntimeFlags.isEnabled(TickRustModuleId.CORE_BITMASK_SPAWNER)
                && !RuntimeFlags.isEnabled(TickRustModuleId.CORE_INLINE_BLOCK_COLLISION)) {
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

    private static void evictSectionLocallyAndNative(WorldGridSlot slot, long secKey) {
        slot.sectionFlags.remove(secKey);
        removeJavaSection(slot, secKey);
        if (slot.residentSections.remove(secKey) && slot.handle > 0L && NativeBridgeLoader.isNativeActive()) {
            TickRustNative.nativeCoreBitVoxelEvictSection(
                    slot.handle, SectionPos.x(secKey), SectionPos.y(secKey), SectionPos.z(secKey)
            );
        }
    }

    private static void removeJavaSection(WorldGridSlot slot, long secKey) {
        JavaBitSection removed = slot.javaBitSections.remove(secKey);
        if (removed != null && removed.chunkSectionRef != null) {
            LevelChunkSection lcs = removed.chunkSectionRef.get();
            if (lcs != null) {
                slot.byChunkSection.remove(lcs);
            }
        }
    }

    private static void putJavaSection(WorldGridSlot slot, JavaBitSection sec, LevelChunkSection chunkSection) {
        JavaBitSection prev = slot.javaBitSections.putAndMoveToLast(sec.secKey, sec);
        if (prev != null && prev.chunkSectionRef != null) {
            LevelChunkSection oldLcs = prev.chunkSectionRef.get();
            if (oldLcs != null) {
                slot.byChunkSection.remove(oldLcs);
            }
        }
        if (chunkSection != null) {
            slot.byChunkSection.put(chunkSection, sec);
        }
        while (slot.javaBitSections.size() > MAX_JAVA_BIT_SECTIONS) {
            JavaBitSection evicted = slot.javaBitSections.removeFirst();
            if (evicted != null && evicted.chunkSectionRef != null) {
                LevelChunkSection evLcs = evicted.chunkSectionRef.get();
                if (evLcs != null) {
                    slot.byChunkSection.remove(evLcs);
                }
            }
        }
    }

    private static WorldGridSlot getExistingSlot(ServerLevel level) {
        LastSlot cached = lastSlotCache;
        if (cached != null && cached.levelRef().get() == level) {
            return cached.slot();
        }
        synchronized (WORLDS) {
            WorldGridSlot slot = WORLDS.get(level);
            if (slot != null) {
                lastSlotCache = new LastSlot(new WeakReference<>(level), slot);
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
                lastSlotCache = new LastSlot(new WeakReference<>(level), slot);
            }
        }
        if (needNativeHandle && slot.handle <= 0L && NativeBridgeLoader.isNativeActive()) {
            long h = TickRustNative.nativeCoreBitVoxelCreateWorld();
            if (h > 0L) {
                slot.handle = h;
            }
        }
        return slot;
    }

    private static JavaBitSection buildAndCacheJavaSection(
            ServerLevel level, WorldGridSlot slot, int cx, int sy, int cz, long secKey
    ) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
        if (chunk == null) {
            return null;
        }
        int secIdx = chunk.getSectionIndexFromSectionY(sy);
        if (secIdx < 0 || secIdx >= chunk.getSectionsCount()) {
            JavaBitSection empty = new JavaBitSection(secKey, null);
            slot.sectionFlags.put(secKey, 0);
            putJavaSection(slot, empty, null);
            return empty;
        }
        LevelChunkSection section = chunk.getSection(secIdx);
        if (section == null || isSectionCompacted(section)) {
            return null;
        }
        JavaBitSection javaSec = new JavaBitSection(secKey, section);
        int flags = 0;
        if (!section.hasOnlyAir()) {
            flags = populateBitArrays(section, javaSec, null);
        }
        slot.sectionFlags.put(secKey, flags);
        putJavaSection(slot, javaSec, section);
        return javaSec;
    }

    private static boolean uploadBitSectionToRust(ServerLevel level, WorldGridSlot slot, int cx, int sy, int cz) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
        if (chunk == null) {
            return false;
        }
        return uploadBitSectionFromChunk(level, slot, chunk, cx, sy, cz);
    }

    private static boolean uploadBitSectionFromChunk(
            ServerLevel level, WorldGridSlot slot, LevelChunk chunk, int cx, int sy, int cz
    ) {
        long secKey = SectionPos.asLong(cx, sy, cz);
        int secIdx = chunk.getSectionIndexFromSectionY(sy);
        LevelChunkSection section = (secIdx >= 0 && secIdx < chunk.getSectionsCount()) ? chunk.getSection(secIdx) : null;
        if (section != null && isSectionCompacted(section)) {
            return false;
        }

        JavaBitSection javaSec = new JavaBitSection(secKey, section);
        byte[] hazardScratch = slot.hazardScratch;
        Arrays.fill(hazardScratch, (byte) 0);
        int flags = 0;
        boolean hasHazard = false;

        if (section != null && !section.hasOnlyAir()) {
            int res = populateBitArrays(section, javaSec, hazardScratch);
            flags = res & 0xFFFF;
            hasHazard = (res & 0x10000) != 0;
        }

        int bufBytes = hasHazard ? 4096 : 2048;
        try (PinnedDirectBuffer.Lease lease = slot.uploadBuf.acquire(bufBytes)) {
            ByteBuffer buf = lease.buffer();
            for (int i = 0; i < 64; i++) {
                buf.putLong(i * 8, javaSec.solid[i]);
            }
            for (int i = 0; i < 64; i++) {
                buf.putLong(512 + i * 8, javaSec.complex[i]);
            }
            for (int i = 0; i < 64; i++) {
                buf.putLong(1024 + i * 8, javaSec.fluid[i]);
            }
            for (int i = 0; i < 64; i++) {
                buf.putLong(1536 + i * 8, javaSec.randomTick[i]);
            }
            if (hasHazard) {
                buf.position(2048);
                buf.put(hazardScratch, 0, 2048);
                buf.position(0);
            }
            TickRustNative.checkReadableDirect(buf);
            long rc = TickRustNative.nativeCoreBitVoxelUploadSection(
                    slot.handle, cx, sy, cz, hasHazard ? 1 : 0, buf
            );
            if (rc > 0L && (int) rc < 0) {
                if (RuntimeFlags.isLogVerbose()) {
                    LOGGER.info("[TickRust] BitVoxel uploadSection failed (rc={}, sec={},{},{})", (int) rc, cx, sy, cz);
                }
                return false;
            }
            // Single LRU source of truth: Rust returns evicted section key packed in bit63=1.
            if (TickRustNative.isPackedNeedSection(rc)) {
                long evictedKey = SectionPos.asLong(
                        TickRustNative.decodePackedSectionX(rc),
                        TickRustNative.decodePackedSectionY(rc),
                        TickRustNative.decodePackedSectionZ(rc)
                );
                slot.residentSections.remove(evictedKey);
            }
        }
        slot.sectionFlags.put(secKey, flags);
        slot.residentSections.add(secKey);
        putJavaSection(slot, javaSec, section);
        return true;
    }

    // Returns low 16 bits = section meta flags, bit 16 = hasAnyHazard.
    private static int populateBitArrays(LevelChunkSection section, JavaBitSection dst, byte[] hazardNibbles) {
        int metaFlags = 0;
        boolean hasHazard = false;
        long[] solid = dst.solid;
        long[] complex = dst.complex;
        long[] fluid = dst.fluid;
        long[] randomTick = dst.randomTick;
        int complexCnt = 0;
        int rtickCnt = 0;

        for (int ly = 0; ly < 16; ly++) {
            int yWordBase = ly << 2;
            int yHazBase = ly << 8;
            for (int lz = 0; lz < 16; lz++) {
                int word = yWordBase | (lz >> 2);
                int zBitBase = (lz & 3) << 4;
                int hazRow = yHazBase | (lz << 4);
                long sWord = solid[word];
                long cWord = complex[word];
                long fWord = fluid[word];
                long rWord = randomTick[word];
                for (int lx = 0; lx < 16; lx++) {
                    BlockState bs = section.getBlockState(lx, ly, lz);
                    if (bs.isAir()) {
                        continue;
                    }
                    int encoded = encodeStateFull(bs);
                    int bits = encoded & 0xFF;
                    metaFlags |= (encoded >>> LUT_META_SHIFT) & 0xFF;
                    long bit = 1L << (zBitBase | lx);
                    if ((bits & BIT_SOLID) != 0) {
                        sWord |= bit;
                    }
                    if ((bits & BIT_COMPLEX) != 0) {
                        cWord |= bit;
                        complexCnt++;
                    }
                    if ((bits & BIT_FLUID) != 0) {
                        fWord |= bit;
                    }
                    if ((bits & BIT_RANDOM_TICK) != 0) {
                        rWord |= bit;
                        rtickCnt++;
                    }
                    int haz = (bits >>> 4) & 0xF;
                    if (haz != 0 && hazardNibbles != null) {
                        hasHazard = true;
                        int idx = hazRow | lx;
                        int byteIdx = idx >>> 1;
                        if ((idx & 1) == 0) {
                            hazardNibbles[byteIdx] |= (byte) haz;
                        } else {
                            hazardNibbles[byteIdx] |= (byte) (haz << 4);
                        }
                    }
                }
                solid[word] = sWord;
                complex[word] = cWord;
                fluid[word] = fWord;
                randomTick[word] = rWord;
            }
        }
        dst.complexCount = complexCnt;
        dst.rtickCount = rtickCnt;
        return metaFlags | (hasHazard ? 0x10000 : 0);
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
        try (PinnedDirectBuffer.Lease lease = slot.patchBuf.acquire(n * 16)) {
            ByteBuffer buf = lease.buffer();
            for (int i = 0; i < n; i++) {
                int off = i * 16;
                buf.putInt(off, slot.dirtyX[i]);
                buf.putInt(off + 4, slot.dirtyY[i]);
                buf.putInt(off + 8, slot.dirtyZ[i]);
                buf.putInt(off + 12, slot.dirtyBits[i]);
            }
            TickRustNative.checkReadableDirect(buf);
            TickRustNative.nativeCoreBitVoxelPatchBatch(slot.handle, buf, n);
        }
    }

    public static int encodeStateBits(BlockState state) {
        return encodeStateFull(state) & 0xFF;
    }

    private static int encodeStateFull(BlockState state) {
        if (state == null || state.isAir()) {
            return 0;
        }
        int id = Block.BLOCK_STATE_REGISTRY.getId(state);
        if (id >= 0) {
            short[] lut = stateCodeLut;
            if (id < lut.length) {
                short cached = lut[id];
                if (cached != LUT_UNKNOWN) {
                    return cached & 0xFFFF;
                }
            } else {
                lut = growStateLut(id);
            }
            int encoded = classifyStateSlow(state);
            lut[id] = (short) encoded;
            return encoded;
        }
        return classifyStateSlow(state);
    }

    private static short[] growStateLut(int id) {
        synchronized (STATE_LUT_LOCK) {
            short[] cur = stateCodeLut;
            if (id < cur.length) {
                return cur;
            }
            int newLen = Math.max(id + 1024, cur.length * 2);
            short[] grown = Arrays.copyOf(cur, newLen);
            Arrays.fill(grown, cur.length, newLen, LUT_UNKNOWN);
            stateCodeLut = grown;
            return grown;
        }
    }

    private static int classifyStateSlow(BlockState state) {
        if (state.isAir()) {
            return 0;
        }
        int bits = 0;
        int meta = 0;
        FluidState fs = state.getFluidState();
        if (state.isRandomlyTicking() || (!fs.isEmpty() && fs.isRandomlyTicking())) {
            bits |= BIT_RANDOM_TICK;
        }

        Block block = state.getBlock();
        ResourceLocation key = BuiltInRegistries.BLOCK.getKey(block);
        if (key != null && "sarosslopes".equals(key.getNamespace())) {
            meta |= FLAG_HAS_SLOPE | FLAG_HAS_FALLBACK;
            return bits | BIT_COMPLEX | (meta << LUT_META_SHIFT);
        }
        if (block instanceof LeavesBlock || state.is(BlockTags.LEAVES)) {
            meta |= FLAG_HAS_LEAVES;
            bits |= BIT_SOLID | (HAZARD_LEAVES << 4);
            if (!fs.isEmpty()) {
                bits |= BIT_COMPLEX | BIT_FLUID;
                meta |= FLAG_HAS_FALLBACK;
            }
            return bits | (meta << LUT_META_SHIFT);
        }

        if (block instanceof BaseFireBlock || state.is(BlockTags.FIRE)) {
            bits |= (HAZARD_FIRE << 4);
            if (!fs.isEmpty() || !state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty()) {
                bits |= BIT_COMPLEX;
                meta |= FLAG_HAS_FALLBACK;
            }
            return bits | (meta << LUT_META_SHIFT);
        }
        if (block instanceof LiquidBlock && !fs.isEmpty()) {
            bits |= BIT_FLUID;
            if (fs.is(FluidTags.LAVA)) {
                bits |= (HAZARD_LAVA << 4);
            } else if (fs.is(FluidTags.WATER)) {
                bits |= (HAZARD_WATER << 4);
            } else {
                bits |= BIT_COMPLEX;
                meta |= FLAG_HAS_FALLBACK;
            }
            return bits | (meta << LUT_META_SHIFT);
        }
        if (block instanceof CampfireBlock || state.is(BlockTags.CAMPFIRES)) {
            bits |= BIT_COMPLEX | (HAZARD_FIRE << 4);
            meta |= FLAG_HAS_FALLBACK;
            return bits | (meta << LUT_META_SHIFT);
        }
        if (block instanceof MagmaBlock
                || block instanceof CactusBlock
                || block instanceof SweetBerryBushBlock
                || block instanceof WitherRoseBlock) {
            bits |= BIT_COMPLEX | (HAZARD_DANGER_OTHER << 4);
            meta |= FLAG_HAS_FALLBACK;
            return bits | (meta << LUT_META_SHIFT);
        }

        boolean hasCustomPathType = false;
        try {
            hasCustomPathType = state.getBlockPathType(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, null) != null;
        } catch (Throwable ignored) {
            hasCustomPathType = true;
        }

        if (block.hasDynamicShape()
                || hasCustomPathType
                || block instanceof BaseRailBlock
                || block instanceof DoorBlock
                || block instanceof TrapDoorBlock
                || block instanceof FenceGateBlock
                || block instanceof SlimeBlock
                || block instanceof HoneyBlock
                || state.is(BlockTags.FENCES)
                || state.is(BlockTags.WALLS)
                || state.is(BlockTags.TRAPDOORS)) {
            bits |= BIT_COMPLEX;
            meta |= FLAG_HAS_FALLBACK;
            if (!fs.isEmpty()) {
                bits |= BIT_FLUID;
                if (fs.is(FluidTags.LAVA)) {
                    bits |= (HAZARD_LAVA << 4);
                } else if (fs.is(FluidTags.WATER)) {
                    bits |= (HAZARD_WATER << 4);
                }
            }
            return bits | (meta << LUT_META_SHIFT);
        }

        VoxelShape shape = state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        if (shape.isEmpty()) {
            if (!fs.isEmpty()) {
                bits |= BIT_FLUID;
                if (fs.is(FluidTags.LAVA)) {
                    bits |= (HAZARD_LAVA << 4);
                } else if (fs.is(FluidTags.WATER)) {
                    bits |= (HAZARD_WATER << 4);
                } else {
                    bits |= BIT_COMPLEX;
                    meta |= FLAG_HAS_FALLBACK;
                }
                return bits | (meta << LUT_META_SHIFT);
            }
            if (block instanceof WebBlock
                    || block instanceof PowderSnowBlock
                    || !state.isPathfindable(PathComputationType.LAND)) {
                bits |= BIT_COMPLEX;
                meta |= FLAG_HAS_FALLBACK;
                return bits | (meta << LUT_META_SHIFT);
            }
            return bits | (meta << LUT_META_SHIFT);
        }

        if (!fs.isEmpty()) {
            bits |= BIT_COMPLEX | BIT_FLUID;
            if (fs.is(FluidTags.LAVA)) {
                bits |= (HAZARD_LAVA << 4);
            } else if (fs.is(FluidTags.WATER)) {
                bits |= (HAZARD_WATER << 4);
            }
            meta |= FLAG_HAS_FALLBACK;
            return bits | (meta << LUT_META_SHIFT);
        }
        if (state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) {
            bits |= BIT_SOLID;
            return bits | (meta << LUT_META_SHIFT);
        }
        bits |= BIT_COMPLEX;
        meta |= FLAG_HAS_FALLBACK;
        return bits | (meta << LUT_META_SHIFT);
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
        slot.javaBitSections.clear();
        slot.byChunkSection.clear();
        slot.asyncInvalidations.clear();
    }

    private static final class WorldGridSlot {
        long handle;
        long worldMutationEpoch = 1L;
        final LongOpenHashSet residentSections = new LongOpenHashSet(256);
        final Long2IntOpenHashMap sectionFlags = new Long2IntOpenHashMap(256);
        final Long2ObjectLinkedOpenHashMap<JavaBitSection> javaBitSections = new Long2ObjectLinkedOpenHashMap<>(256);
        final IdentityHashMap<LevelChunkSection, JavaBitSection> byChunkSection = new IdentityHashMap<>(256);
        final Set<Long> asyncInvalidations = ConcurrentHashMap.newKeySet();

        final byte[] hazardScratch = new byte[2048];
        final int[] dirtyX = new int[MAX_DIRTY_BATCH];
        final int[] dirtyY = new int[MAX_DIRTY_BATCH];
        final int[] dirtyZ = new int[MAX_DIRTY_BATCH];
        final int[] dirtyBits = new int[MAX_DIRTY_BATCH];
        int dirtyCount = 0;

        final PinnedDirectBuffer uploadBuf = new PinnedDirectBuffer(4096);
        final PinnedDirectBuffer patchBuf = new PinnedDirectBuffer(MAX_DIRTY_BATCH * 16);

        WorldGridSlot() {
            sectionFlags.defaultReturnValue(-1);
        }

        void enqueuePatch(int bx, int by, int bz, int bits) {
            if (dirtyCount >= MAX_DIRTY_BATCH) {
                flushDirtyPatches(this);
            }
            int i = dirtyCount++;
            dirtyX[i] = bx;
            dirtyY[i] = by;
            dirtyZ[i] = bz;
            dirtyBits[i] = bits;
        }
    }
}
