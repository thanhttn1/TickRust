package me.thanhtnt2.tickrust.compat.hbm;

import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;

import java.util.WeakHashMap;

public final class HbmMixinCaches {
    private static final WeakHashMap<LivingEntity, long[]> BIOME_STATE = new WeakHashMap<>();
    private static final ReferenceOpenHashSet<Item> CLEAN_ITEMS = new ReferenceOpenHashSet<>(512);

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.HBM_ENTITY_AND_HAZARD, () -> {
            synchronized (BIOME_STATE) {
                BIOME_STATE.clear();
            }
            synchronized (CLEAN_ITEMS) {
                CLEAN_ITEMS.clear();
            }
        });
    }

    private HbmMixinCaches() {
    }

    public static long[] getBiomeState(LivingEntity entity) {
        synchronized (BIOME_STATE) {
            return BIOME_STATE.get(entity);
        }
    }

    public static void putBiomeState(LivingEntity entity, long[] state, long quartKey, long now, boolean isClean) {
        synchronized (BIOME_STATE) {
            if (state == null) {
                state = new long[3];
                BIOME_STATE.put(entity, state);
            }
            state[0] = quartKey;
            state[1] = now;
            state[2] = isClean ? 1L : 0L;
        }
    }

    public static void clearCleanItems() {
        synchronized (CLEAN_ITEMS) {
            CLEAN_ITEMS.clear();
        }
    }

    public static boolean isKnownCleanItem(Item item) {
        synchronized (CLEAN_ITEMS) {
            return CLEAN_ITEMS.contains(item);
        }
    }

    public static void markCleanItem(Item item) {
        synchronized (CLEAN_ITEMS) {
            if (CLEAN_ITEMS.size() < 4096) {
                CLEAN_ITEMS.add(item);
            }
        }
    }
}
