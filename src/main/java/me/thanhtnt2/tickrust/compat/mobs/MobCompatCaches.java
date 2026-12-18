package me.thanhtnt2.tickrust.compat.mobs;

import it.unimi.dsi.fastutil.objects.Reference2BooleanOpenHashMap;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.IceBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import sereneseasons.init.ModTags;
import sereneseasons.season.SeasonHooks;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.WeakHashMap;

public final class MobCompatCaches {
    private static final Reference2BooleanOpenHashMap<EntityType<?>> IS_BIC_ENTITY = new Reference2BooleanOpenHashMap<>(128);
    private static final Map<Level, long[]> BURNT_RAIN_CACHE = new WeakHashMap<>();

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_BORN_IN_CHAOS, () -> {
            synchronized (IS_BIC_ENTITY) {
                IS_BIC_ENTITY.clear();
            }
        });
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_BURNT, () -> {
            synchronized (BURNT_RAIN_CACHE) {
                BURNT_RAIN_CACHE.clear();
            }
        });
    }

    private MobCompatCaches() {
    }

    public static boolean isBornInChaosEntity(Entity entity) {
        EntityType<?> type = entity.getType();
        synchronized (IS_BIC_ENTITY) {
            if (IS_BIC_ENTITY.containsKey(type)) {
                return IS_BIC_ENTITY.getBoolean(type);
            }
            boolean isBic = entity.getClass().getName().startsWith("net.mcreator.borninchaosv.");
            if (IS_BIC_ENTITY.size() < 4096) {
                IS_BIC_ENTITY.put(type, isBic);
            }
            return isBic;
        }
    }

    public static boolean isGloballyRainingCached(Level level) {
        long now = level.getGameTime();
        synchronized (BURNT_RAIN_CACHE) {
            long[] entry = BURNT_RAIN_CACHE.get(level);
            if (entry != null && entry[0] == now) {
                return entry[1] != 0L;
            }
            boolean raining = level.isRaining();
            if (entry == null) {
                entry = new long[2];
                BURNT_RAIN_CACHE.put(level, entry);
            }
            entry[0] = now;
            entry[1] = raining ? 1L : 0L;
            return raining;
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
            if (meltChance <= 0.0f || level.random.nextFloat() >= meltChance) {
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
