package me.thanhtnt2.tickrust.compat.hbm;

import com.hbm.entity.logic.EntityNukeExplosionMK5;
import com.hbm.explosion.ExplosionNukeRayBatched;
import com.hbm.interfaces.IExplosionRay;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class HbmRustNukeRayHook implements EntityNukeExplosionMK5.RayFactory {
    private static final Logger LOGGER = LoggerFactory.getLogger("TickRust/HBM-Nuke");
    private static final int MAX_RUST_LOCAL_RADIUS = 128;
    private static final HbmRustNukeRayHook INSTANCE = new HbmRustNukeRayHook();

    private volatile boolean registered = false;

    private HbmRustNukeRayHook() {
    }

    public static void install() {
        INSTANCE.registerIfEnabled();
    }

    private synchronized void registerIfEnabled() {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.HBM_NUKE_MK5_RUST, this::uninstall);
        RuntimeFlags.registerNativeDisableCallback(this::uninstall);
        if (!registered && RuntimeFlags.isEnabled(TickRustModuleId.HBM_NUKE_MK5_RUST) && NativeBridgeLoader.isNativeActive()) {
            EntityNukeExplosionMK5.RAY.register(this);
            registered = true;
            LOGGER.info("[TickRust] Registered Rust Nuke MK5 RayFactory on official HBM EntityNukeExplosionMK5.RAY hook.");
        }
    }

    public synchronized void uninstall() {
        if (registered) {
            EntityNukeExplosionMK5.RAY.remove(this);
            registered = false;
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
        return new RustMk5ExplosionRay(serverLevel, x, y, z, strength, radius);
    }

    public static double[] buildAttenuationTableExact(float nukeRes, int radius) {
        return HbmFastCaches.buildAttenuationTableExact(nukeRes, radius);
    }

    private static final class RustMk5ExplosionRay implements IExplosionRay {
        private final ServerLevel level;
        private final int ox, oy, oz;
        private final int strength;
        private final int radius;
        private final int minX, minY, minZ, sx, sy, sz;
        private final int totalRays;
        private int marchedRays = 0;
        private long[] carvedBits;
        private int carveCursor = 0;
        private boolean cancelled = false;
        private boolean complete = false;
        private boolean contained = true;
        private byte[] gridClasses;
        private double[] flatTables;
        private int classCount;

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
            this.carvedBits = new long[(sx * sy * sz + 63) >>> 6];
            snapshotVolume();
        }

        private void snapshotVolume() {
            int total = sx * sy * sz;
            this.gridClasses = new byte[total];
            Map<Integer, Integer> resBitsToClass = new HashMap<>(64);
            double[][] tables = new double[255][];
            tables[0] = new double[radius + 1];
            int nextClass = 1;

            BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
            int strideY = sx * sz;
            for (int ly = 0; ly < sy; ly++) {
                int wy = minY + ly;
                int yBase = ly * strideY;
                for (int lz = 0; lz < sz; lz++) {
                    int wz = minZ + lz;
                    int zBase = yBase + lz * sx;
                    for (int lx = 0; lx < sx; lx++) {
                        int wx = minX + lx;
                        pos.set(wx, wy, wz);
                        BlockState bs = level.getBlockState(pos);
                        if (bs.isAir() || !bs.getFluidState().isEmpty()) {
                            gridClasses[zBase + lx] = 0;
                            continue;
                        }
                        @SuppressWarnings("deprecation")
                        float res = bs.getBlock().getExplosionResistance();
                        if (res >= 2_000_000.0f) {
                            gridClasses[zBase + lx] = (byte) 255;
                            continue;
                        }
                        int bits = Float.floatToRawIntBits(res);
                        Integer cls = resBitsToClass.get(bits);
                        if (cls == null) {
                            if (nextClass < 254) {
                                cls = nextClass++;
                                resBitsToClass.put(bits, cls);
                                tables[cls] = buildAttenuationTableExact(Math.max(0.1f, res), radius);
                            } else {
                                cls = 254;
                                if (tables[254] == null) {
                                    tables[254] = buildAttenuationTableExact(Math.max(0.1f, res), radius);
                                }
                            }
                        }
                        gridClasses[zBase + lx] = cls.byteValue();
                    }
                }
            }
            this.classCount = nextClass;
            int tableLen = radius + 1;
            this.flatTables = new double[classCount * tableLen];
            for (int c = 0; c < classCount; c++) {
                if (tables[c] != null) {
                    System.arraycopy(tables[c], 0, flatTables, c * tableLen, tableLen);
                }
            }
        }

        @Override
        public void update(int processTimeMs) {
            if (cancelled || complete) {
                return;
            }
            long deadline = System.nanoTime() + Math.max(1L, processTimeMs) * 1_000_000L;

            if (marchedRays < totalRays) {
                int batch = Math.min(32_768, totalRays - marchedRays);
                int tableLen = radius + 1;
                int gridOff = 64 + flatTables.length * 8;
                int inBytes = gridOff + gridClasses.length;
                int outBytes = carvedBits.length * 8;
                try (DirectBufferPool.Lease inL = DirectBufferPool.acquire(inBytes);
                     DirectBufferPool.Lease outL = DirectBufferPool.acquire(outBytes)) {
                    ByteBuffer in = inL.buffer();
                    ByteBuffer out = outL.buffer();
                    in.putInt(0, ox);
                    in.putInt(4, oy);
                    in.putInt(8, oz);
                    in.putInt(12, strength);
                    in.putInt(16, radius);
                    in.putInt(20, minX);
                    in.putInt(24, minY);
                    in.putInt(28, minZ);
                    in.putInt(32, sx);
                    in.putInt(36, sy);
                    in.putInt(40, sz);
                    in.putInt(44, marchedRays);
                    in.putInt(48, batch);
                    in.putInt(52, totalRays);
                    in.putInt(56, classCount);
                    in.putInt(60, tableLen);
                    for (int i = 0; i < flatTables.length; i++) {
                        in.putDouble(64 + i * 8, flatTables[i]);
                    }
                    in.position(gridOff);
                    in.put(gridClasses);

                    int carved = TickRustNative.nativeHbmNukeMk5March(in, inBytes, out, outBytes);
                    if (carved > 0) {
                        this.contained = false;
                        for (int w = 0; w < carvedBits.length; w++) {
                            carvedBits[w] |= out.getLong(w * 8);
                        }
                    }
                }
                marchedRays += batch;
                if (marchedRays >= totalRays) {
                    gridClasses = null;
                    flatTables = null;
                }
                return;
            }

            int strideY = sx * sz;
            BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
            BlockState air = Blocks.AIR.defaultBlockState();
            int totalWords = carvedBits.length;
            while (carveCursor < totalWords) {
                long word = carvedBits[carveCursor];
                if (word != 0L) {
                    int baseIdx = carveCursor << 6;
                    while (word != 0L) {
                        int tz = Long.numberOfTrailingZeros(word);
                        word &= word - 1L;
                        int idx = baseIdx + tz;
                        int ly = idx / strideY;
                        int rem = idx % strideY;
                        int lz = rem / sx;
                        int lx = rem % sx;
                        pos.set(minX + lx, minY + ly, minZ + lz);
                        level.setBlock(pos, air, 2);
                    }
                }
                carveCursor++;
                if ((carveCursor & 31) == 0 && System.nanoTime() >= deadline) {
                    return;
                }
            }
            this.carvedBits = null;
            this.complete = true;
        }

        @Override
        public void cancel() {
            this.cancelled = true;
            this.complete = true;
            this.gridClasses = null;
            this.flatTables = null;
            this.carvedBits = null;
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
        }
    }
}
