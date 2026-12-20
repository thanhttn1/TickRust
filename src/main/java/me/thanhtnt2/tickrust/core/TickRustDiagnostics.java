package me.thanhtnt2.tickrust.core;

import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.api.TickRustMetricsSnapshot;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.PinnedDirectBuffer;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class TickRustDiagnostics {
    private static final Logger LOGGER = LoggerFactory.getLogger("TickRust/Diag");
    private static final DateTimeFormatter FILE_TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private TickRustDiagnostics() {
    }

    public static String buildDiagnosticsReport() {
        TickRustMetricsSnapshot m = TickRustNative.snapshotMetrics();
        CoreMsptGovernor.GovernorSnapshot gov = CoreMsptGovernor.snapshot();
        long rustBytes = TickRustNative.nativeArenaBytesEstimate();
        long pinnedBytes = PinnedDirectBuffer.totalPinnedBytes();
        long pooledBytes = DirectBufferPool.pooledBytesEstimate();

        StringBuilder sb = new StringBuilder(4096);
        sb.append("=== TickRust ").append(TickRust.VERSION).append(" Diagnostic Report ===\n");
        sb.append("Timestamp: ").append(LocalDateTime.now()).append("\n");
        sb.append("Log Level: ").append(RuntimeFlags.getLogLevel()).append(" | Master: ")
                .append(RuntimeFlags.isMasterEnabled() ? "ON" : "OFF").append("\n\n");

        sb.append("[Native Engine]\n");
        sb.append(String.format("  Status=%s | Platform=%s | ABI=%d | AVX2=%s | SSE4.2=%s\n",
                m.nativeStatus(), m.platform(), m.abiVersion(), m.hasAvx2(), m.hasSse42()));
        sb.append(String.format("  BurstThreads=%d | ActiveHandles=%d | CaughtPanics=%d\n",
                m.configuredWorkerThreads(), m.activeNativeHandles(), m.caughtRustPanics()));
        if (!NativeBridgeLoader.failureReason().isEmpty()) {
            sb.append("  FailureReason: ").append(NativeBridgeLoader.failureReason()).append("\n");
        }
        sb.append(String.format("  OffHeap Split: RustArena=%d KiB | JavaPinned=%d KiB | JavaPooled=%d KiB | Total=%d KiB\n\n",
                rustBytes / 1024L, pinnedBytes / 1024L, pooledBytes / 1024L, (rustBytes + pinnedBytes + pooledBytes) / 1024L));

        sb.append("[Adaptive MSPT Governor (Pure Java)]\n");
        sb.append(String.format("  Enabled=%s | Profile=%s | Pressure=%s | EWMA=%.2f ms | P95=%.2f ms\n",
                gov.enabled() ? "ON" : "OFF", RuntimeFlags.getGovernorProfile(), gov.pressureName(),
                gov.ewmaMspt(), gov.p95Mspt()));
        sb.append(String.format("  Budget: target=%.1fms t2=%.1fms t3=%.1fms hardCap=%.1fms maxStride=%d closeRadius=%d\n",
                RuntimeFlags.getGovernorTargetMspt(), RuntimeFlags.getGovernorTier2StartMs(),
                RuntimeFlags.getGovernorTier3StartMs(), RuntimeFlags.getGovernorHardCapMs(),
                RuntimeFlags.getGovernorMaxStride(), RuntimeFlags.getGovernorClosePlayerRadius()));
        sb.append(String.format("  Strides: T2(std)=1/%d T3(far)=1/%d | Throttled BE=%d Entity=%d | Protected Tier-0=%d\n\n",
                gov.tier2Stride(), gov.tier3Stride(),
                gov.throttledBeTicks(), gov.throttledEntityTicks(), gov.protectedTier0Ticks()));

        sb.append("[Core Module Telemetry & Pure-Java HDR Latency]\n");
        List<CoreBlockEntityClusterEngine.ModuleStats> stats = CoreBlockEntityClusterEngine.snapshotModuleStats();
        if (stats.isEmpty()) {
            sb.append("  (No module samples recorded yet)\n");
        } else {
            for (CoreBlockEntityClusterEngine.ModuleStats s : stats) {
                sb.append(String.format(
                        "  %-30s calls=%-8d hit=%-8d fb=%-6d skip=%-6d p50=%.1fus p95=%.1fus p99=%.1fus max=%.1fus\n",
                        s.module().key(), s.calls(), s.nativeHits(), s.javaFallbacks(), s.skips(),
                        s.p50Ns() / 1000.0, s.p95Ns() / 1000.0, s.p99Ns() / 1000.0,
                        Math.max(s.maxNs(), s.hdrMaxNs()) / 1000.0));
            }
        }
        sb.append("\n");

        appendEcosystemStatus(sb);
        appendCompatModuleStatus(sb);

        List<String> warnings = collectWarnings();
        if (!warnings.isEmpty()) {
            sb.append("[Warnings & Coexistence Notes]\n");
            for (String w : warnings) {
                sb.append("  ! ").append(w).append("\n");
            }
            sb.append("\n");
        }

        return sb.toString();
    }

    public static String buildProfileReport(
            int ticksSampled,
            double durationSeconds,
            List<CoreBlockEntityClusterEngine.ProfileEntry> topBes
    ) {
        StringBuilder sb = new StringBuilder(4096);
        sb.append("=== TickRust ").append(TickRust.VERSION).append(" Live Profile Report ===\n");
        sb.append(String.format("Timestamp: %s | Duration: %.2fs | Ticks: %d (%.1f TPS)\n\n",
                LocalDateTime.now(), durationSeconds, ticksSampled,
                durationSeconds > 0.0 ? ticksSampled / durationSeconds : 0.0));

        sb.append("[Top BlockEntity Types]\n");
        if (topBes.isEmpty()) {
            sb.append("  (No BlockEntity ticks sampled)\n");
        } else {
            for (int i = 0; i < topBes.size(); i++) {
                CoreBlockEntityClusterEngine.ProfileEntry e = topBes.get(i);
                sb.append(String.format("  #%-2d %-44s total=%7.2fms  avg=%6.2fus  max=%7.2fus  n=%d\n",
                        i + 1, e.name(), e.totalMs(), e.avgUs(), e.maxUs(), e.count()));
            }
        }
        sb.append("\n");

        sb.append(buildDiagnosticsReport());
        return sb.toString();
    }

    public static List<String> buildCompactChatLines() {
        TickRustMetricsSnapshot m = TickRustNative.snapshotMetrics();
        CoreMsptGovernor.GovernorSnapshot gov = CoreMsptGovernor.snapshot();
        long rustKiB = TickRustNative.nativeArenaBytesEstimate() / 1024L;
        long pinnedKiB = PinnedDirectBuffer.totalPinnedBytes() / 1024L;
        long pooledKiB = DirectBufferPool.pooledBytesEstimate() / 1024L;

        List<String> lines = new ArrayList<>();
        lines.add(String.format("[TickRust %s] Native=%s (%s ABI=%d AVX2=%s) | OffHeap=%dKiB (Rust=%d Pin=%d Pool=%d)",
                TickRust.VERSION, m.nativeStatus(), m.platform(), m.abiVersion(), m.hasAvx2(),
                rustKiB + pinnedKiB + pooledKiB, rustKiB, pinnedKiB, pooledKiB));
        lines.add(String.format("  Governor=%s (%s, %s, EWMA=%.2fms P95=%.2fms T2(std)=1/%d T3(far)=1/%d | Skipped BE=%d Ent=%d T0=%d)",
                gov.enabled() ? "ON" : "OFF", RuntimeFlags.getGovernorProfile(), gov.pressureName(),
                gov.ewmaMspt(), gov.p95Mspt(), gov.tier2Stride(), gov.tier3Stride(),
                gov.throttledBeTicks(), gov.throttledEntityTicks(), gov.protectedTier0Ticks()));
        lines.add(String.format("  Modules=%d/%d active | LogLevel=%s | Handles=%d | Panics=%d",
                m.enabledRuntimeModules(), m.totalModules(), RuntimeFlags.getLogLevel(),
                m.activeNativeHandles(), m.caughtRustPanics()));
        List<CoreBlockEntityClusterEngine.ModuleStats> stats = CoreBlockEntityClusterEngine.snapshotModuleStats();
        int shown = Math.min(5, stats.size());
        for (int i = 0; i < shown; i++) {
            CoreBlockEntityClusterEngine.ModuleStats s = stats.get(i);
            lines.add(String.format("  - %s: calls=%d hit=%d fb=%d p50=%.1fus p95=%.1fus max=%.1fus",
                    s.module().key(), s.calls(), s.nativeHits(), s.javaFallbacks(),
                    s.p50Ns() / 1000.0, s.p95Ns() / 1000.0, Math.max(s.maxNs(), s.hdrMaxNs()) / 1000.0));
        }
        for (String w : collectWarnings()) {
            lines.add("  [WARN] " + w);
        }
        return lines;
    }

    public static Path dumpDiagnosticsReport() {
        return dumpReport("diag", buildDiagnosticsReport());
    }

    public static Path dumpReport(String type, String content) {
        String safeType = (type == null || type.isBlank()) ? "diag" : type.replaceAll("[^a-zA-Z0-9_-]", "");
        Path dir = resolveDumpDir();
        Path file = dir.resolve(safeType + "-" + LocalDateTime.now().format(FILE_TS) + ".txt");
        try {
            Files.createDirectories(dir);
            Files.writeString(file, content, StandardCharsets.UTF_8);
            if (RuntimeFlags.isLogDebug()) {
                LOGGER.info("[TickRust] Wrote {} report to {}", safeType, file.toAbsolutePath());
            }
            return file;
        } catch (IOException e) {
            LOGGER.warn("[TickRust] Failed to write {} report: {}", safeType, e.getMessage());
            return null;
        }
    }

    public static List<String> collectWarnings() {
        List<String> warnings = new ArrayList<>();
        if (TickRustModuleId.isModLoadedSafe("adaptive_performance_tweaks")
                || TickRustModuleId.isModLoadedSafe("adaptive_performance_tweaks_core")) {
            warnings.add("adaptive_performance_tweaks detected: disable its verbose/debug logging if logs/debug.log grows large.");
        }
        if (isMutRadiationTakeoverActive()) {
            warnings.add("myuniversaltweaks RadiationTakeover is ACTIVE — TickRust HBM Radiation hook stands down to MUT.");
        }
        if (RuntimeFlags.isGovernorEnabled()) {
            String overlap = governorOverlapSummary();
            if (!overlap.isEmpty()) {
                warnings.add("Adaptive MSPT Governor enabled alongside " + overlap + " — avoid double entity/BE throttling.");
            }
        }
        if (TickRustModuleId.isModLoadedSafe("c2me")
                || TickRustModuleId.isModLoadedSafe("c2me_rewrites_chunk_system")) {
            warnings.add("C2ME detected: Core async .poi prefetch auto-stands-down cleanly; off-thread chunk sync invalidation active.");
        }
        if (TickRustModuleId.isModLoadedSafe("doespotatotick")) {
            warnings.add("DoesPotatoTick detected: Safety-entity guard & Governor freeze synergy active (frozen entities wake cleanly).");
        }
        if (TickRustModuleId.isModLoadedSafe("fluidlogged")) {
            warnings.add("FluidLogged detected: RandomTick skip & FlowingFluidTickFastPath auto-stand-down for FluidLogged safety.");
        }
        if (TickRustModuleId.isModLoadedSafe("clumps")) {
            warnings.add("Clumps detected: TickRust XP orb spatial merge auto-stands-down cleanly to Clumps.");
        }
        if (TickRustModuleId.isModLoadedSafe("getittogetherdrops")) {
            warnings.add("GetItTogetherDrops detected: TickRust item entity merge auto-stands-down cleanly.");
        }
        return warnings;
    }

    public static String governorOverlapSummary() {
        List<String> overlaps = new ArrayList<>(4);
        if (TickRustModuleId.isModLoadedSafe("immersive_optimization")) {
            overlaps.add("immersive_optimization");
        }
        if (isServerCoreActivationRangeEnabled()) {
            overlaps.add("servercore (activation_range)");
        }
        if (TickRustModuleId.isModLoadedSafe("doespotatotick")) {
            overlaps.add("doespotatotick");
        }
        if (TickRustModuleId.isModLoadedSafe("collections_of_optimizations")) {
            overlaps.add("collections_of_optimizations");
        }
        return String.join(" + ", overlaps);
    }

    public static boolean isMutRadiationTakeoverActive() {
        if (!TickRustModuleId.isModLoadedSafe("myuniversaltweaks")) {
            return false;
        }
        try {
            Class<?> cls = Class.forName("me.thanhtnt2.universal.compat.radiation.RadiationTakeover");
            Field instField = cls.getField("INSTANCE");
            Object inst = instField.get(null);
            if (inst == null) {
                return false;
            }
            try {
                Method takingOver = cls.getMethod("takingOver");
                if (Boolean.TRUE.equals(takingOver.invoke(inst))) {
                    return true;
                }
            } catch (NoSuchMethodException ignored) {
            }
            Method isActive = cls.getMethod("isActive");
            return Boolean.TRUE.equals(isActive.invoke(inst));
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isServerCoreActivationRangeEnabled() {
        if (!TickRustModuleId.isModLoadedSafe("servercore")) {
            return false;
        }
        try {
            Class<?> cfgCls = Class.forName("me.wesley1808.servercore.common.config.Config");
            Object main = cfgCls.getMethod("getSafe").invoke(null);
            if (main == null) {
                return false;
            }
            Object ar = main.getClass().getMethod("activationRange").invoke(main);
            if (ar == null) {
                return false;
            }
            return Boolean.TRUE.equals(ar.getClass().getMethod("enabled").invoke(ar));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void appendEcosystemStatus(StringBuilder sb) {
        sb.append("[Optimization Ecosystem Coexistence]\n");
        try {
            Class<?> pluginCls = Class.forName("me.thanhtnt2.tickrust.mixinplugin.TickRustMixinPlugin");
            Object mapObj = pluginCls.getMethod("getEcosystemStatus").invoke(null);
            if (mapObj instanceof Map<?, ?> map && !map.isEmpty()) {
                for (Object val : map.values()) {
                    if (val == null) {
                        continue;
                    }
                    Class<?> vc = val.getClass();
                    String name = String.valueOf(vc.getMethod("displayName").invoke(val));
                    boolean loaded = Boolean.TRUE.equals(vc.getMethod("loaded").invoke(val));
                    String ver = String.valueOf(vc.getMethod("version").invoke(val));
                    String state = String.valueOf(vc.getMethod("state").invoke(val));
                    String note = String.valueOf(vc.getMethod("note").invoke(val));
                    if (loaded) {
                        sb.append(String.format("  %-28s %-14s [%s] %s\n", name, ver, state, note));
                    }
                }
                sb.append("\n");
                return;
            }
        } catch (Throwable ignored) {
        }
        String[] eco = new String[]{
                "forgerust", "modernfix", "ferritecore", "sodium", "iris", "jasione",
                "lithium", "c2me", "doespotatotick", "scalablelux",
                "toms_storage_star_optimized", "getittogetherdrops",
                "servercore", "collections_of_optimizations",
                "immersive_optimization", "clumps", "krypton_fnp", "fluidlogged"
        };
        for (String id : eco) {
            if (TickRustModuleId.isModLoadedSafe(id)) {
                sb.append("  ").append(id).append(": LOADED (coexisting)\n");
            }
        }
        sb.append("\n");
    }

    private static void appendCompatModuleStatus(StringBuilder sb) {
        sb.append("[Loaded Compat Modules]\n");
        int shown = 0;
        for (TickRustModuleId id : TickRustModuleId.ALL) {
            if (id.isCore() || !id.isAnyRequiredModLoaded()) {
                continue;
            }
            shown++;
            String state = RuntimeFlags.isEnabled(id) ? "ACTIVE" : "DISABLED";
            String detail = queryStandDownDetail(id);
            if (detail != null && !detail.isEmpty()) {
                state = "STAND-DOWN (" + detail + ")";
            }
            sb.append(String.format("  %-34s [%s]\n", id.key(), state));
        }
        if (shown == 0) {
            sb.append("  (Vanilla / no optional compat mods loaded)\n");
        }
        sb.append("\n");
    }

    private static String queryStandDownDetail(TickRustModuleId id) {
        try {
            Class<?> pluginCls = Class.forName("me.thanhtnt2.tickrust.mixinplugin.TickRustMixinPlugin");
            boolean stood = Boolean.TRUE.equals(pluginCls.getMethod("isAnyMixinStoodDownForModule", TickRustModuleId.class).invoke(null, id));
            if (stood) {
                Object det = pluginCls.getMethod("getStandDownDetail", TickRustModuleId.class).invoke(null, id);
                return det != null ? det.toString() : "compat stand-down";
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static Path resolveDumpDir() {
        String override = System.getProperty("tickrust.logs.dir");
        if (override != null && !override.isBlank()) {
            return Path.of(override);
        }
        try {
            Class<?> fmlPaths = Class.forName("net.neoforged.fml.loading.FMLPaths");
            Object gameDirField = fmlPaths.getField("GAMEDIR").get(null);
            Path gameDir = (Path) gameDirField.getClass().getMethod("get").invoke(gameDirField);
            if (gameDir != null) {
                return gameDir.resolve("logs").resolve("tickrust");
            }
        } catch (Throwable ignored) {
        }
        return Path.of("logs", "tickrust");
    }
}
