package me.thanhtnt2.tickrust.compat.adpother;

import com.endertech.minecraft.mods.adchimneys.AdChimneys;
import com.endertech.minecraft.mods.adchimneys.smoke.ISmokeEmitter;
import com.endertech.minecraft.mods.adchimneys.world.SmokeLocations;
import com.endertech.minecraft.mods.adchimneys.world.WorldData;
import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.event.level.BlockEvent;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Map;
import java.util.WeakHashMap;

public final class AdChimneysCache {
    private static final MethodHandle SMOKE_SOURCES_GETTER = resolveSmokeSourcesGetter();

    private static final Object LUT_LOCK = new Object();
    private static volatile byte[] emitterCandidateLut = new byte[4096];

    private static final Map<ServerLevel, Map<?, ?>> LEVEL_SMOKE_MAPS = new WeakHashMap<>();
    private static WeakReference<ServerLevel> lastLevelRef;
    private static Map<?, ?> lastSmokeMap;

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_ADPOTHER_AND_SMOG, AdChimneysCache::clearAll);
        TickRust.registerLevelUnloadHook(AdChimneysCache::onLevelUnload);
        TickRust.registerTagsUpdatedHook(AdChimneysCache::invalidateTagCaches);
        TickRust.registerUnloadHook(AdChimneysCache::clearAll);
    }

    private AdChimneysCache() {
    }

    private static MethodHandle resolveSmokeSourcesGetter() {
        try {
            Field f = SmokeLocations.class.getDeclaredField("smokeSources");
            f.setAccessible(true);
            return MethodHandles.lookup()
                    .unreflectGetter(f)
                    .asType(MethodType.methodType(Map.class, Object.class));
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static void clearAll() {
        synchronized (LUT_LOCK) {
            emitterCandidateLut = new byte[4096];
        }
        synchronized (LEVEL_SMOKE_MAPS) {
            LEVEL_SMOKE_MAPS.clear();
            lastLevelRef = null;
            lastSmokeMap = null;
        }
    }

    public static void invalidateTagCaches() {
        synchronized (LUT_LOCK) {
            emitterCandidateLut = new byte[4096];
        }
    }

    public static void onLevelUnload(ServerLevel level) {
        if (level == null) {
            return;
        }
        synchronized (LEVEL_SMOKE_MAPS) {
            LEVEL_SMOKE_MAPS.remove(level);
            WeakReference<ServerLevel> ref = lastLevelRef;
            if (ref != null && ref.get() == level) {
                lastLevelRef = null;
                lastSmokeMap = null;
            }
        }
    }

    public static boolean shouldSkipBlockChanged(BlockEvent.NeighborNotifyEvent event) {
        if (event == null || SMOKE_SOURCES_GETTER == null) {
            return false;
        }
        LevelAccessor accessor = event.getLevel();
        if (!(accessor instanceof ServerLevel level)) {
            return accessor != null && accessor.isClientSide();
        }
        BlockPos pos = event.getPos();
        BlockState state = event.getState();
        if (pos == null || state == null) {
            return false;
        }
        if (pos instanceof BlockPos.MutableBlockPos) {
            return true;
        }
        if (isEmitterCandidate(state)) {
            return false;
        }
        Map<?, ?> smokeSources = getSmokeSourcesMap(level);
        if (smokeSources == null) {
            return false;
        }
        return smokeSources.isEmpty() || !smokeSources.containsKey(pos);
    }

    private static boolean isEmitterCandidate(BlockState state) {
        int id = Block.BLOCK_STATE_REGISTRY.getId(state);
        if (id < 0) {
            return evalEmitterCandidate(state);
        }
        byte[] lut = emitterCandidateLut;
        if (id < lut.length) {
            byte v = lut[id];
            if (v != 0) {
                return v == 2;
            }
            boolean res = evalEmitterCandidate(state);
            lut[id] = res ? (byte) 2 : (byte) 1;
            return res;
        }
        byte[] grown = growLut(id);
        byte v = grown[id];
        if (v != 0) {
            return v == 2;
        }
        boolean res = evalEmitterCandidate(state);
        grown[id] = res ? (byte) 2 : (byte) 1;
        return res;
    }

    private static boolean evalEmitterCandidate(BlockState state) {
        if (state.getBlock() instanceof ISmokeEmitter) {
            return true;
        }
        AdChimneys inst = AdChimneys.getInstance();
        return inst != null && inst.emitters != null && inst.emitters.get(state).isPresent();
    }

    private static byte[] growLut(int minId) {
        synchronized (LUT_LOCK) {
            byte[] cur = emitterCandidateLut;
            if (minId < cur.length) {
                return cur;
            }
            int size = Math.max(minId + 1, Math.max(cur.length << 1, Block.BLOCK_STATE_REGISTRY.size()));
            byte[] next = Arrays.copyOf(cur, size);
            emitterCandidateLut = next;
            return next;
        }
    }

    private static Map<?, ?> getSmokeSourcesMap(ServerLevel level) {
        WeakReference<ServerLevel> ref = lastLevelRef;
        if (ref != null && ref.get() == level) {
            Map<?, ?> cached = lastSmokeMap;
            if (cached != null) {
                return cached;
            }
        }
        synchronized (LEVEL_SMOKE_MAPS) {
            Map<?, ?> existing = LEVEL_SMOKE_MAPS.get(level);
            if (existing != null) {
                lastLevelRef = new WeakReference<>(level);
                lastSmokeMap = existing;
                return existing;
            }
            try {
                WorldData wd = WorldData.getData(level);
                if (wd == null) {
                    return null;
                }
                SmokeLocations loc = wd.getSmokeLocations();
                if (loc == null) {
                    return null;
                }
                Map<?, ?> sources = (Map<?, ?>) SMOKE_SOURCES_GETTER.invokeExact((Object) loc);
                if (sources != null) {
                    LEVEL_SMOKE_MAPS.put(level, sources);
                    lastLevelRef = new WeakReference<>(level);
                    lastSmokeMap = sources;
                }
                return sources;
            } catch (Throwable ignored) {
                return null;
            }
        }
    }
}
