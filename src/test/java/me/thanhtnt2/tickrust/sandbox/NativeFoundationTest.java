package me.thanhtnt2.tickrust.sandbox;

import me.thanhtnt2.tickrust.api.NativeStatus;
import me.thanhtnt2.tickrust.client.TickRustConfigScreenRouter;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustLogLevel;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.config.TickRustStartupConfig;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class NativeFoundationTest {
    @BeforeAll
    static void loadNative() {
        RuntimeFlags.resetToDefaults();
        NativeStatus status = NativeBridgeLoader.init();
        assertEquals(NativeStatus.ACTIVE, status, "Native library must load cleanly in test environment: " + NativeBridgeLoader.failureReason());
    }

    @AfterEach
    void cleanup() {
        TickRustNative.shutdownAllSafe();
        RuntimeFlags.resetToDefaults();
    }

    @Test
    void abiVersion2AndSmokeAddAndPoolDefaultWork() {
        assertEquals(2, NativeBridgeLoader.EXPECTED_ABI_VERSION);
        assertEquals(2, TickRustNative.nativeAbiVersion());
        assertEquals(579, TickRustNative.nativeSelfTestAdd(123, 456));
        assertTrue(TickRustNative.nativeCpuFeatures() >= 0);

        int autoThreads = TickRustNative.nativeConfigurePool(0);
        if (Runtime.getRuntime().availableProcessors() <= 4) {
            assertEquals(1, autoThreads, "4C/4T or smaller CPUs must default to 1 burst thread (TR-AUD-102)");
        } else {
            assertTrue(autoThreads >= 1 && autoThreads <= 8);
        }
    }

    @Test
    void panicFirewallPreventsJvmCrash() {
        long before = TickRustNative.nativePanicCount();
        int code = TickRustNative.nativeSelfTestPanicFirewall();
        assertEquals(TickRustNative.ERR_PANIC_CAUGHT, code);
        assertTrue(TickRustNative.nativePanicCount() > before);
        assertEquals(100, TickRustNative.nativeSelfTestAdd(40, 60));
    }

    @Test
    void arenaLifecycleZeroLeaksAndDoubleFreeSafe() {
        TickRustNative.nativeShutdownAll();
        assertEquals(0, TickRustNative.nativeActiveHandles());
        assertEquals(0L, TickRustNative.nativeEstimatedOffheapBytes());

        long[] handles = new long[1000];
        for (int i = 0; i < handles.length; i++) {
            handles[i] = TickRustNative.nativeArenaCreateDummy(256);
            assertTrue(handles[i] > 0);
        }
        assertEquals(1000, TickRustNative.nativeActiveHandles());
        assertEquals(1000L * 256L, TickRustNative.nativeEstimatedOffheapBytes());

        for (long h : handles) {
            assertEquals(0, TickRustNative.nativeArenaFree(h));
            assertEquals(TickRustNative.ERR_INVALID_HANDLE, TickRustNative.nativeArenaFree(h));
        }
        assertEquals(0, TickRustNative.nativeActiveHandles());
        assertEquals(0L, TickRustNative.nativeEstimatedOffheapBytes());
    }

    @Test
    void directBufferPoolGuaranteesLittleEndianAndCap() {
        DirectBufferPool.clearThreadLocalPool();
        try (DirectBufferPool.Lease lease = DirectBufferPool.acquire(8192)) {
            assertEquals(ByteOrder.LITTLE_ENDIAN, lease.buffer().order());
            assertTrue(lease.buffer().isDirect());
            assertTrue(lease.buffer().capacity() >= 8192);
        }
        assertTrue(DirectBufferPool.pooledBytesEstimate() <= RuntimeFlags.getMaxOffheapBufferBytes());
        DirectBufferPool.clearThreadLocalPool();
        assertEquals(0L, DirectBufferPool.pooledBytesEstimate());
    }

    @Test
    void twoLayerTrueDisableFiresCallbacksAndPersistsStartupToml(@TempDir Path tempDir) throws Exception {
        Path startupPath = tempDir.resolve("tickrust-startup.toml");
        TickRustStartupConfig startup = TickRustStartupConfig.forPath(startupPath);
        assertTrue(startup.isMasterEnabled());
        assertEquals(TickRustLogLevel.NORMAL, startup.getLogLevel());
        assertTrue(startup.isModuleMixinEnabled(TickRustModuleId.HBM_IDLE_SYNC_AND_PACK));
        assertFalse(startup.isModuleMixinEnabled(TickRustModuleId.CORE_ADAPTIVE_MSPT_GOVERNOR));

        startup.setModuleMixinEnabled(TickRustModuleId.HBM_IDLE_SYNC_AND_PACK, false);
        startup.setLogLevel(TickRustLogLevel.DEBUG);
        startup.save();

        TickRustStartupConfig reloaded = TickRustStartupConfig.forPath(startupPath);
        assertFalse(reloaded.isModuleMixinEnabled(TickRustModuleId.HBM_IDLE_SYNC_AND_PACK));
        assertTrue(reloaded.isModuleMixinEnabled(TickRustModuleId.CORE_ASTAR_PATHFINDING));
        assertFalse(reloaded.isModuleMixinEnabled(TickRustModuleId.CORE_ADAPTIVE_MSPT_GOVERNOR));
        assertEquals(TickRustLogLevel.DEBUG, reloaded.getLogLevel());

        AtomicInteger disableCount = new AtomicInteger();
        RuntimeFlags.registerDisableCallback(TickRustModuleId.HBM_RADIATION_RUST, disableCount::incrementAndGet);
        RuntimeFlags.setModuleEnabled(TickRustModuleId.HBM_RADIATION_RUST, false);
        assertFalse(RuntimeFlags.isEnabled(TickRustModuleId.HBM_RADIATION_RUST));
        assertEquals(1, disableCount.get());
        RuntimeFlags.setModuleEnabled(TickRustModuleId.HBM_RADIATION_RUST, false);
        assertEquals(1, disableCount.get());

        RuntimeFlags.setNativeEnabled(false);
        assertTrue(NativeBridgeLoader.isLibraryLoaded());
        assertFalse(NativeBridgeLoader.isNativeActive());
        assertEquals(NativeStatus.FALLBACK_DISABLED_BY_CONFIG, NativeBridgeLoader.status());
        RuntimeFlags.setNativeEnabled(true);
        assertTrue(NativeBridgeLoader.isNativeActive());
    }

    @Test
    void yaclRouterSafeWithoutModList() {
        assertFalse(TickRustConfigScreenRouter.isYaclAvailable());
    }
}
