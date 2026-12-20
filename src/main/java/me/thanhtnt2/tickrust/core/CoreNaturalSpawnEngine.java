package me.thanhtnt2.tickrust.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.PinnedDirectBuffer;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.nio.ByteBuffer;
import java.util.List;

public final class CoreNaturalSpawnEngine {
    private static final int MAX_SECTIONS_PER_COLUMN = 64;
    private static final int HDR_SLOT_SPAWNER = 7;

    private static final ThreadLocal<PinnedDirectBuffer> SECTIONS_BUF =
            ThreadLocal.withInitial(() -> new PinnedDirectBuffer(4096));
    private static final ThreadLocal<PinnedDirectBuffer> PLAYERS_BUF =
            ThreadLocal.withInitial(() -> new PinnedDirectBuffer(4096));
    private static final ThreadLocal<PinnedDirectBuffer> OUT_BUF =
            ThreadLocal.withInitial(() -> new PinnedDirectBuffer(4096));
    private static final ThreadLocal<int[]> SECTION_YS_SCRATCH =
            ThreadLocal.withInitial(() -> new int[MAX_SECTIONS_PER_COLUMN]);

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_BITMASK_SPAWNER, CoreNaturalSpawnEngine::releaseBuffers);
        RuntimeFlags.registerNativeDisableCallback(CoreNaturalSpawnEngine::releaseBuffers);
    }

    private CoreNaturalSpawnEngine() {
    }

    public static void releaseBuffers() {
        SECTIONS_BUF.get().release();
        PLAYERS_BUF.get().release();
        OUT_BUF.get().release();
    }

    public static boolean canConservativelySkipChunk(MobCategory category, ServerLevel level, LevelChunk chunk) {
        if (category != MobCategory.MONSTER && category != MobCategory.CREATURE) {
            return false;
        }
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_BITMASK_SPAWNER) || !NativeBridgeLoader.isNativeActive()) {
            return false;
        }
        if (level == null || chunk == null) {
            return false;
        }
        boolean telemetry = RuntimeFlags.isTelemetryEnabled();
        long t0 = telemetry ? System.nanoTime() : 0L;

        int cx = chunk.getPos().x;
        int cz = chunk.getPos().z;
        double chunkMinX = cx << 4;
        double chunkMaxX = chunkMinX + 16.0;
        double chunkMinZ = cz << 4;
        double chunkMaxZ = chunkMinZ + 16.0;
        int despawnDist = category.getDespawnDistance();
        double maxDistSq = despawnDist > 0 ? (double) despawnDist * despawnDist : Double.POSITIVE_INFINITY;

        List<ServerPlayer> players = level.players();
        int totalPlayers = players.size();
        int activePlayerCount = 0;
        boolean anyInHorizontalRange = false;
        for (int i = 0; i < totalPlayers; i++) {
            ServerPlayer sp = players.get(i);
            if (sp.isSpectator()) {
                continue;
            }
            activePlayerCount++;
            if (!anyInHorizontalRange) {
                double px = sp.getX();
                double pz = sp.getZ();
                double dx = px < chunkMinX ? (chunkMinX - px) : (px > chunkMaxX ? (px - chunkMaxX) : 0.0);
                double dz = pz < chunkMinZ ? (chunkMinZ - pz) : (pz > chunkMaxZ ? (pz - chunkMaxZ) : 0.0);
                if (dx * dx + dz * dz <= maxDistSq) {
                    anyInHorizontalRange = true;
                }
            }
        }
        if (activePlayerCount == 0) {
            if (telemetry) {
                CoreBlockEntityClusterEngine.recordModuleCall(
                        TickRustModuleId.CORE_BITMASK_SPAWNER,
                        true,
                        false,
                        true,
                        System.nanoTime() - t0,
                        HDR_SLOT_SPAWNER
                );
            }
            return true;
        }
        if (!anyInHorizontalRange) {
            boolean skipFar = (category == MobCategory.MONSTER);
            if (telemetry) {
                CoreBlockEntityClusterEngine.recordModuleCall(
                        TickRustModuleId.CORE_BITMASK_SPAWNER,
                        true,
                        false,
                        skipFar,
                        System.nanoTime() - t0,
                        HDR_SLOT_SPAWNER
                );
            }
            return skipFar;
        }

        LevelChunkSection[] sections = chunk.getSections();
        int totalSections = sections.length;
        if (totalSections == 0 || totalSections > MAX_SECTIONS_PER_COLUMN) {
            return false;
        }

        int minSy = chunk.getMinSection();
        int[] sectionYs = SECTION_YS_SCRATCH.get();
        int secCount = 0;
        boolean prevHasBlocks = false;
        for (int i = 0; i < totalSections; i++) {
            LevelChunkSection sec = sections[i];
            if (sec != null && CoreVoxelGridBridge.isSectionCompacted(sec)) {
                return false;
            }
            boolean hasBlocks = sec != null && !sec.hasOnlyAir();
            if (hasBlocks || prevHasBlocks) {
                sectionYs[secCount++] = minSy + i;
            }
            prevHasBlocks = hasBlocks;
        }
        if (secCount == 0) {
            return true;
        }

        long worldHandle = CoreVoxelGridBridge.prepareWorldHandleForNaturalSpawn(level, chunk, sectionYs, secCount);
        if (worldHandle <= 0L) {
            return false;
        }

        int maxCandidates = Math.max(16, secCount * 2);

        int emitted;
        try (PinnedDirectBuffer.Lease secLease = SECTIONS_BUF.get().acquire(secCount * 12);
             PinnedDirectBuffer.Lease outLease = OUT_BUF.get().acquire(maxCandidates * 16)) {
            ByteBuffer secBuf = secLease.buffer();
            for (int i = 0; i < secCount; i++) {
                int off = i * 12;
                secBuf.putInt(off, cx);
                secBuf.putInt(off + 4, sectionYs[i]);
                secBuf.putInt(off + 8, cz);
            }
            ByteBuffer outBuf = outLease.buffer();
            TickRustNative.checkReadableDirect(secBuf);
            TickRustNative.checkWritableDirect(outBuf);

            try (PinnedDirectBuffer.Lease pLease = PLAYERS_BUF.get().acquire(activePlayerCount * 24)) {
                ByteBuffer pBuf = pLease.buffer();
                int pIdx = 0;
                for (int i = 0; i < totalPlayers; i++) {
                    ServerPlayer sp = players.get(i);
                    if (sp.isSpectator()) {
                        continue;
                    }
                    int off = pIdx * 24;
                    pBuf.putDouble(off, sp.getX());
                    pBuf.putDouble(off + 8, sp.getY());
                    pBuf.putDouble(off + 16, sp.getZ());
                    pIdx++;
                }
                TickRustNative.checkReadableDirect(pBuf);
                emitted = TickRustNative.nativeCoreNaturalSpawnBatch(
                        worldHandle, secBuf, secCount, pBuf, activePlayerCount, 1, outBuf, maxCandidates
                );
            }
        }

        boolean skip = emitted == 0;
        if (telemetry) {
            CoreBlockEntityClusterEngine.recordModuleCall(
                    TickRustModuleId.CORE_BITMASK_SPAWNER,
                    emitted >= 0,
                    emitted < 0,
                    skip,
                    System.nanoTime() - t0,
                    HDR_SLOT_SPAWNER
            );
        }
        return skip;
    }
}
