package me.thanhtnt2.tickrust.config;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public final class RuntimeFlags {
    private static volatile boolean masterEnabled = true;
    private static volatile boolean nativeEnabled = true;
    private static volatile int rustWorkerThreads = 0;
    private static volatile int maxOffheapBufferMb = 16;
    private static volatile boolean telemetryEnabled = true;
    private static volatile boolean debugLogging = false;

    private static final boolean[] MODULE_FLAGS = new boolean[TickRustModuleId.ALL.length];
    @SuppressWarnings("unchecked")
    private static final List<Runnable>[] DISABLE_CALLBACKS = new List[TickRustModuleId.ALL.length];
    private static final List<Runnable> NATIVE_DISABLE_CALLBACKS = new CopyOnWriteArrayList<>();

    static {
        for (TickRustModuleId id : TickRustModuleId.ALL) {
            MODULE_FLAGS[id.ordinal()] = id.defaultEnabled();
            DISABLE_CALLBACKS[id.ordinal()] = new CopyOnWriteArrayList<>();
        }
    }

    private RuntimeFlags() {
    }

    public static boolean isMasterEnabled() {
        return masterEnabled;
    }

    public static boolean isNativeEnabled() {
        return masterEnabled && nativeEnabled;
    }

    public static int getRustWorkerThreads() {
        return rustWorkerThreads;
    }

    public static int getMaxOffheapBufferMb() {
        return maxOffheapBufferMb;
    }

    public static long getMaxOffheapBufferBytes() {
        return (long) maxOffheapBufferMb * 1024L * 1024L;
    }

    public static boolean isTelemetryEnabled() {
        return masterEnabled && telemetryEnabled;
    }

    public static boolean isDebugLogging() {
        return debugLogging;
    }

    public static boolean isEnabled(TickRustModuleId id) {
        return masterEnabled && MODULE_FLAGS[id.ordinal()];
    }

    public static boolean getRawModuleEnabled(TickRustModuleId id) {
        return MODULE_FLAGS[id.ordinal()];
    }

    public static int countEnabledModules() {
        if (!masterEnabled) {
            return 0;
        }
        int c = 0;
        for (boolean f : MODULE_FLAGS) {
            if (f) {
                c++;
            }
        }
        return c;
    }

    public static void registerDisableCallback(TickRustModuleId id, Runnable callback) {
        DISABLE_CALLBACKS[id.ordinal()].add(callback);
    }

    public static void registerNativeDisableCallback(Runnable callback) {
        NATIVE_DISABLE_CALLBACKS.add(callback);
    }

    public static synchronized void setMasterEnabled(boolean enabled) {
        boolean wasEnabled = masterEnabled;
        masterEnabled = enabled;
        if (wasEnabled && !enabled) {
            for (TickRustModuleId id : TickRustModuleId.ALL) {
                fireDisableCallbacks(id);
            }
            fireNativeDisableCallbacks();
        }
    }

    public static synchronized void setNativeEnabled(boolean enabled) {
        boolean wasEnabled = nativeEnabled;
        nativeEnabled = enabled;
        if (wasEnabled && !enabled) {
            fireNativeDisableCallbacks();
        }
    }

    public static void setRustWorkerThreads(int threads) {
        rustWorkerThreads = Math.max(0, Math.min(8, threads));
    }

    public static void setMaxOffheapBufferMb(int mb) {
        maxOffheapBufferMb = Math.max(4, Math.min(64, mb));
    }

    public static void setTelemetryEnabled(boolean enabled) {
        telemetryEnabled = enabled;
    }

    public static void setDebugLogging(boolean enabled) {
        debugLogging = enabled;
    }

    public static synchronized void setModuleEnabled(TickRustModuleId id, boolean enabled) {
        int ord = id.ordinal();
        boolean wasActive = masterEnabled && MODULE_FLAGS[ord];
        MODULE_FLAGS[ord] = enabled;
        if (wasActive && !enabled) {
            fireDisableCallbacks(id);
        }
    }

    public static synchronized void resetToDefaults() {
        masterEnabled = true;
        nativeEnabled = true;
        rustWorkerThreads = 0;
        maxOffheapBufferMb = 16;
        telemetryEnabled = true;
        debugLogging = false;
        for (TickRustModuleId id : TickRustModuleId.ALL) {
            MODULE_FLAGS[id.ordinal()] = id.defaultEnabled();
        }
    }

    private static void fireDisableCallbacks(TickRustModuleId id) {
        for (Runnable r : DISABLE_CALLBACKS[id.ordinal()]) {
            try {
                r.run();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void fireNativeDisableCallbacks() {
        for (Runnable r : NATIVE_DISABLE_CALLBACKS) {
            try {
                r.run();
            } catch (Throwable ignored) {
            }
        }
    }
}
