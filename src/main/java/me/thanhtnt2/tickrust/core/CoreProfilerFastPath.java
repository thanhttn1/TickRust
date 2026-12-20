package me.thanhtnt2.tickrust.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.profiling.InactiveProfiler;

public final class CoreProfilerFastPath {
    private static volatile boolean serverProfilingActive = false;

    private CoreProfilerFastPath() {
    }

    public static void update(MinecraftServer server) {
        serverProfilingActive = server != null && server.getProfiler() != InactiveProfiler.INSTANCE;
    }

    public static boolean isFastPathActive() {
        return !serverProfilingActive && RuntimeFlags.isEnabled(TickRustModuleId.CORE_PROFILER_FASTPATH);
    }

    public static void reset() {
        serverProfilingActive = false;
    }
}
