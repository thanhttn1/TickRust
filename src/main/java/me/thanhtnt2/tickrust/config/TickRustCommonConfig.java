package me.thanhtnt2.tickrust.config;

import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.EnumMap;

public final class TickRustCommonConfig {
    public static final ModConfigSpec SPEC;

    public static final ModConfigSpec.BooleanValue MASTER_ENABLED;
    public static final ModConfigSpec.BooleanValue NATIVE_ENABLED;
    public static final ModConfigSpec.IntValue RUST_WORKER_THREADS;
    public static final ModConfigSpec.IntValue MAX_OFFHEAP_BUFFER_MB;
    public static final ModConfigSpec.BooleanValue TELEMETRY_ENABLED;
    public static final ModConfigSpec.BooleanValue DEBUG_LOGGING;

    public static final EnumMap<TickRustModuleId, ModConfigSpec.BooleanValue> MODULE_VALUES =
            new EnumMap<>(TickRustModuleId.class);

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();

        b.comment("General hardware and bridge settings tuned for 4-core CPUs (i5-7300HQ) & 8 GB RAM.")
                .push("general");
        MASTER_ENABLED = b.comment("Master runtime kill-switch for ALL TickRust optimizations. Setting false immediately restores 100% vanilla/mod behavior.")
                .define("masterEnabled", true);
        NATIVE_ENABLED = b.comment("Use Rust native library (tickrust_native). Disable to force Pure-Java fallback mode for A/B benchmarking.")
                .define("nativeEnabled", true);
        RUST_WORKER_THREADS = b.comment("Maximum Rust burst worker threads (0 = auto: 1 on <=4-core CPUs, 2 on 5..8 cores; avoids ForgeRust/MC thread contention).")
                .defineInRange("rustWorkerThreads", 0, 0, 8);
        MAX_OFFHEAP_BUFFER_MB = b.comment("Maximum pooled off-heap DirectByteBuffer cache in MiB (default 16 MiB for 8 GB RAM systems).")
                .defineInRange("maxOffheapBufferMb", 16, 4, 64);
        TELEMETRY_ENABLED = b.comment("Enable low-overhead nanosecond BlockEntity telemetry (/tickrust top).")
                .define("telemetryEnabled", true);
        DEBUG_LOGGING = b.comment("Verbose diagnostic logs for Mixin stand-down, native extraction, and live toggles.")
                .define("debugLogging", false);
        b.pop();

        String[] categories = new String[]{"core", "hbm", "ntmspace", "industrial", "mobs"};
        for (String cat : categories) {
            b.push(cat);
            for (TickRustModuleId id : TickRustModuleId.ALL) {
                if (cat.equals(id.category())) {
                    MODULE_VALUES.put(id, b.comment(id.displayName()).define(id.key(), id.defaultEnabled()));
                }
            }
            b.pop();
        }

        SPEC = b.build();
    }

    private TickRustCommonConfig() {
    }

    public static void bakeToRuntimeFlags() {
        if (!SPEC.isLoaded()) {
            return;
        }
        RuntimeFlags.setRustWorkerThreads(RUST_WORKER_THREADS.get());
        RuntimeFlags.setMaxOffheapBufferMb(MAX_OFFHEAP_BUFFER_MB.get());
        RuntimeFlags.setTelemetryEnabled(TELEMETRY_ENABLED.get());
        RuntimeFlags.setDebugLogging(DEBUG_LOGGING.get());
        RuntimeFlags.setNativeEnabled(NATIVE_ENABLED.get());
        for (TickRustModuleId id : TickRustModuleId.ALL) {
            ModConfigSpec.BooleanValue val = MODULE_VALUES.get(id);
            if (val != null) {
                RuntimeFlags.setModuleEnabled(id, val.get());
            }
        }
        RuntimeFlags.setMasterEnabled(MASTER_ENABLED.get());
        TickRustNative.configurePoolSafe(RuntimeFlags.getRustWorkerThreads());
    }
}
