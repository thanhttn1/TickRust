package me.thanhtnt2.tickrust.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import me.thanhtnt2.tickrust.api.TickRustMetricsSnapshot;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustCommonConfig;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.config.TickRustStartupConfig;
import me.thanhtnt2.tickrust.core.CoreBlockEntityClusterEngine;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

public final class TickRustCommand {
    private TickRustCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("tickrust")
                .requires(src -> src.hasPermission(2))
                .then(Commands.literal("status").executes(ctx -> {
                    TickRustMetricsSnapshot m = TickRustNative.snapshotMetrics();
                    String msg = String.format(
                            "[TickRust] Status=%s | Platform=%s | ABI=%d | AVX2=%s | Threads=%d | Handles=%d | OffHeap=%d KiB | Panics=%d | Modules=%d/%d",
                            m.nativeStatus(),
                            m.platform(),
                            m.abiVersion(),
                            m.hasAvx2(),
                            m.configuredWorkerThreads(),
                            m.activeNativeHandles(),
                            m.estimatedOffheapBytes() / 1024L,
                            m.caughtRustPanics(),
                            m.enabledRuntimeModules(),
                            m.totalModules()
                    );
                    ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                    return 1;
                }))
                .then(Commands.literal("mode")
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
                .then(Commands.literal("toggle")
                        .then(Commands.argument("module", StringArgumentType.word())
                                .then(Commands.argument("state", StringArgumentType.word())
                                        .executes(ctx -> {
                                            String modKey = StringArgumentType.getString(ctx, "module");
                                            String stateStr = StringArgumentType.getString(ctx, "state");
                                            boolean on = "on".equalsIgnoreCase(stateStr) || "true".equalsIgnoreCase(stateStr);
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
                .then(Commands.literal("top").executes(ctx -> {
                    var lines = CoreBlockEntityClusterEngine.topReportLines(10);
                    ctx.getSource().sendSuccess(() -> Component.literal("[TickRust] Top Tick Timings:"), false);
                    for (String line : lines) {
                        ctx.getSource().sendSuccess(() -> Component.literal("  " + line), false);
                    }
                    return 1;
                }))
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
}
