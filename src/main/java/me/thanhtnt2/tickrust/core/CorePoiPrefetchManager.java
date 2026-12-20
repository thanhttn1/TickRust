package me.thanhtnt2.tickrust.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.nbt.CompoundTag;

import java.lang.ref.WeakReference;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

public final class CorePoiPrefetchManager {
    public static final int MAX_PREFETCH_INFLIGHT = 512;
    public static final long PREFETCH_TTL_MS = 10_000L;
    private static final int SWEEP_INTERVAL_TICKS = 200;
    private static final ThreadLocal<Boolean> IN_PREFETCH = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static final CopyOnWriteArrayList<WeakReference<TickRustPoiPrefetchAccess>> INSTANCES =
            new CopyOnWriteArrayList<>();
    private static int tickCounter = 0;

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_ASYNC_POI_PREFETCH, CorePoiPrefetchManager::clearAll);
    }

    public record PrefetchEntry(CompletableFuture<Optional<CompoundTag>> future, long createdMs) {
    }

    private CorePoiPrefetchManager() {
    }

    public static boolean isInPrefetch() {
        return Boolean.TRUE.equals(IN_PREFETCH.get());
    }

    public static void setInPrefetch(boolean inPrefetch) {
        IN_PREFETCH.set(inPrefetch ? Boolean.TRUE : Boolean.FALSE);
    }

    public static void sweepExpired(ConcurrentHashMap<Long, PrefetchEntry> map, long nowMs) {
        if (map == null || map.isEmpty()) {
            return;
        }
        map.entrySet().removeIf(e -> nowMs - e.getValue().createdMs() > PREFETCH_TTL_MS);
    }

    public static void register(TickRustPoiPrefetchAccess access) {
        if (access == null) {
            return;
        }
        for (WeakReference<TickRustPoiPrefetchAccess> ref : INSTANCES) {
            if (ref.get() == access) {
                return;
            }
        }
        INSTANCES.add(new WeakReference<>(access));
    }

    public static void onServerTickPost() {
        if (INSTANCES.isEmpty()) {
            return;
        }
        if (++tickCounter < SWEEP_INTERVAL_TICKS) {
            return;
        }
        tickCounter = 0;
        long nowMs = System.currentTimeMillis();
        for (WeakReference<TickRustPoiPrefetchAccess> ref : INSTANCES) {
            TickRustPoiPrefetchAccess access = ref.get();
            if (access == null) {
                INSTANCES.remove(ref);
            } else {
                access.tickrust$sweepExpiredPrefetches(nowMs);
            }
        }
    }

    public static void clearAll() {
        tickCounter = 0;
        for (WeakReference<TickRustPoiPrefetchAccess> ref : INSTANCES) {
            TickRustPoiPrefetchAccess access = ref.get();
            if (access != null) {
                access.tickrust$clearPrefetches();
            }
        }
        INSTANCES.removeIf(ref -> ref.get() == null);
    }
}
