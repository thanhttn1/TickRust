package me.thanhtnt2.tickrust.compat.create;

import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

import java.util.concurrent.ConcurrentHashMap;

public final class CreateOxidizedCache {
    private static final int MAX_CACHE_ENTRIES = 16384;
    private static final ConcurrentHashMap<Block, Boolean> HAS_PROPS_CACHE = new ConcurrentHashMap<>(256);

    private static volatile boolean propsResolved;
    private static volatile Property<?> stageProp;
    private static volatile Property<?> waxedProp;

    static {
        TickRust.registerUnloadHook(CreateOxidizedCache::clearAll);
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_CREATE, CreateOxidizedCache::clearAll);
    }

    private CreateOxidizedCache() {
    }

    public static void clearAll() {
        HAS_PROPS_CACHE.clear();
    }

    public static Boolean tryHasProperties(BlockState state) {
        if (state == null) {
            return null;
        }
        Block block = state.getBlock();
        Boolean cached = HAS_PROPS_CACHE.get(block);
        if (cached != null) {
            return cached;
        }
        if (!propsResolved) {
            resolveProps();
        }
        Property<?> stage = stageProp;
        Property<?> waxed = waxedProp;
        if (stage == null || waxed == null) {
            return null;
        }
        boolean has = state.hasProperty(stage) && state.hasProperty(waxed);
        if (HAS_PROPS_CACHE.size() < MAX_CACHE_ENTRIES) {
            HAS_PROPS_CACHE.putIfAbsent(block, has);
        }
        return has;
    }

    private static synchronized void resolveProps() {
        if (propsResolved) {
            return;
        }
        try {
            Class<?> cls = Class.forName("dev.mrmulle.createoxidized.OxidationProperties");
            Object s = cls.getField("STAGE").get(null);
            Object w = cls.getField("WAXED").get(null);
            if (s instanceof Property<?> sp && w instanceof Property<?> wp) {
                stageProp = sp;
                waxedProp = wp;
            }
        } catch (Throwable ignored) {
        } finally {
            propsResolved = true;
        }
    }
}
