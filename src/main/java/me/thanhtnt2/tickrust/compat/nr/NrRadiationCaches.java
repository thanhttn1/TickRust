package me.thanhtnt2.tickrust.compat.nr;

import igentuman.nr.api.binding.RadiationBindings;
import igentuman.nr.api.shielding.ArmorProtectionRegistry;
import igentuman.nr.config.RadiationConfig;
import igentuman.nr.radiation.source.WorldSourceRegistry;
import igentuman.nr.util.PerlinNoise;
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

public final class NrRadiationCaches {
    private static final long BG_TTL_TICKS = 1200L;

    private static final MethodHandle BY_BLOCK_GETTER = resolveFieldGetter(WorldSourceRegistry.class, "byBlock", Map.class);
    private static final MethodHandle CONTAMINATED_GETTER = resolveFieldGetter(WorldSourceRegistry.class, "contaminatedChunks", Set.class);
    private static final MethodHandle DOSE_CTOR = resolveDoseCtor();
    private static final Object ZERO_DOSE = createZeroDose();

    private static final Object LUT_LOCK = new Object();
    private static volatile int cachedConfigMask = -1;
    private static volatile byte[] radioactiveStateLut = new byte[4096];

    private static final Map<ServerLevel, LevelBgCache> BG_CACHES = new WeakHashMap<>();
    private static WeakReference<ServerLevel> lastBgLevelRef;
    private static LevelBgCache lastBgCache;

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_NUCLEAR_RADIATION_RUST, NrRadiationCaches::clearAll);
        TickRust.registerLevelUnloadHook(NrRadiationCaches::onLevelUnload);
        TickRust.registerTagsUpdatedHook(NrRadiationCaches::invalidateTagCaches);
        TickRust.registerUnloadHook(NrRadiationCaches::clearAll);
    }

    private NrRadiationCaches() {
    }

    private static MethodHandle resolveFieldGetter(Class<?> owner, String fieldName, Class<?> returnType) {
        try {
            Field f = owner.getDeclaredField(fieldName);
            f.setAccessible(true);
            return MethodHandles.lookup()
                    .unreflectGetter(f)
                    .asType(MethodType.methodType(returnType, Object.class));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static MethodHandle resolveDoseCtor() {
        try {
            Class<?> doseCls = Class.forName("igentuman.nr.radiation.simulation.entity.EntityDoseProcessor$Dose");
            Constructor<?> c = doseCls.getDeclaredConstructor(double.class, double.class);
            c.setAccessible(true);
            return MethodHandles.lookup()
                    .unreflectConstructor(c)
                    .asType(MethodType.methodType(Object.class, double.class, double.class));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object createZeroDose() {
        if (DOSE_CTOR == null) {
            return null;
        }
        try {
            return DOSE_CTOR.invokeExact(0.0, 0.0);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static void clearAll() {
        synchronized (LUT_LOCK) {
            cachedConfigMask = -1;
            radioactiveStateLut = new byte[4096];
        }
        synchronized (BG_CACHES) {
            BG_CACHES.clear();
            lastBgLevelRef = null;
            lastBgCache = null;
        }
    }

    public static void invalidateTagCaches() {
        synchronized (LUT_LOCK) {
            cachedConfigMask = -1;
            radioactiveStateLut = new byte[4096];
        }
    }

    public static void onLevelUnload(ServerLevel level) {
        if (level == null) {
            return;
        }
        synchronized (BG_CACHES) {
            BG_CACHES.remove(level);
            WeakReference<ServerLevel> ref = lastBgLevelRef;
            if (ref != null && ref.get() == level) {
                lastBgLevelRef = null;
                lastBgCache = null;
            }
        }
    }

    public static boolean shouldSkipMarkChanged(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null || BY_BLOCK_GETTER == null) {
            return false;
        }
        MinecraftServer server = level.getServer();
        if (server == null || !server.isSameThread()) {
            return false;
        }
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) {
            return false;
        }
        BlockState state = chunk.getBlockState(pos);
        if (state.hasBlockEntity() || isRadioactiveState(state)) {
            return false;
        }
        WorldSourceRegistry reg = WorldSourceRegistry.get(level);
        if (reg == null) {
            return false;
        }
        Map<?, ?> byBlock;
        try {
            byBlock = (Map<?, ?>) BY_BLOCK_GETTER.invokeExact((Object) reg);
        } catch (Throwable ignored) {
            return false;
        }
        if (byBlock == null) {
            return false;
        }
        if (byBlock.isEmpty()) {
            return true;
        }
        return reg.atBlock(pos) == null;
    }

    private static boolean isRadioactiveState(BlockState state) {
        boolean blockOn = RadiationConfig.blockRadiationEnabled();
        boolean fluidOn = RadiationConfig.fluidRadiationEnabled();
        int mask = (blockOn ? 1 : 0) | (fluidOn ? 2 : 0);
        if (mask == 0) {
            return false;
        }
        if (cachedConfigMask != mask) {
            synchronized (LUT_LOCK) {
                if (cachedConfigMask != mask) {
                    radioactiveStateLut = new byte[Math.max(4096, Block.BLOCK_STATE_REGISTRY.size())];
                    cachedConfigMask = mask;
                }
            }
        }
        int id = Block.BLOCK_STATE_REGISTRY.getId(state);
        if (id < 0) {
            return evalRadioactive(state, blockOn, fluidOn);
        }
        byte[] lut = radioactiveStateLut;
        if (id < lut.length) {
            byte v = lut[id];
            if (v != 0) {
                return v == 2;
            }
            boolean res = evalRadioactive(state, blockOn, fluidOn);
            lut[id] = res ? (byte) 2 : (byte) 1;
            return res;
        }
        byte[] grown = growStateLut(id);
        byte v = grown[id];
        if (v != 0) {
            return v == 2;
        }
        boolean res = evalRadioactive(state, blockOn, fluidOn);
        grown[id] = res ? (byte) 2 : (byte) 1;
        return res;
    }

    private static boolean evalRadioactive(BlockState state, boolean blockOn, boolean fluidOn) {
        if (blockOn && !RadiationBindings.of(state).isEmpty()) {
            return true;
        }
        return fluidOn
                && !state.getFluidState().isEmpty()
                && !RadiationBindings.of(state.getFluidState()).isEmpty();
    }

    private static byte[] growStateLut(int minId) {
        synchronized (LUT_LOCK) {
            byte[] cur = radioactiveStateLut;
            if (minId < cur.length) {
                return cur;
            }
            int size = Math.max(minId + 1, Math.max(cur.length << 1, Block.BLOCK_STATE_REGISTRY.size()));
            byte[] next = Arrays.copyOf(cur, size);
            radioactiveStateLut = next;
            return next;
        }
    }

    public static Object tryFastZeroContamination(ServerLevel level) {
        if (level == null || ZERO_DOSE == null || CONTAMINATED_GETTER == null) {
            return null;
        }
        if (!RadiationConfig.chunkContaminationEnabled()) {
            return ZERO_DOSE;
        }
        WorldSourceRegistry reg = WorldSourceRegistry.get(level);
        if (reg == null) {
            return null;
        }
        try {
            Set<?> contaminated = (Set<?>) CONTAMINATED_GETTER.invokeExact((Object) reg);
            if (contaminated != null && contaminated.isEmpty()) {
                return ZERO_DOSE;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public static Object tryFastBackgroundRadiation(
            ServerLevel level,
            LivingEntity entity,
            double dtSeconds,
            ArmorProtectionRegistry.Protection protection
    ) {
        if (level == null || entity == null || protection == null || DOSE_CTOR == null || ZERO_DOSE == null) {
            return null;
        }
        BlockPos pos = entity.blockPosition();
        long gt = level.getGameTime();
        LevelBgCache bg = getOrCreateBgCache(level);
        if (gt - bg.epochStartTick >= BG_TTL_TICKS || bg.quartRate.size() > 4096) {
            bg.quartRate.clear();
            bg.epochStartTick = gt;
        }
        long qk = quartKey(pos);
        double baseUSv = bg.quartRate.get(qk);
        if (Double.isNaN(baseUSv)) {
            baseUSv = resolveBaseBackgroundUSv(level, pos);
            bg.quartRate.put(qk, baseUSv);
        }
        if (baseUSv <= 0.0) {
            return ZERO_DOSE;
        }
        double timeNoise;
        if (bg.lastTimeTick == gt) {
            timeNoise = bg.lastTimeNoise;
        } else {
            timeNoise = PerlinNoise.noise((gt * 0.05) * 0.3, 0.0, 0.0);
            bg.lastTimeTick = gt;
            bg.lastTimeNoise = timeNoise;
        }
        double spatialNoise = PerlinNoise.noise(pos.getX() * 0.015625, pos.getY() * 0.015625, pos.getZ() * 0.015625);
        double factor = 1.0 + spatialNoise * 0.1 + timeNoise * 0.05;
        double svAmbient = (baseUSv * 1.0E-6 * factor) * (dtSeconds / 3600.0);
        double sv = svAmbient * (1.0 - protection.xray());
        try {
            return DOSE_CTOR.invokeExact(sv, svAmbient);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static double resolveBaseBackgroundUSv(ServerLevel level, BlockPos pos) {
        ResourceLocation biomeId = level.getBiome(pos).unwrapKey().map(ResourceKey::location).orElse(null);
        Double rate = RadiationConfig.biomeBackgroundUSvPerHour(biomeId);
        if (rate == null) {
            rate = RadiationConfig.levelBackgroundUSvPerHour(level.dimension().location());
        }
        if (rate == null) {
            rate = RadiationConfig.DEFAULT_BACKGROUND_USV_PER_HOUR.get();
        }
        return rate == null ? 0.0 : rate.doubleValue();
    }

    private static long quartKey(BlockPos pos) {
        long qx = pos.getX() >> 2;
        long qy = pos.getY() >> 2;
        long qz = pos.getZ() >> 2;
        return ((qx & 0x3F_FFFFL) << 42) | ((qz & 0x3F_FFFFL) << 20) | (qy & 0xF_FFFFL);
    }

    private static LevelBgCache getOrCreateBgCache(ServerLevel level) {
        WeakReference<ServerLevel> ref = lastBgLevelRef;
        if (ref != null && ref.get() == level) {
            LevelBgCache c = lastBgCache;
            if (c != null) {
                return c;
            }
        }
        synchronized (BG_CACHES) {
            LevelBgCache c = BG_CACHES.get(level);
            if (c == null) {
                c = new LevelBgCache(level.getGameTime());
                BG_CACHES.put(level, c);
            }
            lastBgLevelRef = new WeakReference<>(level);
            lastBgCache = c;
            return c;
        }
    }

    private static final class LevelBgCache {
        final Long2DoubleOpenHashMap quartRate = new Long2DoubleOpenHashMap(256);
        long epochStartTick;
        long lastTimeTick = Long.MIN_VALUE;
        double lastTimeNoise;

        LevelBgCache(long now) {
            this.epochStartTick = now;
            this.quartRate.defaultReturnValue(Double.NaN);
        }
    }
}
