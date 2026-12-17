package me.thanhtnt2.tickrust.api;

public record TickRustMetricsSnapshot(
        NativeStatus nativeStatus,
        String platform,
        int abiVersion,
        int cpuFeaturesMask,
        int configuredWorkerThreads,
        int activeNativeHandles,
        long estimatedOffheapBytes,
        long caughtRustPanics,
        int enabledRuntimeModules,
        int totalModules
) {
    public boolean hasAvx2() {
        return (cpuFeaturesMask & (1 << 1)) != 0;
    }

    public boolean hasSse42() {
        return (cpuFeaturesMask & (1 << 0)) != 0;
    }
}
