package me.thanhtnt2.tickrust.compat.hbm;

import com.hbm.config.RadiationConfig;
import com.hbm.handler.radiation.RadiationBackend;
import com.hbm.handler.radiation.RadiationSystemNT;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.util.Map;
import java.util.WeakHashMap;

public final class HbmRustRadiationBackend implements RadiationBackend {
    private static final Logger LOGGER = LoggerFactory.getLogger("TickRust/HBM-Rad");
    private static final double RAD_EPSILON = 1.0e-5;
    private static final double RAD_MAX = 200_000.0;

    private static final HbmRustRadiationBackend INSTANCE = new HbmRustRadiationBackend();

    private final Map<ServerLevel, WorldSlot> worlds = new WeakHashMap<>();
    private volatile boolean registered = false;
    private volatile boolean eventsWired = false;
    private long tickCounter = 0L;

    private HbmRustRadiationBackend() {
    }

    public static void install() {
        INSTANCE.registerIfEnabled();
    }

    private synchronized void registerIfEnabled() {
        if (!eventsWired) {
            NeoForge.EVENT_BUS.addListener(this::onServerTickPost);
            NeoForge.EVENT_BUS.addListener(this::onChunkLoad);
            NeoForge.EVENT_BUS.addListener(this::onChunkUnload);
            NeoForge.EVENT_BUS.addListener(this::onLevelUnload);
            RuntimeFlags.registerDisableCallback(TickRustModuleId.HBM_RADIATION_RUST, this::uninstallAndFlush);
            RuntimeFlags.registerNativeDisableCallback(this::uninstallAndFlush);
            eventsWired = true;
        }
        if (!registered && RuntimeFlags.isEnabled(TickRustModuleId.HBM_RADIATION_RUST) && NativeBridgeLoader.isNativeActive()) {
            RadiationSystemNT.BACKEND.register(this);
            registered = true;
            LOGGER.info("[TickRust] Registered Rust RadiationBackend on official HBM RadiationSystemNT.BACKEND hook.");
        }
    }

    public synchronized void uninstallAndFlush() {
        if (registered) {
            RadiationSystemNT.BACKEND.remove(this);
            registered = false;
        }
        boolean nativeLoaded = NativeBridgeLoader.isLibraryLoaded();
        for (Map.Entry<ServerLevel, WorldSlot> entry : worlds.entrySet()) {
            ServerLevel level = entry.getKey();
            WorldSlot slot = entry.getValue();
            if (slot != null && slot.handle > 0) {
                if (nativeLoaded) {
                    flushToVanilla(level, slot.handle);
                    try {
                        TickRustNative.nativeArenaFree(slot.handle);
                    } catch (Throwable ignored) {
                    }
                }
                slot.handle = 0L;
            }
        }
        worlds.clear();
        LOGGER.info("[TickRust] Detached HBM Rust RadiationBackend and flushed state cleanly back to vanilla HBM.");
    }

    private void flushToVanilla(ServerLevel level, long handle) {
        if (level == null || !NativeBridgeLoader.isLibraryLoaded()) {
            return;
        }
        int outBytes = 4096 * 24;
        try (DirectBufferPool.Lease lease = DirectBufferPool.acquire(outBytes)) {
            ByteBuffer out = lease.buffer();
            int n = TickRustNative.nativeHbmRadExportActiveSections(handle, out, outBytes);
            for (int i = 0; i < n; i++) {
                int off = i * 24;
                int cx = out.getInt(off);
                int sy = out.getInt(off + 4);
                int cz = out.getInt(off + 8);
                double rad = out.getDouble(off + 16);
                if (rad > RAD_EPSILON) {
                    RadiationSystemNT.setRadForCoord(level, new BlockPos((cx << 4) + 8, (sy << 4) + 8, (cz << 4) + 8), rad);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private WorldSlot getOrCreate(ServerLevel level) {
        synchronized (worlds) {
            return worlds.computeIfAbsent(level, lvl -> {
                long h = NativeBridgeLoader.isNativeActive() ? TickRustNative.nativeHbmRadCreateWorld() : 0L;
                return new WorldSlot(h);
            });
        }
    }

    @Override
    public double getRadiation(ServerLevel level, BlockPos pos) {
        if (!registered || !NativeBridgeLoader.isNativeActive()) {
            return 0.0;
        }
        WorldSlot slot = getOrCreate(level);
        if (slot.handle <= 0) {
            return 0.0;
        }
        return TickRustNative.nativeHbmRadGet(slot.handle, pos.getX(), pos.getY(), pos.getZ());
    }

    @Override
    public void setRadiation(ServerLevel level, BlockPos pos, double rad) {
        if (!registered || !NativeBridgeLoader.isNativeActive()) {
            return;
        }
        WorldSlot slot = getOrCreate(level);
        if (slot.handle > 0) {
            TickRustNative.nativeHbmRadSet(slot.handle, pos.getX(), pos.getY(), pos.getZ(), rad, RAD_MAX, RAD_EPSILON);
        }
    }

    @Override
    public void incrementRad(ServerLevel level, BlockPos pos, double amount, double cap) {
        if (!registered || !NativeBridgeLoader.isNativeActive()) {
            return;
        }
        WorldSlot slot = getOrCreate(level);
        if (slot.handle > 0) {
            TickRustNative.nativeHbmRadIncrement(slot.handle, pos.getX(), pos.getY(), pos.getZ(), amount, cap, RAD_MAX, RAD_EPSILON);
        }
    }

    @Override
    public void decrementRad(ServerLevel level, BlockPos pos, double amount) {
        if (!registered || !NativeBridgeLoader.isNativeActive()) {
            return;
        }
        WorldSlot slot = getOrCreate(level);
        if (slot.handle > 0) {
            TickRustNative.nativeHbmRadDecrement(slot.handle, pos.getX(), pos.getY(), pos.getZ(), amount, RAD_MAX, RAD_EPSILON);
        }
    }

    @Override
    public void clear(ServerLevel level) {
        WorldSlot slot;
        synchronized (worlds) {
            slot = worlds.get(level);
        }
        if (slot != null && slot.handle > 0 && NativeBridgeLoader.isNativeActive()) {
            TickRustNative.nativeHbmRadClear(slot.handle);
        }
    }

    @Override
    public void markSectionForRebuild(ServerLevel level, BlockPos pos) {
        if (!registered) {
            return;
        }
        WorldSlot slot = getOrCreate(level);
        long key = packSection(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
        synchronized (slot.dirtySections) {
            if (slot.dirtySections.size() < 4096) {
                slot.dirtySections.add(key);
            }
        }
    }

    @Override
    public void markAllForRebuild() {
        synchronized (worlds) {
            for (WorldSlot slot : worlds.values()) {
                slot.rebuildAllPending = true;
            }
        }
    }

    @Override
    public void forEachChunkMax(ServerLevel level, RadiationSystemNT.ChunkMaxConsumer consumer) {
        if (!registered || !NativeBridgeLoader.isNativeActive() || consumer == null) {
            return;
        }
        WorldSlot slot;
        synchronized (worlds) {
            slot = worlds.get(level);
        }
        if (slot == null || slot.handle <= 0) {
            return;
        }
        int outBytes = 4096 * 16;
        try (DirectBufferPool.Lease lease = DirectBufferPool.acquire(outBytes)) {
            ByteBuffer out = lease.buffer();
            int n = TickRustNative.nativeHbmRadExportChunkMaxima(slot.handle, out, outBytes);
            for (int i = 0; i < n; i++) {
                int off = i * 16;
                int cx = out.getInt(off);
                int cz = out.getInt(off + 4);
                double maxRad = out.getDouble(off + 8);
                consumer.accept(cx, cz, maxRad);
            }
        }
    }

    private void onChunkLoad(ChunkEvent.Load event) {
        if (!registered || !NativeBridgeLoader.isNativeActive()) {
            return;
        }
        if (event.getLevel() instanceof ServerLevel level && event.getChunk() instanceof LevelChunk chunk) {
            WorldSlot slot = getOrCreate(level);
            if (slot.handle > 0) {
                ChunkPos cp = chunk.getPos();
                TickRustNative.nativeHbmRadLoadChunk(slot.handle, cp.x, cp.z);
            }
        }
    }

    private void onChunkUnload(ChunkEvent.Unload event) {
        if (!registered || !NativeBridgeLoader.isNativeActive()) {
            return;
        }
        if (event.getLevel() instanceof ServerLevel level) {
            WorldSlot slot;
            synchronized (worlds) {
                slot = worlds.get(level);
            }
            if (slot != null && slot.handle > 0) {
                ChunkPos cp = event.getChunk().getPos();
                TickRustNative.nativeHbmRadUnloadChunk(slot.handle, cp.x, cp.z);
            }
        }
    }

    private void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            WorldSlot slot;
            synchronized (worlds) {
                slot = worlds.remove(level);
            }
            if (slot != null && slot.handle > 0 && NativeBridgeLoader.isLibraryLoaded()) {
                try {
                    TickRustNative.nativeArenaFree(slot.handle);
                } catch (Throwable ignored) {
                }
                slot.handle = 0L;
            }
        }
    }

    private void onServerTickPost(ServerTickEvent.Post event) {
        if (!registered) {
            if (RuntimeFlags.isEnabled(TickRustModuleId.HBM_RADIATION_RUST) && NativeBridgeLoader.isNativeActive()) {
                registerIfEnabled();
            }
            return;
        }
        if (!RuntimeFlags.isEnabled(TickRustModuleId.HBM_RADIATION_RUST) || !NativeBridgeLoader.isNativeActive()) {
            uninstallAndFlush();
            return;
        }
        if (!RadiationConfig.enableChunkRads) {
            return;
        }
        int rate = Math.max(1, RadiationConfig.radTickRate);
        tickCounter++;
        if (tickCounter % rate != 0L) {
            return;
        }

        double dtSec = rate / 20.0;
        double halfLife = Math.max(1.0, RadiationConfig.radHalfLifeSeconds);
        double retentionDt = Math.pow(0.5, dtSec / halfLife);
        double diffusionDt = Math.max(0.0, RadiationConfig.radDiffusivity) * dtSec;

        MinecraftServer server = event.getServer();
        for (ServerLevel level : server.getAllLevels()) {
            WorldSlot slot;
            synchronized (worlds) {
                slot = worlds.get(level);
            }
            if (slot == null || slot.handle <= 0) {
                continue;
            }
            rebuildPendingSections(level, slot);
            int minSy = level.getMinSection();
            int maxSy = level.getMaxSection() - 1;
            TickRustNative.nativeHbmRadStepTick(slot.handle, retentionDt, diffusionDt, RAD_EPSILON, RAD_MAX, minSy, maxSy);
        }
    }

    private void rebuildPendingSections(ServerLevel level, WorldSlot slot) {
        long[] dirty;
        synchronized (slot.dirtySections) {
            if (slot.dirtySections.isEmpty()) {
                return;
            }
            int take = Math.min(16, slot.dirtySections.size());
            dirty = new long[take];
            var it = slot.dirtySections.iterator();
            for (int i = 0; i < take && it.hasNext(); i++) {
                dirty[i] = it.nextLong();
                it.remove();
            }
        }

        try (DirectBufferPool.Lease lease = DirectBufferPool.acquire(512)) {
            ByteBuffer wallBuf = lease.buffer();
            for (long key : dirty) {
                int cx = unpackCx(key);
                int sy = unpackSy(key);
                int cz = unpackCz(key);
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) {
                    continue;
                }
                int secIdx = level.getSectionIndexFromSectionY(sy);
                if (secIdx < 0 || secIdx >= chunk.getSectionsCount()) {
                    continue;
                }
                LevelChunkSection section = chunk.getSection(secIdx);
                for (int i = 0; i < 64; i++) {
                    wallBuf.putLong(i * 8, 0L);
                }
                if (!section.hasOnlyAir()) {
                    for (int ly = 0; ly < 16; ly++) {
                        for (int lz = 0; lz < 16; lz++) {
                            int rowOff = (ly << 8) | (lz << 4);
                            for (int lx = 0; lx < 16; lx++) {
                                BlockState bs = section.getBlockState(lx, ly, lz);
                                if (bs.isSolidRender(level, new BlockPos((cx << 4) + lx, (sy << 4) + ly, (cz << 4) + lz))) {
                                    int bitIdx = rowOff | lx;
                                    int byteOff = (bitIdx >>> 6) * 8;
                                    wallBuf.putLong(byteOff, wallBuf.getLong(byteOff) | (1L << (bitIdx & 63)));
                                }
                            }
                        }
                    }
                }
                TickRustNative.nativeHbmRadRebuildSection(slot.handle, cx, sy, cz, wallBuf);
            }
        }
    }

    private static long packSection(int cx, int sy, int cz) {
        return (((long) cx & 0x3F_FFFFL) << 42) | (((long) cz & 0x3F_FFFFL) << 20) | ((long) sy & 0xF_FFFFL);
    }

    private static int unpackCx(long k) {
        return (int) (k >> 42);
    }

    private static int unpackCz(long k) {
        return (int) ((k << 22) >> 42);
    }

    private static int unpackSy(long k) {
        return (int) ((k << 44) >> 44);
    }

    private static final class WorldSlot {
        long handle;
        boolean rebuildAllPending;
        final LongOpenHashSet dirtySections = new LongOpenHashSet(32);

        WorldSlot(long handle) {
            this.handle = handle;
        }
    }
}
