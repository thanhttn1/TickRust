package me.thanhtnt2.tickrust.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.api.TickRustMetricsSnapshot;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustCommonConfig;
import me.thanhtnt2.tickrust.config.TickRustLogLevel;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.config.TickRustStartupConfig;
import me.thanhtnt2.tickrust.core.CoreBlockEntityClusterEngine;
import me.thanhtnt2.tickrust.core.CoreMsptGovernor;
import me.thanhtnt2.tickrust.core.TickRustDiagnostics;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.PinnedDirectBuffer;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.List;

public final class TickRustCommand {
    private static final SuggestionProvider<CommandSourceStack> MODULE_SUGGESTIONS = (ctx, builder) -> {
        builder.suggest("all");
        for (TickRustModuleId id : TickRustModuleId.ALL) {
            builder.suggest(id.key());
        }
        return builder.buildFuture();
    };

    private static final SuggestionProvider<CommandSourceStack> STATE_SUGGESTIONS = (ctx, builder) -> {
        builder.suggest("on");
        builder.suggest("off");
        builder.suggest("true");
        builder.suggest("false");
        return builder.buildFuture();
    };

    private static final SuggestionProvider<CommandSourceStack> LOG_LEVEL_SUGGESTIONS = (ctx, builder) -> {
        builder.suggest("normal");
        builder.suggest("debug");
        builder.suggest("verbose");
        return builder.buildFuture();
    };

    private TickRustCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("tickrust")
                .requires(src -> src.hasPermission(2))
                .then(Commands.literal("status").executes(ctx -> {
                    TickRustMetricsSnapshot m = TickRustNative.snapshotMetrics();
                    CoreMsptGovernor.GovernorSnapshot gov = CoreMsptGovernor.snapshot();
                    long rustKiB = TickRustNative.nativeArenaBytesEstimate() / 1024L;
                    long pinKiB = PinnedDirectBuffer.totalPinnedBytes() / 1024L;
                    long poolKiB = DirectBufferPool.pooledBytesEstimate() / 1024L;
                    String ecoTag = buildEcoTag();
                    String msg = String.format(
                            "[TickRust %s] Native=%s (%s ABI=%d AVX2=%s) | Threads=%d | Handles=%d | OffHeap=%dKiB (R=%d P=%d B=%d) | Gov=%s(%s %.1fms) | Log=%s | Panics=%d | Modules=%d/%d%s",
                            TickRust.VERSION,
                            m.nativeStatus(),
                            m.platform(),
                            m.abiVersion(),
                            m.hasAvx2(),
                            m.configuredWorkerThreads(),
                            m.activeNativeHandles(),
                            rustKiB + pinKiB + poolKiB,
                            rustKiB,
                            pinKiB,
                            poolKiB,
                            gov.enabled() ? "ON" : "OFF",
                            gov.pressureName(),
                            gov.ewmaMspt(),
                            RuntimeFlags.getLogLevel(),
                            m.caughtRustPanics(),
                            m.enabledRuntimeModules(),
                            m.totalModules(),
                            ecoTag
                    );
                    ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                    return 1;
                }))
                .then(Commands.literal("mode")
                        .requires(src -> src.hasPermission(3))
                        .then(Commands.literal("native").executes(ctx -> {
                            RuntimeFlags.setNativeEnabled(true);
                            NativeBridgeLoader.init();
                            if (TickRustCommonConfig.SPEC.isLoaded()) {
                                TickRustCommonConfig.NATIVE_ENABLED.set(true);
                                TickRustCommonConfig.SPEC.save();
                            }
                            ctx.getSource().sendSuccess(() -> Component.literal("[TickRust] Native mode enabled (" + NativeBridgeLoader.status() + ")."), false);
                            return 1;
                        }))
                        .then(Commands.literal("java").executes(ctx -> {
                            RuntimeFlags.setNativeEnabled(false);
                            if (TickRustCommonConfig.SPEC.isLoaded()) {
                                TickRustCommonConfig.NATIVE_ENABLED.set(false);
                                TickRustCommonConfig.SPEC.save();
                            }
                            ctx.getSource().sendSuccess(() -> Component.literal("[TickRust] Switched to Pure-Java fallback mode."), false);
                            return 1;
                        })))
                .then(Commands.literal("loglevel")
                        .requires(src -> src.hasPermission(3))
                        .then(Commands.argument("level", StringArgumentType.word())
                                .suggests(LOG_LEVEL_SUGGESTIONS)
                                .executes(ctx -> {
                                    String raw = StringArgumentType.getString(ctx, "level");
                                    TickRustLogLevel level = TickRustLogLevel.parse(raw);
                                    if (level == null) {
                                        ctx.getSource().sendFailure(Component.literal("[TickRust] Unknown log level: " + raw + " (use normal|debug|verbose)"));
                                        return 0;
                                    }
                                    RuntimeFlags.setLogLevel(level);
                                    TickRustStartupConfig.get().setLogLevel(level);
                                    TickRustStartupConfig.get().saveQuietly();
                                    if (TickRustCommonConfig.SPEC.isLoaded()) {
                                        TickRustCommonConfig.LOG_LEVEL.set(level);
                                        TickRustCommonConfig.DEBUG_LOGGING.set(level != TickRustLogLevel.NORMAL);
                                        TickRustCommonConfig.SPEC.save();
                                    }
                                    ctx.getSource().sendSuccess(() -> Component.literal("[TickRust] Log level -> " + level.name()), false);
                                    return 1;
                                })))
                .then(Commands.literal("diag")
                        .executes(ctx -> {
                            for (String line : TickRustDiagnostics.buildCompactChatLines()) {
                                ctx.getSource().sendSuccess(() -> Component.literal(line), false);
                            }
                            return 1;
                        })
                        .then(Commands.literal("dump")
                                .requires(src -> src.hasPermission(3))
                                .executes(ctx -> {
                                    for (String line : TickRustDiagnostics.buildCompactChatLines()) {
                                        ctx.getSource().sendSuccess(() -> Component.literal(line), false);
                                    }
                                    Path dumped = TickRustDiagnostics.dumpDiagnosticsReport();
                                    if (dumped != null) {
                                        ctx.getSource().sendSuccess(() -> Component.literal("[TickRust] Full diagnostic report written to: " + dumped), false);
                                    } else {
                                        ctx.getSource().sendFailure(Component.literal("[TickRust] Failed to write diagnostic report."));
                                        return 0;
                                    }
                                    return 1;
                                })))
                .then(Commands.literal("profile")
                        .requires(src -> src.hasPermission(3))
                        .executes(ctx -> startProfileCommand(ctx.getSource(), 15))
                        .then(Commands.literal("stop").executes(ctx -> {
                            CoreBlockEntityClusterEngine.ProfileCompletion done = CoreBlockEntityClusterEngine.stopProfile();
                            if (done == null) {
                                ctx.getSource().sendFailure(Component.literal("[TickRust] No active profile session."));
                                return 0;
                            }
                            sendProfileSummary(ctx.getSource(), done);
                            return 1;
                        }))
                        .then(Commands.argument("seconds", IntegerArgumentType.integer(1, 300))
                                .executes(ctx -> startProfileCommand(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "seconds")))))
                .then(Commands.literal("toggle")
                        .requires(src -> src.hasPermission(3))
                        .then(Commands.argument("module", StringArgumentType.word())
                                .suggests(MODULE_SUGGESTIONS)
                                .then(Commands.argument("state", StringArgumentType.word())
                                        .suggests(STATE_SUGGESTIONS)
                                        .executes(ctx -> {
                                            String modKey = StringArgumentType.getString(ctx, "module");
                                            String stateStr = StringArgumentType.getString(ctx, "state");
                                            Boolean parsedState = parseToggleState(stateStr);
                                            if (parsedState == null) {
                                                ctx.getSource().sendFailure(Component.literal(
                                                        "[TickRust] Invalid toggle state '" + stateStr + "' (expected on|off|true|false)."));
                                                return 0;
                                            }
                                            boolean on = parsedState;
                                            if ("all".equalsIgnoreCase(modKey)) {
                                                RuntimeFlags.setMasterEnabled(on);
                                                TickRustStartupConfig.get().setMasterEnabled(on);
                                                TickRustStartupConfig.get().saveQuietly();
                                                if (TickRustCommonConfig.SPEC.isLoaded()) {
                                                    TickRustCommonConfig.MASTER_ENABLED.set(on);
                                                    TickRustCommonConfig.SPEC.save();
                                                }
                                                ctx.getSource().sendSuccess(() -> Component.literal("[TickRust] Master switch -> " + (on ? "ON" : "OFF (true disabled)")), false);
                                                return 1;
                                            }
                                            TickRustModuleId id = TickRustModuleId.byKey(modKey);
                                            if (id == null) {
                                                ctx.getSource().sendFailure(Component.literal("[TickRust] Unknown module: " + modKey));
                                                return 0;
                                            }
                                            RuntimeFlags.setModuleEnabled(id, on);
                                            TickRustStartupConfig.get().setModuleMixinEnabled(id, on);
                                            TickRustStartupConfig.get().saveQuietly();
                                            if (TickRustCommonConfig.SPEC.isLoaded()) {
                                                var val = TickRustCommonConfig.MODULE_VALUES.get(id);
                                                if (val != null) {
                                                    val.set(on);
                                                    TickRustCommonConfig.SPEC.save();
                                                }
                                            }
                                            ctx.getSource().sendSuccess(() -> Component.literal("[TickRust] Module " + id.key() + " -> " + (on ? "ON" : "OFF (true disabled)")), false);
                                            return 1;
                                        }))))
                .then(Commands.literal("top")
                        .executes(ctx -> executeTop(ctx.getSource(), 10))
                        .then(Commands.argument("n", IntegerArgumentType.integer(1, 50))
                                .executes(ctx -> executeTop(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "n")))))
                .then(Commands.literal("bench").executes(ctx -> {
                    long t0 = System.nanoTime();
                    int sum = 0;
                    boolean nativeOn = NativeBridgeLoader.isNativeActive();
                    for (int i = 0; i < 10_000; i++) {
                        sum += nativeOn ? TickRustNative.nativeSelfTestAdd(i, 1) : (i + 1);
                    }
                    long elapsedUs = (System.nanoTime() - t0) / 1000L;
                    final int finalSum = sum;
                    ctx.getSource().sendSuccess(() -> Component.literal(
                            String.format("[TickRust] Bench 10k calls (native=%s): %d us (checksum=%d)", nativeOn, elapsedUs, finalSum)
                    ), false);
                    return 1;
                })));
    }

    public static Boolean parseToggleState(String raw) {
        if (raw == null) {
            return null;
        }
        if ("on".equalsIgnoreCase(raw) || "true".equalsIgnoreCase(raw)) {
            return Boolean.TRUE;
        }
        if ("off".equalsIgnoreCase(raw) || "false".equalsIgnoreCase(raw)) {
            return Boolean.FALSE;
        }
        return null;
    }

    private static String buildEcoTag() {
        StringBuilder sb = null;
        if (TickRustModuleId.isModLoadedSafe("lithium")) {
            sb = appendEco(sb, "Lithium");
        }
        if (TickRustModuleId.isModLoadedSafe("c2me")) {
            sb = appendEco(sb, "C2ME");
        }
        if (TickRustModuleId.isModLoadedSafe("doespotatotick")) {
            sb = appendEco(sb, "DoesPotatoTick");
        }
        return sb == null ? "" : " | Eco=[" + sb + "]";
    }

    private static StringBuilder appendEco(StringBuilder sb, String name) {
        if (sb == null) {
            return new StringBuilder(name);
        }
        return sb.append(',').append(name);
    }

    private static int startProfileCommand(CommandSourceStack source, int seconds) {
        boolean started = CoreBlockEntityClusterEngine.startProfile(seconds, completion -> sendProfileSummary(source, completion));
        if (!started) {
            source.sendFailure(Component.literal("[TickRust] Profile already running (use /tickrust profile stop)."));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("[TickRust] Started live Pure-Java BE/HDR profiler for " + seconds + "s..."), false);
        return 1;
    }

    private static void sendProfileSummary(CommandSourceStack source, CoreBlockEntityClusterEngine.ProfileCompletion done) {
        double tps = done.durationSeconds() > 0.0 ? done.ticksSampled() / done.durationSeconds() : 0.0;
        source.sendSuccess(() -> Component.literal(String.format(
                "[TickRust] Profile complete: %d ticks in %.2fs (%.1f TPS)",
                done.ticksSampled(), done.durationSeconds(), tps)), false);
        List<CoreBlockEntityClusterEngine.ProfileEntry> bes = done.topBlockEntities();
        int limit = Math.min(8, bes.size());
        for (int i = 0; i < limit; i++) {
            CoreBlockEntityClusterEngine.ProfileEntry e = bes.get(i);
            int rank = i + 1;
            source.sendSuccess(() -> Component.literal(String.format(
                    "  #%d %s — total=%.2fms avg=%.2fus max=%.2fus (n=%d)",
                    rank, e.name(), e.totalMs(), e.avgUs(), e.maxUs(), e.count())), false);
        }
        if (done.dumpPath() != null) {
            source.sendSuccess(() -> Component.literal("[TickRust] Full profile exported to: " + done.dumpPath()), false);
        }
    }

    private static int executeTop(CommandSourceStack source, int limit) {
        List<String> lines = CoreBlockEntityClusterEngine.topReportLines(limit);
        source.sendSuccess(() -> Component.literal("[TickRust] Top Tick Timings (top " + limit + "):"), false);
        for (String line : lines) {
            source.sendSuccess(() -> Component.literal("  " + line), false);
        }
        return 1;
    }
}
