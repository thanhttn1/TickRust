package me.thanhtnt2.tickrust;

import me.thanhtnt2.tickrust.command.TickRustCommand;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustCommonConfig;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.config.TickRustStartupConfig;
import me.thanhtnt2.tickrust.core.CoreAStarEngine;
import me.thanhtnt2.tickrust.core.CoreBlockEntityClusterEngine;
import me.thanhtnt2.tickrust.core.CoreEntitySpatialEngine;
import me.thanhtnt2.tickrust.core.CoreExplosionDdaEngine;
import me.thanhtnt2.tickrust.core.CoreMsptGovernor;
import me.thanhtnt2.tickrust.core.CoreNaturalSpawnEngine;
import me.thanhtnt2.tickrust.core.CorePoiPrefetchManager;
import me.thanhtnt2.tickrust.core.CorePotentialEngine;
import me.thanhtnt2.tickrust.core.CoreProfilerFastPath;
import me.thanhtnt2.tickrust.core.CoreSymmetricLosCache;
import me.thanhtnt2.tickrust.core.CoreVoxelGridBridge;
import me.thanhtnt2.tickrust.mixinplugin.LithiumCompatProbe;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;

@Mod(TickRust.MOD_ID)
public final class TickRust {
    public static final String MOD_ID = "tickrust";
    public static final String VERSION = "2.1.0";
    public static final Logger LOGGER = LoggerFactory.getLogger("TickRust");

    private static final List<Runnable> UNLOAD_HOOKS = new CopyOnWriteArrayList<>();
    private static final List<Runnable> SERVER_TICK_PRE_HOOKS = new CopyOnWriteArrayList<>();
    private static final List<Runnable> SERVER_TICK_POST_HOOKS = new CopyOnWriteArrayList<>();
    private static final List<Runnable> SERVER_STOPPING_HOOKS = new CopyOnWriteArrayList<>();
    private static final List<Runnable> COMMON_SETUP_HOOKS = new CopyOnWriteArrayList<>();
    private static final List<Consumer<ServerLevel>> LEVEL_PRE_TICK_HOOKS = new CopyOnWriteArrayList<>();
    private static final List<Consumer<ServerLevel>> LEVEL_UNLOAD_HOOKS = new CopyOnWriteArrayList<>();
    private static final List<BiConsumer<ServerLevel, ChunkPos>> CHUNK_UNLOAD_HOOKS = new CopyOnWriteArrayList<>();
    private static final List<Runnable> TAGS_UPDATED_HOOKS = new CopyOnWriteArrayList<>();
    private static final List<Predicate<Entity>> EXTERNAL_ENTITY_FREEZE_PREDICATES = new CopyOnWriteArrayList<>();
    private static volatile boolean hasExternalFreezePredicates = false;

    public TickRust(IEventBus modEventBus, ModContainer container) {
        RuntimeFlags.setLogLevel(TickRustStartupConfig.get().getLogLevel());
        container.registerConfig(ModConfig.Type.COMMON, TickRustCommonConfig.SPEC, "tickrust-common.toml");
        modEventBus.addListener(this::onConfigLoading);
        modEventBus.addListener(this::onConfigReloading);
        modEventBus.addListener(this::onCommonSetup);

        NeoForge.EVENT_BUS.addListener(this::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(this::onServerAboutToStart);
        NeoForge.EVENT_BUS.addListener(this::onServerTickPre);
        NeoForge.EVENT_BUS.addListener(this::onServerTickPost);
        NeoForge.EVENT_BUS.addListener(this::onLevelPreTick);
        NeoForge.EVENT_BUS.addListener(this::onLevelUnload);
        NeoForge.EVENT_BUS.addListener(this::onChunkUnload);
        NeoForge.EVENT_BUS.addListener(this::onTagsUpdated);
        NeoForge.EVENT_BUS.addListener(this::onServerStopping);

        int loadedCompat = 0;
        for (TickRustModuleId id : TickRustModuleId.ALL) {
            if (!id.isCore() && id.isAnyRequiredModLoaded()) {
                loadedCompat++;
            }
        }
        LOGGER.info("[TickRust] {} initialized (loadedCompatModules={}, logLevel={}).",
                VERSION, loadedCompat, RuntimeFlags.getLogLevel());
    }

    public static void registerUnloadHook(Runnable hook) {
        if (hook != null && !UNLOAD_HOOKS.contains(hook)) {
            UNLOAD_HOOKS.add(hook);
        }
    }

    public static void registerServerTickPreHook(Runnable hook) {
        if (hook != null && !SERVER_TICK_PRE_HOOKS.contains(hook)) {
            SERVER_TICK_PRE_HOOKS.add(hook);
        }
    }

    public static void registerServerTickPostHook(Runnable hook) {
        if (hook != null && !SERVER_TICK_POST_HOOKS.contains(hook)) {
            SERVER_TICK_POST_HOOKS.add(hook);
        }
    }

    public static void registerServerStoppingHook(Runnable hook) {
        if (hook != null && !SERVER_STOPPING_HOOKS.contains(hook)) {
            SERVER_STOPPING_HOOKS.add(hook);
        }
    }

    public static void registerCommonSetupHook(Runnable hook) {
        if (hook != null && !COMMON_SETUP_HOOKS.contains(hook)) {
            COMMON_SETUP_HOOKS.add(hook);
        }
    }

    public static void registerLevelPreTickHook(Consumer<ServerLevel> hook) {
        if (hook != null && !LEVEL_PRE_TICK_HOOKS.contains(hook)) {
            LEVEL_PRE_TICK_HOOKS.add(hook);
        }
    }

    public static void registerLevelUnloadHook(Consumer<ServerLevel> hook) {
        if (hook != null && !LEVEL_UNLOAD_HOOKS.contains(hook)) {
            LEVEL_UNLOAD_HOOKS.add(hook);
        }
    }

    public static void registerChunkUnloadHook(BiConsumer<ServerLevel, ChunkPos> hook) {
        if (hook != null && !CHUNK_UNLOAD_HOOKS.contains(hook)) {
            CHUNK_UNLOAD_HOOKS.add(hook);
        }
    }

    public static void registerTagsUpdatedHook(Runnable hook) {
        if (hook != null && !TAGS_UPDATED_HOOKS.contains(hook)) {
            TAGS_UPDATED_HOOKS.add(hook);
        }
    }

    public static void registerExternalEntityFreezePredicate(Predicate<Entity> predicate) {
        if (predicate != null && !EXTERNAL_ENTITY_FREEZE_PREDICATES.contains(predicate)) {
            EXTERNAL_ENTITY_FREEZE_PREDICATES.add(predicate);
            hasExternalFreezePredicates = true;
        }
    }

    public static boolean isEntityExternallyFrozen(Entity entity) {
        if (!hasExternalFreezePredicates || entity == null) {
            return false;
        }
        for (Predicate<Entity> predicate : EXTERNAL_ENTITY_FREEZE_PREDICATES) {
            try {
                if (predicate.test(entity)) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    private void onServerAboutToStart(ServerAboutToStartEvent event) {
        RuntimeFlags.bindServerThread(Thread.currentThread());
    }

    private void onServerTickPre(ServerTickEvent.Pre event) {
        RuntimeFlags.bindServerThread(Thread.currentThread());
        RuntimeFlags.drainServerCleanupQueue();
        CoreProfilerFastPath.update(event.getServer());
        CoreMsptGovernor.onServerTickPre();
        for (Runnable hook : SERVER_TICK_PRE_HOOKS) {
            hook.run();
        }
    }

    private void onServerTickPost(ServerTickEvent.Post event) {
        CoreMsptGovernor.onServerTickPost();
        CoreBlockEntityClusterEngine.onServerTickPost();
        CorePoiPrefetchManager.onServerTickPost();
        for (Runnable hook : SERVER_TICK_POST_HOOKS) {
            hook.run();
        }
    }

    private void onLevelPreTick(LevelTickEvent.Pre event) {
        if (event.getLevel() instanceof ServerLevel serverLevel) {
            CoreVoxelGridBridge.onLevelPreTick(serverLevel);
            CoreEntitySpatialEngine.onLevelPreTick(serverLevel);
            for (Consumer<ServerLevel> hook : LEVEL_PRE_TICK_HOOKS) {
                hook.accept(serverLevel);
            }
        }
    }

    private void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel serverLevel) {
            CoreVoxelGridBridge.onLevelUnload(serverLevel);
            CoreAStarEngine.onLevelUnload(serverLevel);
            CoreEntitySpatialEngine.onLevelUnload(serverLevel);
            CoreSymmetricLosCache.onLevelUnload(serverLevel);
            for (Consumer<ServerLevel> hook : LEVEL_UNLOAD_HOOKS) {
                hook.accept(serverLevel);
            }
        }
    }

    private void onChunkUnload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel serverLevel) {
            ChunkPos pos = event.getChunk().getPos();
            CoreVoxelGridBridge.onChunkUnload(serverLevel, pos);
            for (BiConsumer<ServerLevel, ChunkPos> hook : CHUNK_UNLOAD_HOOKS) {
                hook.accept(serverLevel, pos);
            }
        }
    }

    private void onTagsUpdated(TagsUpdatedEvent event) {
        CoreVoxelGridBridge.invalidateStateLut();
        for (Runnable hook : TAGS_UPDATED_HOOKS) {
            hook.run();
        }
    }

    private void onCommonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            LithiumCompatProbe.refreshFromRuntimeConfig();
            if (ModList.get().isLoaded("hbm")) {
                invokeOptionalStatic("me.thanhtnt2.tickrust.compat.hbm.HbmCompatBootstrap", "tryInstall");
            }
            if (ModList.get().isLoaded("doespotatotick")) {
                invokeOptionalStatic("me.thanhtnt2.tickrust.compat.ecosystem.DoesPotatoTickBridge", "tryInstall");
            }
            for (Runnable hook : COMMON_SETUP_HOOKS) {
                try {
                    hook.run();
                } catch (Throwable t) {
                    LOGGER.warn("[TickRust] Common setup hook failed: {}", t.getMessage());
                }
            }
        });
    }

    private void onConfigLoading(ModConfigEvent.Loading event) {
        if (event.getConfig().getSpec() == TickRustCommonConfig.SPEC) {
            TickRustCommonConfig.bakeToRuntimeFlags();
            if (TickRustStartupConfig.get().isMasterEnabled() && RuntimeFlags.isNativeEnabled()) {
                NativeBridgeLoader.init();
            }
        }
    }

    private void onConfigReloading(ModConfigEvent.Reloading event) {
        if (event.getConfig().getSpec() == TickRustCommonConfig.SPEC) {
            TickRustCommonConfig.bakeToRuntimeFlags();
            if (TickRustStartupConfig.get().isMasterEnabled()
                    && RuntimeFlags.isNativeEnabled()
                    && !NativeBridgeLoader.isLibraryLoaded()) {
                NativeBridgeLoader.init();
            }
        }
    }

    private void onRegisterCommands(RegisterCommandsEvent event) {
        TickRustCommand.register(event.getDispatcher());
    }

    private void onServerStopping(ServerStoppingEvent event) {
        RuntimeFlags.drainServerCleanupQueue();
        CoreVoxelGridBridge.clearAll();
        CoreAStarEngine.clearAll();
        CoreEntitySpatialEngine.clearAll();
        CoreSymmetricLosCache.clearAll();
        CoreExplosionDdaEngine.releaseBuffers();
        CorePotentialEngine.releaseBuffers();
        CoreNaturalSpawnEngine.releaseBuffers();
        CorePoiPrefetchManager.clearAll();
        CoreProfilerFastPath.reset();
        CoreMsptGovernor.reset();
        CoreBlockEntityClusterEngine.shutdownTelemetry();
        for (Runnable hook : SERVER_STOPPING_HOOKS) {
            try {
                hook.run();
            } catch (Throwable ignored) {
            }
        }
        for (Runnable hook : UNLOAD_HOOKS) {
            try {
                hook.run();
            } catch (Throwable ignored) {
            }
        }
        RuntimeFlags.clearServerThread();
        int freed = TickRustNative.shutdownAllSafe();
        if (freed > 0 && RuntimeFlags.isLogDebug()) {
            LOGGER.info("[TickRust] Cleaned up {} native handles on server stop.", freed);
        }
    }

    private static void invokeOptionalStatic(String className, String methodName) {
        try {
            Class<?> cls = Class.forName(className);
            Method method = cls.getMethod(methodName);
            method.invoke(null);
        } catch (Throwable t) {
            LOGGER.warn("[TickRust] Optional compat bootstrap {}.{} failed: {}", className, methodName, t.getMessage());
        }
    }
}
