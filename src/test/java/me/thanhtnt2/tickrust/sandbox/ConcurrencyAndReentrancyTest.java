package me.thanhtnt2.tickrust.sandbox;

import me.thanhtnt2.tickrust.api.NativeStatus;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.CoreBlockEntityClusterEngine;
import me.thanhtnt2.tickrust.core.CoreExplosionDdaEngine;
import me.thanhtnt2.tickrust.core.CorePotentialEngine;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.PinnedDirectBuffer;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-03: Same-thread re-entrancy (Explosion DDA + Potential SoA), PinnedDirectBuffer
 * power-of-two capacity rounding, 8-thread live RuntimeFlags toggling + ServerThreadCleanupQueue,
 * and cross-thread DirectBufferPool.Lease.close() accounting.
 */
final class ConcurrencyAndReentrancyTest {

    @BeforeAll
    static void initNative() {
        RuntimeFlags.resetToDefaults();
        System.setProperty("tickrust.native.dir", PathForTest.releaseDir());
        NativeStatus st = NativeBridgeLoader.init();
        assertEquals(NativeStatus.ACTIVE, st, "Native Rust engine must be ACTIVE: " + NativeBridgeLoader.failureReason());
    }

    @AfterEach
    void cleanup() {
        RuntimeFlags.clearServerThread();
        RuntimeFlags.drainServerCleanupQueue();
        RuntimeFlags.resetToDefaults();
        CoreExplosionDdaEngine.releaseBuffers();
        CorePotentialEngine.releaseBuffers();
        CoreBlockEntityClusterEngine.shutdownTelemetry();
        CoreBlockEntityClusterEngine.resetModuleStats();
        DirectBufferPool.clearThreadLocalPool();
        TickRustNative.shutdownAllSafe();
    }

    private static final class PathForTest {
        static String releaseDir() {
            return java.nio.file.Path.of("native/target/release").toAbsolutePath().toString();
        }
    }

    @Test
    void sameThreadNestedExplosionDdaReentrancyDoesNotClobberOuterBuffer() {
        PinnedDirectBuffer inPinned = new PinnedDirectBuffer(1024 * 1024);
        PinnedDirectBuffer outPinned = new PinnedDirectBuffer(1024 * 1024);
        try {
            // Outer explosion: R=5.0 in a 15x15x15 stone grid
            int oSx = 15, oSy = 15, oSz = 15;
            int oTotal = oSx * oSy * oSz;
            int resOff = 48 + CoreExplosionDdaEngine.RAY_COUNT * 4;
            int oInBytes = resOff + oTotal * 4;
            int oOutBytes = oTotal * 4;

            Random rngOuter = new Random(0x51A0L);
            float[] oRays = new float[CoreExplosionDdaEngine.RAY_COUNT];
            for (int i = 0; i < oRays.length; i++) {
                oRays[i] = 5.0f * (0.7f + rngOuter.nextFloat() * 0.6f);
            }
            float[] oAtten = new float[oTotal];
            for (int i = 0; i < oTotal; i++) {
                oAtten[i] = (i % 5 == 0) ? Float.NaN : (1.5f + 0.3f) * 0.3f;
            }
            int[] oJavaOut = new int[oTotal];
            int oExpected = CoreExplosionDdaEngine.marchRaysJava(
                    7.5, 7.5, 7.5, 0, 0, 0, oSx, oSy, oSz, oRays, oAtten, oJavaOut);
            assertTrue(oExpected > 20, "Outer ground-truth explosion must destroy blocks");

            // Inner nested explosion: R=3.5 in an 11x11x11 dirt grid
            int iSx = 11, iSy = 11, iSz = 11;
            int iTotal = iSx * iSy * iSz;
            int iInBytes = resOff + iTotal * 4;
            int iOutBytes = iTotal * 4;
            Random rngInner = new Random(0x99B1L);
            float[] iRays = new float[CoreExplosionDdaEngine.RAY_COUNT];
            for (int i = 0; i < iRays.length; i++) {
                iRays[i] = 3.5f * (0.7f + rngInner.nextFloat() * 0.6f);
            }
            float[] iAtten = new float[iTotal];
            Arrays.fill(iAtten, (0.5f + 0.3f) * 0.3f);
            int[] iJavaOut = new int[iTotal];
            int iExpected = CoreExplosionDdaEngine.marchRaysJava(
                    5.5, 5.5, 5.5, 0, 0, 0, iSx, iSy, iSz, iRays, iAtten, iJavaOut);
            assertTrue(iExpected > 10 && iExpected != oExpected);

            try (PinnedDirectBuffer.Lease outerIn = inPinned.acquire(oInBytes);
                 PinnedDirectBuffer.Lease outerOut = outPinned.acquire(oOutBytes)) {
                assertTrue(outerIn.isPinned());
                assertTrue(outerOut.isPinned());
                ByteBuffer oIn = outerIn.buffer();
                ByteBuffer oOut = outerOut.buffer();
                packExplosion(oIn, 7.5, 7.5, 7.5, 0, 0, 0, oSx, oSy, oSz, oRays, oAtten);

                // Snapshot outer buffer bytes before re-entrant inner explosion
                byte[] outerSnapshot = new byte[oInBytes];
                for (int k = 0; k < oInBytes; k++) {
                    outerSnapshot[k] = oIn.get(k);
                }

                // Re-entrant nested acquire on the SAME thread & SAME PinnedDirectBuffer instances!
                try (PinnedDirectBuffer.Lease innerIn = inPinned.acquire(iInBytes);
                     PinnedDirectBuffer.Lease innerOut = outPinned.acquire(iOutBytes)) {
                    assertFalse(innerIn.isPinned(), "Nested lease must divert to fallback DirectBufferPool");
                    assertFalse(innerOut.isPinned(), "Nested lease must divert to fallback DirectBufferPool");
                    assertNotSame(oIn, innerIn.buffer());
                    assertNotSame(oOut, innerOut.buffer());

                    packExplosion(innerIn.buffer(), 5.5, 5.5, 5.5, 0, 0, 0, iSx, iSy, iSz, iRays, iAtten);
                    int iActual = TickRustNative.nativeCoreExplosionDda(
                            innerIn.buffer(), iInBytes, innerOut.buffer(), iOutBytes);
                    assertEquals(iExpected, iActual, "Nested inner explosion must match Vanilla ground truth");
                    for (int k = 0; k < iExpected; k++) {
                        assertEquals(iJavaOut[k], innerOut.buffer().getInt(k * 4));
                    }
                }

                // Verify outer buffer was NOT clobbered by a single byte
                for (int k = 0; k < oInBytes; k++) {
                    if (outerSnapshot[k] != oIn.get(k)) {
                        fail("Outer buffer corrupted at byte offset " + k + " during re-entrancy");
                    }
                }

                // Now execute outer explosion and verify exact ground-truth parity
                int oActual = TickRustNative.nativeCoreExplosionDda(oIn, oInBytes, oOut, oOutBytes);
                assertEquals(oExpected, oActual, "Outer explosion after nested re-entrancy must match ground truth");
                for (int k = 0; k < oExpected; k++) {
                    assertEquals(oJavaOut[k], oOut.getInt(k * 4));
                }
            }
        } finally {
            inPinned.release();
            outPinned.release();
        }
    }

    @Test
    void pinnedDirectBufferRoundsMaxCapacityToPowerOfTwoZeroUnpinnedAllocs() {
        long baseline = PinnedDirectBuffer.totalPinnedBytes();
        PinnedDirectBuffer p12k = new PinnedDirectBuffer(12288);
        PinnedDirectBuffer p5k = new PinnedDirectBuffer(5120);
        try {
            assertEquals(16384, p12k.maxCapacity(), "12288 must round up to 16384");
            assertEquals(8192, p5k.maxCapacity(), "5120 must round up to 8192");

            ByteBuffer first12k = p12k.ensureCapacity(12288);
            assertEquals(16384, first12k.capacity());
            assertEquals(baseline + 16384L, PinnedDirectBuffer.totalPinnedBytes());

            for (int i = 0; i < 1000; i++) {
                ByteBuffer next = p12k.ensureCapacity(12288);
                assertSame(first12k, next, "Must reuse pinned 16384B buffer with 0 unpinned allocations");
                try (PinnedDirectBuffer.Lease lease = p12k.acquire(12288)) {
                    assertTrue(lease.isPinned(), "Lease for 12288B must be pinned");
                    assertSame(first12k, lease.buffer());
                }
            }

            ByteBuffer first5k = p5k.ensureCapacity(5120);
            assertEquals(8192, first5k.capacity());
            assertEquals(baseline + 16384L + 8192L, PinnedDirectBuffer.totalPinnedBytes());
            for (int i = 0; i < 200; i++) {
                assertSame(first5k, p5k.ensureCapacity(5120));
            }
        } finally {
            p12k.release();
            p5k.release();
        }
        assertEquals(baseline, PinnedDirectBuffer.totalPinnedBytes(), "Releasing pinned buffers must return accounting to baseline");
    }

    @Test
    void corePotentialOverflowOver4096AndReentrancyHasZeroCorruption() {
        int n = 5000; // strideCap=8192 -> 262,144B > 128 KiB MAX_PINNED_BYTES (unpinned overflow!)
        double[] xs = new double[n];
        double[] ys = new double[n];
        double[] zs = new double[n];
        double[] charges = new double[n];
        Random rng = new Random(0xC0FFEE42L);
        for (int i = 0; i < n; i++) {
            xs[i] = (rng.nextDouble() - 0.5) * 64.0;
            ys[i] = (rng.nextDouble() - 0.5) * 64.0;
            zs[i] = (rng.nextDouble() - 0.5) * 64.0;
            charges[i] = (rng.nextBoolean() ? 1.0 : -1.0) * (0.25 + rng.nextDouble() * 3.0);
        }
        double qx = 1.25, qy = -2.5, qz = 3.75, qCharge = 1.6;
        double groundTruth = directCoulombGroundTruth(n, xs, ys, zs, charges, qx, qy, qz, qCharge);
        assertTrue(Double.isFinite(groundTruth) && Math.abs(groundTruth) > 1e-6);

        Object owner = new Object();
        double first = CorePotentialEngine.evaluateSoa(owner, n, xs, ys, zs, charges, qx, qy, qz, qCharge);
        double second = CorePotentialEngine.evaluateSoa(owner, n, xs, ys, zs, charges, qx, qy, qz, qCharge);
        double third = CorePotentialEngine.evaluateSoa(owner, n, xs, ys, zs, charges, qx + 0.5, qy, qz, qCharge);
        double gtThird = directCoulombGroundTruth(n, xs, ys, zs, charges, qx + 0.5, qy, qz, qCharge);

        assertEquals(groundTruth, first, 1e-9, "Overflow call #1 must match Coulomb ground truth");
        assertEquals(groundTruth, second, 1e-9, "Overflow call #2 with same owner must not zero-corrupt!");
        assertEquals(gtThird, third, 1e-9, "Overflow call #3 must match shifted query ground truth");

        // Interleaved owners + growing counts on pinned path (no stale syncedCount bleed)
        Object ownerA = new Object();
        Object ownerB = new Object();
        double gt64 = directCoulombGroundTruth(64, xs, ys, zs, charges, qx, qy, qz, qCharge);
        double gt128 = directCoulombGroundTruth(128, xs, ys, zs, charges, qx, qy, qz, qCharge);
        assertEquals(gt64, CorePotentialEngine.evaluateSoa(ownerA, 64, xs, ys, zs, charges, qx, qy, qz, qCharge), 1e-10);
        assertEquals(gt128, CorePotentialEngine.evaluateSoa(ownerB, 128, xs, ys, zs, charges, qx, qy, qz, qCharge), 1e-10);
        assertEquals(gt128, CorePotentialEngine.evaluateSoa(ownerA, 128, xs, ys, zs, charges, qx, qy, qz, qCharge), 1e-10);
        assertEquals(gt64, CorePotentialEngine.evaluateSoa(ownerA, 64, xs, ys, zs, charges, qx, qy, qz, qCharge), 1e-10);
    }

    @Test
    void eightThreadLiveRuntimeFlagsToggleAndServerCleanupQueueAreThreadSafe() throws Exception {
        long panicsBefore = TickRustNative.nativePanicCount();
        AtomicBoolean running = new AtomicBoolean(true);
        AtomicReference<Throwable> firstError = new AtomicReference<>();
        AtomicInteger wrongThreadCallbacks = new AtomicInteger(0);
        AtomicInteger callbackInvocations = new AtomicInteger(0);
        AtomicReference<Thread> serverThreadRef = new AtomicReference<>();

        CountDownLatch serverBound = new CountDownLatch(1);
        Thread serverThread = new Thread(() -> {
            serverThreadRef.set(Thread.currentThread());
            RuntimeFlags.bindServerThread(Thread.currentThread());
            serverBound.countDown();
            try {
                while (running.get()) {
                    RuntimeFlags.drainServerCleanupQueue();
                    try (DirectBufferPool.Lease lease = DirectBufferPool.acquire(8192)) {
                        lease.buffer().putInt(0, 12345);
                    }
                    if (NativeBridgeLoader.isNativeActive()) {
                        assertEquals(7, TickRustNative.nativeSelfTestAdd(3, 4));
                    }
                    CoreBlockEntityClusterEngine.recordHdrSample(0, 500L);
                    Thread.yield();
                }
                RuntimeFlags.drainServerCleanupQueue();
            } catch (Throwable t) {
                firstError.compareAndSet(null, t);
            } finally {
                DirectBufferPool.clearThreadLocalPool();
                RuntimeFlags.clearServerThread();
            }
        }, "tickrust-test-server");
        serverThread.start();
        assertTrue(serverBound.await(5, TimeUnit.SECONDS));

        Runnable checkedCleanup = () -> {
            callbackInvocations.incrementAndGet();
            Thread st = serverThreadRef.get();
            if (st != null && st.isAlive() && Thread.currentThread() != st) {
                wrongThreadCallbacks.incrementAndGet();
            }
        };
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_EXPLOSION_DDA, checkedCleanup);

        Thread[] workers = new Thread[7];
        TickRustModuleId[] modules = TickRustModuleId.ALL;
        CountDownLatch startGate = new CountDownLatch(1);
        for (int w = 0; w < workers.length; w++) {
            final int id = w;
            workers[w] = new Thread(() -> {
                try {
                    startGate.await();
                    Random rng = new Random(0x1000L + id);
                    for (int iter = 0; iter < 300; iter++) {
                        TickRustModuleId mod = modules[rng.nextInt(modules.length)];
                        RuntimeFlags.setModuleEnabled(mod, (iter & 1) == 0);
                        if (iter % 15 == 0) {
                            RuntimeFlags.setModuleEnabled(TickRustModuleId.CORE_EXPLOSION_DDA, false);
                            RuntimeFlags.setModuleEnabled(TickRustModuleId.CORE_EXPLOSION_DDA, true);
                        }
                        if (id == 0 && iter % 25 == 0) {
                            RuntimeFlags.setNativeEnabled(false);
                            RuntimeFlags.setNativeEnabled(true);
                        }
                        if (id == 1 && iter % 40 == 0) {
                            RuntimeFlags.setMasterEnabled(false);
                            RuntimeFlags.setMasterEnabled(true);
                        }
                    }
                } catch (Throwable t) {
                    firstError.compareAndSet(null, t);
                }
            }, "tickrust-flag-worker-" + w);
            workers[w].start();
        }

        startGate.countDown();
        for (Thread worker : workers) {
            worker.join(15_000);
            assertFalse(worker.isAlive(), "Worker thread hung: " + worker.getName());
        }
        running.set(false);
        serverThread.join(15_000);
        assertFalse(serverThread.isAlive(), "Simulated server thread hung");

        assertNull(firstError.get(), "Unexpected concurrent error: " + firstError.get());
        assertEquals(0, wrongThreadCallbacks.get(),
                "Disable callbacks must execute on bound server thread, not worker threads");
        assertTrue(callbackInvocations.get() > 0, "Expected disable callbacks to fire during toggle stress");
        assertEquals(panicsBefore, TickRustNative.nativePanicCount());
    }

    @Test
    void directBufferPoolCrossThreadCloseAndThreadExitReclaimsToZero() throws Exception {
        DirectBufferPool.clearThreadLocalPool();
        // Force epoch bump to discard any prior thread pools
        RuntimeFlags.setNativeEnabled(false);
        RuntimeFlags.setNativeEnabled(true);
        RuntimeFlags.drainServerCleanupQueue();

        BlockingQueue<DirectBufferPool.Lease> handoff = new ArrayBlockingQueue<>(64);
        AtomicReference<Throwable> err = new AtomicReference<>();

        Thread[] producers = new Thread[8];
        for (int i = 0; i < producers.length; i++) {
            final int cap = 4096 << (i % 4);
            producers[i] = new Thread(() -> {
                try {
                    // Lease #1 handed to another thread for cross-thread close()
                    DirectBufferPool.Lease crossLease = DirectBufferPool.acquire(cap);
                    crossLease.buffer().putInt(0, 77);
                    handoff.put(crossLease);

                    // Lease #2 closed on owning thread (stays in LocalPool until thread dies + Cleaner runs)
                    try (DirectBufferPool.Lease localLease = DirectBufferPool.acquire(cap)) {
                        localLease.buffer().putInt(0, 88);
                    }
                } catch (Throwable t) {
                    err.compareAndSet(null, t);
                }
            }, "pool-producer-" + i);
            producers[i].start();
        }

        Thread[] consumers = new Thread[8];
        for (int i = 0; i < consumers.length; i++) {
            consumers[i] = new Thread(() -> {
                try {
                    DirectBufferPool.Lease leased = handoff.poll(5, TimeUnit.SECONDS);
                    assertNotNull(leased, "Expected handed-off lease");
                    leased.close(); // Cross-thread close!
                } catch (Throwable t) {
                    err.compareAndSet(null, t);
                }
            }, "pool-consumer-" + i);
            consumers[i].start();
        }

        for (Thread t : producers) {
            t.join(10_000);
            assertFalse(t.isAlive());
        }
        for (Thread t : consumers) {
            t.join(10_000);
            assertFalse(t.isAlive());
        }
        assertNull(err.get(), "Cross-thread DirectBufferPool.close() threw: " + err.get());

        // Clear local references & wait briefly for Cleaner to reclaim dead producer ThreadLocals
        Arrays.fill(producers, null);
        Arrays.fill(consumers, null);
        DirectBufferPool.clearThreadLocalPool();

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
        while (DirectBufferPool.pooledBytesEstimate() > 0L && System.nanoTime() < deadline) {
            System.gc();
            Thread.sleep(25);
        }
        assertEquals(0L, DirectBufferPool.pooledBytesEstimate(),
                "DirectBufferPool.pooledBytesEstimate() must return to 0 after cross-thread closes and thread exit");
    }

    private static void packExplosion(
            ByteBuffer in, double ox, double oy, double oz,
            int minX, int minY, int minZ, int sx, int sy, int sz,
            float[] rays, float[] atten
    ) {
        in.putDouble(0, ox).putDouble(8, oy).putDouble(16, oz);
        in.putInt(24, minX).putInt(28, minY).putInt(32, minZ);
        in.putInt(36, sx).putInt(40, sy).putInt(44, sz);
        for (int i = 0; i < rays.length; i++) {
            in.putFloat(48 + i * 4, rays[i]);
        }
        int resOff = 48 + rays.length * 4;
        for (int i = 0; i < atten.length; i++) {
            in.putFloat(resOff + i * 4, atten[i]);
        }
    }

    private static double directCoulombGroundTruth(
            int count, double[] xs, double[] ys, double[] zs, double[] charges,
            double qx, double qy, double qz, double queryCharge
    ) {
        double sum = 0.0;
        for (int i = 0; i < count; i++) {
            double dx = xs[i] - qx;
            double dy = ys[i] - qy;
            double dz = zs[i] - qz;
            double d2 = dx * dx + dy * dy + dz * dz;
            if (d2 == 0.0) {
                sum += charges[i] >= 0.0 ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY;
            } else {
                sum += charges[i] / Math.sqrt(d2);
            }
        }
        return sum * queryCharge;
    }
}
