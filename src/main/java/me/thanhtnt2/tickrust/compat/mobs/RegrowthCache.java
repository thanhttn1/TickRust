package me.thanhtnt2.tickrust.compat.mobs;

import com.mactso.regrowth.managers.RegrowthEntitiesManager;
import com.mactso.regrowth.modloader.config.MyConfig;
import com.mactso.regrowth.utilities.MyUtilities;
import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

public final class RegrowthCache {
    private static final int MAX_TYPES = 4096;
    private static final ConcurrentHashMap<EntityType<?>, Boolean> HAS_ACTION = new ConcurrentHashMap<>(128);
    private static volatile String lastConfigStr;

    static {
        TickRust.registerTagsUpdatedHook(RegrowthCache::clearAll);
        TickRust.registerUnloadHook(RegrowthCache::clearAll);
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_REGROWTH, RegrowthCache::clearAll);
    }

    private RegrowthCache() {
    }

    public static void clearAll() {
        HAS_ACTION.clear();
        lastConfigStr = null;
    }

    public static boolean hasRegrowthAction(LivingEntity entity) {
        if (entity == null) {
            return false;
        }
        String cfg = MyConfig.getRegrowthMobsAndActions();
        String prev = lastConfigStr;
        if (cfg != prev && !Objects.equals(cfg, prev)) {
            HAS_ACTION.clear();
            lastConfigStr = cfg;
        }
        EntityType<?> type = entity.getType();
        Boolean cached = HAS_ACTION.get(type);
        if (cached != null) {
            return cached.booleanValue();
        }
        String key = MyUtilities.getResourceLocationString(entity);
        boolean has = key != null && RegrowthEntitiesManager.getRegrowthMobInfo(key) != null;
        if (HAS_ACTION.size() < MAX_TYPES) {
            HAS_ACTION.putIfAbsent(type, has);
        }
        return has;
    }
}
