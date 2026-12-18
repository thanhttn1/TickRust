package me.thanhtnt2.tickrust;

import me.thanhtnt2.tickrust.command.TickRustCommand;
import me.thanhtnt2.tickrust.compat.create.CreateOxidizedCache;
import me.thanhtnt2.tickrust.compat.flowingfluids.FFFluidCaches;
import me.thanhtnt2.tickrust.compat.flowingfluids.FFRustWorldBridge;
import me.thanhtnt2.tickrust.compat.hbm.HbmCompatBootstrap;
import me.thanhtnt2.tickrust.compat.sable.SableIdleCaches;
import me.thanhtnt2.tickrust.config.TickRustCommonConfig;
import me.thanhtnt2.tickrust.core.CoreBlockEntityClusterEngine;
import me.thanhtnt2.tickrust.core.CoreEntitySpatialEngine;
import me.thanhtnt2.tickrust.core.CoreSymmetricLosCache;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.server.level.ServerLevel;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(TickRust.MOD_ID)
public final class TickRust {
    public static final String MOD_ID = "tickrust";
    public static final Logger LOGGER = LoggerFactory.getLogger("TickRust");

    public TickRust(IEventBus modEventBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.COMMON, TickRustCommonConfig.SPEC, "tickrust-common.toml");
        modEventBus.addListener(this::onConfigLoading);
        modEventBus.addListener(this::onConfigReloading);
        modEventBus.addListener(this::onCommonSetup);

        NativeBridgeLoader.init();

        NeoForge.EVENT_BUS.addListener(this::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(this::onLevelPreTick);
        NeoForge.EVENT_BUS.addListener(this::onLevelUnload);
        NeoForge.EVENT_BUS.addListener(this::onChunkUnload);
        NeoForge.EVENT_BUS.addListener(this::onTagsUpdated);
        NeoForge.EVENT_BUS.addListener(this::onServerStopping);
        LOGGER.info("[TickRust] Initialized (nativeStatus={}).", NativeBridgeLoader.status());
    }

    private void onLevelPreTick(LevelTickEvent.Pre event) {
        if (event.getLevel() instanceof ServerLevel serverLevel) {
            CoreEntitySpatialEngine.onLevelPreTick(serverLevel);
            FFRustWorldBridge.onLevelPreTick(serverLevel);
        }
    }

    private void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel serverLevel) {
            CoreEntitySpatialEngine.onLevelUnload(serverLevel);
            CoreSymmetricLosCache.onLevelUnload(serverLevel);
            FFRustWorldBridge.onLevelUnload(serverLevel);
        }
    }

    private void onChunkUnload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel serverLevel) {
            FFRustWorldBridge.onChunkUnload(serverLevel, event.getChunk().getPos());
        }
    }

    private void onTagsUpdated(TagsUpdatedEvent event) {
        FFFluidCaches.invalidateTagCaches();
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
        CoreEntitySpatialEngine.clearAll();
        CoreSymmetricLosCache.clearAll();
        CoreBlockEntityClusterEngine.shutdownTelemetry();
        FFRustWorldBridge.clearAll();
        FFFluidCaches.clearAll();
        SableIdleCaches.clearAll();
        CreateOxidizedCache.clearAll();
        HbmCompatBootstrap.onServerStopping();
        int freed = TickRustNative.shutdownAllSafe();
        if (freed > 0) {
            LOGGER.info("[TickRust] Cleaned up {} native handles on server stop.", freed);
        }
    }
}
