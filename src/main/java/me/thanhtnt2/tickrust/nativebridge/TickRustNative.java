package me.thanhtnt2.tickrust.nativebridge;

import me.thanhtnt2.tickrust.api.NativeStatus;
import me.thanhtnt2.tickrust.api.TickRustMetricsSnapshot;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class TickRustNative {
    public static final int ERR_NULL_OR_INVALID_BUFFER = -1;
    public static final int ERR_INVALID_ARGUMENT = -2;
    public static final int ERR_INVALID_HANDLE = -3;
    public static final int ERR_OUTPUT_CAPACITY = -4;
    public static final int ERR_PANIC_CAUGHT = -5;
    public static final int ERR_CONVERGENCE_OR_SOLVER = -6;
    public static final int ERR_ALIASING_OVERLAP = -7;
    public static final int STATUS_FALLBACK_JAVA = -10;
    public static final int STATUS_NEED_SECTION = -11;

    private TickRustNative() {
    }

    public static void checkWritableDirect(ByteBuffer buf) {
        if (buf == null || !buf.isDirect() || buf.isReadOnly() || buf.order() != ByteOrder.LITTLE_ENDIAN) {
            throw new IllegalArgumentException("Expected writable LITTLE_ENDIAN DirectByteBuffer");
        }
    }

    public static void checkReadableDirect(ByteBuffer buf) {
        if (buf == null || !buf.isDirect() || buf.order() != ByteOrder.LITTLE_ENDIAN) {
            throw new IllegalArgumentException("Expected LITTLE_ENDIAN DirectByteBuffer");
        }
    }

    // 1. Lifecycle / Arena (11)
    public static native int nativeAbiVersion();

    public static native int nativeCpuFeatures();

    public static native int nativeConfigurePool(int requestedThreads);

    public static native int nativeActiveHandles();

    public static native long nativeEstimatedOffheapBytes();

    public static native long nativePanicCount();

    public static native int nativeShutdownAll();

    public static native int nativeSelfTestAdd(int a, int b);

    public static native int nativeSelfTestPanicFirewall();

    public static native long nativeArenaCreateDummy(int bytes);

    public static native int nativeArenaFree(long handle);

    // 2. Core Kernels (9)
    public static native int nativeCoreExplosionDda(ByteBuffer inputBuf, int inputBytes, ByteBuffer outputBuf, int outputBytes);

    public static native double nativeCorePotentialEvalSoa(
            int chargeCount,
            int strideCap,
            double qx,
            double qy,
            double qz,
            double queryCharge,
            ByteBuffer soaBuf
    );

    public static native long nativeCoreBitVoxelCreateWorld();

    public static native long nativeCoreBitVoxelUploadSection(
            long handle,
            int cx,
            int sy,
            int cz,
            int hasHazard,
            ByteBuffer sectionBuf
    );

    public static native int nativeCoreBitVoxelPatchBatch(long handle, ByteBuffer inBuf, int count);

    public static native int nativeCoreBitVoxelEvictSection(long handle, int cx, int sy, int cz);

    public static native int nativeCoreBitVoxelEvictChunk(long handle, int cx, int cz);

    public static native int nativeCoreNaturalSpawnBatch(
            long handle,
            ByteBuffer inSectionsBuf,
            int sectionCount,
            ByteBuffer playerBuf,
            int playerCount,
            int maxPerSection,
            ByteBuffer outCandidatesBuf,
            int maxCandidates
    );

    public static native long nativeCoreBitAStarSolve(
            long handle,
            int sx,
            int sy,
            int sz,
            ByteBuffer targetsBuf,
            int targetCount,
            int maxNodes,
            int maxRange,
            int accuracy,
            int maxFallDist,
            int mobFlags,
            ByteBuffer outBuf,
            int outBytes
    );

    // 3. Compat HBM Radiation (15)
    public static native long nativeHbmRadCreateWorld();

    public static native int nativeHbmRadLoadChunk(long handle, int cx, int cz);

    public static native int nativeHbmRadUnloadChunk(long handle, int cx, int cz);

    public static native double nativeHbmRadGet(long handle, int bx, int by, int bz);

    public static native int nativeHbmRadSet(long handle, int bx, int by, int bz, double value, double maxRad, double epsilon);

    public static native int nativeHbmRadIncrement(long handle, int bx, int by, int bz, double delta, double cap, double maxRad, double epsilon);

    public static native int nativeHbmRadDecrement(long handle, int bx, int by, int bz, double delta, double maxRad, double epsilon);

    public static native int nativeHbmRadRebuildSection(long handle, int cx, int sy, int cz, ByteBuffer wallBitset512);

    public static native int nativeHbmRadStepTick(long handle, double retentionDt, double diffusionDt, double epsilon, double maxRad, int minSy, int maxSy);

    public static native int nativeHbmRadClear(long handle);

    public static native int nativeHbmRadExportChunkMaxima(long handle, ByteBuffer outBuf, int outBytes);

    public static native int nativeHbmRadExportActiveSections(long handle, ByteBuffer outBuf, int outBytes);

    public static native int nativeHbmRadExportPockets(long handle, int filterChunk, int cx, int cz, ByteBuffer outBuf, int outBytes);

    public static native int nativeHbmRadDrainDirtySections(long handle, ByteBuffer outBuf, int maxCount);

    public static native int nativeHbmRadMarkAllDirty(long handle);

    // 4. Compat HBM Nuke & VNT (7)
    public static native int nativeHbmVntMarch(ByteBuffer inputBuf, int inputBytes, ByteBuffer outputBuf, int outputBytes);

    public static native int nativeHbmNukeMk5March(ByteBuffer inputBuf, int inputBytes, ByteBuffer outputBuf, int outputBytes);

    public static native long nativeHbmNukeMk5Create(
            int ox,
            int oy,
            int oz,
            int strength,
            int radius,
            int minX,
            int minY,
            int minZ,
            int sx,
            int sy,
            int sz,
            int totalRays,
            int classCount,
            int tableLen,
            ByteBuffer tablesBuf
    );

    public static native int nativeHbmNukeMk5SetTables(long handle, int classCount, int tableLen, ByteBuffer tablesBuf);

    public static native int nativeHbmNukeMk5UploadChunk(long handle, int cx, int cz, int chunkMinY, int chunkSy, ByteBuffer chunkClassesBuf);

    public static native int nativeHbmNukeMk5StepRays(long handle, int startRay, int rayCount);

    public static native int nativeHbmNukeMk5DrainCarved(long handle, int maxCoords, ByteBuffer outCoordsBuf);

    // 5. Compat PipesNPhysics (2), Create OBB (1), FlowingFluids (7)
    public static native int nativeCompatPipesGaussianSolve(int n, ByteBuffer aBuf, ByteBuffer bBuf, ByteBuffer outXBuf);

    public static native int nativeCompatPipesSolveNetwork(ByteBuffer inBuf, int inBytes, ByteBuffer outBuf, int outBytes);

    public static native int nativeCompatCreateCollideMany(ByteBuffer inBuf, int inBytes, ByteBuffer outBuf, int outBytes);

    public static native long nativeCompatFFCreateWorld();

    public static native int nativeCompatFFBeginTick(long handle, int tickEpoch);

    public static native int nativeCompatFFUploadSection(
            long handle,
            int cx,
            int sy,
            int cz,
            int fluidId,
            int tickEpoch,
            ByteBuffer voxels4096,
            ByteBuffer outEvicted16
    );

    public static native int nativeCompatFFPatchBatch(long handle, ByteBuffer inBuf, int count);

    public static native int nativeCompatFFEvictSection(long handle, int cx, int sy, int cz);

    public static native long nativeCompatFFSolveSlopePacked(
            long handle,
            int ox,
            int oy,
            int oz,
            int fluidId,
            int myAmount,
            int maxDist,
            int mustFindDrop,
            int permIndex
    );

    public static native int nativeCompatFFSolveConnectedPlace(
            long handle,
            int ox,
            int oy,
            int oz,
            int fluidId,
            int amountToPlace,
            int maxDepth,
            int flags,
            long rngSeed,
            ByteBuffer outBuf,
            int outCapacity
    );

    // bit63=1: packed section [cx:22@34..55 | cz:22@12..33 | sy:12@0..11]; bit63=0: (int)packed status
    public static boolean isPackedNeedSection(long packed) {
        return packed < 0L;
    }

    public static int decodePackedStatus(long packed) {
        return (int) packed;
    }

    public static int decodePackedSectionX(long packed) {
        return (int) ((packed << 8) >> 42);
    }

    public static int decodePackedSectionZ(long packed) {
        return (int) ((packed << 30) >> 42);
    }

    public static int decodePackedSectionY(long packed) {
        return (int) ((packed << 52) >> 52);
    }

    public static long packNeedSection(int cx, int sy, int cz) {
        return (1L << 63)
                | (((long) (cx & 0x3F_FFFF)) << 34)
                | (((long) (cz & 0x3F_FFFF)) << 12)
                | ((long) (sy & 0xFFF));
    }

    public static int configurePoolSafe(int requestedThreads) {
        if (!NativeBridgeLoader.isNativeActive()) {
            return 1;
        }
        return nativeConfigurePool(requestedThreads);
    }

    public static int shutdownAllSafe() {
        DirectBufferPool.clearThreadLocalPool();
        if (NativeBridgeLoader.isLibraryLoaded()) {
            return nativeShutdownAll();
        }
        return 0;
    }

    public static long nativeArenaBytesEstimate() {
        if (NativeBridgeLoader.isLibraryLoaded()
                && NativeBridgeLoader.abiVersion() == NativeBridgeLoader.EXPECTED_ABI_VERSION) {
            try {
                return nativeEstimatedOffheapBytes();
            } catch (UnsatisfiedLinkError ignored) {
            }
        }
        return 0L;
    }

    public static TickRustMetricsSnapshot snapshotMetrics() {
        NativeStatus st = NativeBridgeLoader.status();
        int handles = 0;
        long offheap = DirectBufferPool.pooledBytesEstimate() + PinnedDirectBuffer.totalPinnedBytes();
        long panics = 0;
        int workerThreads = RuntimeFlags.getRustWorkerThreads();
        if (NativeBridgeLoader.isLibraryLoaded()
                && NativeBridgeLoader.abiVersion() == NativeBridgeLoader.EXPECTED_ABI_VERSION) {
            try {
                handles = nativeActiveHandles();
                offheap += nativeEstimatedOffheapBytes();
                panics = nativePanicCount();
            } catch (UnsatisfiedLinkError ignored) {
            }
        }
        return new TickRustMetricsSnapshot(
                st,
                NativeBridgeLoader.detectedPlatform(),
                NativeBridgeLoader.abiVersion(),
                NativeBridgeLoader.cpuFeatures(),
                workerThreads,
                handles,
                offheap,
                panics,
                RuntimeFlags.countEnabledModules(),
                TickRustModuleId.ALL.length
        );
    }
}
