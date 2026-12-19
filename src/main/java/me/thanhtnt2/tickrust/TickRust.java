package me.thanhtnt2.tickrust;

import me.thanhtnt2.tickrust.command.TickRustCommand;
import me.thanhtnt2.tickrust.compat.create.CreateOxidizedCache;
import me.thanhtnt2.tickrust.compat.flowingfluids.FFFluidCaches;
import me.thanhtnt2.tickrust.compat.flowingfluids.FFRustWorldBridge;
import me.thanhtnt2.tickrust.compat.hbm.HbmCompatBootstrap;
import me.thanhtnt2.tickrust.compat.sable.SableIdleCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustCommonConfig;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.config.TickRustStartupConfig;
import me.thanhtnt2.tickrust.core.CoreAStarEngine;
import me.thanhtnt2.tickrust.core.CoreBlockEntityClusterEngine;
import me.thanhtnt2.tickrust.core.CoreEntitySpatialEngine;
import me.thanhtnt2.tickrust.core.CoreExplosionDdaEngine;
import me.thanhtnt2.tickrust.core.CoreMsptGovernor;
import me.thanhtnt2.tickrust.core.CorePotentialEngine;
import me.thanhtnt2.tickrust.core.CoreSymmetricLosCache;
import me.thanhtnt2.tickrust.core.CoreTrackerDiffEngine;
import me.thanhtnt2.tickrust.core.CoreVoxelGridBridge;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

@Mod(TickRust.MOD_ID)
public final class TickRust {
    public static final String MOD_ID = "tickrust";
    public static final Logger LOGGER = LoggerFactory.getLogger("TickRust");

    private static final List<Runnable> UNLOAD_HOOKS = new CopyOnWriteArrayList<>();
    private static final List<Consumer<ServerLevel>> LEVEL_PRE_TICK_HOOKS = new CopyOnWriteArrayList<>();
    private static final List<Consumer<ServerLevel>> LEVEL_UNLOAD_HOOKS = new CopyOnWriteArrayList<>();
    private static final List<BiConsumer<ServerLevel, ChunkPos>> CHUNK_UNLOAD_HOOKS = new CopyOnWriteArrayList<>();
    private static final List<Runnable> TAGS_UPDATED_HOOKS = new CopyOnWriteArrayList<>();

    public TickRust(IEventBus modEventBus, ModContainer container) {
        RuntimeFlags.setLogLevel(TickRustStartupConfig.get().getLogLevel());
        container.registerConfig(ModConfig.Type.COMMON, TickRustCommonConfig.SPEC, "tickrust-common.toml");
        modEventBus.addListener(this::onConfigLoading);
        modEventBus.addListener(this::onConfigReloading);
        modEventBus.addListener(this::onCommonSetup);

        NativeBridgeLoader.init();

        NeoForge.EVENT_BUS.addListener(this::onRegisterCommands);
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
        LOGGER.info("[TickRust] 2.0.0 ready (native={}, abi={}, cpuMask=0x{}, loadedCompatModules={}, logLevel={}).",
                NativeBridgeLoader.status(),
                NativeBridgeLoader.abiVersion(),
                Integer.toHexString(NativeBridgeLoader.cpuFeatures()),
                loadedCompat,
                RuntimeFlags.getLogLevel());
    }

    public static void registerUnloadHook(Runnable hook) {
        if (hook != null && !UNLOAD_HOOKS.contains(hook)) {
            UNLOAD_HOOKS.add(hook);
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

    private void onServerTickPre(ServerTickEvent.Pre event) {
        CoreMsptGovernor.onServerTickPre();
    }

    private void onServerTickPost(ServerTickEvent.Post event) {
        CoreMsptGovernor.onServerTickPost();
        CoreBlockEntityClusterEngine.onServerTickPost();
    }

    private void onLevelPreTick(LevelTickEvent.Pre event) {
        if (event.getLevel() instanceof ServerLevel serverLevel) {
            CoreEntitySpatialEngine.onLevelPreTick(serverLevel);
            CoreTrackerDiffEngine.onLevelPreTick(serverLevel);
            FFRustWorldBridge.onLevelPreTick(serverLevel);
            for (Consumer<ServerLevel> hook : LEVEL_PRE_TICK_HOOKS) {
                hook.accept(serverLevel);
            }
        }
    }

    private void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel serverLevel) {
            CoreVoxelGridBridge.onLevelUnload(serverLevel);
            CoreEntitySpatialEngine.onLevelUnload(serverLevel);
            CoreSymmetricLosCache.onLevelUnload(serverLevel);
            CoreTrackerDiffEngine.onLevelUnload(serverLevel);
            FFRustWorldBridge.onLevelUnload(serverLevel);
            for (Consumer<ServerLevel> hook : LEVEL_UNLOAD_HOOKS) {
                hook.accept(serverLevel);
            }
        }
    }

    private void onChunkUnload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel serverLevel) {
            ChunkPos pos = event.getChunk().getPos();
            CoreVoxelGridBridge.onChunkUnload(serverLevel, pos);
            FFRustWorldBridge.onChunkUnload(serverLevel, pos);
            for (BiConsumer<ServerLevel, ChunkPos> hook : CHUNK_UNLOAD_HOOKS) {
                hook.accept(serverLevel, pos);
            }
        }
    }

    private void onTagsUpdated(TagsUpdatedEvent event) {
        CoreVoxelGridBridge.invalidateStateLut();
        FFFluidCaches.invalidateTagCaches();
        for (Runnable hook : TAGS_UPDATED_HOOKS) {
            hook.run();
        }
    }

    private void onCommonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(HbmCompatBootstrap::tryInstall);
    }

    private void onConfigLoading(ModConfigEvent.Loading event) {
        if (event.getConfig().getSpec() == TickRustCommonConfig.SPEC) {
            TickRustCommonConfig.bakeToRuntimeFlags();
        }
    }

    private void onConfigReloading(ModConfigEvent.Reloading event) {
        if (event.getConfig().getSpec() == TickRustCommonConfig.SPEC) {
            TickRustCommonConfig.bakeToRuntimeFlags();
        }
    }

    private void onRegisterCommands(RegisterCommandsEvent event) {
        TickRustCommand.register(event.getDispatcher());
    }

    private void onServerStopping(ServerStoppingEvent event) {
        CoreVoxelGridBridge.clearAll();
        CoreAStarEngine.releaseBuffers();
        CoreEntitySpatialEngine.clearAll();
        CoreSymmetricLosCache.clearAll();
        CoreTrackerDiffEngine.clearAll();
        CoreExplosionDdaEngine.releaseBuffers();
        CorePotentialEngine.releaseBuffers();
        CoreMsptGovernor.reset();
        CoreBlockEntityClusterEngine.shutdownTelemetry();
        FFRustWorldBridge.clearAll();
        FFFluidCaches.clearAll();
        SableIdleCaches.clearAll();
        CreateOxidizedCache.clearAll();
        HbmCompatBootstrap.onServerStopping();
        for (Runnable hook : UNLOAD_HOOKS) {
            try {
                hook.run();
            } catch (Throwable ignored) {
            }
        }
        int freed = TickRustNative.shutdownAllSafe();
        if (freed > 0 && RuntimeFlags.isLogDebug()) {
            LOGGER.info("[TickRust] Cleaned up {} native handles on server stop.", freed);
        }
    }
}
