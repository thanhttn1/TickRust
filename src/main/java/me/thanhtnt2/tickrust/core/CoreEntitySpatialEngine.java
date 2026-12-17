package me.thanhtnt2.tickrust.core;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.phys.AABB;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

public final class CoreEntitySpatialEngine {
    public static final int ENTITY_RECORD_BYTES = 56;
    public static final int PUSH_RESULT_BYTES = 20;
    public static final int FLAG_PUSHABLE = 1 << 0;
    public static final int FLAG_LIVING = 1 << 1;

    private static final int MIN_ENTITIES_FOR_BATCH = 24;
    private static final Map<ServerLevel, LevelSpatialSnapshot> LEVELS = new WeakHashMap<>();

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH, CoreEntitySpatialEngine::clearAll);
    }

    private CoreEntitySpatialEngine() {
    }

    public static void clearAll() {
        synchronized (LEVELS) {
            LEVELS.clear();
        }
    }

    public static void onLevelUnload(ServerLevel level) {
        synchronized (LEVELS) {
            LEVELS.remove(level);
        }
    }

    public static void onLevelPreTick(ServerLevel level) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH)) {
            return;
        }
        long gameTime = level.getGameTime();
        LevelSpatialSnapshot snap;
        synchronized (LEVELS) {
            snap = LEVELS.computeIfAbsent(level, k -> new LevelSpatialSnapshot());
        }
        snap.rebuild(level, gameTime);
    }

    public static boolean tryApplyPrecomputedPush(LivingEntity entity) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH)) {
            return false;
        }
        if (!(entity.level() instanceof ServerLevel level)) {
            return false;
        }
        if (entity.isPassenger() || entity.isVehicle() || entity instanceof Player || !entity.isPushable()) {
            return false;
        }
        LevelSpatialSnapshot snap;
        synchronized (LEVELS) {
            snap = LEVELS.get(level);
        }
        if (snap == null || snap.tick != level.getGameTime() || !snap.valid) {
            return false;
        }
        int idx = snap.idToIndex.getOrDefault(entity.getId(), -1);
        if (idx < 0 || idx >= snap.count) {
            return false;
        }
        int cram = snap.cramCounts[idx];
        if (cram > 0) {
            int maxCram = level.getGameRules().getInt(GameRules.RULE_MAX_ENTITY_CRAMMING);
            if (maxCram > 0 && cram >= maxCram - 1 && entity.getRandom().nextInt(4) == 0) {
                entity.hurt(level.damageSources().cramming(), 6.0f);
            }
            double dx = snap.pushDx[idx];
            double dz = snap.pushDz[idx];
            if (dx != 0.0 || dz != 0.0) {
                entity.push(dx, 0.0, dz);
            }
        }
        return true;
    }

    public static List<LivingEntity> tryQueryNearestLiving(ServerLevel level, LivingEntity self, int radiusXZ, int radiusY) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH)) {
            return null;
        }
        LevelSpatialSnapshot snap;
        synchronized (LEVELS) {
            snap = LEVELS.get(level);
        }
        if (snap == null || snap.tick != level.getGameTime() || !snap.valid) {
            return null;
        }
        AABB box = self.getBoundingBox().inflate(radiusXZ, radiusY, radiusXZ);
        List<LivingEntity> found = new ArrayList<>(16);
        List<LivingEntity> living = snap.livingEntities;
        for (int i = 0, len = living.size(); i < len; i++) {
            LivingEntity other = living.get(i);
            if (other != self && other.isAlive() && other.getBoundingBox().intersects(box)) {
                found.add(other);
            }
        }
        found.sort(Comparator.comparingDouble(self::distanceToSqr));
        return found;
    }

    public static void solvePushJava(
            int count,
            double[] minX, double[] minY, double[] minZ,
            double[] maxX, double[] maxY, double[] maxZ,
            int[] flags,
            double[] outDx, double[] outDz, int[] outCram
    ) {
        for (int i = 0; i < count; i++) {
            outDx[i] = 0.0;
            outDz[i] = 0.0;
            outCram[i] = 0;
            if ((flags[i] & FLAG_PUSHABLE) == 0) {
                continue;
            }
            double ix = (minX[i] + maxX[i]) * 0.5;
            double iz = (minZ[i] + maxZ[i]) * 0.5;
            double accDx = 0.0;
            double accDz = 0.0;
            int cram = 0;
            for (int j = 0; j < count; j++) {
                if (i == j || (flags[j] & FLAG_PUSHABLE) == 0) {
                    continue;
                }
                if (minX[i] < maxX[j] && maxX[i] > minX[j]
                        && minY[i] < maxY[j] && maxY[i] > minY[j]
                        && minZ[i] < maxZ[j] && maxZ[i] > minZ[j]) {
                    cram++;
                    double jx = (minX[j] + maxX[j]) * 0.5;
                    double jz = (minZ[j] + maxZ[j]) * 0.5;
                    double d0 = jx - ix;
                    double d1 = jz - iz;
                    double d2 = Math.max(Math.abs(d0), Math.abs(d1));
                    if (d2 >= 0.01) {
                        d2 = Math.sqrt(d2);
                        d0 /= d2;
                        d1 /= d2;
                        double d3 = 1.0 / d2;
                        if (d3 > 1.0) {
                            d3 = 1.0;
                        }
                        d0 *= d3;
                        d1 *= d3;
                        d0 *= 0.05;
                        d1 *= 0.05;
                        accDx -= d0;
                        accDz -= d1;
                    }
                }
            }
            outDx[i] = accDx;
            outDz[i] = accDz;
            outCram[i] = cram;
        }
    }

    private static final class LevelSpatialSnapshot {
        long tick = Long.MIN_VALUE;
        boolean valid = false;
        int count = 0;
        final Int2IntOpenHashMap idToIndex = new Int2IntOpenHashMap(256);
        final List<Entity> scratchEntities = new ArrayList<>(256);
        final List<LivingEntity> livingEntities = new ArrayList<>(256);
        double[] pushDx = new double[256];
        double[] pushDz = new double[256];
        int[] cramCounts = new int[256];

        void rebuild(ServerLevel level, long gameTime) {
            this.tick = gameTime;
            this.valid = false;
            idToIndex.clear();
            scratchEntities.clear();
            livingEntities.clear();

            for (Entity e : level.getAllEntities()) {
                if (e == null || !e.isAlive() || e.isRemoved()) {
                    continue;
                }
                boolean isLiving = e instanceof LivingEntity;
                if (isLiving) {
                    livingEntities.add((LivingEntity) e);
                }
                if (EntitySelector.pushableBy(e).test(e) && !e.isPassenger() && !e.isVehicle()) {
                    idToIndex.put(e.getId(), scratchEntities.size());
                    scratchEntities.add(e);
                }
            }

            int n = scratchEntities.size();
            this.count = n;
            if (n < MIN_ENTITIES_FOR_BATCH || !NativeBridgeLoader.isNativeActive()) {
                return;
            }
            if (pushDx.length < n) {
                int cap = Math.max(n, pushDx.length * 2);
                pushDx = new double[cap];
                pushDz = new double[cap];
                cramCounts = new int[cap];
            }

            int inBytes = n * ENTITY_RECORD_BYTES;
            int outBytes = n * PUSH_RESULT_BYTES;
            try (DirectBufferPool.Lease inLease = DirectBufferPool.acquire(inBytes);
                 DirectBufferPool.Lease outLease = DirectBufferPool.acquire(outBytes)) {
                ByteBuffer in = inLease.buffer();
                ByteBuffer out = outLease.buffer();
                for (int i = 0; i < n; i++) {
                    Entity e = scratchEntities.get(i);
                    AABB bb = e.getBoundingBox();
                    int off = i * ENTITY_RECORD_BYTES;
                    in.putDouble(off, bb.minX);
                    in.putDouble(off + 8, bb.minY);
                    in.putDouble(off + 16, bb.minZ);
                    in.putDouble(off + 24, bb.maxX);
                    in.putDouble(off + 32, bb.maxY);
                    in.putDouble(off + 40, bb.maxZ);
                    int fl = FLAG_PUSHABLE | (e instanceof LivingEntity ? FLAG_LIVING : 0);
                    in.putInt(off + 48, fl);
                    in.putInt(off + 52, 0);
                }
                int solved = TickRustNative.nativeCoreEntitySpatialPush(n, in, out);
                if (solved != n) {
                    return;
                }
                for (int i = 0; i < n; i++) {
                    int off = i * PUSH_RESULT_BYTES;
                    pushDx[i] = out.getDouble(off);
                    pushDz[i] = out.getDouble(off + 8);
                    cramCounts[i] = out.getInt(off + 16);
                }
                this.valid = true;
            }
        }
    }
}
