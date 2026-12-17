package me.thanhtnt2.tickrust.client;

import dev.isxander.yacl3.api.ConfigCategory;
import dev.isxander.yacl3.api.LabelOption;
import dev.isxander.yacl3.api.Option;
import dev.isxander.yacl3.api.OptionDescription;
import dev.isxander.yacl3.api.OptionFlag;
import dev.isxander.yacl3.api.OptionGroup;
import dev.isxander.yacl3.api.YetAnotherConfigLib;
import dev.isxander.yacl3.api.controller.BooleanControllerBuilder;
import dev.isxander.yacl3.api.controller.IntegerSliderControllerBuilder;
import me.thanhtnt2.tickrust.api.TickRustMetricsSnapshot;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustCommonConfig;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.config.TickRustStartupConfig;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.ModConfigSpec;

final class TickRustYaclScreenFactory {
    private TickRustYaclScreenFactory() {
    }

    static Screen create(ModContainer container, Screen parent) {
        boolean specLoaded = TickRustCommonConfig.SPEC.isLoaded();
        TickRustStartupConfig startup = TickRustStartupConfig.get();
        TickRustMetricsSnapshot metrics = TickRustNative.snapshotMetrics();

        YetAnotherConfigLib.Builder builder = YetAnotherConfigLib.createBuilder()
                .title(Component.translatable("tickrust.config.title"))
                .category(buildGeneralCategory(specLoaded, startup, metrics))
                .category(buildModuleCategory("core", "tickrust.config.category.core",
                        "tickrust.config.category.core.desc", specLoaded, startup))
                .category(buildModuleCategory("hbm", "tickrust.config.category.hbm",
                        "tickrust.config.category.hbm.desc", specLoaded, startup))
                .category(buildModuleCategory("ntmspace", "tickrust.config.category.ntmspace",
                        "tickrust.config.category.ntmspace.desc", specLoaded, startup))
                .category(buildModuleCategory("industrial", "tickrust.config.category.industrial",
                        "tickrust.config.category.industrial.desc", specLoaded, startup))
                .category(buildModuleCategory("mobs", "tickrust.config.category.mobs",
                        "tickrust.config.category.mobs.desc", specLoaded, startup))
                .save(() -> {
                    if (TickRustCommonConfig.SPEC.isLoaded()) {
                        TickRustCommonConfig.SPEC.save();
                        TickRustCommonConfig.bakeToRuntimeFlags();
                    }
                    startup.saveQuietly();
                });

        return builder.build().generateScreen(parent);
    }

    private static ConfigCategory buildGeneralCategory(
            boolean specLoaded,
            TickRustStartupConfig startup,
            TickRustMetricsSnapshot metrics
    ) {
        boolean hasForgeRust = isLoadedSafe("forgerust");
        boolean hasJasione = isLoadedSafe("jasione");
        boolean hasModernFix = isLoadedSafe("modernfix");
        boolean hasFerrite = isLoadedSafe("ferritecore");
        boolean hasSodium = isLoadedSafe("sodium");

        String statusLine = String.format(
                "Native: %s (%s, AVX2=%s) | Active Handles: %d | Off-Heap: %d KiB | Modules: %d/%d",
                metrics.nativeStatus(),
                metrics.platform(),
                metrics.hasAvx2() ? "YES" : "NO",
                metrics.activeNativeHandles(),
                metrics.estimatedOffheapBytes() / 1024L,
                metrics.enabledRuntimeModules(),
                metrics.totalModules()
        );
        String compatLine = String.format(
                "Detected Compat: ForgeRust=%s, ModernFix=%s, FerriteCore=%s, Sodium=%s, Jasione=%s",
                hasForgeRust ? "OK" : "-",
                hasModernFix ? "OK" : "-",
                hasFerrite ? "OK" : "-",
                hasSodium ? "OK" : "-",
                hasJasione ? "OK" : "-"
        );

        OptionGroup statusGroup = OptionGroup.createBuilder()
                .name(Component.translatable("tickrust.config.group.status"))
                .option(LabelOption.create(Component.literal(statusLine)))
                .option(LabelOption.create(Component.literal(compatLine)))
                .build();

        Option<Boolean> masterOpt = Option.<Boolean>createBuilder()
                .name(Component.translatable("tickrust.config.master_enabled"))
                .description(OptionDescription.of(Component.translatable("tickrust.config.master_enabled.desc")))
                .binding(
                        true,
                        () -> specLoaded ? TickRustCommonConfig.MASTER_ENABLED.get() : RuntimeFlags.isMasterEnabled(),
                        val -> {
                            if (specLoaded) {
                                TickRustCommonConfig.MASTER_ENABLED.set(val);
                            }
                            startup.setMasterEnabled(val);
                            RuntimeFlags.setMasterEnabled(val);
                        }
                )
                .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true).onOffFormatter())
                .flag(OptionFlag.GAME_RESTART)
                .build();

        Option<Boolean> nativeOpt = Option.<Boolean>createBuilder()
                .name(Component.translatable("tickrust.config.native_enabled"))
                .description(OptionDescription.of(Component.translatable("tickrust.config.native_enabled.desc")))
                .binding(
                        true,
                        () -> specLoaded ? TickRustCommonConfig.NATIVE_ENABLED.get() : RuntimeFlags.isNativeEnabled(),
                        val -> {
                            if (specLoaded) {
                                TickRustCommonConfig.NATIVE_ENABLED.set(val);
                            }
                            RuntimeFlags.setNativeEnabled(val);
                        }
                )
                .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true).onOffFormatter())
                .build();

        Option<Integer> threadsOpt = Option.<Integer>createBuilder()
                .name(Component.translatable("tickrust.config.rust_threads"))
                .description(OptionDescription.of(Component.translatable("tickrust.config.rust_threads.desc")))
                .binding(
                        0,
                        () -> specLoaded ? TickRustCommonConfig.RUST_WORKER_THREADS.get() : RuntimeFlags.getRustWorkerThreads(),
                        val -> {
                            if (specLoaded) {
                                TickRustCommonConfig.RUST_WORKER_THREADS.set(val);
                            }
                            RuntimeFlags.setRustWorkerThreads(val);
                            TickRustNative.configurePoolSafe(val);
                        }
                )
                .controller(opt -> IntegerSliderControllerBuilder.create(opt)
                        .range(0, 8)
                        .step(1)
                        .formatValue(v -> v == 0
                                ? Component.literal("Auto (1 on 4-core)")
                                : Component.literal(v + " threads")))
                .build();

        Option<Integer> offheapOpt = Option.<Integer>createBuilder()
                .name(Component.translatable("tickrust.config.max_offheap_mb"))
                .description(OptionDescription.of(Component.translatable("tickrust.config.max_offheap_mb.desc")))
                .binding(
                        16,
                        () -> specLoaded ? TickRustCommonConfig.MAX_OFFHEAP_BUFFER_MB.get() : RuntimeFlags.getMaxOffheapBufferMb(),
                        val -> {
                            if (specLoaded) {
                                TickRustCommonConfig.MAX_OFFHEAP_BUFFER_MB.set(val);
                            }
                            RuntimeFlags.setMaxOffheapBufferMb(val);
                        }
                )
                .controller(opt -> IntegerSliderControllerBuilder.create(opt)
                        .range(4, 64)
                        .step(4)
                        .formatValue(v -> Component.literal(v + " MiB")))
                .build();

        Option<Boolean> telemetryOpt = Option.<Boolean>createBuilder()
                .name(Component.translatable("tickrust.config.telemetry"))
                .description(OptionDescription.of(Component.translatable("tickrust.config.telemetry.desc")))
                .binding(
                        true,
                        () -> specLoaded ? TickRustCommonConfig.TELEMETRY_ENABLED.get() : RuntimeFlags.isTelemetryEnabled(),
                        val -> {
                            if (specLoaded) {
                                TickRustCommonConfig.TELEMETRY_ENABLED.set(val);
                            }
                            RuntimeFlags.setTelemetryEnabled(val);
                        }
                )
                .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true).onOffFormatter())
                .build();

        Option<Boolean> debugOpt = Option.<Boolean>createBuilder()
                .name(Component.translatable("tickrust.config.debug_logging"))
                .description(OptionDescription.of(Component.translatable("tickrust.config.debug_logging.desc")))
                .binding(
                        false,
                        () -> specLoaded ? TickRustCommonConfig.DEBUG_LOGGING.get() : RuntimeFlags.isDebugLogging(),
                        val -> {
                            if (specLoaded) {
                                TickRustCommonConfig.DEBUG_LOGGING.set(val);
                            }
                            RuntimeFlags.setDebugLogging(val);
                        }
                )
                .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true).onOffFormatter())
                .build();

        return ConfigCategory.createBuilder()
                .name(Component.translatable("tickrust.config.category.general"))
                .tooltip(Component.translatable("tickrust.config.category.general.desc"))
                .group(statusGroup)
                .option(masterOpt)
                .option(nativeOpt)
                .option(threadsOpt)
                .option(offheapOpt)
                .option(telemetryOpt)
                .option(debugOpt)
                .build();
    }

    private static ConfigCategory buildModuleCategory(
            String categoryId,
            String titleKey,
            String descKey,
            boolean specLoaded,
            TickRustStartupConfig startup
    ) {
        ConfigCategory.Builder cat = ConfigCategory.createBuilder()
                .name(Component.translatable(titleKey))
                .tooltip(Component.translatable(descKey));

        for (TickRustModuleId id : TickRustModuleId.ALL) {
            if (!categoryId.equals(id.category())) {
                continue;
            }
            ModConfigSpec.BooleanValue cfgVal = TickRustCommonConfig.MODULE_VALUES.get(id);
            Option.Builder<Boolean> opt = Option.<Boolean>createBuilder()
                    .name(Component.literal(id.displayName()))
                    .description(OptionDescription.of(Component.literal(
                            "Module key: " + id.key()
                                    + (id.hasMixin()
                                    ? "\nLive toggle disables hook immediately and releases caches; restart removes Mixin bytecode completely."
                                    : "\nZero-Mixin official hook: toggles completely at runtime without restart.")
                    )))
                    .binding(
                            id.defaultEnabled(),
                            () -> specLoaded && cfgVal != null ? cfgVal.get() : RuntimeFlags.getRawModuleEnabled(id),
                            val -> {
                                if (specLoaded && cfgVal != null) {
                                    cfgVal.set(val);
                                }
                                startup.setModuleMixinEnabled(id, val);
                                RuntimeFlags.setModuleEnabled(id, val);
                            }
                    )
                    .controller(o -> BooleanControllerBuilder.create(o).coloured(true).onOffFormatter());
            if (id.hasMixin()) {
                opt.flag(OptionFlag.GAME_RESTART);
            }
            cat.option(opt.build());
        }
        return cat.build();
    }

    private static boolean isLoadedSafe(String modId) {
        try {
            ModList list = ModList.get();
            return list != null && list.isLoaded(modId);
        } catch (Throwable ignored) {
            return false;
        }
    }
}
