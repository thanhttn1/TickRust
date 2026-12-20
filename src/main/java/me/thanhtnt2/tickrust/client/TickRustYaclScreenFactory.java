package me.thanhtnt2.tickrust.client;

import dev.isxander.yacl3.api.ButtonOption;
import dev.isxander.yacl3.api.ConfigCategory;
import dev.isxander.yacl3.api.LabelOption;
import dev.isxander.yacl3.api.Option;
import dev.isxander.yacl3.api.OptionDescription;
import dev.isxander.yacl3.api.OptionFlag;
import dev.isxander.yacl3.api.OptionGroup;
import dev.isxander.yacl3.api.YetAnotherConfigLib;
import dev.isxander.yacl3.api.controller.BooleanControllerBuilder;
import dev.isxander.yacl3.api.controller.DoubleSliderControllerBuilder;
import dev.isxander.yacl3.api.controller.EnumControllerBuilder;
import dev.isxander.yacl3.api.controller.IntegerSliderControllerBuilder;
import me.thanhtnt2.tickrust.api.NativeStatus;
import me.thanhtnt2.tickrust.api.TickRustMetricsSnapshot;
import me.thanhtnt2.tickrust.config.GovernorProfile;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustCommonConfig;
import me.thanhtnt2.tickrust.config.TickRustLogLevel;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.config.TickRustStartupConfig;
import me.thanhtnt2.tickrust.core.CoreMsptGovernor;
import me.thanhtnt2.tickrust.core.TickRustDiagnostics;
import me.thanhtnt2.tickrust.mixinplugin.TickRustMixinPlugin;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.PinnedDirectBuffer;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

final class TickRustYaclScreenFactory {
    private static final Set<TickRustModuleId> CORE_ENTITY_AI_MODULES = EnumSet.of(
            TickRustModuleId.CORE_ASTAR_PATHFINDING,
            TickRustModuleId.CORE_SYMMETRIC_LOS,
            TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH,
            TickRustModuleId.CORE_ITEM_XP_MERGE
    );

    private static final String[][] COMPAT_GROUPS = new String[][]{
            {"hbm", "tickrust.config.group.compat_hbm", "tickrust.config.group.compat_hbm.desc"},
            {"ntmspace", "tickrust.config.group.compat_ntmspace", "tickrust.config.group.compat_ntmspace.desc"},
            {"industrial", "tickrust.config.group.compat_industrial", "tickrust.config.group.compat_industrial.desc"},
            {"mobs", "tickrust.config.group.compat_mobs", "tickrust.config.group.compat_mobs.desc"}
    };

    private static final Map<String, String> COMPAT_MOD_NAMES = createCompatModNames();

    private TickRustYaclScreenFactory() {
    }

    static Screen create(ModContainer container, Screen parent) {
        boolean specLoaded = TickRustCommonConfig.SPEC.isLoaded();
        TickRustStartupConfig startup = TickRustStartupConfig.get();
        Predicate<String> modChecker = TickRustModuleId::isModLoadedSafe;
        boolean hasLoadedCompat = hasAnyLoadedCompatMod(modChecker);

        YetAnotherConfigLib.Builder builder = YetAnotherConfigLib.createBuilder()
                .title(Component.translatable("tickrust.config.title"))
                .category(buildOverviewCategory(specLoaded, startup, modChecker))
                .category(buildCoreEngineCategory(specLoaded, startup, modChecker))
                .category(buildGovernorCategory(specLoaded, startup, modChecker))
                .category(buildDiagnosticsCategory(specLoaded, startup))
                .categoryIf(hasLoadedCompat, () -> buildLoadedCompatCategory(specLoaded, startup, modChecker))
                .save(() -> {
                    if (TickRustCommonConfig.SPEC.isLoaded()) {
                        TickRustCommonConfig.SPEC.save();
                        TickRustCommonConfig.bakeToRuntimeFlags();
                    }
                    if (RuntimeFlags.isNativeEnabled() && !NativeBridgeLoader.isLibraryLoaded()) {
                        NativeBridgeLoader.init();
                    }
                    startup.saveQuietly();
                });

        return builder.build().generateScreen(parent);
    }

    static boolean hasAnyLoadedCompatMod(Predicate<String> modChecker) {
        for (TickRustModuleId id : TickRustModuleId.ALL) {
            if (!id.isCore() && id.isAnyRequiredModLoaded(modChecker)) {
                return true;
            }
        }
        return false;
    }

    static List<TickRustModuleId> loadedCompatModulesForCategory(String category, Predicate<String> modChecker) {
        List<TickRustModuleId> out = new ArrayList<>();
        for (TickRustModuleId id : TickRustModuleId.ALL) {
            if (!id.isCore() && category.equals(id.category()) && id.isAnyRequiredModLoaded(modChecker)) {
                out.add(id);
            }
        }
        return out;
    }

    private static ConfigCategory buildOverviewCategory(
            boolean specLoaded,
            TickRustStartupConfig startup,
            Predicate<String> modChecker
    ) {
        TickRustMetricsSnapshot metrics = TickRustNative.snapshotMetrics();
        CoreMsptGovernor.GovernorSnapshot gov = CoreMsptGovernor.snapshot();

        OptionGroup engineStatusGroup = buildEngineStatusGroup(metrics, gov);
        OptionGroup coreControlsGroup = buildCoreControlsGroup(specLoaded, startup);
        OptionGroup ecosystemGroup = buildEcosystemStatusGroup();

        Map<String, List<TickRustModuleId>> compatByMod = collectCompatModulesByModId();
        List<Component> loadedCompatLines = new ArrayList<>();
        List<String> notInstalledNames = new ArrayList<>();
        List<TickRustMixinPlugin.MixinReport> reports = TickRustMixinPlugin.getMixinReports();
        boolean mutTakeover = TickRustDiagnostics.isMutRadiationTakeoverActive();

        for (Map.Entry<String, List<TickRustModuleId>> entry : compatByMod.entrySet()) {
            String modId = entry.getKey();
            if (!modChecker.test(modId)) {
                notInstalledNames.add(resolveModDisplayName(modId, false));
                continue;
            }
            loadedCompatLines.add(formatLoadedCompatLine(modId, entry.getValue(), reports, mutTakeover));
        }

        if (loadedCompatLines.isEmpty()) {
            loadedCompatLines.add(Component.translatable("tickrust.config.status.no_compat_mods")
                    .withStyle(ChatFormatting.GRAY));
        }

        OptionGroup compatStatusGroup = OptionGroup.createBuilder()
                .name(Component.translatable("tickrust.config.group.compat_status"))
                .description(OptionDescription.of(Component.translatable("tickrust.config.group.compat_status.desc")))
                .option(LabelOption.createBuilder().lines(loadedCompatLines).build())
                .build();

        return ConfigCategory.createBuilder()
                .name(Component.translatable("tickrust.config.category.overview"))
                .tooltip(Component.translatable("tickrust.config.category.overview.desc"))
                .group(engineStatusGroup)
                .group(coreControlsGroup)
                .group(ecosystemGroup)
                .group(compatStatusGroup)
                .groupIf(!notInstalledNames.isEmpty(), () -> OptionGroup.createBuilder()
                        .name(Component.translatable("tickrust.config.group.compat_not_installed", notInstalledNames.size()))
                        .description(OptionDescription.of(Component.translatable("tickrust.config.group.compat_not_installed.desc")))
                        .collapsed(true)
                        .option(LabelOption.create(Component.literal(String.join(", ", notInstalledNames))
                                .withStyle(ChatFormatting.DARK_GRAY)))
                        .build())
                .build();
    }

    private static OptionGroup buildEngineStatusGroup(
            TickRustMetricsSnapshot metrics,
            CoreMsptGovernor.GovernorSnapshot gov
    ) {
        ChatFormatting nativeColor = metrics.nativeStatus() == NativeStatus.ACTIVE
                ? ChatFormatting.GREEN
                : (metrics.nativeStatus() == NativeStatus.FALLBACK_DISABLED_BY_CONFIG
                ? ChatFormatting.YELLOW
                : ChatFormatting.GOLD);

        Component simdComp = metrics.hasAvx2()
                ? Component.translatable("tickrust.config.status.simd.avx2")
                : (metrics.hasSse42()
                ? Component.translatable("tickrust.config.status.simd.sse42")
                : Component.translatable("tickrust.config.status.simd.scalar"));

        Component threadsComp = metrics.configuredWorkerThreads() <= 0
                ? Component.translatable("tickrust.config.value.auto_threads")
                : Component.literal(String.valueOf(metrics.configuredWorkerThreads()));

        long rustKiB = TickRustNative.nativeArenaBytesEstimate() / 1024L;
        long pinnedKiB = PinnedDirectBuffer.totalPinnedBytes() / 1024L;
        long pooledKiB = DirectBufferPool.pooledBytesEstimate() / 1024L;
        long totalKiB = rustKiB + pinnedKiB + pooledKiB;

        Component govText = gov.enabled()
                ? Component.translatable(
                        "tickrust.config.status.governor_on",
                        RuntimeFlags.getGovernorProfile().name(),
                        gov.pressureName(),
                        String.format(Locale.ROOT, "%.1f", gov.ewmaMspt()))
                .withStyle(gov.pressure() >= CoreMsptGovernor.PRESSURE_THROTTLING
                        ? ChatFormatting.GOLD
                        : ChatFormatting.GREEN)
                : Component.translatable("tickrust.config.status.governor_off")
                .withStyle(ChatFormatting.GRAY);

        List<Component> lines = new ArrayList<>(5);
        lines.add(Component.translatable(
                "tickrust.config.status.engine_line1",
                Component.literal(metrics.nativeStatus().name()).withStyle(nativeColor),
                metrics.platform(),
                metrics.abiVersion(),
                simdComp,
                threadsComp
        ));
        lines.add(Component.translatable(
                "tickrust.config.status.engine_line2",
                totalKiB, rustKiB, pinnedKiB, pooledKiB,
                metrics.activeNativeHandles(),
                metrics.caughtRustPanics()
        ).withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable(
                "tickrust.config.status.engine_line3",
                metrics.enabledRuntimeModules(),
                metrics.totalModules(),
                govText
        ));

        for (String warning : TickRustDiagnostics.collectWarnings()) {
            lines.add(Component.translatable("tickrust.config.status.warning_line", warning)
                    .withStyle(ChatFormatting.YELLOW));
        }

        return OptionGroup.createBuilder()
                .name(Component.translatable("tickrust.config.group.engine_status"))
                .option(LabelOption.createBuilder().lines(lines).build())
                .build();
    }

    private static OptionGroup buildCoreControlsGroup(boolean specLoaded, TickRustStartupConfig startup) {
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
                            if (val && RuntimeFlags.isMasterEnabled() && !NativeBridgeLoader.isLibraryLoaded()) {
                                NativeBridgeLoader.init();
                            }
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
                                ? Component.translatable("tickrust.config.value.auto_threads")
                                : Component.translatable("tickrust.config.value.threads", v)))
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
                        .formatValue(v -> Component.translatable("tickrust.config.value.mib", v)))
                .build();

        return OptionGroup.createBuilder()
                .name(Component.translatable("tickrust.config.group.core_controls"))
                .option(masterOpt)
                .option(nativeOpt)
                .option(threadsOpt)
                .option(offheapOpt)
                .option(buildDumpDiagnosticsButton())
                .build();
    }

    private static OptionGroup buildEcosystemStatusGroup() {
        Map<String, TickRustMixinPlugin.EcosystemModStatus> ecoMap = TickRustMixinPlugin.getEcosystemStatus();
        boolean govEnabled = RuntimeFlags.isGovernorEnabled();
        boolean scAr = TickRustDiagnostics.isServerCoreActivationRangeEnabled();

        List<Component> lines = new ArrayList<>();
        int unloadedCount = 0;

        for (TickRustMixinPlugin.EcosystemModStatus eco : ecoMap.values()) {
            if (!eco.loaded()) {
                unloadedCount++;
                continue;
            }
            boolean warnOverlap = govEnabled && ("immersive_optimization".equals(eco.modId())
                    || "doespotatotick".equals(eco.modId())
                    || "collections_of_optimizations".equals(eco.modId())
                    || ("servercore".equals(eco.modId()) && scAr));
            boolean stoodDown = "STAND-DOWN".equals(eco.state());

            Component badge;
            if (warnOverlap) {
                badge = Component.translatable("tickrust.config.status.badge.overlap_warn")
                        .withStyle(ChatFormatting.YELLOW);
            } else if (stoodDown) {
                badge = Component.translatable("tickrust.config.status.badge.stand_down")
                        .withStyle(ChatFormatting.AQUA);
            } else {
                badge = Component.translatable("tickrust.config.status.badge.coexisting")
                        .withStyle(ChatFormatting.GREEN);
            }

            MutableComponent line = Component.literal("• " + eco.displayName()).withStyle(ChatFormatting.WHITE);
            if (!eco.version().isEmpty()) {
                line.append(Component.literal(" " + eco.version()).withStyle(ChatFormatting.DARK_GRAY));
            }
            line.append(Component.literal(" [").withStyle(ChatFormatting.DARK_GRAY))
                    .append(badge)
                    .append(Component.literal("]").withStyle(ChatFormatting.DARK_GRAY));
            if (eco.note() != null && !eco.note().isEmpty()) {
                line.append(Component.literal(" — " + eco.note()).withStyle(ChatFormatting.GRAY));
            }
            lines.add(line);
        }

        if (lines.isEmpty()) {
            lines.add(Component.translatable("tickrust.config.status.no_ecosystem_mods")
                    .withStyle(ChatFormatting.GRAY));
        } else if (unloadedCount > 0) {
            lines.add(Component.translatable("tickrust.config.status.ecosystem_unloaded_summary", unloadedCount)
                    .withStyle(ChatFormatting.DARK_GRAY));
        }

        return OptionGroup.createBuilder()
                .name(Component.translatable("tickrust.config.group.ecosystem_status"))
                .description(OptionDescription.of(Component.translatable("tickrust.config.group.ecosystem_status.desc")))
                .option(LabelOption.createBuilder().lines(lines).build())
                .build();
    }

    private static ConfigCategory buildCoreEngineCategory(
            boolean specLoaded,
            TickRustStartupConfig startup,
            Predicate<String> modChecker
    ) {
        OptionGroup.Builder aiGroup = OptionGroup.createBuilder()
                .name(Component.translatable("tickrust.config.group.core_entity_ai"))
                .description(OptionDescription.of(Component.translatable("tickrust.config.group.core_entity_ai.desc")));

        OptionGroup.Builder worldGroup = OptionGroup.createBuilder()
                .name(Component.translatable("tickrust.config.group.core_world_tick"))
                .description(OptionDescription.of(Component.translatable("tickrust.config.group.core_world_tick.desc")));

        for (TickRustModuleId id : TickRustModuleId.ALL) {
            if (!id.isCore() || id == TickRustModuleId.CORE_ADAPTIVE_MSPT_GOVERNOR) {
                continue;
            }
            Option<Boolean> opt = buildModuleOption(id, specLoaded, startup, modChecker);
            if (CORE_ENTITY_AI_MODULES.contains(id)) {
                aiGroup.option(opt);
            } else {
                worldGroup.option(opt);
            }
        }

        return ConfigCategory.createBuilder()
                .name(Component.translatable("tickrust.config.category.core"))
                .tooltip(Component.translatable("tickrust.config.category.core.desc"))
                .group(aiGroup.build())
                .group(worldGroup.build())
                .build();
    }

    private static ConfigCategory buildGovernorCategory(
            boolean specLoaded,
            TickRustStartupConfig startup,
            Predicate<String> modChecker
    ) {
        ModConfigSpec.BooleanValue govCfg = TickRustCommonConfig.MODULE_VALUES.get(TickRustModuleId.CORE_ADAPTIVE_MSPT_GOVERNOR);
        String overlap = governorOverlapWarningText(modChecker);

        OptionDescription.Builder govDesc = OptionDescription.createBuilder()
                .text(Component.translatable("tickrust.config.governor.enabled.desc"));
        if (!overlap.isEmpty()) {
            govDesc.text(Component.translatable("tickrust.config.governor.enabled.overlap_warn", overlap)
                    .withStyle(ChatFormatting.YELLOW));
        }

        Option<Boolean> enableOpt = Option.<Boolean>createBuilder()
                .name(Component.translatable("tickrust.config.governor.enabled"))
                .description(govDesc.build())
                .binding(
                        false,
                        () -> specLoaded && govCfg != null
                                ? govCfg.get()
                                : RuntimeFlags.getRawModuleEnabled(TickRustModuleId.CORE_ADAPTIVE_MSPT_GOVERNOR),
                        val -> {
                            if (specLoaded && govCfg != null) {
                                govCfg.set(val);
                            }
                            startup.setModuleMixinEnabled(TickRustModuleId.CORE_ADAPTIVE_MSPT_GOVERNOR, val);
                            RuntimeFlags.setModuleEnabled(TickRustModuleId.CORE_ADAPTIVE_MSPT_GOVERNOR, val);
                        }
                )
                .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true).onOffFormatter())
                .flag(OptionFlag.GAME_RESTART)
                .build();

        Option<GovernorProfile> profileOpt = Option.<GovernorProfile>createBuilder()
                .name(Component.translatable("tickrust.config.governor.profile"))
                .description(TickRustYaclScreenFactory::describeGovernorProfile)
                .binding(
                        GovernorProfile.BALANCED,
                        () -> specLoaded ? TickRustCommonConfig.GOVERNOR_PROFILE.get() : RuntimeFlags.getGovernorProfile(),
                        val -> {
                            if (specLoaded) {
                                TickRustCommonConfig.GOVERNOR_PROFILE.set(val);
                            }
                            RuntimeFlags.setGovernorProfile(val);
                            if (val.isCustom()) {
                                applyCurrentCustomTuning(specLoaded);
                            }
                        }
                )
                .controller(opt -> EnumControllerBuilder.create(opt)
                        .enumClass(GovernorProfile.class)
                        .formatValue(TickRustYaclScreenFactory::formatGovernorProfile))
                .build();

        Option<Double> targetOpt = Option.<Double>createBuilder()
                .name(Component.translatable("tickrust.config.governor.target_mspt"))
                .description(OptionDescription.of(Component.translatable("tickrust.config.governor.target_mspt.desc")))
                .binding(
                        44.0,
                        () -> specLoaded ? TickRustCommonConfig.GOVERNOR_TARGET_MSPT.get() : RuntimeFlags.getGovernorTargetMspt(),
                        val -> {
                            if (specLoaded) {
                                TickRustCommonConfig.GOVERNOR_TARGET_MSPT.set(val);
                            }
                            if (RuntimeFlags.getGovernorProfile().isCustom()) {
                                RuntimeFlags.setGovernorTuning(
                                        val,
                                        RuntimeFlags.getGovernorTier2StartMs(),
                                        RuntimeFlags.getGovernorTier3StartMs(),
                                        RuntimeFlags.getGovernorHardCapMs(),
                                        RuntimeFlags.getGovernorMaxStride()
                                );
                            }
                        }
                )
                .controller(opt -> DoubleSliderControllerBuilder.create(opt)
                        .range(30.0, 50.0)
                        .step(0.5)
                        .formatValue(v -> Component.translatable("tickrust.config.value.ms",
                                String.format(Locale.ROOT, "%.1f", v))))
                .build();

        Option<Double> tier2Opt = Option.<Double>createBuilder()
                .name(Component.translatable("tickrust.config.governor.tier2_start"))
                .description(OptionDescription.of(Component.translatable("tickrust.config.governor.tier2_start.desc")))
                .binding(
                        38.0,
                        () -> specLoaded ? TickRustCommonConfig.GOVERNOR_TIER2_START_MS.get() : RuntimeFlags.getGovernorTier2StartMs(),
                        val -> {
                            if (specLoaded) {
                                TickRustCommonConfig.GOVERNOR_TIER2_START_MS.set(val);
                            }
                            if (RuntimeFlags.getGovernorProfile().isCustom()) {
                                RuntimeFlags.setGovernorTuning(
                                        RuntimeFlags.getGovernorTargetMspt(),
                                        val,
                                        RuntimeFlags.getGovernorTier3StartMs(),
                                        RuntimeFlags.getGovernorHardCapMs(),
                                        RuntimeFlags.getGovernorMaxStride()
                                );
                            }
                        }
                )
                .controller(opt -> DoubleSliderControllerBuilder.create(opt)
                        .range(20.0, 48.0)
                        .step(0.5)
                        .formatValue(v -> Component.translatable("tickrust.config.value.ms",
                                String.format(Locale.ROOT, "%.1f", v))))
                .build();

        Option<Double> tier3Opt = Option.<Double>createBuilder()
                .name(Component.translatable("tickrust.config.governor.tier3_start"))
                .description(OptionDescription.of(Component.translatable("tickrust.config.governor.tier3_start.desc")))
                .binding(
                        46.0,
                        () -> specLoaded ? TickRustCommonConfig.GOVERNOR_TIER3_START_MS.get() : RuntimeFlags.getGovernorTier3StartMs(),
                        val -> {
                            if (specLoaded) {
                                TickRustCommonConfig.GOVERNOR_TIER3_START_MS.set(val);
                            }
                            if (RuntimeFlags.getGovernorProfile().isCustom()) {
                                RuntimeFlags.setGovernorTuning(
                                        RuntimeFlags.getGovernorTargetMspt(),
                                        RuntimeFlags.getGovernorTier2StartMs(),
                                        val,
                                        RuntimeFlags.getGovernorHardCapMs(),
                                        RuntimeFlags.getGovernorMaxStride()
                                );
                            }
                        }
                )
                .controller(opt -> DoubleSliderControllerBuilder.create(opt)
                        .range(25.0, 49.5)
                        .step(0.5)
                        .formatValue(v -> Component.translatable("tickrust.config.value.ms",
                                String.format(Locale.ROOT, "%.1f", v))))
                .build();

        Option<Double> hardCapOpt = Option.<Double>createBuilder()
                .name(Component.translatable("tickrust.config.governor.hard_cap"))
                .description(OptionDescription.of(Component.translatable("tickrust.config.governor.hard_cap.desc")))
                .binding(
                        48.0,
                        () -> specLoaded ? TickRustCommonConfig.GOVERNOR_HARD_CAP_MS.get() : RuntimeFlags.getGovernorHardCapMs(),
                        val -> {
                            if (specLoaded) {
                                TickRustCommonConfig.GOVERNOR_HARD_CAP_MS.set(val);
                            }
                            if (RuntimeFlags.getGovernorProfile().isCustom()) {
                                RuntimeFlags.setGovernorTuning(
                                        RuntimeFlags.getGovernorTargetMspt(),
                                        RuntimeFlags.getGovernorTier2StartMs(),
                                        RuntimeFlags.getGovernorTier3StartMs(),
                                        val,
                                        RuntimeFlags.getGovernorMaxStride()
                                );
                            }
                        }
                )
                .controller(opt -> DoubleSliderControllerBuilder.create(opt)
                        .range(35.0, 50.0)
                        .step(0.5)
                        .formatValue(v -> Component.translatable("tickrust.config.value.ms",
                                String.format(Locale.ROOT, "%.1f", v))))
                .build();

        Option<Integer> maxStrideOpt = Option.<Integer>createBuilder()
                .name(Component.translatable("tickrust.config.governor.max_stride"))
                .description(OptionDescription.of(Component.translatable("tickrust.config.governor.max_stride.desc")))
                .binding(
                        3,
                        () -> specLoaded ? TickRustCommonConfig.GOVERNOR_MAX_STRIDE.get() : RuntimeFlags.getGovernorMaxStride(),
                        val -> {
                            if (specLoaded) {
                                TickRustCommonConfig.GOVERNOR_MAX_STRIDE.set(val);
                            }
                            if (RuntimeFlags.getGovernorProfile().isCustom()) {
                                RuntimeFlags.setGovernorTuning(
                                        RuntimeFlags.getGovernorTargetMspt(),
                                        RuntimeFlags.getGovernorTier2StartMs(),
                                        RuntimeFlags.getGovernorTier3StartMs(),
                                        RuntimeFlags.getGovernorHardCapMs(),
                                        val
                                );
                            }
                        }
                )
                .controller(opt -> IntegerSliderControllerBuilder.create(opt)
                        .range(1, 8)
                        .step(1)
                        .formatValue(v -> Component.translatable("tickrust.config.value.stride", v)))
                .build();

        Option<Integer> radiusOpt = Option.<Integer>createBuilder()
                .name(Component.translatable("tickrust.config.governor.close_radius"))
                .description(OptionDescription.of(Component.translatable("tickrust.config.governor.close_radius.desc")))
                .binding(
                        24,
                        () -> specLoaded ? TickRustCommonConfig.GOVERNOR_CLOSE_PLAYER_RADIUS.get() : RuntimeFlags.getGovernorClosePlayerRadius(),
                        val -> {
                            if (specLoaded) {
                                TickRustCommonConfig.GOVERNOR_CLOSE_PLAYER_RADIUS.set(val);
                            }
                            RuntimeFlags.setGovernorClosePlayerRadius(val);
                        }
                )
                .controller(opt -> IntegerSliderControllerBuilder.create(opt)
                        .range(8, 64)
                        .step(4)
                        .formatValue(v -> Component.translatable("tickrust.config.value.blocks", v)))
                .build();

        OptionGroup tuningGroup = OptionGroup.createBuilder()
                .name(Component.translatable("tickrust.config.group.governor_tuning"))
                .description(OptionDescription.of(Component.translatable("tickrust.config.group.governor_tuning.desc")))
                .collapsed(true)
                .option(targetOpt)
                .option(tier2Opt)
                .option(tier3Opt)
                .option(hardCapOpt)
                .option(maxStrideOpt)
                .option(radiusOpt)
                .build();

        OptionGroup safetyGroup = OptionGroup.createBuilder()
                .name(Component.translatable("tickrust.config.group.governor_safety"))
                .description(OptionDescription.of(Component.translatable("tickrust.config.group.governor_safety.desc")))
                .collapsed(true)
                .option(LabelOption.createBuilder()
                        .line(Component.translatable("tickrust.config.governor.safety.line1").withStyle(ChatFormatting.GREEN))
                        .line(Component.translatable("tickrust.config.governor.safety.line2").withStyle(ChatFormatting.AQUA))
                        .line(Component.translatable("tickrust.config.governor.safety.line3").withStyle(ChatFormatting.AQUA))
                        .line(Component.translatable("tickrust.config.governor.safety.line4").withStyle(ChatFormatting.GRAY))
                        .build())
                .build();

        return ConfigCategory.createBuilder()
                .name(Component.translatable("tickrust.config.category.governor"))
                .tooltip(Component.translatable("tickrust.config.category.governor.desc"))
                .option(enableOpt)
                .option(profileOpt)
                .group(tuningGroup)
                .group(safetyGroup)
                .build();
    }

    private static ConfigCategory buildDiagnosticsCategory(boolean specLoaded, TickRustStartupConfig startup) {
        Option<TickRustLogLevel> logLevelOpt = Option.<TickRustLogLevel>createBuilder()
                .name(Component.translatable("tickrust.config.log_level"))
                .description(TickRustYaclScreenFactory::describeLogLevel)
                .binding(
                        TickRustLogLevel.NORMAL,
                        () -> {
                            if (!specLoaded) {
                                return RuntimeFlags.getLogLevel();
                            }
                            TickRustLogLevel lvl = TickRustCommonConfig.LOG_LEVEL.get();
                            if (lvl == TickRustLogLevel.NORMAL && TickRustCommonConfig.DEBUG_LOGGING.get()) {
                                return TickRustLogLevel.DEBUG;
                            }
                            return lvl;
                        },
                        val -> {
                            if (specLoaded) {
                                TickRustCommonConfig.LOG_LEVEL.set(val);
                                if (val == TickRustLogLevel.NORMAL) {
                                    TickRustCommonConfig.DEBUG_LOGGING.set(false);
                                }
                            }
                            startup.setLogLevel(val);
                            RuntimeFlags.setLogLevel(val);
                        }
                )
                .controller(opt -> EnumControllerBuilder.create(opt)
                        .enumClass(TickRustLogLevel.class)
                        .formatValue(TickRustYaclScreenFactory::formatLogLevel))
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

        Option<Boolean> autoDumpOpt = Option.<Boolean>createBuilder()
                .name(Component.translatable("tickrust.config.auto_dump_profile"))
                .description(OptionDescription.of(Component.translatable("tickrust.config.auto_dump_profile.desc")))
                .binding(
                        true,
                        () -> specLoaded ? TickRustCommonConfig.AUTO_DUMP_PROFILE.get() : RuntimeFlags.isAutoDumpProfile(),
                        val -> {
                            if (specLoaded) {
                                TickRustCommonConfig.AUTO_DUMP_PROFILE.set(val);
                            }
                            RuntimeFlags.setAutoDumpProfile(val);
                        }
                )
                .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true).onOffFormatter())
                .build();

        return ConfigCategory.createBuilder()
                .name(Component.translatable("tickrust.config.category.diagnostics"))
                .tooltip(Component.translatable("tickrust.config.category.diagnostics.desc"))
                .option(logLevelOpt)
                .option(telemetryOpt)
                .option(autoDumpOpt)
                .option(buildDumpDiagnosticsButton())
                .build();
    }

    private static ConfigCategory buildLoadedCompatCategory(
            boolean specLoaded,
            TickRustStartupConfig startup,
            Predicate<String> modChecker
    ) {
        List<List<TickRustModuleId>> perGroupModules = new ArrayList<>(COMPAT_GROUPS.length);
        int loadedGroupCount = 0;
        for (String[] def : COMPAT_GROUPS) {
            List<TickRustModuleId> loaded = loadedCompatModulesForCategory(def[0], modChecker);
            perGroupModules.add(loaded);
            if (!loaded.isEmpty()) {
                loadedGroupCount++;
            }
        }
        boolean collapseGroups = loadedGroupCount > 1;

        ConfigCategory.Builder cat = ConfigCategory.createBuilder()
                .name(Component.translatable("tickrust.config.category.compat_loaded"))
                .tooltip(Component.translatable("tickrust.config.category.compat_loaded.desc"));

        for (int i = 0; i < COMPAT_GROUPS.length; i++) {
            String[] def = COMPAT_GROUPS[i];
            List<TickRustModuleId> modules = perGroupModules.get(i);
            cat.groupIf(!modules.isEmpty(), () -> {
                OptionGroup.Builder grp = OptionGroup.createBuilder()
                        .name(Component.translatable(def[1]))
                        .description(OptionDescription.of(Component.translatable(def[2])))
                        .collapsed(collapseGroups);
                for (TickRustModuleId id : modules) {
                    grp.optionIf(id.isAnyRequiredModLoaded(modChecker),
                            () -> buildModuleOption(id, specLoaded, startup, modChecker));
                }
                return grp.build();
            });
        }

        return cat.build();
    }

    private static Option<Boolean> buildModuleOption(
            TickRustModuleId id,
            boolean specLoaded,
            TickRustStartupConfig startup,
            Predicate<String> modChecker
    ) {
        ModConfigSpec.BooleanValue cfgVal = TickRustCommonConfig.MODULE_VALUES.get(id);
        OptionDescription.Builder desc = OptionDescription.createBuilder()
                .text(Component.translatable(
                        id.hasMixin() ? "tickrust.config.module.desc.mixin" : "tickrust.config.module.desc.zeromixin",
                        id.key()
                ));

        if (!id.isCore()) {
            List<String> loadedTargets = new ArrayList<>();
            for (String modId : id.requiredModIds()) {
                if (modChecker.test(modId)) {
                    loadedTargets.add(resolveModDisplayName(modId, true));
                }
            }
            if (!loadedTargets.isEmpty()) {
                desc.text(Component.translatable("tickrust.config.module.desc.mods", String.join(", ", loadedTargets))
                        .withStyle(ChatFormatting.GRAY));
            }
        }

        String standDown = TickRustMixinPlugin.getStandDownDetail(id);
        if (standDown != null && !standDown.isEmpty()) {
            desc.text(Component.translatable("tickrust.config.module.desc.stand_down", standDown)
                    .withStyle(ChatFormatting.AQUA));
        }
        if (id == TickRustModuleId.CORE_ITEM_XP_MERGE && modChecker.test("clumps")) {
            desc.text(Component.translatable("tickrust.config.module.desc.clumps_note")
                    .withStyle(ChatFormatting.AQUA));
        }
        if (id == TickRustModuleId.HBM_RADIATION_RUST && TickRustDiagnostics.isMutRadiationTakeoverActive()) {
            desc.text(Component.translatable("tickrust.config.module.desc.mut_rad_note")
                    .withStyle(ChatFormatting.AQUA));
        }

        Option.Builder<Boolean> opt = Option.<Boolean>createBuilder()
                .name(Component.translatable("tickrust.module." + id.key()))
                .description(desc.build())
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
        return opt.build();
    }

    private static ButtonOption buildDumpDiagnosticsButton() {
        return ButtonOption.createBuilder()
                .name(Component.translatable("tickrust.config.action.dump_diag"))
                .text(Component.translatable("tickrust.config.action.dump_diag.button"))
                .description(OptionDescription.of(Component.translatable("tickrust.config.action.dump_diag.desc")))
                .action((screen, opt) -> dumpDiagnosticsWithFeedback())
                .build();
    }

    private static void dumpDiagnosticsWithFeedback() {
        Path dumped = TickRustDiagnostics.dumpDiagnosticsReport();
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        Component body = dumped != null
                ? Component.translatable("tickrust.config.action.dump_diag.saved", dumped.getFileName().toString())
                : Component.translatable("tickrust.config.action.dump_diag.failed");
        if (mc.getToasts() != null) {
            SystemToast.addOrUpdate(
                    mc.getToasts(),
                    SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                    Component.translatable("tickrust.config.action.dump_diag.toast_title"),
                    body
            );
        }
        if (mc.player != null) {
            mc.player.displayClientMessage(
                    body.copy().withStyle(dumped != null ? ChatFormatting.GREEN : ChatFormatting.RED),
                    false
            );
        }
    }

    private static Component formatLoadedCompatLine(
            String modId,
            List<TickRustModuleId> modules,
            List<TickRustMixinPlugin.MixinReport> reports,
            boolean mutTakeover
    ) {
        String displayName = resolveModDisplayName(modId, true);
        String version = resolveModVersion(modId);

        boolean anyModuleEnabled = false;
        boolean anyZeroMixinEnabled = false;
        for (TickRustModuleId m : modules) {
            if (RuntimeFlags.isEnabled(m)) {
                anyModuleEnabled = true;
                if (!m.hasMixin()) {
                    anyZeroMixinEnabled = true;
                }
            }
        }

        int appliedCount = 0;
        int stoodDownCount = 0;
        String firstStandDownDetail = "";
        for (TickRustMixinPlugin.MixinReport r : reports) {
            if (!modId.equals(r.requiredModId())) {
                continue;
            }
            if (r.decision() == TickRustMixinPlugin.MixinDecision.APPLIED) {
                appliedCount++;
            } else if (r.decision() == TickRustMixinPlugin.MixinDecision.STOOD_DOWN) {
                stoodDownCount++;
                if (firstStandDownDetail.isEmpty() && r.detail() != null) {
                    firstStandDownDetail = r.detail();
                }
            }
        }

        boolean mutHbmYield = mutTakeover && "hbm".equals(modId);
        Component badge;
        String extraNote = "";
        if (!RuntimeFlags.isMasterEnabled() || !anyModuleEnabled) {
            badge = Component.translatable("tickrust.config.status.badge.disabled").withStyle(ChatFormatting.YELLOW);
        } else if (stoodDownCount > 0 && appliedCount == 0 && !anyZeroMixinEnabled) {
            badge = Component.translatable("tickrust.config.status.badge.stand_down").withStyle(ChatFormatting.AQUA);
            extraNote = firstStandDownDetail;
        } else if (stoodDownCount > 0 || mutHbmYield) {
            badge = Component.translatable("tickrust.config.status.badge.active_partial_stand_down")
                    .withStyle(ChatFormatting.AQUA);
            extraNote = !firstStandDownDetail.isEmpty() ? firstStandDownDetail : "MUT RadiationTakeover";
        } else {
            badge = Component.translatable("tickrust.config.status.badge.active").withStyle(ChatFormatting.GREEN);
        }

        MutableComponent line = Component.literal("• " + displayName).withStyle(ChatFormatting.WHITE);
        if (!version.isEmpty()) {
            line.append(Component.literal(" " + version).withStyle(ChatFormatting.DARK_GRAY));
        }
        line.append(Component.literal(" [").withStyle(ChatFormatting.DARK_GRAY))
                .append(badge)
                .append(Component.literal("]").withStyle(ChatFormatting.DARK_GRAY));
        if (!extraNote.isEmpty()) {
            line.append(Component.literal(" — " + extraNote).withStyle(ChatFormatting.GRAY));
        }
        return line;
    }

    private static Map<String, List<TickRustModuleId>> collectCompatModulesByModId() {
        Map<String, List<TickRustModuleId>> map = new LinkedHashMap<>();
        for (TickRustModuleId id : TickRustModuleId.ALL) {
            if (id.isCore()) {
                continue;
            }
            for (String modId : id.requiredModIds()) {
                map.computeIfAbsent(modId, k -> new ArrayList<>()).add(id);
            }
        }
        return map;
    }

    private static String resolveModDisplayName(String modId, boolean checkModList) {
        if (checkModList) {
            try {
                ModList list = ModList.get();
                if (list != null) {
                    Optional<? extends ModContainer> c = list.getModContainerById(modId);
                    if (c.isPresent()) {
                        String name = c.get().getModInfo().getDisplayName();
                        if (name != null && !name.isBlank()) {
                            return name;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return COMPAT_MOD_NAMES.getOrDefault(modId, modId);
    }

    private static String resolveModVersion(String modId) {
        try {
            ModList list = ModList.get();
            if (list != null) {
                Optional<? extends ModContainer> c = list.getModContainerById(modId);
                if (c.isPresent()) {
                    return c.get().getModInfo().getVersion().toString();
                }
            }
        } catch (Throwable ignored) {
        }
        String early = TickRustMixinPlugin.getModVersionEarly(modId);
        return early == null ? "" : early;
    }

    private static String governorOverlapWarningText(Predicate<String> modChecker) {
        List<String> mods = new ArrayList<>(4);
        if (modChecker.test("immersive_optimization")) {
            mods.add("Immersive Optimization");
        }
        if (modChecker.test("servercore")) {
            mods.add("ServerCore");
        }
        if (modChecker.test("doespotatotick")) {
            mods.add("DoesPotatoTick");
        }
        if (modChecker.test("collections_of_optimizations")) {
            mods.add("Collections of Optimizations");
        }
        return String.join(" + ", mods);
    }

    private static void applyCurrentCustomTuning(boolean specLoaded) {
        if (specLoaded) {
            RuntimeFlags.setGovernorTuning(
                    TickRustCommonConfig.GOVERNOR_TARGET_MSPT.get(),
                    TickRustCommonConfig.GOVERNOR_TIER2_START_MS.get(),
                    TickRustCommonConfig.GOVERNOR_TIER3_START_MS.get(),
                    TickRustCommonConfig.GOVERNOR_HARD_CAP_MS.get(),
                    TickRustCommonConfig.GOVERNOR_MAX_STRIDE.get()
            );
        }
    }

    private static Component formatGovernorProfile(GovernorProfile profile) {
        return switch (profile) {
            case BALANCED -> Component.translatable("tickrust.config.governor.profile.balanced");
            case LOW_END -> Component.translatable("tickrust.config.governor.profile.low_end");
            case HIGH_END -> Component.translatable("tickrust.config.governor.profile.high_end");
            case CUSTOM -> Component.translatable("tickrust.config.governor.profile.custom");
        };
    }

    private static OptionDescription describeGovernorProfile(GovernorProfile profile) {
        return switch (profile) {
            case BALANCED -> OptionDescription.of(Component.translatable("tickrust.config.governor.profile.balanced.desc"));
            case LOW_END -> OptionDescription.of(Component.translatable("tickrust.config.governor.profile.low_end.desc"));
            case HIGH_END -> OptionDescription.of(Component.translatable("tickrust.config.governor.profile.high_end.desc"));
            case CUSTOM -> OptionDescription.of(Component.translatable("tickrust.config.governor.profile.custom.desc"));
        };
    }

    private static Component formatLogLevel(TickRustLogLevel level) {
        return switch (level) {
            case NORMAL -> Component.translatable("tickrust.config.log_level.normal");
            case DEBUG -> Component.translatable("tickrust.config.log_level.debug");
            case VERBOSE -> Component.translatable("tickrust.config.log_level.verbose");
        };
    }

    private static OptionDescription describeLogLevel(TickRustLogLevel level) {
        return switch (level) {
            case NORMAL -> OptionDescription.of(Component.translatable("tickrust.config.log_level.normal.desc"));
            case DEBUG -> OptionDescription.of(Component.translatable("tickrust.config.log_level.debug.desc"));
            case VERBOSE -> OptionDescription.of(Component.translatable("tickrust.config.log_level.verbose.desc"));
        };
    }

    private static Map<String, String> createCompatModNames() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("hbm", "HBM Continuum");
        m.put("golemcore", "GolemCore");
        m.put("ntmspace", "NTM: Space");
        m.put("pipesnphysics", "PipesNPhysics");
        m.put("nuclear_radiation", "NuclearRadiation");
        m.put("adpother", "AdPother");
        m.put("adchimneys", "AdChimneys");
        m.put("smog", "Smog");
        m.put("flowing_fluids", "Flowing Fluids");
        m.put("fluid", "Create: Fluid");
        m.put("create", "Create");
        m.put("createoxidized", "Create: Oxidized");
        m.put("sable", "Sable");
        m.put("sable_player_ragdoll", "Sable Player Ragdoll");
        m.put("hydrakernel", "HydraKernel");
        m.put("sarosslopes", "Saro's Slopes");
        m.put("cable_facades", "Cable Facades");
        m.put("mekanism", "Mekanism");
        m.put("modern_industrialization", "Modern Industrialization");
        m.put("ad_astra", "Ad Astra");
        m.put("xnet", "XNet");
        m.put("nuclearcraftneohaul", "NuclearCraft: Neohaul");
        m.put("spore", "Fungal Infection: Spore");
        m.put("born_in_chaos_v1", "Born in Chaos");
        m.put("burnt", "Burnt");
        m.put("sereneseasons", "Serene Seasons");
        m.put("regrowth", "Regrowth");
        m.put("bioforge", "BioForge");
        m.put("villagerguardgunners", "Villager Guard Gunners");
        m.put("zombieawareness", "Zombie Awareness");
        m.put("rats", "Rats");
        m.put("fastleafdecay", "Fast Leaf Decay");
        m.put("treeharvester", "Tree Harvester");
        m.put("doespotatotick", "DoesPotatoTick");
        m.put("mowziesmobs", "Mowzie's Mobs");
        m.put("divinerpg", "DivineRPG");
        m.put("ragdoll_reactions", "Ragdoll Reactions");
        return m;
    }
}
