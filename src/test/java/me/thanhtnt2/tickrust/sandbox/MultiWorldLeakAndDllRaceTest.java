package me.thanhtnt2.tickrust.sandbox;

import me.thanhtnt2.tickrust.api.NativeStatus;
import me.thanhtnt2.tickrust.compat.hbm.HbmFastCaches;
import me.thanhtnt2.tickrust.compat.industrial.AdAstraGravityCache;
import me.thanhtnt2.tickrust.compat.sable.SableIdleCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.core.CoreAStarEngine;
import me.thanhtnt2.tickrust.core.CoreBlockEntityClusterEngine;
import me.thanhtnt2.tickrust.core.CoreEntitySpatialEngine;
import me.thanhtnt2.tickrust.core.CoreExplosionDdaEngine;
import me.thanhtnt2.tickrust.core.CoreMsptGovernor;
import me.thanhtnt2.tickrust.core.CoreNaturalSpawnEngine;
import me.thanhtnt2.tickrust.core.CorePoiPrefetchManager;
import me.thanhtnt2.tickrust.core.CorePotentialEngine;
import me.thanhtnt2.tickrust.core.CoreSymmetricLosCache;
import me.thanhtnt2.tickrust.core.TickRustPoiPrefetchAccess;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.PinnedDirectBuffer;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-04 & T-05: 10x multi-world load/stop zero-leak verification, POI WeakReference pruning,
 * Quad-JVM concurrent Windows DLL extraction race, and nativeEnabled=false zero-extraction proof.
 */
final class MultiWorldLeakAndDllRaceTest {

    @BeforeAll
    static void initNative() {
        RuntimeFlags.resetToDefaults();
        System.setProperty("tickrust.native.dir", Path.of("native/target/release").toAbsolutePath().toString());
        NativeStatus st = NativeBridgeLoader.init();
        assertEquals(NativeStatus.ACTIVE, st, "Native Rust engine must be ACTIVE: " + NativeBridgeLoader.failureReason());
    }

    @AfterEach
    void cleanup() {
        teardownAllState();
        RuntimeFlags.resetToDefaults();
    }

    private static void teardownAllState() {
        RuntimeFlags.drainServerCleanupQueue();
        CoreAStarEngine.clearAll();
        CoreEntitySpatialEngine.clearAll();
        CoreSymmetricLosCache.clearAll();
        CoreExplosionDdaEngine.releaseBuffers();
        CorePotentialEngine.releaseBuffers();
        CoreNaturalSpawnEngine.releaseBuffers();
        CorePoiPrefetchManager.clearAll();
        CoreMsptGovernor.reset();
        CoreBlockEntityClusterEngine.shutdownTelemetry();
        CoreBlockEntityClusterEngine.resetModuleStats();
        HbmFastCaches.clearAll();
        AdAstraGravityCache.clearAll();
        SableIdleCaches.clearAll();
        DirectBufferPool.clearThreadLocalPool();
        TickRustNative.shutdownAllSafe();
    }

    @Test
    void tenMultiWorldLifecyclesLeaveZeroHandlesOffheapPinnedPooledAndBuckets() {
        // Ensure clean baseline before starting the 10-cycle soak
        teardownAllState();
        assertEquals(0, TickRustNative.nativeActiveHandles());
        assertEquals(0L, TickRustNative.nativeEstimatedOffheapBytes());

        ByteBuffer secBuf = ByteBuffer.allocateDirect(512 + 512 + 2048).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer ffVox = ByteBuffer.allocateDirect(4096).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer ffEv = ByteBuffer.allocateDirect(16).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer mk5Tables = ByteBuffer.allocateDirect(2 * 17 * 8).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 17; i++) {
            mk5Tables.putDouble(17 * 8 + i * 8, 1.0);
        }

        double[] xs = new double[64];
        double[] ys = new double[64];
        double[] zs = new double[64];
        double[] cs = new double[64];
        for (int i = 0; i < 64; i++) {
            xs[i] = i + 0.5;
            ys[i] = 64.0;
            zs[i] = 0.5;
            cs[i] = 1.0;
        }

        for (int cycle = 0; cycle < 10; cycle++) {
            long bitVoxel = TickRustNative.nativeCoreBitVoxelCreateWorld();
            long hbmRad = TickRustNative.nativeHbmRadCreateWorld();
            long hbmMk5 = TickRustNative.nativeHbmNukeMk5Create(
                    8, 64, 8, 16, 16, 0, 48, 0, 16, 32, 16, 64, 2, 17, mk5Tables);
            long ffWorld = TickRustNative.nativeCompatFFCreateWorld();

            assertTrue(bitVoxel > 0L && hbmRad > 0L && hbmMk5 > 0L && ffWorld > 0L,
                    "All 4 native worlds must allocate in cycle " + cycle);
            assertEquals(4, TickRustNative.nativeActiveHandles(), "Expected 4 active handles in cycle " + cycle);

            // Exercise all native & Java subsystems
            assertTrue(TickRustNative.nativeCoreBitVoxelUploadSection(bitVoxel, cycle, 0, 0, 0, secBuf) >= 0L);
            assertEquals(0, TickRustNative.nativeHbmRadLoadChunk(hbmRad, cycle, 0));
            assertEquals(0, TickRustNative.nativeHbmRadSet(hbmRad, cycle * 16 + 1, 64, 1, 250.0, 10000.0, 1e-5));
            assertTrue(TickRustNative.nativeHbmRadStepTick(hbmRad, 0.99, 0.05, 1e-5, 10000.0, -4, 20) >= 0);
            assertTrue(TickRustNative.nativeCompatFFUploadSection(ffWorld, cycle, 0, 0, 1, cycle + 1, ffVox, ffEv) >= 0);

            double pot = CorePotentialEngine.evaluateSoa(new Object(), 64, xs, ys, zs, cs, 0.0, 64.0, 0.0, 1.0);
            assertTrue(Double.isFinite(pot) && pot > 0.0);

            CoreBlockEntityClusterEngine.recordHdrSample(0, 1200L + cycle);
            CoreBlockEntityClusterEngine.recordTiming("cycle_bucket_" + cycle, 9000L);
            CoreMsptGovernor.onServerTickPre();
            CoreMsptGovernor.onServerTickPost();

            AtomicInteger cleared = new AtomicInteger();
            CorePoiPrefetchManager.register(new TickRustPoiPrefetchAccess() {
                @Override
                public void tickrust$prefetchColumn(ChunkPos pos) {
                }

                @Override
                public void tickrust$sweepExpiredPrefetches(long nowMs) {
                }

                @Override
                public void tickrust$clearPrefetches() {
                    cleared.incrementAndGet();
                }
            });

            // Simulate full server stop / world unload
            teardownAllState();

            assertEquals(1, cleared.get(), "POI prefetch access must be cleared on server stop");
            assertEquals(0, TickRustNative.nativeActiveHandles(), "Handle leak in cycle " + cycle);
            assertEquals(0L, TickRustNative.nativeEstimatedOffheapBytes(), "Offheap byte leak in cycle " + cycle);
            assertEquals(0L, PinnedDirectBuffer.totalPinnedBytes(), "Pinned buffer leak in cycle " + cycle);
            assertEquals(0L, DirectBufferPool.pooledBytesEstimate(), "Pooled buffer leak in cycle " + cycle);

            CoreBlockEntityClusterEngine.HdrSlotStats[] hdr = CoreBlockEntityClusterEngine.exportHdrSlots();
            for (CoreBlockEntityClusterEngine.HdrSlotStats slot : hdr) {
                assertEquals(0L, slot.count(), "HDR slot " + slot.slotId() + " not cleared in cycle " + cycle);
            }
            List<String> report = CoreBlockEntityClusterEngine.topReportLines(5);
            assertTrue(report.size() == 1 && report.get(0).contains("No timing samples"),
                    "BE timing buckets must be empty after cycle " + cycle + ", got: " + report);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void poiPrefetchManagerPrunesDeadWeakReferencesAfterGc() throws Exception {
        Field instField = CorePoiPrefetchManager.class.getDeclaredField("INSTANCES");
        instField.setAccessible(true);
        CopyOnWriteArrayList<java.lang.ref.WeakReference<TickRustPoiPrefetchAccess>> instances =
                (CopyOnWriteArrayList<java.lang.ref.WeakReference<TickRustPoiPrefetchAccess>>) instField.get(null);

        // First flush any prior ephemeral test instances so baseline is clean (0)
        System.gc();
        CorePoiPrefetchManager.clearAll();
        instances.clear();

        AtomicInteger liveSweeps = new AtomicInteger();
        TickRustPoiPrefetchAccess liveAccess = new TickRustPoiPrefetchAccess() {
            @Override
            public void tickrust$prefetchColumn(ChunkPos pos) {
            }

            @Override
            public void tickrust$sweepExpiredPrefetches(long nowMs) {
                liveSweeps.incrementAndGet();
            }

            @Override
            public void tickrust$clearPrefetches() {
            }
        };
        CorePoiPrefetchManager.register(liveAccess);
        registerEphemeralPoiAccess();
        assertEquals(2, instances.size(), "Expected 1 live + 1 ephemeral WeakReference");

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
        while (instances.size() > 1 && System.nanoTime() < deadline) {
            System.gc();
            for (int t = 0; t < 200; t++) {
                CorePoiPrefetchManager.onServerTickPost();
            }
            Thread.sleep(20);
        }
        assertEquals(1, instances.size(),
                "Dead WeakReference in CorePoiPrefetchManager.INSTANCES must be pruned on sweep while retaining live access");
        assertSame(liveAccess, instances.get(0).get(), "Live TickRustPoiPrefetchAccess must remain registered");
        assertTrue(liveSweeps.get() >= 1, "Live access must have been swept during onServerTickPost()");
    }

    private static void registerEphemeralPoiAccess() {
        CorePoiPrefetchManager.register(new TickRustPoiPrefetchAccess() {
            @Override
            public void tickrust$prefetchColumn(ChunkPos pos) {
            }

            @Override
            public void tickrust$sweepExpiredPrefetches(long nowMs) {
            }

            @Override
            public void tickrust$clearPrefetches() {
            }
        });
    }

    @Test
    void quadJvmConcurrentWindowsDllExtractionRaceProducesFourActiveAndZeroOrphanTmp(@TempDir Path tempDir) throws Exception {
        Path freshHome = tempDir.resolve("home-race");
        Path readyDir = tempDir.resolve("ready");
        Path goFile = tempDir.resolve("go.flag");
        Files.createDirectories(freshHome);
        Files.createDirectories(readyDir);

        String javaBin = Path.of(System.getProperty("java.home"), "bin", "java.exe").toString();
        if (!Files.isRegularFile(Path.of(javaBin))) {
            javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        }
        String cp = System.getProperty("java.class.path");

        int numJvms = 4;
        Process[] procs = new Process[numJvms];
        Path[] readyFiles = new Path[numJvms];
        Path[] logFiles = new Path[numJvms];
        for (int i = 0; i < numJvms; i++) {
            readyFiles[i] = readyDir.resolve("ready-" + i + ".flag");
            logFiles[i] = tempDir.resolve("child-" + i + ".log");
            Path runDir = tempDir.resolve("run-" + i);
            Files.createDirectories(runDir);
            ProcessBuilder pb = new ProcessBuilder(
                    javaBin,
                    "-Xmx192m",
                    "-Duser.home=" + freshHome.toAbsolutePath(),
                    "-Dtickrust.config.dir=" + tempDir.resolve("cfg-" + i).toAbsolutePath(),
                    "-cp", cp,
                    ChildRunner.class.getName(),
                    "race",
                    readyFiles[i].toAbsolutePath().toString(),
                    goFile.toAbsolutePath().toString()
            );
            pb.directory(runDir.toFile());
            pb.redirectErrorStream(true);
            pb.redirectOutput(logFiles[i].toFile());
            procs[i] = pb.start();
        }

        // Wait until all 4 child JVMs have loaded classes and reached the exact extraction barrier
        long readyDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
        for (Path rf : readyFiles) {
            while (!Files.exists(rf) && System.nanoTime() < readyDeadline) {
                Thread.sleep(20);
            }
            assertTrue(Files.exists(rf), "Child JVM failed to reach extraction barrier: " + rf.getFileName());
        }
        Files.writeString(goFile, "GO", StandardCharsets.UTF_8);

        List<String> outputs = new ArrayList<>();
        for (int i = 0; i < numJvms; i++) {
            boolean finished = procs[i].waitFor(30, TimeUnit.SECONDS);
            String out = Files.exists(logFiles[i]) ? Files.readString(logFiles[i], StandardCharsets.UTF_8) : "";
            outputs.add(out);
            if (!finished) {
                procs[i].destroyForcibly();
                fail("Child JVM #" + i + " timed out. Output:\n" + out);
            }
            assertEquals(0, procs[i].exitValue(), "Child JVM #" + i + " failed:\n" + out);
            assertTrue(out.contains("CHILD_OK ACTIVE ABI=2"),
                    "Child JVM #" + i + " did not reach ACTIVE ABI=2:\n" + out);
        }

        // Verify extracted DLL SHA-256 matches embedded resource and ZERO orphan staging-*.tmp remain
        Path nativesRoot = freshHome.resolve(".tickrust").resolve("natives");
        assertTrue(Files.isDirectory(nativesRoot), "Expected extraction root: " + nativesRoot);
        String expectedSha = sha256Hex(Files.readAllBytes(
                Path.of("src/main/resources/natives/windows-x64/tickrust_native.dll")));

        List<Path> extractedDlls = new ArrayList<>();
        List<Path> orphanTmps = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(nativesRoot)) {
            walk.filter(Files::isRegularFile).forEach(p -> {
                String name = p.getFileName().toString();
                if (name.startsWith("staging-") || name.endsWith(".tmp")) {
                    orphanTmps.add(p);
                } else if (name.equals("tickrust_native.dll")) {
                    extractedDlls.add(p);
                }
            });
        }
        assertTrue(orphanTmps.isEmpty(), "Found orphan staging/tmp files after race: " + orphanTmps);
        assertEquals(1, extractedDlls.size(), "Expected exactly 1 canonical tickrust_native.dll, got: " + extractedDlls);
        assertEquals(expectedSha, sha256Hex(Files.readAllBytes(extractedDlls.get(0))),
                "Extracted DLL SHA-256 mismatch after concurrent quad-JVM race");
    }

    @Test
    void nativeEnabledFalseSkipsDllLoadAndExtractsZeroFiles(@TempDir Path tempDir) throws Exception {
        Path freshHome = tempDir.resolve("home-disabled");
        Files.createDirectories(freshHome);

        String javaBin = Path.of(System.getProperty("java.home"), "bin", "java.exe").toString();
        if (!Files.isRegularFile(Path.of(javaBin))) {
            javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        }
        String cp = System.getProperty("java.class.path");

        Path runDir = tempDir.resolve("run-disabled");
        Path logFile = tempDir.resolve("child-disabled.log");
        Files.createDirectories(runDir);
        ProcessBuilder pb = new ProcessBuilder(
                javaBin,
                "-Xmx192m",
                "-Duser.home=" + freshHome.toAbsolutePath(),
                "-Dtickrust.config.dir=" + tempDir.resolve("cfg-disabled").toAbsolutePath(),
                "-cp", cp,
                ChildRunner.class.getName(),
                "disabled"
        );
        pb.directory(runDir.toFile());
        pb.redirectErrorStream(true);
        pb.redirectOutput(logFile.toFile());
        Process p = pb.start();
        boolean finished = p.waitFor(25, TimeUnit.SECONDS);
        String out = Files.exists(logFile) ? Files.readString(logFile, StandardCharsets.UTF_8) : "";
        if (!finished) {
            p.destroyForcibly();
            fail("Disabled-mode child JVM timed out:\n" + out);
        }
        assertEquals(0, p.exitValue(), "Disabled-mode child JVM failed:\n" + out);
        assertTrue(out.contains("DISABLED_OK"), "Unexpected disabled-mode child output:\n" + out);

        Path nativesRoot = freshHome.resolve(".tickrust").resolve("natives");
        if (Files.exists(nativesRoot)) {
            try (Stream<Path> walk = Files.walk(nativesRoot)) {
                List<Path> leaked = walk.filter(Files::isRegularFile).toList();
                assertTrue(leaked.isEmpty(),
                        "nativeEnabled=false must extract 0 files, found: " + leaked);
            }
        }
    }

    private static String sha256Hex(byte[] bytes) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] dig = md.digest(bytes);
        StringBuilder sb = new StringBuilder(dig.length * 2);
        for (byte b : dig) {
            sb.append(Character.forDigit((b >>> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    /**
     * Separate entry point executed inside spawned child JVMs for T-05 extraction race & nativeEnabled=false proof.
     */
    public static final class ChildRunner {
        public static void main(String[] args) throws Exception {
            if (args.length < 1) {
                throw new IllegalArgumentException("Expected mode arg");
            }
            if ("race".equals(args[0])) {
                Path readyFile = Path.of(args[1]);
                Path goFile = Path.of(args[2]);
                // Preload classes before signaling ready so all 4 JVMs hit NativeBridgeLoader.init() simultaneously
                Class.forName(NativeBridgeLoader.class.getName());
                Files.writeString(readyFile, "READY", StandardCharsets.UTF_8);
                long waitUntil = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
                while (!Files.exists(goFile) && System.nanoTime() < waitUntil) {
                    Thread.sleep(5);
                }
                NativeStatus status = NativeBridgeLoader.init();
                if (status != NativeStatus.ACTIVE) {
                    throw new IllegalStateException("Expected ACTIVE, got " + status + " (" + NativeBridgeLoader.failureReason() + ")");
                }
                int abi = TickRustNative.nativeAbiVersion();
                int sum = TickRustNative.nativeSelfTestAdd(19, 23);
                if (abi != 2 || sum != 42) {
                    throw new IllegalStateException("Bad ABI/selftest: abi=" + abi + ", sum=" + sum);
                }
                System.out.println("CHILD_OK ACTIVE ABI=" + abi);
                System.out.flush();
                System.exit(0);
            }
            if ("disabled".equals(args[0])) {
                RuntimeFlags.setNativeEnabled(false);
                NativeStatus status = NativeBridgeLoader.init();
                if (status != NativeStatus.FALLBACK_DISABLED_BY_CONFIG) {
                    throw new IllegalStateException("Expected FALLBACK_DISABLED_BY_CONFIG, got " + status);
                }
                if (NativeBridgeLoader.isLibraryLoaded() || NativeBridgeLoader.isNativeActive()) {
                    throw new IllegalStateException("Library must NOT be loaded when nativeEnabled=false");
                }
                System.out.println("DISABLED_OK");
                System.out.flush();
                System.exit(0);
            }
            throw new IllegalArgumentException("Unknown mode: " + args[0]);
        }
    }
}
