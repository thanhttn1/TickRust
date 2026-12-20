package me.thanhtnt2.tickrust.compat.hbm;

import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;

import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

public final class HbmMixinCaches {
    private static final WeakHashMap<LivingEntity, long[]> BIOME_STATE = new WeakHashMap<>();
    private static final Set<Item> CLEAN_ITEMS = ConcurrentHashMap.newKeySet(512);

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.HBM_ENTITY_AND_HAZARD, HbmMixinCaches::clearAll);
        TickRust.registerTagsUpdatedHook(HbmMixinCaches::clearCleanItems);
        TickRust.registerUnloadHook(HbmMixinCaches::clearAll);
    }

    private HbmMixinCaches() {
    }

    public static void clearAll() {
        synchronized (BIOME_STATE) {
            BIOME_STATE.clear();
        }
        CLEAN_ITEMS.clear();
    }

    public static long[] getBiomeState(LivingEntity entity) {
        synchronized (BIOME_STATE) {
            return BIOME_STATE.get(entity);
        }
    }

    public static void putBiomeState(LivingEntity entity, long[] state, long blockKey, int dimIdentity, long now, boolean isClean) {
        synchronized (BIOME_STATE) {
            if (state == null || state.length < 4) {
                state = new long[4];
                BIOME_STATE.put(entity, state);
            }
            state[0] = blockKey;
            state[1] = now;
            state[2] = isClean ? 1L : 0L;
            state[3] = dimIdentity;
        }
    }

    public static void clearCleanItems() {
        CLEAN_ITEMS.clear();
    }

    public static boolean isKnownCleanItem(Item item) {
        return item != null && CLEAN_ITEMS.contains(item);
    }

    public static void markCleanItem(Item item) {
        if (item != null && CLEAN_ITEMS.size() < 4096) {
            CLEAN_ITEMS.add(item);
        }
    }
}
