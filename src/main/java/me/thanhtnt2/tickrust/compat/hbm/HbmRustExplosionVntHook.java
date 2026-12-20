package me.thanhtnt2.tickrust.compat.hbm;

import com.hbm.api.event.HbmEvents;
import com.hbm.explosion.vanillant.ExplosionVNT;
import com.hbm.explosion.vanillant.standard.BlockAllocatorStandard;
import dev.golem.core.world.Protection;
import dev.golem.core.world.SubLevels;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.List;

public final class HbmRustExplosionVntHook implements ExplosionVNT.Backend {
    private static final Logger LOGGER = LoggerFactory.getLogger("TickRust/HBM-VNT");
    private static final float MAX_RUST_VNT_SIZE = 26.0f;
    private static final HbmRustExplosionVntHook INSTANCE = new HbmRustExplosionVntHook();

    private static final Field VNT_GATE_FIELD;

    static {
        Field f = null;
        try {
            f = ExplosionVNT.class.getDeclaredField("gate");
            f.setAccessible(true);
        } catch (Throwable ignored) {
        }
        VNT_GATE_FIELD = f;
    }

    private volatile boolean registered = false;

    private HbmRustExplosionVntHook() {
    }

    public static void install() {
        INSTANCE.registerIfEnabled();
    }

    private synchronized void registerIfEnabled() {
        if (!registered) {
            ExplosionVNT.BACKEND.register(this);
            registered = true;
            LOGGER.info("[TickRust] Registered Rust ExplosionVNT Backend on official HBM ExplosionVNT.BACKEND hook.");
        }
    }

    @Override
    public boolean explode(ExplosionVNT vnt) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.HBM_EXPLOSION_VNT_RUST) || !NativeBridgeLoader.isNativeActive()) {
            return false;
        }
        if (vnt == null || !(vnt.getBlockAllocator() instanceof BlockAllocatorStandard stdAlloc)
                || stdAlloc.erosion() != null
                || vnt.getBlockProcessor() == null
                || vnt.size < 8.0f || vnt.size > MAX_RUST_VNT_SIZE) {
            return false;
        }
        if (vnt.world == null || vnt.world.isClientSide()) {
            return false;
        }
        Vec3 origin = new Vec3(vnt.posX, vnt.posY, vnt.posZ);
        if (SubLevels.isOnSubLevel(vnt.world, origin)
                || !SubLevels.intoSubLevels(vnt.world, origin, vnt.size * 2.0).isEmpty()) {
            return false;
        }
        int resolution = Math.max(16, stdAlloc.resolution());
        ObjectOpenHashSet<BlockPos> affected = allocateWithRust(vnt.world, vnt.posX, vnt.posY, vnt.posZ, vnt.size, resolution);
        if (affected == null) {
            return false;
        }

        Protection.Gate gate = Protection.gate(vnt.world, vnt.source, Protection.Cause.EXPLOSION);
        if (VNT_GATE_FIELD != null) {
            try {
                VNT_GATE_FIELD.set(vnt, gate);
            } catch (Throwable ignored) {
            }
        }
        gate.removeDenied(affected);
        vnt.affectedBlockPositions = List.copyOf(affected);

        var entityProc = vnt.getEntityProcessor();
        var playerProc = vnt.getPlayerProcessor();
        var blockProc = vnt.getBlockProcessor();
        var sfxArr = vnt.getSFX();
        boolean doEntities = entityProc != null && playerProc != null;

        java.util.HashMap<net.minecraft.world.entity.player.Player, Vec3> hitPlayers = null;
        if (doEntities) {
            hitPlayers = entityProc.process(vnt, vnt.world, vnt.posX, vnt.posY, vnt.posZ, vnt.size);
        }
        blockProc.process(vnt, vnt.world, vnt.posX, vnt.posY, vnt.posZ, affected);
        if (doEntities && hitPlayers != null) {
            playerProc.process(vnt, vnt.world, vnt.posX, vnt.posY, vnt.posZ, hitPlayers);
        }
        if (sfxArr != null) {
            for (var fx : sfxArr) {
                if (fx != null) {
                    fx.doEffect(vnt, vnt.world, vnt.posX, vnt.posY, vnt.posZ, vnt.size);
                }
            }
        }
        HbmEvents.explosion(vnt.world, vnt.posX, vnt.posY, vnt.posZ, vnt.size, vnt.exploder, "vnt", vnt);
        return true;
    }

    public static ObjectOpenHashSet<BlockPos> allocateWithRust(Level level, double ox, double oy, double oz, float size, int resolution) {
        if (size > MAX_RUST_VNT_SIZE) {
            return null;
        }
        int maxReach = (int) Math.ceil(size * 1.3f / 0.22500001f * 0.3f) + 2;
        int minX = (int) Math.floor(ox) - maxReach;
        int minY = Math.max(level.getMinBuildHeight(), (int) Math.floor(oy) - maxReach);
        int minZ = (int) Math.floor(oz) - maxReach;
        int maxX = (int) Math.floor(ox) + maxReach;
        int maxY = Math.min(level.getMaxBuildHeight() - 1, (int) Math.floor(oy) + maxReach);
        int maxZ = (int) Math.floor(oz) + maxReach;
        int sx = maxX - minX + 1;
        int sy = maxY - minY + 1;
        int sz = maxZ - minZ + 1;
        if (sx <= 0 || sy <= 0 || sz <= 0 || sx > 96 || sy > 96 || sz > 96) {
            return null;
        }
        int inner = Math.max(0, resolution - 2);
        int rayCount = resolution * resolution * resolution - inner * inner * inner;
        int total = sx * sy * sz;
        int resOff = 56 + rayCount * 4;
        int inBytes = resOff + total * 4;
        int outBytes = total * 4;

        try (DirectBufferPool.Lease inL = DirectBufferPool.acquire(inBytes);
             DirectBufferPool.Lease outL = DirectBufferPool.acquire(outBytes)) {
            ByteBuffer in = inL.buffer();
            ByteBuffer out = outL.buffer();
            in.putDouble(0, ox);
            in.putDouble(8, oy);
            in.putDouble(16, oz);
            in.putInt(24, minX);
            in.putInt(28, minY);
            in.putInt(32, minZ);
            in.putInt(36, sx);
            in.putInt(40, sy);
            in.putInt(44, sz);
            in.putInt(48, resolution);
            in.putInt(52, rayCount);

            RandomSource rng = level.getRandom();
            for (int i = 0; i < rayCount; i++) {
                in.putFloat(56 + i * 4, size * (0.7f + rng.nextFloat() * 0.6f));
            }
            BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
            int strideY = sx * sz;
            for (int ly = 0; ly < sy; ly++) {
                int wy = minY + ly;
                int yBase = resOff + ly * strideY * 4;
                for (int lz = 0; lz < sz; lz++) {
                    int wz = minZ + lz;
                    int zBase = yBase + lz * sx * 4;
                    for (int lx = 0; lx < sx; lx++) {
                        pos.set(minX + lx, wy, wz);
                        BlockState bs = level.getBlockState(pos);
                        FluidState fs = bs.getFluidState();
                        if (bs.isAir() && fs.isEmpty()) {
                            in.putFloat(zBase + lx * 4, Float.NaN);
                        } else {
                            float blockRes = safeBlockResistance(level, pos, bs);
                            float res = Math.max(blockRes, fs.getExplosionResistance());
                            in.putFloat(zBase + lx * 4, (res + 0.3f) * 0.3f);
                        }
                    }
                }
            }
            int hits = TickRustNative.nativeHbmVntMarch(in, inBytes, out, outBytes);
            if (hits < 0) {
                return null;
            }
            ObjectOpenHashSet<BlockPos> set = new ObjectOpenHashSet<>(hits);
            for (int i = 0; i < hits; i++) {
                int p = out.getInt(i * 4);
                int lx = p & 0x3FF;
                int ly = (p >>> 10) & 0x3FF;
                int lz = (p >>> 20) & 0x3FF;
                set.add(new BlockPos(minX + lx, minY + ly, minZ + lz));
            }
            return set;
        }
    }

    @SuppressWarnings("deprecation")
    private static float safeBlockResistance(Level level, BlockPos pos, BlockState bs) {
        try {
            return bs.getExplosionResistance(level, pos, null);
        } catch (Throwable ignored) {
            return bs.getBlock().getExplosionResistance();
        }
    }
}
