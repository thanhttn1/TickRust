package me.thanhtnt2.tickrust.config;

import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.EnumMap;
import java.util.List;

public final class TickRustCommonConfig {
    public static final ModConfigSpec SPEC;

    public static final ModConfigSpec.BooleanValue MASTER_ENABLED;
    public static final ModConfigSpec.BooleanValue NATIVE_ENABLED;
    public static final ModConfigSpec.IntValue RUST_WORKER_THREADS;
    public static final ModConfigSpec.IntValue MAX_OFFHEAP_BUFFER_MB;
    public static final ModConfigSpec.BooleanValue TELEMETRY_ENABLED;
    public static final ModConfigSpec.BooleanValue AUTO_DUMP_PROFILE;
    public static final ModConfigSpec.EnumValue<TickRustLogLevel> LOG_LEVEL;
    public static final ModConfigSpec.BooleanValue DEBUG_LOGGING;

    public static final ModConfigSpec.EnumValue<GovernorProfile> GOVERNOR_PROFILE;
    public static final ModConfigSpec.DoubleValue GOVERNOR_TARGET_MSPT;
    public static final ModConfigSpec.DoubleValue GOVERNOR_TIER2_START_MS;
    public static final ModConfigSpec.DoubleValue GOVERNOR_TIER3_START_MS;
    public static final ModConfigSpec.DoubleValue GOVERNOR_HARD_CAP_MS;
    public static final ModConfigSpec.IntValue GOVERNOR_MAX_STRIDE;
    public static final ModConfigSpec.IntValue GOVERNOR_CLOSE_PLAYER_RADIUS;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> GOVERNOR_CUSTOM_ALLOWLIST;

    public static final EnumMap<TickRustModuleId, ModConfigSpec.BooleanValue> MODULE_VALUES =
            new EnumMap<>(TickRustModuleId.class);

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();

        b.comment("General runtime, native bridge, logging and off-heap memory settings.")
                .push("general");
        MASTER_ENABLED = b.comment("Master runtime kill-switch for ALL TickRust optimizations. Setting false restores 100% vanilla/mod behavior.")
                .define("masterEnabled", true);
        NATIVE_ENABLED = b.comment("Use Rust native library (tickrust_native). Disable to force Pure-Java fallback mode for A/B benchmarking.")
                .define("nativeEnabled", true);
        RUST_WORKER_THREADS = b.comment("Maximum Rust burst worker threads (0 = auto: 1 on <=4-core CPUs, 2 on 5..8 cores, 3..4 on high-core servers).")
                .defineInRange("rustWorkerThreads", 0, 0, 8);
        MAX_OFFHEAP_BUFFER_MB = b.comment("Maximum off-heap DirectByteBuffer cache in MiB (default 16 MiB).")
                .defineInRange("maxOffheapBufferMb", 16, 4, 64);
        TELEMETRY_ENABLED = b.comment("Enable low-overhead nanosecond telemetry & HDR latency histograms (/tickrust diag, /tickrust top, /tickrust profile).")
                .define("telemetryEnabled", true);
        AUTO_DUMP_PROFILE = b.comment("Automatically export completed /tickrust profile reports to logs/tickrust/.")
                .define("autoDumpProfile", true);
        LOG_LEVEL = b.comment("Logging verbosity: NORMAL (default), DEBUG (mixin/lifecycle/governor transitions), VERBOSE (fallbacks/evictions).")
                .defineEnum("logLevel", TickRustLogLevel.NORMAL);
        DEBUG_LOGGING = b.comment("Legacy flag migrated to logLevel=DEBUG when true.")
                .define("debugLogging", false);
        b.pop();

        b.comment("Opt-in Adaptive MSPT Governor (OFF by default via core.core_adaptive_mspt_governor).")
                .push("governor");
        GOVERNOR_PROFILE = b.comment("Preset profile: BALANCED, LOW_END, HIGH_END, or CUSTOM (uses manual thresholds below).")
                .defineEnum("governorProfile", GovernorProfile.BALANCED);
        GOVERNOR_TARGET_MSPT = b.comment("Target server MSPT budget in milliseconds (used when governorProfile=CUSTOM).")
                .defineInRange("governorTargetMspt", 44.0, 30.0, 50.0);
        GOVERNOR_TIER2_START_MS = b.comment("MSPT threshold to start gentle Tier-2 DRR pacing (used when governorProfile=CUSTOM).")
                .defineInRange("governorTier2StartMs", 38.0, 20.0, 48.0);
        GOVERNOR_TIER3_START_MS = b.comment("MSPT threshold to start Tier-3 throttling (used when governorProfile=CUSTOM).")
                .defineInRange("governorTier3StartMs", 46.0, 25.0, 49.5);
        GOVERNOR_HARD_CAP_MS = b.comment("Hard MSPT ceiling entering EMERGENCY pacing (used when governorProfile=CUSTOM).")
                .defineInRange("governorHardCapMs", 48.0, 35.0, 50.0);
        GOVERNOR_MAX_STRIDE = b.comment("Maximum DRR tick stride divisor (1..8, used when governorProfile=CUSTOM).")
                .defineInRange("governorMaxStride", 3, 1, 8);
        GOVERNOR_CLOSE_PLAYER_RADIUS = b.comment("BlockEntities and Entities within this distance (blocks) of any player are Tier-0 protected.")
                .defineInRange("governorClosePlayerRadius", 24, 8, 64);
        GOVERNOR_CUSTOM_ALLOWLIST = b.comment("Extra registry IDs, class prefixes, or lowercase keywords that are NEVER throttled by the Governor.")
                .defineListAllowEmpty("governorCustomAllowlist", List::of, () -> "", o -> o instanceof String);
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
        RuntimeFlags.setAutoDumpProfile(AUTO_DUMP_PROFILE.get());

        TickRustLogLevel level = LOG_LEVEL.get();
        if (level == TickRustLogLevel.NORMAL && DEBUG_LOGGING.get()) {
            level = TickRustLogLevel.DEBUG;
        }
        RuntimeFlags.setLogLevel(level);
        TickRustStartupConfig startup = TickRustStartupConfig.get();
        if (startup.getLogLevel() != level) {
            startup.setLogLevel(level);
            startup.saveQuietly();
        }

        GovernorProfile profile = GOVERNOR_PROFILE.get();
        RuntimeFlags.setGovernorProfile(profile);
        if (profile.isCustom()) {
            RuntimeFlags.setGovernorTuning(
                    GOVERNOR_TARGET_MSPT.get(),
                    GOVERNOR_TIER2_START_MS.get(),
                    GOVERNOR_TIER3_START_MS.get(),
                    GOVERNOR_HARD_CAP_MS.get(),
                    GOVERNOR_MAX_STRIDE.get()
            );
        }
        RuntimeFlags.setGovernorClosePlayerRadius(GOVERNOR_CLOSE_PLAYER_RADIUS.get());
        RuntimeFlags.setGovernorCustomAllowlist(GOVERNOR_CUSTOM_ALLOWLIST.get());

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
