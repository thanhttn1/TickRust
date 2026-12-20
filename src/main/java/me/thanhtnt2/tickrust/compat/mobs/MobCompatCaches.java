package me.thanhtnt2.tickrust.compat.mobs;

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.CoreVoxelGridBridge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.IceBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import sereneseasons.init.ModTags;
import sereneseasons.season.SeasonHooks;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Predicate;

public final class MobCompatCaches {
    private static final ClassValue<Boolean> IS_BIC_CLASS = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            return type.getName().startsWith("net.mcreator.borninchaosv.");
        }
    };

    private static final Map<Level, long[]> BURNT_RAIN_CACHE = new WeakHashMap<>();

    private static final byte STATE_UNKNOWN = 0;
    private static final byte STATE_NO_SNOW_ICE = 1;
    private static final byte STATE_HAS_SNOW_ICE = 2;
    private static final Predicate<BlockState> SNOW_OR_ICE = bs -> {
        Block b = bs.getBlock();
        return b == Blocks.SNOW || b == Blocks.ICE;
    };

    private record LastSnowSlot(WeakReference<ServerLevel> levelRef, Long2ByteOpenHashMap map) {
    }

    private static final Map<ServerLevel, Long2ByteOpenHashMap> SNOW_ICE_CHUNKS = new WeakHashMap<>();
    private static volatile LastSnowSlot lastSnowSlot;

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_BURNT, MobCompatCaches::clearBurntRainCache);
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_SERENE_SEASONS, MobCompatCaches::clearSnowIceCache);
        TickRust.registerLevelUnloadHook(MobCompatCaches::onLevelUnload);
        TickRust.registerUnloadHook(MobCompatCaches::clearAll);
    }

    private MobCompatCaches() {
    }

    public static void clearAll() {
        clearSnowIceCache();
        clearBurntRainCache();
    }

    public static void clearBurntRainCache() {
        synchronized (BURNT_RAIN_CACHE) {
            BURNT_RAIN_CACHE.clear();
        }
    }

    public static void clearSnowIceCache() {
        synchronized (SNOW_ICE_CHUNKS) {
            SNOW_ICE_CHUNKS.clear();
            lastSnowSlot = null;
        }
    }

    public static void onLevelUnload(ServerLevel level) {
        if (level == null) {
            return;
        }
        synchronized (SNOW_ICE_CHUNKS) {
            SNOW_ICE_CHUNKS.remove(level);
            LastSnowSlot slot = lastSnowSlot;
            if (slot != null && slot.levelRef().get() == level) {
                lastSnowSlot = null;
            }
        }
        synchronized (BURNT_RAIN_CACHE) {
            BURNT_RAIN_CACHE.remove(level);
        }
    }

    public static void onChunkUnload(ServerLevel level, ChunkPos pos) {
        if (level == null || pos == null) {
            return;
        }
        Long2ByteOpenHashMap map = getSnowMapIfPresent(level);
        if (map != null) {
            synchronized (map) {
                map.remove(pos.toLong());
            }
        }
    }

    public static void onBlockStateChanged(ServerLevel level, BlockPos pos, BlockState oldState, BlockState newState) {
        if (level == null || pos == null || newState == null) {
            return;
        }
        Block newBlock = newState.getBlock();
        boolean newIsSnowIce = newBlock == Blocks.SNOW || newBlock == Blocks.ICE;
        boolean oldIsSnowIce = oldState != null && (oldState.getBlock() == Blocks.SNOW || oldState.getBlock() == Blocks.ICE);
        if (!newIsSnowIce && !oldIsSnowIce) {
            return;
        }
        Long2ByteOpenHashMap map = getSnowMapIfPresent(level);
        if (map == null) {
            return;
        }
        long ck = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
        synchronized (map) {
            if (newIsSnowIce) {
                map.put(ck, STATE_HAS_SNOW_ICE);
            } else {
                map.remove(ck);
            }
        }
    }

    private static Long2ByteOpenHashMap getSnowMapIfPresent(ServerLevel level) {
        LastSnowSlot slot = lastSnowSlot;
        if (slot != null && slot.levelRef().get() == level) {
            return slot.map();
        }
        synchronized (SNOW_ICE_CHUNKS) {
            Long2ByteOpenHashMap map = SNOW_ICE_CHUNKS.get(level);
            if (map != null) {
                lastSnowSlot = new LastSnowSlot(new WeakReference<>(level), map);
            }
            return map;
        }
    }

    private static Long2ByteOpenHashMap getOrCreateSnowMap(ServerLevel level) {
        LastSnowSlot slot = lastSnowSlot;
        if (slot != null && slot.levelRef().get() == level) {
            return slot.map();
        }
        synchronized (SNOW_ICE_CHUNKS) {
            Long2ByteOpenHashMap map = SNOW_ICE_CHUNKS.get(level);
            if (map == null) {
                map = new Long2ByteOpenHashMap(512);
                map.defaultReturnValue(STATE_UNKNOWN);
                SNOW_ICE_CHUNKS.put(level, map);
            }
            lastSnowSlot = new LastSnowSlot(new WeakReference<>(level), map);
            return map;
        }
    }

    private static boolean chunkHasSnowOrIce(ServerLevel level, LevelChunk chunk) {
        Long2ByteOpenHashMap map = getOrCreateSnowMap(level);
        long ck = chunk.getPos().toLong();
        synchronized (map) {
            byte cached = map.get(ck);
            if (cached != STATE_UNKNOWN) {
                return cached == STATE_HAS_SNOW_ICE;
            }
        }
        boolean found = false;
        LevelChunkSection[] sections = chunk.getSections();
        for (int i = 0; i < sections.length; i++) {
            LevelChunkSection sec = sections[i];
            if (sec != null && !sec.hasOnlyAir() && sec.maybeHas(SNOW_OR_ICE)) {
                found = true;
                break;
            }
        }
        synchronized (map) {
            if (map.size() < 16384) {
                map.put(ck, found ? STATE_HAS_SNOW_ICE : STATE_NO_SNOW_ICE);
            }
        }
        return found;
    }

    public static boolean isBornInChaosEntity(Entity entity) {
        return entity != null && IS_BIC_CLASS.get(entity.getClass());
    }

    public static Boolean getGloballyRainingCached(Level level) {
        long now = level.getGameTime();
        synchronized (BURNT_RAIN_CACHE) {
            long[] entry = BURNT_RAIN_CACHE.get(level);
            if (entry != null && entry[0] == now) {
                return entry[1] != 0L ? Boolean.TRUE : Boolean.FALSE;
            }
            return null;
        }
    }

    public static void putGloballyRainingCached(Level level, boolean raining) {
        long now = level.getGameTime();
        synchronized (BURNT_RAIN_CACHE) {
            long[] entry = BURNT_RAIN_CACHE.get(level);
            if (entry == null) {
                entry = new long[2];
                BURNT_RAIN_CACHE.put(level, entry);
            }
            entry[0] = now;
            entry[1] = raining ? 1L : 0L;
        }
    }

    public static boolean tryFastMeltInChunk(LevelChunk chunk, float meltChance) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_SERENE_SEASONS) || chunk == null) {
            return false;
        }
        return SereneMeltFastPath.tryMelt(chunk, meltChance);
    }

    private static final class SereneMeltFastPath {
        private static final MethodHandle ICE_MELT = resolveIceMelt();

        static {
            CoreVoxelGridBridge.registerBlockChangeListener(MobCompatCaches::onBlockStateChanged);
            TickRust.registerChunkUnloadHook(MobCompatCaches::onChunkUnload);
        }

        private static MethodHandle resolveIceMelt() {
            try {
                Method m = IceBlock.class.getDeclaredMethod("melt", BlockState.class, Level.class, BlockPos.class);
                m.setAccessible(true);
                return MethodHandles.lookup().unreflect(m);
            } catch (Throwable ignored) {
                return null;
            }
        }

        private static boolean tryMelt(LevelChunk chunk, float meltChance) {
            if (ICE_MELT == null || !(chunk.getLevel() instanceof ServerLevel level)) {
                return false;
            }
            if (meltChance <= 0.0f || !chunkHasSnowOrIce(level, chunk)) {
                return true;
            }
            if (level.random.nextFloat() >= meltChance) {
                return true;
            }
            ChunkPos cp = chunk.getPos();
            BlockPos pos = level.getHeightmapPos(
                    Heightmap.Types.MOTION_BLOCKING,
                    level.getBlockRandomPos(cp.getMinBlockX(), 0, cp.getMinBlockZ(), 15)
            );
            BlockPos below = pos.below();
            BlockState state = chunk.getBlockState(pos);
            BlockState belowState = chunk.getBlockState(below);
            boolean isSnow = state.getBlock() == Blocks.SNOW;
            boolean isIce = belowState.getBlock() == Blocks.ICE;
            if (!isSnow && !isIce) {
                return true;
            }
            if (isSnow) {
                Holder<Biome> biome = level.getBiome(pos);
                if (!biome.is(ModTags.Biomes.BLACKLISTED_BIOMES)
                        && SeasonHooks.getBiomeTemperature(level, biome, below) >= 0.15f) {
                    level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
                }
            }
            if (isIce) {
                Holder<Biome> belowBiome = level.getBiome(below);
                if (!belowBiome.is(ModTags.Biomes.BLACKLISTED_BIOMES)
                        && SeasonHooks.getBiomeTemperature(level, belowBiome, below) >= 0.15f) {
                    try {
                        ICE_MELT.invokeExact((IceBlock) Blocks.ICE, belowState, (Level) level, below);
                    } catch (Throwable ignored) {
                    }
                }
            }
            return true;
        }
    }
}
