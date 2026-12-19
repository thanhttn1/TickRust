package me.thanhtnt2.tickrust.nativebridge;

import me.thanhtnt2.tickrust.api.NativeStatus;
import me.thanhtnt2.tickrust.api.TickRustMetricsSnapshot;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;

import java.nio.ByteBuffer;

public final class TickRustNative {
    public static final int ERR_NULL_OR_INVALID_BUFFER = -1;
    public static final int ERR_INVALID_ARGUMENT = -2;
    public static final int ERR_INVALID_HANDLE = -3;
    public static final int ERR_OUTPUT_CAPACITY = -4;
    public static final int ERR_PANIC_CAUGHT = -5;
    public static final int ERR_CONVERGENCE_OR_SOLVER = -6;
    public static final int STATUS_FALLBACK_JAVA = -10;
    public static final int STATUS_NEED_SECTION = -11;

    private TickRustNative() {
    }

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

    public static native int nativeCoreSolveAStar(ByteBuffer inputBuf, int inputBytes, ByteBuffer outputBuf, int outputBytes);

    public static native int nativeCoreEntitySpatialPush(int entityCount, ByteBuffer inputBuf, ByteBuffer outputBuf);

    public static native int nativeCoreEntitySpatialMerge(
            ByteBuffer inBuf,
            int count,
            double radiusXZ,
            double radiusY,
            ByteBuffer outPairsBuf,
            int maxPairs
    );

    public static native int nativeCoreTrackerDiff(
            int entityCount,
            int playerCount,
            ByteBuffer entityBuf,
            ByteBuffer playerBuf,
            ByteBuffer bitsetBuf,
            ByteBuffer outDeltasBuf,
            int outDeltasBytes
    );

    public static native int nativeCoreExplosionDda(ByteBuffer inputBuf, int inputBytes, ByteBuffer outputBuf, int outputBytes);

    public static native double nativeCorePotentialEval(
            int chargeCount,
            double qx,
            double qy,
            double qz,
            double queryCharge,
            ByteBuffer chargesBuf
    );

    public static native long nativeCoreVoxelCreateWorld();

    public static native int nativeCoreVoxelUploadSection(long handle, int cx, int sy, int cz, ByteBuffer nibbles2048);

    public static native int nativeCoreVoxelPatchBatch(long handle, ByteBuffer inBuf, int count);

    public static native int nativeCoreVoxelEvictSection(long handle, int cx, int sy, int cz);

    public static native long nativeCoreVoxelRaycastLos(long handle, double x0, double y0, double z0, double x1, double y1, double z1);

    public static native long nativeCoreVoxelSolveAStar(
            long handle,
            int sx,
            int sy,
            int sz,
            int tx,
            int ty,
            int tz,
            int maxNodes,
            int maxRange,
            int mobFlags,
            ByteBuffer outBuf,
            int outBytes
    );

    public static native long nativeCoreGovernorRecordTick(
            long tickDurationNs,
            double targetMspt,
            double tier2StartMs,
            double tier3StartMs,
            double hardCapMs,
            int maxStride
    );

    public static native int nativeCoreGovernorReset();

    public static native long nativeTelemetryCreate();

    public static native int nativeTelemetryRecord(long handle, ByteBuffer samplesBuf, int sampleCount);

    public static native int nativeTelemetryExportTop(long handle, int maxK, ByteBuffer outBuf, int outBytes);

    public static native void nativeCoreTelemetryRecordHdr(int slotId, long durationNs);

    public static native int nativeCoreTelemetryExportHdr(ByteBuffer outBuf, int maxSlots);

    public static native int nativeCoreTelemetryResetHdr();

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

    public static native int nativeHbmNukeMk5March(ByteBuffer inputBuf, int inputBytes, ByteBuffer outputBuf, int outputBytes);

    public static native int nativeHbmVntMarch(ByteBuffer inputBuf, int inputBytes, ByteBuffer outputBuf, int outputBytes);

    public static native long nativeHbmWeightedShareU128(long amount, long share, long total, long cap);

    public static native int nativeHbmSolveDebitBatch(int count, long totalToDistribute, long totalWeight, int startCursor, ByteBuffer sharesBuf, ByteBuffer outDebitsBuf);

    public static native int nativeHbmRbmkHeat2D(ByteBuffer inputBuf, int inputBytes, ByteBuffer outputBuf, int outputBytes);

    public static native int nativeCompatFloodFill3D(ByteBuffer inputBuf, int inputBytes, ByteBuffer outputBuf, int outputBytes);

    public static native int nativeCompatPipesGaussianSolve(int n, ByteBuffer aBuf, ByteBuffer bBuf, ByteBuffer outXBuf);

    public static native int nativeCompatPipesSparseCg(ByteBuffer inputBuf, int inputBytes, ByteBuffer outXBuf, int outXBytes);

    public static native int nativeCompatPipesSolveNetwork(ByteBuffer inBuf, int inBytes, ByteBuffer outBuf, int outBytes);

    public static native int nativeCompatCreateCollideMany(ByteBuffer inBuf, int inBytes, ByteBuffer outBuf, int outBytes);

    public static native long nativeCompatFFCreateWorld();

    public static native int nativeCompatFFBeginTick(long handle, int tickEpoch);

    public static native int nativeCompatFFUploadSection(long handle, int cx, int sy, int cz, int fluidId, int tickEpoch, ByteBuffer voxels4096);

    public static native int nativeCompatFFPatchVoxel(long handle, int bx, int by, int bz, int fluidId, int encodedVoxel);

    public static native int nativeCompatFFPatchBatch(long handle, ByteBuffer inBuf, int count);

    public static native int nativeCompatFFEvictSection(long handle, int cx, int sy, int cz);

    public static native int nativeCompatFFSolveSlope(long handle, int ox, int oy, int oz, int fluidId, int myAmount, int maxDist, int mustFindDrop, int permIndex, ByteBuffer outMeta16);

    public static native long nativeCompatFFSolveSlopePacked(long handle, int ox, int oy, int oz, int fluidId, int myAmount, int maxDist, int mustFindDrop, int permIndex);

    public static native int nativeCompatFFSolveConnectedPlace(long handle, int ox, int oy, int oz, int fluidId, int amountToPlace, int maxDepth, int flags, long rngSeed, ByteBuffer outBuf, int outCapacity);

    public static native int nativeCompatNrBatchDda(ByteBuffer inputBuf, int inputBytes, ByteBuffer outputBuf, int outputBytes);

    public static native int nativeCompatSmogStep2D(ByteBuffer inputBuf, int inputBytes, ByteBuffer outputBuf, int outputBytes);

    public static native int nativeCompatSweptAabbVoxels(int boxCount, ByteBuffer entityBuf, ByteBuffer boxesBuf, ByteBuffer outBuf);

    public static native int nativeCompatMekHeatStep(ByteBuffer inputBuf, int inputBytes, ByteBuffer outputBuf, int outputBytes);

    // bit63=1: need-section [cx:22@34..55 | cz:22@12..33 | sy:12@0..11]; bit63=0: (int)packed status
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
