package me.thanhtnt2.tickrust.compat.ecosystem;

import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.GovernorSafetyAllowlist;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Iterator;
import java.util.Locale;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public final class DoesPotatoTickBridge {
    private static final int MAX_TRACKED_ENTITIES = 1024;
    private static final int MAX_TYPE_CACHE = 4096;

    private static final String[] HBM_SAFETY_KEYWORDS = new String[]{
            "nuke", "missile", "bomb", "fallout", "cloud", "black_hole", "blackhole",
            "explosion", "torex", "balefire", "solinium", "tsar", "meteor",
            "artillery", "shell", "rocket", "emp", "grenade", "mine", "c4", "dynamite"
    };
    private static final String[] NTMSPACE_SAFETY_KEYWORDS = new String[]{
            "rocket", "lander", "satellite", "orbit", "pod", "capsule", "beam", "meteor", "asteroid"
    };
    private static final String[] ALEXSCAVES_SAFETY_KEYWORDS = new String[]{
            "nuclear_bomb", "nuclear_explosion", "luxtructosaurus", "tremorzilla", "hullbreaker", "forsaken", "magnetron"
    };

    private static final AtomicBoolean INSTALLED = new AtomicBoolean(false);
    private static volatile Class<?> tickableClass;
    private static volatile MethodHandle mhIsTickable;
    private static volatile MethodHandle mhAlwaysTick;
    private static volatile MethodHandle mhSetAlwaysTick;
    private static volatile MethodHandle mhCheckAlwaysTick;

    private static final ConcurrentHashMap<EntityType<?>, Boolean> SAFETY_TYPE_CACHE = new ConcurrentHashMap<>(64);
    private static final Object TRACKED_LOCK = new Object();
    private static final WeakHashMap<Entity, Boolean> TRACKED_SAFETY_ENTITIES = new WeakHashMap<>(16);
    private static volatile boolean hasTrackedEntities;
    private static volatile int cachedAllowlistVersion = -1;

    private DoesPotatoTickBridge() {
    }

    public static void tryInstall() {
        if (!ModList.get().isLoaded("doespotatotick")) {
            return;
        }
        if (!INSTALLED.compareAndSet(false, true)) {
            return;
        }
        if (!resolveHandles()) {
            TickRust.LOGGER.warn("[TickRust] DoesPotatoTick detected but Tickable interface could not be bound.");
            return;
        }
        TickRust.registerExternalEntityFreezePredicate(DoesPotatoTickBridge::isEntityFrozenByDpt);
        TickRust.registerServerTickPostHook(DoesPotatoTickBridge::onServerTickPost);
        TickRust.registerTagsUpdatedHook(DoesPotatoTickBridge::clearTypeCache);
        TickRust.registerUnloadHook(DoesPotatoTickBridge::clearAll);
        RuntimeFlags.registerDisableCallback(
                TickRustModuleId.COMPAT_DOESPOTATOTICK,
                () -> RuntimeFlags.enqueueServerCleanup(DoesPotatoTickBridge::onDisableOnServerThread)
        );
        NeoForge.EVENT_BUS.addListener(DoesPotatoTickBridge::onEntityJoinLevel);
        TickRust.LOGGER.info("[TickRust] DoesPotatoTick synergy bridge installed (governor cooperation + safety-entity guard).");
    }

    private static boolean resolveHandles() {
        try {
            Class<?> cls = Class.forName("me.kall.doespotatotick.ext.Tickable");
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            MethodHandle tickable = lookup.findVirtual(cls, "dpt$tickable", MethodType.methodType(boolean.class))
                    .asType(MethodType.methodType(boolean.class, Object.class));
            MethodHandle alwaysTick = lookup.findVirtual(cls, "dpt$alwaysTick", MethodType.methodType(boolean.class))
                    .asType(MethodType.methodType(boolean.class, Object.class));
            MethodHandle setAlwaysTick = lookup.findVirtual(cls, "dpt$setAlwaysTick", MethodType.methodType(void.class, boolean.class))
                    .asType(MethodType.methodType(void.class, Object.class, boolean.class));
            MethodHandle checkAlwaysTick = lookup.findVirtual(cls, "dpt$checkAlwaysTick", MethodType.methodType(boolean.class))
                    .asType(MethodType.methodType(boolean.class, Object.class));
            tickableClass = cls;
            mhIsTickable = tickable;
            mhAlwaysTick = alwaysTick;
            mhSetAlwaysTick = setAlwaysTick;
            mhCheckAlwaysTick = checkAlwaysTick;
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isEntityFrozenByDpt(Entity entity) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_DOESPOTATOTICK) || entity == null) {
            return false;
        }
        Class<?> cls = tickableClass;
        MethodHandle mh = mhIsTickable;
        if (cls == null || mh == null || !cls.isInstance(entity)) {
            return false;
        }
        try {
            return !((boolean) mh.invokeExact((Object) entity));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_DOESPOTATOTICK) || event == null) {
            return;
        }
        if (event.getLevel().isClientSide()) {
            return;
        }
        Entity entity = event.getEntity();
        if (entity == null || !isSafetyCriticalEntity(entity)) {
            return;
        }
        Class<?> cls = tickableClass;
        if (cls == null || !cls.isInstance(entity)) {
            return;
        }
        if (ensureAlwaysTick(entity)) {
            synchronized (TRACKED_LOCK) {
                if (TRACKED_SAFETY_ENTITIES.size() < MAX_TRACKED_ENTITIES) {
                    TRACKED_SAFETY_ENTITIES.put(entity, Boolean.TRUE);
                    hasTrackedEntities = true;
                }
            }
        }
    }

    private static void onServerTickPost() {
        if (!hasTrackedEntities || !RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_DOESPOTATOTICK)) {
            return;
        }
        synchronized (TRACKED_LOCK) {
            if (TRACKED_SAFETY_ENTITIES.isEmpty()) {
                hasTrackedEntities = false;
                return;
            }
            Iterator<Entity> it = TRACKED_SAFETY_ENTITIES.keySet().iterator();
            while (it.hasNext()) {
                Entity entity = it.next();
                if (entity == null || entity.isRemoved()) {
                    it.remove();
                    continue;
                }
                ensureAlwaysTick(entity);
            }
            hasTrackedEntities = !TRACKED_SAFETY_ENTITIES.isEmpty();
        }
    }

    private static boolean ensureAlwaysTick(Entity entity) {
        MethodHandle getMh = mhAlwaysTick;
        MethodHandle setMh = mhSetAlwaysTick;
        if (getMh == null || setMh == null) {
            return false;
        }
        try {
            if (!((boolean) getMh.invokeExact((Object) entity))) {
                setMh.invokeExact((Object) entity, true);
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void onDisableOnServerThread() {
        SAFETY_TYPE_CACHE.clear();
        cachedAllowlistVersion = -1;
        MethodHandle checkMh = mhCheckAlwaysTick;
        MethodHandle setMh = mhSetAlwaysTick;
        synchronized (TRACKED_LOCK) {
            if (checkMh != null && setMh != null) {
                for (Entity entity : TRACKED_SAFETY_ENTITIES.keySet()) {
                    if (entity != null && !entity.isRemoved()) {
                        try {
                            boolean vanillaAlways = (boolean) checkMh.invokeExact((Object) entity);
                            setMh.invokeExact((Object) entity, vanillaAlways);
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
            TRACKED_SAFETY_ENTITIES.clear();
            hasTrackedEntities = false;
        }
    }

    public static void clearTypeCache() {
        SAFETY_TYPE_CACHE.clear();
        cachedAllowlistVersion = -1;
    }

    public static void clearAll() {
        clearTypeCache();
        synchronized (TRACKED_LOCK) {
            TRACKED_SAFETY_ENTITIES.clear();
            hasTrackedEntities = false;
        }
    }

    private static boolean isSafetyCriticalEntity(Entity entity) {
        int ver = RuntimeFlags.getGovernorAllowlistVersion();
        if (cachedAllowlistVersion != ver) {
            cachedAllowlistVersion = ver;
            SAFETY_TYPE_CACHE.clear();
        }
        EntityType<?> type = entity.getType();
        Boolean cached = SAFETY_TYPE_CACHE.get(type);
        if (cached != null) {
            return cached.booleanValue();
        }
        boolean protect = computeSafetyCritical(entity, type);
        if (SAFETY_TYPE_CACHE.size() < MAX_TYPE_CACHE) {
            SAFETY_TYPE_CACHE.putIfAbsent(type, protect);
        }
        return protect;
    }

    private static boolean computeSafetyCritical(Entity entity, EntityType<?> type) {
        ResourceLocation key = BuiltInRegistries.ENTITY_TYPE.getKey(type);
        String regId = key != null ? key.toString() : "";
        String clsName = entity.getClass().getName();
        if (GovernorSafetyAllowlist.isProtectedEntityClassOrId(clsName, regId)) {
            return true;
        }
        if (key == null) {
            return false;
        }
        String ns = key.getNamespace();
        String path = key.getPath().toLowerCase(Locale.ROOT);
        if ("projectexplosive".equals(ns) || "mcheli".equals(ns)) {
            return true;
        }
        if ("hbm".equals(ns)) {
            return containsAny(path, HBM_SAFETY_KEYWORDS);
        }
        if ("ntmspace".equals(ns)) {
            return containsAny(path, NTMSPACE_SAFETY_KEYWORDS);
        }
        if ("alexscaves".equals(ns)) {
            return containsAny(path, ALEXSCAVES_SAFETY_KEYWORDS);
        }
        return false;
    }

    private static boolean containsAny(String value, String[] keywords) {
        for (int i = 0; i < keywords.length; i++) {
            if (value.contains(keywords[i])) {
                return true;
            }
        }
        return false;
    }
}
