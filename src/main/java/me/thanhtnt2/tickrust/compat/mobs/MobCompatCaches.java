package me.thanhtnt2.tickrust.compat.mobs;

import it.unimi.dsi.fastutil.objects.Reference2BooleanOpenHashMap;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Predicate;

public final class MobCompatCaches {
    public static final Predicate<BlockState> SNOW_OR_ICE =
            bs -> bs.is(Blocks.SNOW) || bs.is(Blocks.ICE) || bs.is(Blocks.SNOW_BLOCK);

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
}
