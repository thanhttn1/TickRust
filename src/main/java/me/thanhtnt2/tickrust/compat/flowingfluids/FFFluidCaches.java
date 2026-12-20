package me.thanhtnt2.tickrust.compat.flowingfluids;

import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BucketPickup;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.LiquidBlockContainer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import traben.flowing_fluids.FFFluidUtils;
import traben.flowing_fluids.FFWaterlogging;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;

public final class FFFluidCaches {
    private static final int MAX_LUT_FLUIDS = 64;

    private static final Object BIOME_LOCK = new Object();
    private static volatile IdentityHashMap<Holder<Biome>, Boolean> infiniteBiomeMap = new IdentityHashMap<>(64);

    private static final Object NON_DISPLACER_LOCK = new Object();
    private static final AtomicReferenceArray<byte[]> NON_DISPLACER_LUTS = new AtomicReferenceArray<>(MAX_LUT_FLUIDS);
    private static final Map<Fluid, Map<BlockState, Boolean>> NON_DISPLACER_FALLBACK = new ConcurrentHashMap<>(8);

    private static final Object VOXEL_LUT_LOCK = new Object();
    private static final AtomicReferenceArray<byte[]> FLUID_VOXEL_LUTS = new AtomicReferenceArray<>(MAX_LUT_FLUIDS);

    private static final Object LUT_LOCK = new Object();
    private static volatile IdentityHashMap<Fluid, FluidState[]> fluidStateLut = new IdentityHashMap<>(16);
    private static volatile IdentityHashMap<Fluid, BlockState[]> blockStateLut = new IdentityHashMap<>(16);

    private static final Object ALLOWED_LOCK = new Object();
    private static volatile Object allowedConfig;
    private static volatile IdentityHashMap<Fluid, Boolean> fluidAllowedMap;

    private static final Object WATERLOG_LOCK = new Object();
    private static volatile IdentityHashMap<Block, Boolean> waterlogLeveledMap = new IdentityHashMap<>(64);

    private static final Object VOXEL_LOCK = new Object();
    private static volatile IdentityHashMap<BlockState, Byte> solidVoxelClassMap = new IdentityHashMap<>(256);

    private static final Object FLUID_ID_LOCK = new Object();
    private static volatile IdentityHashMap<Fluid, Integer> fluidToIdMap = new IdentityHashMap<>(16);
    private static volatile Fluid[] idToFluid = new Fluid[32];
    private static int nextFluidId = 1;

    private static final Object STD_FLUID_LOCK = new Object();
    private static volatile IdentityHashMap<Class<?>, Boolean> standardFluidClassMap = new IdentityHashMap<>(16);

    static {
        TickRust.registerTagsUpdatedHook(FFFluidCaches::invalidateTagCaches);
        TickRust.registerUnloadHook(FFFluidCaches::clearAll);
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_FLOWING_FLUIDS, FFFluidCaches::clearAll);
    }

    private FFFluidCaches() {
    }

    public static void clearAll() {
        synchronized (BIOME_LOCK) {
            infiniteBiomeMap = new IdentityHashMap<>(64);
        }
        synchronized (NON_DISPLACER_LOCK) {
            for (int i = 0; i < MAX_LUT_FLUIDS; i++) {
                NON_DISPLACER_LUTS.set(i, null);
            }
            NON_DISPLACER_FALLBACK.clear();
        }
        synchronized (VOXEL_LUT_LOCK) {
            for (int i = 0; i < MAX_LUT_FLUIDS; i++) {
                FLUID_VOXEL_LUTS.set(i, null);
            }
        }
        synchronized (LUT_LOCK) {
            fluidStateLut = new IdentityHashMap<>(16);
            blockStateLut = new IdentityHashMap<>(16);
        }
        invalidateFluidAllowed();
        synchronized (WATERLOG_LOCK) {
            waterlogLeveledMap = new IdentityHashMap<>(64);
        }
        synchronized (VOXEL_LOCK) {
            solidVoxelClassMap = new IdentityHashMap<>(256);
        }
        synchronized (FLUID_ID_LOCK) {
            fluidToIdMap = new IdentityHashMap<>(16);
            idToFluid = new Fluid[32];
            nextFluidId = 1;
        }
        synchronized (STD_FLUID_LOCK) {
            standardFluidClassMap = new IdentityHashMap<>(16);
        }
    }

    public static void invalidateTagCaches() {
        invalidateFluidAllowed();
        synchronized (BIOME_LOCK) {
            infiniteBiomeMap = new IdentityHashMap<>(64);
        }
        synchronized (NON_DISPLACER_LOCK) {
            for (int i = 0; i < MAX_LUT_FLUIDS; i++) {
                NON_DISPLACER_LUTS.set(i, null);
            }
            NON_DISPLACER_FALLBACK.clear();
        }
        synchronized (VOXEL_LUT_LOCK) {
            for (int i = 0; i < MAX_LUT_FLUIDS; i++) {
                FLUID_VOXEL_LUTS.set(i, null);
            }
        }
    }

    public static void invalidateFluidAllowed() {
        synchronized (ALLOWED_LOCK) {
            allowedConfig = null;
            fluidAllowedMap = null;
        }
    }

    public static Boolean getInfiniteBiome(Holder<Biome> biome) {
        return infiniteBiomeMap.get(biome);
    }

    public static void putInfiniteBiome(Holder<Biome> biome, boolean value) {
        Boolean cur = infiniteBiomeMap.get(biome);
        if (cur != null && cur.booleanValue() == value) {
            return;
        }
        synchronized (BIOME_LOCK) {
            IdentityHashMap<Holder<Biome>, Boolean> base = infiniteBiomeMap;
            Boolean existing = base.get(biome);
            if ((existing != null && existing.booleanValue() == value) || base.size() >= 2048) {
                return;
            }
            IdentityHashMap<Holder<Biome>, Boolean> next = new IdentityHashMap<>(base.size() + 8);
            next.putAll(base);
            next.put(biome, value);
            infiniteBiomeMap = next;
        }
    }

    public static Boolean getNonDisplacer(Fluid fluid, BlockState state) {
        Fluid canonical = canonicalFluid(fluid);
        int fluidId = getExistingFluidId(canonical);
        int stateId = Block.BLOCK_STATE_REGISTRY.getId(state);
        if (fluidId > 0 && fluidId < MAX_LUT_FLUIDS && stateId >= 0) {
            byte[] lut = NON_DISPLACER_LUTS.get(fluidId);
            if (lut != null && stateId < lut.length) {
                byte v = lut[stateId];
                if (v != 0) {
                    return v == 2 ? Boolean.TRUE : Boolean.FALSE;
                }
            }
            return null;
        }
        Map<BlockState, Boolean> inner = NON_DISPLACER_FALLBACK.get(canonical);
        return inner == null ? null : inner.get(state);
    }

    public static void putNonDisplacer(Fluid fluid, BlockState state, boolean value) {
        Fluid canonical = canonicalFluid(fluid);
        int fluidId = getOrAssignFluidId(canonical);
        int stateId = Block.BLOCK_STATE_REGISTRY.getId(state);
        byte encoded = value ? (byte) 2 : (byte) 1;
        if (fluidId > 0 && fluidId < MAX_LUT_FLUIDS && stateId >= 0) {
            byte[] lut = NON_DISPLACER_LUTS.get(fluidId);
            if (lut != null && stateId < lut.length) {
                if (lut[stateId] == encoded) {
                    return;
                }
                lut[stateId] = encoded;
                return;
            }
            synchronized (NON_DISPLACER_LOCK) {
                byte[] grown = ensureNonDisplacerLutLocked(fluidId, stateId);
                grown[stateId] = encoded;
            }
            return;
        }
        Map<BlockState, Boolean> inner = NON_DISPLACER_FALLBACK.get(canonical);
        if (inner != null) {
            Boolean existing = inner.get(state);
            if (existing != null && existing.booleanValue() == value) {
                return;
            }
        }
        synchronized (NON_DISPLACER_LOCK) {
            Map<BlockState, Boolean> map = NON_DISPLACER_FALLBACK.computeIfAbsent(canonical, f -> new ConcurrentHashMap<>(128));
            if (map.size() < 8192) {
                map.put(state, value);
            }
        }
    }

    private static byte[] ensureNonDisplacerLutLocked(int fluidId, int stateId) {
        byte[] cur = NON_DISPLACER_LUTS.get(fluidId);
        if (cur != null && stateId < cur.length) {
            return cur;
        }
        int minSize = Math.max(stateId + 1, Math.max(1024, Block.BLOCK_STATE_REGISTRY.size()));
        int newCap = cur == null ? minSize : Math.max(minSize, cur.length << 1);
        byte[] next = cur == null ? new byte[newCap] : Arrays.copyOf(cur, newCap);
        NON_DISPLACER_LUTS.set(fluidId, next);
        return next;
    }

    public static byte[] getVoxelLut(int fluidId) {
        if (fluidId <= 0 || fluidId >= MAX_LUT_FLUIDS) {
            return null;
        }
        byte[] lut = FLUID_VOXEL_LUTS.get(fluidId);
        if (lut != null) {
            return lut;
        }
        synchronized (VOXEL_LUT_LOCK) {
            return ensureVoxelLutLocked(fluidId, Math.max(1024, Block.BLOCK_STATE_REGISTRY.size()) - 1);
        }
    }

    public static byte encodeVoxelCached(BlockState bs, Fluid canonicalFluid, int fluidId, byte[] lut) {
        int stateId = Block.BLOCK_STATE_REGISTRY.getId(bs);
        if (stateId < 0 || fluidId <= 0 || fluidId >= MAX_LUT_FLUIDS) {
            return encodeVoxelSlow(bs, canonicalFluid);
        }
        if (lut != null && stateId < lut.length) {
            byte v = lut[stateId];
            if (v != 0) {
                return v;
            }
            byte computed = encodeVoxelSlow(bs, canonicalFluid);
            lut[stateId] = computed;
            return computed;
        }
        byte computed = encodeVoxelSlow(bs, canonicalFluid);
        synchronized (VOXEL_LUT_LOCK) {
            byte[] grown = ensureVoxelLutLocked(fluidId, stateId);
            byte existing = grown[stateId];
            if (existing != 0) {
                return existing;
            }
            grown[stateId] = computed;
            return computed;
        }
    }

    private static byte[] ensureVoxelLutLocked(int fluidId, int minIndex) {
        byte[] cur = FLUID_VOXEL_LUTS.get(fluidId);
        if (cur != null && minIndex < cur.length) {
            return cur;
        }
        int minSize = Math.max(minIndex + 1, Math.max(1024, Block.BLOCK_STATE_REGISTRY.size()));
        int newCap = cur == null ? minSize : Math.max(minSize, cur.length << 1);
        byte[] next = cur == null ? new byte[newCap] : Arrays.copyOf(cur, newCap);
        FLUID_VOXEL_LUTS.set(fluidId, next);
        return next;
    }

    public static byte encodeVoxelSlow(BlockState bs, Fluid canonicalFluid) {
        if (bs.isAir()) {
            return bs.is(Blocks.VOID_AIR) ? (byte) FFRustWorldBridge.VOXEL_FALLBACK : (byte) FFRustWorldBridge.VOXEL_AIR;
        }
        if (bs.getBlock() instanceof LiquidBlock) {
            if (bs.hasBlockEntity()) {
                return (byte) FFRustWorldBridge.VOXEL_FALLBACK;
            }
            FluidState fs = bs.getFluidState();
            if (fs.isEmpty()) {
                return (byte) FFRustWorldBridge.VOXEL_FALLBACK;
            }
            if (FFFluidUtils.isSame(fs.getType(), canonicalFluid)) {
                int amt = fs.getAmount();
                return (amt >= 1 && amt <= 8)
                        ? (byte) (FFRustWorldBridge.VOXEL_SIMPLE_LIQUID | amt)
                        : (byte) FFRustWorldBridge.VOXEL_FALLBACK;
            }
            return (byte) FFRustWorldBridge.VOXEL_FOREIGN_FLUID;
        }
        return getStaticSolidVoxelClass(bs);
    }

    public static FluidState getFluidStateByAmount(Fluid fluid, int amount) {
        if (amount < 1) {
            return Fluids.EMPTY.defaultFluidState();
        }
        if (!(fluid instanceof FlowingFluid ff)) {
            return null;
        }
        FluidState[] lut = fluidStateLut.get(ff);
        if (lut == null) {
            lut = getOrBuildFluidStateLut(ff);
        }
        return lut[amount >= 8 ? 8 : amount];
    }

    public static BlockState getBlockStateByAmount(Fluid fluid, int amount) {
        if (amount < 1) {
            return Fluids.EMPTY.defaultFluidState().createLegacyBlock();
        }
        if (!(fluid instanceof FlowingFluid ff)) {
            return null;
        }
        BlockState[] lut = blockStateLut.get(ff);
        if (lut == null) {
            lut = getOrBuildBlockStateLut(ff);
        }
        return lut[amount >= 8 ? 8 : amount];
    }

    private static FluidState[] getOrBuildFluidStateLut(FlowingFluid ff) {
        synchronized (LUT_LOCK) {
            FluidState[] existing = fluidStateLut.get(ff);
            if (existing != null) {
                return existing;
            }
            FluidState[] lut = new FluidState[9];
            lut[0] = Fluids.EMPTY.defaultFluidState();
            for (int i = 1; i <= 7; i++) {
                lut[i] = ff.getFlowing(i, false);
            }
            lut[8] = ff.getSource(false);
            if (fluidStateLut.size() < 512) {
                IdentityHashMap<Fluid, FluidState[]> next = new IdentityHashMap<>(fluidStateLut.size() + 8);
                next.putAll(fluidStateLut);
                next.put(ff, lut);
                fluidStateLut = next;
            }
            return lut;
        }
    }

    private static BlockState[] getOrBuildBlockStateLut(FlowingFluid ff) {
        FluidState[] fsLut = getOrBuildFluidStateLut(ff);
        synchronized (LUT_LOCK) {
            BlockState[] existing = blockStateLut.get(ff);
            if (existing != null) {
                return existing;
            }
            BlockState[] lut = new BlockState[9];
            for (int i = 0; i <= 8; i++) {
                lut[i] = fsLut[i].createLegacyBlock();
            }
            if (blockStateLut.size() < 512) {
                IdentityHashMap<Fluid, BlockState[]> next = new IdentityHashMap<>(blockStateLut.size() + 8);
                next.putAll(blockStateLut);
                next.put(ff, lut);
                blockStateLut = next;
            }
            return lut;
        }
    }

    public static Boolean getFluidAllowed(Object config, Fluid fluid) {
        Object cur = allowedConfig;
        IdentityHashMap<Fluid, Boolean> map = fluidAllowedMap;
        if (cur == config && map != null) {
            return map.get(fluid);
        }
        return null;
    }

    public static void putFluidAllowed(Object config, Fluid fluid, boolean allowed) {
        synchronized (ALLOWED_LOCK) {
            IdentityHashMap<Fluid, Boolean> base = (allowedConfig == config && fluidAllowedMap != null)
                    ? fluidAllowedMap
                    : null;
            if (base != null && base.size() >= 1024) {
                return;
            }
            IdentityHashMap<Fluid, Boolean> next = new IdentityHashMap<>(base == null ? 16 : base.size() + 8);
            if (base != null) {
                next.putAll(base);
            }
            next.put(fluid, allowed);
            allowedConfig = config;
            fluidAllowedMap = next;
        }
    }

    public static boolean isLeveledFast(BlockState state) {
        Block block = state.getBlock();
        if (!(block instanceof LiquidBlockContainer) || !(block instanceof BucketPickup)) {
            return false;
        }
        return lookupBlockLeveled(block, state);
    }

    public static boolean isLegacyWaterloggableFast(BlockState state) {
        Block block = state.getBlock();
        if (!(block instanceof LiquidBlockContainer) || !(block instanceof BucketPickup)) {
            return false;
        }
        return !lookupBlockLeveled(block, state);
    }

    private static boolean lookupBlockLeveled(Block block, BlockState state) {
        Boolean cached = waterlogLeveledMap.get(block);
        if (cached != null) {
            return cached.booleanValue();
        }
        boolean leveled = state.hasProperty(FFWaterlogging.WATERLOG_LEVEL);
        synchronized (WATERLOG_LOCK) {
            Boolean existing = waterlogLeveledMap.get(block);
            if (existing != null) {
                return existing.booleanValue();
            }
            if (waterlogLeveledMap.size() < 4096) {
                IdentityHashMap<Block, Boolean> next = new IdentityHashMap<>(waterlogLeveledMap.size() + 16);
                next.putAll(waterlogLeveledMap);
                next.put(block, leveled);
                waterlogLeveledMap = next;
            }
        }
        return leveled;
    }

    public static byte getStaticSolidVoxelClass(BlockState state) {
        Byte cached = solidVoxelClassMap.get(state);
        if (cached != null) {
            return cached.byteValue();
        }
        byte cls = classifyNonAirNonLiquid(state);
        synchronized (VOXEL_LOCK) {
            Byte existing = solidVoxelClassMap.get(state);
            if (existing != null) {
                return existing.byteValue();
            }
            if (solidVoxelClassMap.size() < 8192) {
                IdentityHashMap<BlockState, Byte> next = new IdentityHashMap<>(solidVoxelClassMap.size() + 32);
                next.putAll(solidVoxelClassMap);
                next.put(state, cls);
                solidVoxelClassMap = next;
            }
        }
        return cls;
    }

    private static byte classifyNonAirNonLiquid(BlockState bs) {
        Block block = bs.getBlock();
        if (bs.hasBlockEntity()
                || !bs.getFluidState().isEmpty()
                || block instanceof LiquidBlockContainer
                || block instanceof BucketPickup
                || !bs.canOcclude()
                || !bs.blocksMotion()) {
            return (byte) FFRustWorldBridge.VOXEL_FALLBACK;
        }
        try {
            if (bs.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)
                    && bs.isSolidRender(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) {
                return (byte) FFRustWorldBridge.VOXEL_FULL_SOLID;
            }
        } catch (Throwable ignored) {
            return (byte) FFRustWorldBridge.VOXEL_FALLBACK;
        }
        return (byte) FFRustWorldBridge.VOXEL_FALLBACK;
    }

    private static Fluid canonicalFluid(Fluid fluid) {
        Fluid src = FFFluidUtils.sourceOf(fluid);
        return src != null ? src : fluid;
    }

    public static int getExistingFluidId(Fluid canonicalFluid) {
        Integer existing = fluidToIdMap.get(canonicalFluid);
        return existing == null ? 0 : existing.intValue();
    }

    public static int getOrAssignFluidId(Fluid canonicalFluid) {
        Integer existing = fluidToIdMap.get(canonicalFluid);
        if (existing != null) {
            return existing.intValue();
        }
        synchronized (FLUID_ID_LOCK) {
            Integer again = fluidToIdMap.get(canonicalFluid);
            if (again != null) {
                return again.intValue();
            }
            if (nextFluidId >= 4095) {
                return 0;
            }
            int id = nextFluidId++;
            if (id >= idToFluid.length) {
                Fluid[] grown = new Fluid[idToFluid.length << 1];
                System.arraycopy(idToFluid, 0, grown, 0, idToFluid.length);
                idToFluid = grown;
            }
            idToFluid[id] = canonicalFluid;
            IdentityHashMap<Fluid, Integer> next = new IdentityHashMap<>(fluidToIdMap.size() + 8);
            next.putAll(fluidToIdMap);
            next.put(canonicalFluid, id);
            fluidToIdMap = next;
            return id;
        }
    }

    public static Fluid getCanonicalFluidById(int fluidId) {
        Fluid[] arr = idToFluid;
        return (fluidId > 0 && fluidId < arr.length) ? arr[fluidId] : null;
    }

    public static boolean isStandardFlowingFluid(FlowingFluid fluid) {
        Class<?> cls = fluid.getClass();
        Boolean cached = standardFluidClassMap.get(cls);
        if (cached != null) {
            return cached.booleanValue();
        }
        boolean standard = !overridesFluidFlowRules(cls);
        synchronized (STD_FLUID_LOCK) {
            Boolean existing = standardFluidClassMap.get(cls);
            if (existing != null) {
                return existing.booleanValue();
            }
            if (standardFluidClassMap.size() < 256) {
                IdentityHashMap<Class<?>, Boolean> next = new IdentityHashMap<>(standardFluidClassMap.size() + 8);
                next.putAll(standardFluidClassMap);
                next.put(cls, standard);
                standardFluidClassMap = next;
            }
        }
        return standard;
    }

    private static boolean overridesFluidFlowRules(Class<?> cls) {
        Class<?> cur = cls;
        while (cur != null && cur != FlowingFluid.class && cur != Object.class) {
            for (Method m : cur.getDeclaredMethods()) {
                String name = m.getName();
                if ("canPassThroughWall".equals(name) || "canHoldFluid".equals(name)) {
                    return true;
                }
            }
            cur = cur.getSuperclass();
        }
        return false;
    }
}
