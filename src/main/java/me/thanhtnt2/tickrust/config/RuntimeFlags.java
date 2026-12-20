package me.thanhtnt2.tickrust.config;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

public final class RuntimeFlags {
    private static final VarHandle BOOL_ARRAY_VH = MethodHandles.arrayElementVarHandle(boolean[].class);

    private static volatile boolean masterEnabled = true;
    private static volatile boolean nativeEnabled = true;
    private static volatile int rustWorkerThreads = 0;
    private static volatile int maxOffheapBufferMb = 16;
    private static volatile boolean telemetryEnabled = true;
    private static volatile boolean autoDumpProfile = true;
    private static volatile TickRustLogLevel logLevel = TickRustLogLevel.NORMAL;
    private static volatile int logLevelOrd = 0;

    private static volatile boolean governorEnabled = false;
    private static volatile GovernorProfile governorProfile = GovernorProfile.BALANCED;
    private static volatile double governorTargetMspt = GovernorProfile.BALANCED.targetMspt();
    private static volatile double governorTier2StartMs = GovernorProfile.BALANCED.tier2StartMs();
    private static volatile double governorTier3StartMs = GovernorProfile.BALANCED.tier3StartMs();
    private static volatile double governorHardCapMs = GovernorProfile.BALANCED.hardCapMs();
    private static volatile int governorMaxStride = GovernorProfile.BALANCED.maxStride();
    private static volatile int governorClosePlayerRadius = 24;
    private static volatile String[] governorCustomAllowlist = new String[0];
    private static final AtomicInteger GOVERNOR_ALLOWLIST_VERSION = new AtomicInteger(0);

    private static final boolean[] MODULE_FLAGS = new boolean[TickRustModuleId.ALL.length];
    @SuppressWarnings("unchecked")
    private static final List<Runnable>[] DISABLE_CALLBACKS = new List[TickRustModuleId.ALL.length];
    private static final List<Runnable> NATIVE_DISABLE_CALLBACKS = new CopyOnWriteArrayList<>();

    private static volatile Thread serverThread;
    private static final ConcurrentLinkedQueue<Runnable> DEFERRED_SERVER_CLEANUP = new ConcurrentLinkedQueue<>();

    static {
        for (TickRustModuleId id : TickRustModuleId.ALL) {
            BOOL_ARRAY_VH.setRelease(MODULE_FLAGS, id.ordinal(), id.defaultEnabled());
            DISABLE_CALLBACKS[id.ordinal()] = new CopyOnWriteArrayList<>();
        }
        governorEnabled = masterEnabled && getModuleFlag(TickRustModuleId.CORE_ADAPTIVE_MSPT_GOVERNOR.ordinal());
    }

    private RuntimeFlags() {
    }

    private static boolean getModuleFlag(int ord) {
        return (boolean) BOOL_ARRAY_VH.getAcquire(MODULE_FLAGS, ord);
    }

    public static void bindServerThread(Thread thread) {
        serverThread = thread;
    }

    public static void clearServerThread() {
        serverThread = null;
    }

    public static boolean isOnServerThread() {
        Thread st = serverThread;
        return st != null && Thread.currentThread() == st;
    }

    public static void enqueueServerCleanup(Runnable task) {
        if (task == null) {
            return;
        }
        if (isOnServerThread()) {
            try {
                task.run();
            } catch (Throwable ignored) {
            }
            return;
        }
        DEFERRED_SERVER_CLEANUP.offer(task);
    }

    public static void drainServerCleanupQueue() {
        Runnable task;
        while ((task = DEFERRED_SERVER_CLEANUP.poll()) != null) {
            try {
                task.run();
            } catch (Throwable ignored) {
            }
        }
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

    public static boolean isAutoDumpProfile() {
        return autoDumpProfile;
    }

    public static TickRustLogLevel getLogLevel() {
        return logLevel;
    }

    public static boolean isLogDebug() {
        return logLevelOrd >= 1;
    }

    public static boolean isLogVerbose() {
        return logLevelOrd >= 2;
    }

    public static boolean isDebugLogging() {
        return logLevelOrd >= 1;
    }

    public static boolean isGovernorEnabled() {
        return governorEnabled;
    }

    public static GovernorProfile getGovernorProfile() {
        return governorProfile;
    }

    public static double getGovernorTargetMspt() {
        return governorTargetMspt;
    }

    public static double getGovernorTier2StartMs() {
        return governorTier2StartMs;
    }

    public static double getGovernorTier3StartMs() {
        return governorTier3StartMs;
    }

    public static double getGovernorHardCapMs() {
        return governorHardCapMs;
    }

    public static int getGovernorMaxStride() {
        return governorMaxStride;
    }

    public static int getGovernorClosePlayerRadius() {
        return governorClosePlayerRadius;
    }

    public static String[] getGovernorCustomAllowlist() {
        return governorCustomAllowlist;
    }

    public static int getGovernorAllowlistVersion() {
        return GOVERNOR_ALLOWLIST_VERSION.get();
    }

    public static boolean isEnabled(TickRustModuleId id) {
        return masterEnabled && getModuleFlag(id.ordinal());
    }

    public static boolean getRawModuleEnabled(TickRustModuleId id) {
        return getModuleFlag(id.ordinal());
    }

    public static int countEnabledModules() {
        if (!masterEnabled) {
            return 0;
        }
        int c = 0;
        for (int i = 0; i < MODULE_FLAGS.length; i++) {
            if (getModuleFlag(i)) {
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
        governorEnabled = masterEnabled && getModuleFlag(TickRustModuleId.CORE_ADAPTIVE_MSPT_GOVERNOR.ordinal());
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

    public static void setAutoDumpProfile(boolean enabled) {
        autoDumpProfile = enabled;
    }

    public static void setLogLevel(TickRustLogLevel level) {
        TickRustLogLevel resolved = level == null ? TickRustLogLevel.NORMAL : level;
        logLevel = resolved;
        logLevelOrd = resolved.ordinal();
    }

    public static void setDebugLogging(boolean enabled) {
        if (enabled) {
            if (logLevelOrd < 1) {
                setLogLevel(TickRustLogLevel.DEBUG);
            }
        } else {
            setLogLevel(TickRustLogLevel.NORMAL);
        }
    }

    public static void setGovernorProfile(GovernorProfile profile) {
        GovernorProfile p = profile == null ? GovernorProfile.BALANCED : profile;
        governorProfile = p;
        if (!p.isCustom()) {
            governorTargetMspt = p.targetMspt();
            governorTier2StartMs = p.tier2StartMs();
            governorTier3StartMs = p.tier3StartMs();
            governorHardCapMs = p.hardCapMs();
            governorMaxStride = p.maxStride();
        }
    }

    public static void setGovernorTuning(
            double targetMspt,
            double tier2StartMs,
            double tier3StartMs,
            double hardCapMs,
            int maxStride
    ) {
        double t = clamp(targetMspt, 30.0, 50.0);
        double t2 = clamp(tier2StartMs, 20.0, 48.0);
        double t3 = clamp(Math.max(tier3StartMs, t2 + 1.0), 25.0, 49.5);
        double hc = clamp(Math.max(hardCapMs, t3 + 0.5), 35.0, 50.0);
        governorTargetMspt = t;
        governorTier2StartMs = t2;
        governorTier3StartMs = t3;
        governorHardCapMs = hc;
        governorMaxStride = Math.max(1, Math.min(8, maxStride));
    }

    public static void setGovernorClosePlayerRadius(int blocks) {
        governorClosePlayerRadius = Math.max(8, Math.min(64, blocks));
    }

    public static void setGovernorCustomAllowlist(List<? extends String> entries) {
        if (entries == null || entries.isEmpty()) {
            governorCustomAllowlist = new String[0];
        } else {
            String[] cleaned = new String[entries.size()];
            int count = 0;
            for (String s : entries) {
                if (s != null) {
                    String t = s.trim().toLowerCase(Locale.ROOT);
                    if (!t.isEmpty()) {
                        cleaned[count++] = t;
                    }
                }
            }
            if (count == cleaned.length) {
                governorCustomAllowlist = cleaned;
            } else {
                String[] trimmed = new String[count];
                System.arraycopy(cleaned, 0, trimmed, 0, count);
                governorCustomAllowlist = trimmed;
            }
        }
        GOVERNOR_ALLOWLIST_VERSION.incrementAndGet();
    }

    public static void setModuleEnabled(TickRustModuleId id, boolean enabled) {
        int ord = id.ordinal();
        boolean prev = (boolean) BOOL_ARRAY_VH.getAndSet(MODULE_FLAGS, ord, enabled);
        if (id == TickRustModuleId.CORE_ADAPTIVE_MSPT_GOVERNOR) {
            governorEnabled = masterEnabled && enabled;
        }
        if (masterEnabled && prev && !enabled) {
            fireDisableCallbacks(id);
        }
    }

    public static synchronized void resetToDefaults() {
        masterEnabled = true;
        nativeEnabled = true;
        rustWorkerThreads = 0;
        maxOffheapBufferMb = 16;
        telemetryEnabled = true;
        autoDumpProfile = true;
        setLogLevel(TickRustLogLevel.NORMAL);
        setGovernorProfile(GovernorProfile.BALANCED);
        governorClosePlayerRadius = 24;
        setGovernorCustomAllowlist(List.of());
        for (TickRustModuleId id : TickRustModuleId.ALL) {
            BOOL_ARRAY_VH.setRelease(MODULE_FLAGS, id.ordinal(), id.defaultEnabled());
        }
        governorEnabled = masterEnabled && getModuleFlag(TickRustModuleId.CORE_ADAPTIVE_MSPT_GOVERNOR.ordinal());
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    private static void dispatchCleanup(Runnable r) {
        Thread st = serverThread;
        if (st != null && st.isAlive()) {
            enqueueServerCleanup(r);
            return;
        }
        try {
            r.run();
        } catch (Throwable ignored) {
        }
    }

    private static void fireDisableCallbacks(TickRustModuleId id) {
        for (Runnable r : DISABLE_CALLBACKS[id.ordinal()]) {
            dispatchCleanup(r);
        }
    }

    private static void fireNativeDisableCallbacks() {
        for (Runnable r : NATIVE_DISABLE_CALLBACKS) {
            dispatchCleanup(r);
        }
    }
}
