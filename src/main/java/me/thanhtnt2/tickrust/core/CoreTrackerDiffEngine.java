package me.thanhtnt2.tickrust.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.PinnedDirectBuffer;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;

import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

public final class CoreTrackerDiffEngine {
    private static final double COALESCE_MSPT_THRESHOLD = 32.0;
    private static final double COALESCE_FAR_DIST_SQ = 48.0 * 48.0;
    private static final double COALESCE_SLOW_SPEED_SQ = 0.0025;
    private static final int HDR_SLOT_TRACKER = 6;

    private static final Map<ServerLevel, LevelPlayerHash> LEVEL_HASHES = new WeakHashMap<>();
    private static final WeakReference<ServerLevel> EMPTY_LEVEL_REF = new WeakReference<>(null);
    private static WeakReference<ServerLevel> lastLevelRef = EMPTY_LEVEL_REF;
    private static LevelPlayerHash lastHash;

    private static final ThreadLocal<PinnedDirectBuffer> ENTITY_BUF =
            ThreadLocal.withInitial(() -> new PinnedDirectBuffer(256 * 1024));
    private static final ThreadLocal<PinnedDirectBuffer> PLAYER_BUF =
            ThreadLocal.withInitial(() -> new PinnedDirectBuffer(64 * 1024));
    private static final ThreadLocal<PinnedDirectBuffer> BITSET_BUF =
            ThreadLocal.withInitial(() -> new PinnedDirectBuffer(256 * 1024));
    private static final ThreadLocal<PinnedDirectBuffer> DELTA_BUF =
            ThreadLocal.withInitial(() -> new PinnedDirectBuffer(512 * 1024));

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_TRACKER_DIFF, CoreTrackerDiffEngine::clearAll);
        RuntimeFlags.registerNativeDisableCallback(CoreTrackerDiffEngine::releaseBuffers);
    }

    private CoreTrackerDiffEngine() {
    }

    public static void releaseBuffers() {
        ENTITY_BUF.get().release();
        PLAYER_BUF.get().release();
        BITSET_BUF.get().release();
        DELTA_BUF.get().release();
    }

    public static void clearAll() {
        releaseBuffers();
        synchronized (LEVEL_HASHES) {
            LEVEL_HASHES.clear();
            lastLevelRef = EMPTY_LEVEL_REF;
            lastHash = null;
        }
    }

    public static void onLevelUnload(ServerLevel level) {
        synchronized (LEVEL_HASHES) {
            LEVEL_HASHES.remove(level);
            if (lastLevelRef.get() == level) {
                lastLevelRef = EMPTY_LEVEL_REF;
                lastHash = null;
            }
        }
    }

    public static void onLevelPreTick(ServerLevel level) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_TRACKER_DIFF)) {
            return;
        }
        List<ServerPlayer> players = level.players();
        LevelPlayerHash state = getOrCreateHashState(level);
        state.update(level.getGameTime(), players);
    }

    public static long getPrecomputedPlayerHash(ServerLevel level, List<ServerPlayer> players, int pCount) {
        LevelPlayerHash state = getOrCreateHashState(level);
        long now = level.getGameTime();
        if (state.tick == now && state.playerCount == pCount) {
            return state.posHash;
        }
        state.update(now, players);
        return state.posHash;
    }

    public static boolean shouldCoalesceServerEntity(ServerLevel level, Entity entity, int tickCount, int updateInterval) {
        if (CoreMsptGovernor.currentEwmaMspt() < COALESCE_MSPT_THRESHOLD) {
            return false;
        }
        if (entity instanceof Player
                || entity instanceof Projectile
                || entity instanceof ItemFrame
                || entity instanceof PrimedTnt
                || entity instanceof EnderDragon
                || entity instanceof WitherBoss
                || entity instanceof Warden) {
            return false;
        }
        int baseInterval = Math.max(1, updateInterval);
        if (tickCount % 20 == 0 || tickCount % (baseInterval * 2) == 0) {
            return false;
        }
        Vec3 vel = entity.getDeltaMovement();
        if (vel.x * vel.x + vel.y * vel.y + vel.z * vel.z >= COALESCE_SLOW_SPEED_SQ) {
            return false;
        }
        List<ServerPlayer> players = level.players();
        int pCount = players.size();
        if (pCount == 0) {
            return true;
        }
        double ex = entity.getX();
        double ez = entity.getZ();
        for (int i = 0; i < pCount; i++) {
            ServerPlayer sp = players.get(i);
            double dx = sp.getX() - ex;
            double dz = sp.getZ() - ez;
            if (dx * dx + dz * dz <= COALESCE_FAR_DIST_SQ) {
                return false;
            }
        }
        return true;
    }

    public static int computeVisibilityDeltas(
            int entityCount,
            int playerCount,
            double[] entityX,
            double[] entityZ,
            double[] entityRangeSq,
            double[] playerX,
            double[] playerZ,
            double[] playerViewSq,
            byte[] prevBitset,
            int[] outTriples
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_TRACKER_DIFF)) {
            return -1;
        }
        if (entityCount <= 0 || playerCount <= 0) {
            return 0;
        }
        int bitBytes = (entityCount * playerCount + 7) >>> 3;
        if (NativeBridgeLoader.isNativeActive() && entityCount * playerCount >= 64) {
            boolean telemetry = RuntimeFlags.isTelemetryEnabled();
            long t0 = telemetry ? System.nanoTime() : 0L;
            int eBytes = entityCount * 24;
            int pBytes = playerCount * 24;
            int outBytes = (outTriples.length / 3) * 12;
            ByteBuffer eb = ENTITY_BUF.get().ensureCapacity(eBytes);
            ByteBuffer pb = PLAYER_BUF.get().ensureCapacity(pBytes);
            ByteBuffer bb = BITSET_BUF.get().ensureCapacity(Math.max(16, bitBytes));
            ByteBuffer ob = DELTA_BUF.get().ensureCapacity(Math.max(16, outBytes));
            for (int e = 0; e < entityCount; e++) {
                int off = e * 24;
                eb.putDouble(off, entityX[e]);
                eb.putDouble(off + 8, entityZ[e]);
                eb.putDouble(off + 16, entityRangeSq[e]);
            }
            for (int p = 0; p < playerCount; p++) {
                int off = p * 24;
                pb.putDouble(off, playerX[p]);
                pb.putDouble(off + 8, playerZ[p]);
                pb.putDouble(off + 16, playerViewSq[p]);
            }
            bb.position(0);
            bb.put(prevBitset, 0, bitBytes);

            int deltas = TickRustNative.nativeCoreTrackerDiff(entityCount, playerCount, eb, pb, bb, ob, outBytes);
            if (telemetry) {
                CoreBlockEntityClusterEngine.recordModuleCall(
                        TickRustModuleId.CORE_TRACKER_DIFF,
                        deltas >= 0,
                        deltas < 0,
                        deltas == 0,
                        System.nanoTime() - t0,
                        HDR_SLOT_TRACKER
                );
            }
            if (deltas >= 0) {
                bb.position(0);
                bb.get(prevBitset, 0, bitBytes);
                for (int i = 0; i < deltas; i++) {
                    int off = i * 12;
                    outTriples[i * 3] = ob.getInt(off);
                    outTriples[i * 3 + 1] = ob.getInt(off + 4);
                    outTriples[i * 3 + 2] = ob.getInt(off + 8);
                }
                return deltas;
            }
        }
        return computeVisibilityDeltasJava(
                entityCount, playerCount, entityX, entityZ, entityRangeSq,
                playerX, playerZ, playerViewSq, prevBitset, outTriples
        );
    }

    public static int computeVisibilityDeltasJava(
            int entityCount,
            int playerCount,
            double[] entityX,
            double[] entityZ,
            double[] entityRangeSq,
            double[] playerX,
            double[] playerZ,
            double[] playerViewSq,
            byte[] prevBitset,
            int[] outTriples
    ) {
        int maxDeltas = outTriples.length / 3;
        int written = 0;
        for (int e = 0; e < entityCount; e++) {
            double ex = entityX[e];
            double ez = entityZ[e];
            double er = entityRangeSq[e];
            int base = e * playerCount;
            for (int p = 0; p < playerCount; p++) {
                double dx = playerX[p] - ex;
                double dz = playerZ[p] - ez;
                double maxSq = Math.min(er, playerViewSq[p]);
                boolean nowVis = (dx * dx + dz * dz) <= maxSq;
                int bitIdx = base + p;
                int byteIdx = bitIdx >>> 3;
                int mask = 1 << (bitIdx & 7);
                boolean prevVis = (prevBitset[byteIdx] & mask) != 0;
                if (nowVis != prevVis) {
                    if (written >= maxDeltas) {
                        return TickRustNative.ERR_OUTPUT_CAPACITY;
                    }
                    if (nowVis) {
                        prevBitset[byteIdx] |= (byte) mask;
                    } else {
                        prevBitset[byteIdx] &= (byte) ~mask;
                    }
                    outTriples[written * 3] = e;
                    outTriples[written * 3 + 1] = p;
                    outTriples[written * 3 + 2] = nowVis ? 1 : 0;
                    written++;
                }
            }
        }
        return written;
    }

    private static LevelPlayerHash getOrCreateHashState(ServerLevel level) {
        if (lastLevelRef.get() == level && lastHash != null) {
            return lastHash;
        }
        synchronized (LEVEL_HASHES) {
            LevelPlayerHash s = LEVEL_HASHES.computeIfAbsent(level, k -> new LevelPlayerHash());
            lastLevelRef = new WeakReference<>(level);
            lastHash = s;
            return s;
        }
    }

    private static final class LevelPlayerHash {
        long tick = Long.MIN_VALUE;
        int playerCount = -1;
        long posHash = 0L;

        void update(long gameTime, List<ServerPlayer> players) {
            int pCount = players.size();
            long h = 0x9E37_79B9_7F4A_7C15L;
            for (int i = 0; i < pCount; i++) {
                ServerPlayer sp = players.get(i);
                long px = ((long) (int) Math.floor(sp.getX())) >> 2;
                long pz = ((long) (int) Math.floor(sp.getZ())) >> 2;
                h = (h * 31L) ^ (px * 0x517C_C1B7_2722_0A95L) ^ pz ^ sp.getId();
            }
            this.tick = gameTime;
            this.playerCount = pCount;
            this.posHash = h;
        }
    }
}
