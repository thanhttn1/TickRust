package me.thanhtnt2.tickrust.compat.flowingfluids;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;

import java.util.IdentityHashMap;
import java.util.Map;

public final class FFFluidCaches {
    private static final Map<Holder<Biome>, Boolean> INFINITE_BIOME_CACHE = new IdentityHashMap<>(64);
    private static final Map<Fluid, Map<BlockState, Boolean>> NON_DISPLACER_CACHE = new IdentityHashMap<>(16);

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_FLOWING_FLUIDS, () -> {
            synchronized (INFINITE_BIOME_CACHE) {
                INFINITE_BIOME_CACHE.clear();
            }
            synchronized (NON_DISPLACER_CACHE) {
                NON_DISPLACER_CACHE.clear();
            }
        });
    }

    private FFFluidCaches() {
    }

    public static Boolean getInfiniteBiome(Holder<Biome> biome) {
        synchronized (INFINITE_BIOME_CACHE) {
            return INFINITE_BIOME_CACHE.get(biome);
        }
    }

    public static void putInfiniteBiome(Holder<Biome> biome, boolean value) {
        synchronized (INFINITE_BIOME_CACHE) {
            if (INFINITE_BIOME_CACHE.size() < 2048) {
                INFINITE_BIOME_CACHE.put(biome, value);
            }
        }
    }

    public static Boolean getNonDisplacer(Fluid fluid, BlockState state) {
        synchronized (NON_DISPLACER_CACHE) {
            Map<BlockState, Boolean> inner = NON_DISPLACER_CACHE.get(fluid);
            return inner == null ? null : inner.get(state);
        }
    }

    public static void putNonDisplacer(Fluid fluid, BlockState state, boolean value) {
        synchronized (NON_DISPLACER_CACHE) {
            Map<BlockState, Boolean> inner = NON_DISPLACER_CACHE.computeIfAbsent(fluid, f -> new IdentityHashMap<>(256));
            if (inner.size() < 8192) {
                inner.put(state, value);
            }
        }
    }
}
