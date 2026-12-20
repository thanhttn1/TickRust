package me.thanhtnt2.tickrust.compat.hbm;

import com.hbm.entity.logic.EntityNukeExplosionMK5;
import com.hbm.explosion.ExplosionNukeRayBatched;
import com.hbm.interfaces.IExplosionRay;
import dev.golem.core.world.Compat;
import dev.golem.core.world.Protection;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Collections;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class HbmRustNukeRayHook implements EntityNukeExplosionMK5.RayFactory {
    private static final Logger LOGGER = LoggerFactory.getLogger("TickRust/HBM-Nuke");
    private static final int MAX_RUST_LOCAL_RADIUS = 128;
    private static final int FLUID_CLASS_ID = 1;
    private static final int MAX_DISTINCT_CLASSES = 254;
    private static final int CARVE_FLAGS = 2 | 16 | 32;
    private static final HbmRustNukeRayHook INSTANCE = new HbmRustNukeRayHook();

    private static final Set<RustMk5ExplosionRay> ACTIVE_RAYS = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private volatile boolean registered = false;

    private HbmRustNukeRayHook() {
    }

    public static void install() {
        INSTANCE.registerIfEnabled();
    }

    public static void releaseAllActiveRays() {
        for (RustMk5ExplosionRay ray : ACTIVE_RAYS) {
            if (ray != null) {
                ray.cancel();
            }
        }
        ACTIVE_RAYS.clear();
    }

    private synchronized void registerIfEnabled() {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.HBM_NUKE_MK5_RUST,
                () -> RuntimeFlags.enqueueServerCleanup(HbmRustNukeRayHook::releaseAllActiveRays));
        RuntimeFlags.registerNativeDisableCallback(
                () -> RuntimeFlags.enqueueServerCleanup(HbmRustNukeRayHook::releaseAllActiveRays));
        if (!registered) {
            EntityNukeExplosionMK5.RAY.register(this);
            registered = true;
            LOGGER.info("[TickRust] Registered Rust Nuke MK5 RayFactory on official HBM EntityNukeExplosionMK5.RAY hook.");
        }
    }

    @Override
    public IExplosionRay create(Level level, int x, int y, int z, int strength, int radius) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.HBM_NUKE_MK5_RUST)
                || !NativeBridgeLoader.isNativeActive()
                || !(level instanceof ServerLevel serverLevel)
                || radius <= 0
                || radius > MAX_RUST_LOCAL_RADIUS) {
            return new ExplosionNukeRayBatched(level, x, y, z, strength, radius);
        }
        RustMk5ExplosionRay ray = new RustMk5ExplosionRay(serverLevel, x, y, z, strength, radius);
        if (ray.handle <= 0L) {
            return new ExplosionNukeRayBatched(level, x, y, z, strength, radius);
        }
        ACTIVE_RAYS.add(ray);
        return ray;
    }

    public static double[] buildAttenuationTableExact(float nukeRes, int radius) {
        return HbmFastCaches.buildAttenuationTableExact(nukeRes, radius);
    }

    public static double[] buildAttenuationTableExact(float nukeRes, int strength, int radius) {
        return HbmFastCaches.buildAttenuationTableExact(nukeRes, strength, radius);
    }

    private static final class RustMk5ExplosionRay implements IExplosionRay {
        private static final int PHASE_UPLOAD = 0;
        private static final int PHASE_MARCH = 1;
        private static final int PHASE_CARVE = 2;

        private final ServerLevel level;
        private final int ox, oy, oz;
        private final int strength;
        private final int radius;
        private final int minX, minY, minZ, sx, sy, sz;
        private final int totalRays;
        private final long[] orderedChunks;

        private long handle;
        private int phase = PHASE_UPLOAD;
        private int uploadCursor = 0;
        private int marchedRays = 0;
        private boolean cancelled = false;
        private boolean complete = false;
        private boolean contained = true;

        private UUID detonator;
        private Protection.Gate gate;

        private final Int2IntOpenHashMap resBitsToClass = new Int2IntOpenHashMap(64);
        private final double[][] tables = new double[MAX_DISTINCT_CLASSES + 1][];
        private int nextClass = 2;
        private final byte[] chunkScratch;

        RustMk5ExplosionRay(ServerLevel level, int x, int y, int z, int strength, int radius) {
            this.level = level;
            this.ox = x;
            this.oy = y;
            this.oz = z;
            this.strength = strength;
            this.radius = radius;
            this.minX = x - radius;
            this.minY = Math.max(level.getMinBuildHeight(), y - radius);
            this.minZ = z - radius;
            int maxX = x + radius;
            int maxY = Math.min(level.getMaxBuildHeight() - 1, y + radius);
            int maxZ = z + radius;
            this.sx = maxX - minX + 1;
            this.sy = maxY - minY + 1;
            this.sz = maxZ - minZ + 1;
            this.totalRays = Math.max(1024, (int) (7.853981633974483 * strength * strength));
            this.resBitsToClass.defaultReturnValue(-1);
            this.tables[0] = new double[radius + 1];
            this.tables[FLUID_CLASS_ID] = buildAttenuationTableExact(0.1f, strength, radius);
            this.chunkScratch = new byte[16 * sy * 16];

            int cMinX = minX >> 4;
            int cMaxX = maxX >> 4;
            int cMinZ = minZ >> 4;
            int cMaxZ = maxZ >> 4;
            int cCount = (cMaxX - cMinX + 1) * (cMaxZ - cMinZ + 1);
            long[] chunks = new long[cCount];
            int idx = 0;
            for (int cz = cMinZ; cz <= cMaxZ; cz++) {
                for (int cx = cMinX; cx <= cMaxX; cx++) {
                    chunks[idx++] = ChunkPos.asLong(cx, cz);
                }
            }
            int ocx = x >> 4;
            int ocz = z >> 4;
            Integer[] order = new Integer[cCount];
            for (int i = 0; i < cCount; i++) {
                order[i] = i;
            }
            Arrays.sort(order, (a, b) -> {
                long ca = chunks[a];
                long cb = chunks[b];
                int dax = ChunkPos.getX(ca) - ocx;
                int daz = ChunkPos.getZ(ca) - ocz;
                int dbx = ChunkPos.getX(cb) - ocx;
                int dbz = ChunkPos.getZ(cb) - ocz;
                return Integer.compare(dax * dax + daz * daz, dbx * dbx + dbz * dbz);
            });
            this.orderedChunks = new long[cCount];
            for (int i = 0; i < cCount; i++) {
                this.orderedChunks[i] = chunks[order[i]];
            }

            this.handle = TickRustNative.nativeHbmNukeMk5Create(
                    ox, oy, oz, strength, radius,
                    minX, minY, minZ, sx, sy, sz,
                    totalRays, 0, radius + 1, null
            );
        }

        private Protection.Gate ensureGate() {
            if (gate == null) {
                gate = Protection.gate(level, Protection.Source.ofPlayer(detonator), Protection.Cause.EXPLOSION);
            }
            return gate;
        }

        private int classifyResistance(float rawRes) {
            float res = Math.max(0.1f, rawRes);
            int bits = Float.floatToRawIntBits(res);
            int existing = resBitsToClass.get(bits);
            if (existing >= 0) {
                return existing;
            }
            if (nextClass < MAX_DISTINCT_CLASSES) {
                int cls = nextClass++;
                resBitsToClass.put(bits, cls);
                tables[cls] = buildAttenuationTableExact(res, strength, radius);
                return cls;
            }
            float qRes = (float) Math.pow(2.0, Math.round(Math.log(res) / Math.log(2.0) * 4.0) / 4.0);
            int qBits = Float.floatToRawIntBits(qRes);
            int qExisting = resBitsToClass.get(qBits);
            if (qExisting >= 0) {
                return qExisting;
            }
            int fallbackCls = MAX_DISTINCT_CLASSES - 1;
            if (tables[fallbackCls] == null) {
                tables[fallbackCls] = buildAttenuationTableExact(res, strength, radius);
            }
            return fallbackCls;
        }

        @Override
        public void update(int processTimeMs) {
            if (cancelled || complete) {
                return;
            }
            if (handle <= 0L || !NativeBridgeLoader.isNativeActive() || !RuntimeFlags.isEnabled(TickRustModuleId.HBM_NUKE_MK5_RUST)) {
                cancel();
                return;
            }
            long deadline = System.nanoTime() + Math.max(1L, processTimeMs) * 1_000_000L;
            Protection.Gate protectionGate = ensureGate();

            if (phase == PHASE_UPLOAD) {
                int chunkBytes = 16 * sy * 16;
                try (DirectBufferPool.Lease chunkLease = DirectBufferPool.acquire(chunkBytes)) {
                    ByteBuffer chunkBuf = chunkLease.buffer();
                    while (uploadCursor < orderedChunks.length) {
                        long cpLong = orderedChunks[uploadCursor++];
                        int cx = ChunkPos.getX(cpLong);
                        int cz = ChunkPos.getZ(cpLong);
                        if (!level.hasChunk(cx, cz)) {
                            continue;
                        }
                        LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                        if (chunk == null) {
                            continue;
                        }
                        boolean chunkClosed = !protectionGate.isOpen()
                                && protectionGate.coverage(cx, cz) == Protection.Coverage.CLOSED;
                        Arrays.fill(chunkScratch, chunkClosed ? (byte) 255 : (byte) 0);
                        if (!chunkClosed) {
                            int minSec = level.getMinSection();
                            int secCount = chunk.getSectionsCount();
                            for (int ly = 0; ly < sy; ly++) {
                                int wy = minY + ly;
                                int secIdx = (wy >> 4) - minSec;
                                if (secIdx < 0 || secIdx >= secCount) {
                                    continue;
                                }
                                LevelChunkSection section = chunk.getSection(secIdx);
                                if (section == null || section.hasOnlyAir()) {
                                    continue;
                                }
                                int sly = wy & 15;
                                int yBase = ly << 8;
                                for (int lz = 0; lz < 16; lz++) {
                                    int zBase = yBase | (lz << 4);
                                    for (int lx = 0; lx < 16; lx++) {
                                        BlockState bs = section.getBlockState(lx, sly, lz);
                                        if (bs.isAir()) {
                                            continue;
                                        }
                                        if (!bs.getFluidState().isEmpty() && !bs.blocksMotion()) {
                                            chunkScratch[zBase | lx] = (byte) FLUID_CLASS_ID;
                                            continue;
                                        }
                                        float nukeRes = ExplosionNukeRayBatched.getNukeResistance(bs);
                                        if (nukeRes >= 2_000_000.0f) {
                                            chunkScratch[zBase | lx] = (byte) 255;
                                        } else {
                                            chunkScratch[zBase | lx] = (byte) classifyResistance(nukeRes);
                                        }
                                    }
                                }
                            }
                        }
                        chunkBuf.clear();
                        chunkBuf.put(chunkScratch, 0, chunkBytes);
                        chunkBuf.flip();
                        TickRustNative.nativeHbmNukeMk5UploadChunk(handle, cx, cz, minY, sy, chunkBuf);
                        if (System.nanoTime() >= deadline) {
                            return;
                        }
                    }
                }
                int tableLen = radius + 1;
                int tableBytes = nextClass * tableLen * 8;
                try (DirectBufferPool.Lease tabLease = DirectBufferPool.acquire(tableBytes)) {
                    ByteBuffer tabBuf = tabLease.buffer();
                    for (int c = 0; c < nextClass; c++) {
                        double[] tbl = tables[c];
                        int baseOff = c * tableLen * 8;
                        if (tbl != null) {
                            for (int d = 0; d < tableLen; d++) {
                                tabBuf.putDouble(baseOff + d * 8, tbl[d]);
                            }
                        } else {
                            for (int d = 0; d < tableLen; d++) {
                                tabBuf.putDouble(baseOff + d * 8, 0.0);
                            }
                        }
                    }
                    int rc = TickRustNative.nativeHbmNukeMk5SetTables(handle, nextClass, tableLen, tabBuf);
                    if (rc < 0) {
                        cancel();
                        return;
                    }
                }
                phase = PHASE_MARCH;
                return;
            }

            if (phase == PHASE_MARCH) {
                while (marchedRays < totalRays) {
                    int batch = Math.min(32_768, totalRays - marchedRays);
                    int carved = TickRustNative.nativeHbmNukeMk5StepRays(handle, marchedRays, batch);
                    if (carved < 0) {
                        cancel();
                        return;
                    }
                    if (carved > 0) {
                        this.contained = false;
                    }
                    marchedRays += batch;
                    if (System.nanoTime() >= deadline) {
                        return;
                    }
                }
                phase = PHASE_CARVE;
                return;
            }

            BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
            BlockState air = Blocks.AIR.defaultBlockState();
            boolean gateOpen = protectionGate.isOpen();
            int batchCoords = 2048;
            try (DirectBufferPool.Lease outLease = DirectBufferPool.acquire(batchCoords * 12)) {
                ByteBuffer outBuf = outLease.buffer();
                while (true) {
                    int n = TickRustNative.nativeHbmNukeMk5DrainCarved(handle, batchCoords, outBuf);
                    if (n <= 0) {
                        freeHandle();
                        this.complete = true;
                        ACTIVE_RAYS.remove(this);
                        return;
                    }
                    for (int i = 0; i < n; i++) {
                        int off = i * 12;
                        int wx = outBuf.getInt(off);
                        int wy = outBuf.getInt(off + 4);
                        int wz = outBuf.getInt(off + 8);
                        if (!gateOpen && !protectionGate.mayAlter(wx, wy, wz)) {
                            continue;
                        }
                        if (!level.hasChunk(wx >> 4, wz >> 4)) {
                            continue;
                        }
                        mpos.set(wx, wy, wz);
                        Compat.setBlockWithRemoval(level, mpos, air, CARVE_FLAGS);
                    }
                    if (System.nanoTime() >= deadline) {
                        return;
                    }
                }
            }
        }

        private void freeHandle() {
            long h = this.handle;
            this.handle = 0L;
            if (h > 0L && NativeBridgeLoader.isLibraryLoaded()) {
                try {
                    TickRustNative.nativeArenaFree(h);
                } catch (Throwable ignored) {
                }
            }
        }

        @Override
        public void cancel() {
            this.cancelled = true;
            this.complete = true;
            freeHandle();
            ACTIVE_RAYS.remove(this);
        }

        @Override
        public boolean isComplete() {
            return complete;
        }

        @Override
        public boolean isContained() {
            return contained;
        }

        @Override
        public void setDetonator(UUID uuid) {
            this.detonator = uuid;
            this.gate = null;
        }
    }
}
