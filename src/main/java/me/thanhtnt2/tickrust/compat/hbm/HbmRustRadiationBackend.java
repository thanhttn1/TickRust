package me.thanhtnt2.tickrust.compat.hbm;

import com.hbm.config.GeneralConfig;
import com.hbm.config.RadiationConfig;
import com.hbm.handler.radiation.RadiationBackend;
import com.hbm.handler.radiation.RadiationPayload;
import com.hbm.handler.radiation.RadiationSystemNT;
import com.hbm.interfaces.IRadResistantBlock;
import com.hbm.lib.HbmBlockTags;
import dev.golem.core.world.ChunkSidecar;
import dev.golem.core.world.Protection;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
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
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;

public final class HbmRustRadiationBackend implements RadiationBackend {
    private static final Logger LOGGER = LoggerFactory.getLogger("TickRust/HBM-Rad");
    private static final double RAD_EPSILON = 1.0e-5;
    private static final double RAD_MAX = Double.MAX_VALUE / 2.0;
    private static final String SIDECAR_NAME = "hbm_radiation";
    private static final int MAX_EXPORT_BYTES = 16 * 1024 * 1024;
    private static final int MAX_REBUILDS_PER_TICK = 32;

    private static final HbmRustRadiationBackend INSTANCE = new HbmRustRadiationBackend();

    private static final Object MUT_TAKEOVER_INSTANCE;
    private static final MethodHandle MUT_IS_ACTIVE;
    private static final MethodHandle DECAY_BLOCK_MH;

    static {
        Object mutInst = null;
        MethodHandle mutActive = null;
        try {
            ModList list = ModList.get();
            if (list != null && list.isLoaded("myuniversaltweaks")) {
                Class<?> cls = Class.forName("me.thanhtnt2.universal.compat.radiation.RadiationTakeover");
                Field instField = cls.getField("INSTANCE");
                mutInst = instField.get(null);
                Method m = cls.getMethod("isActive");
                mutActive = MethodHandles.publicLookup().unreflect(m);
            }
        } catch (Throwable ignored) {
        }
        MUT_TAKEOVER_INSTANCE = mutInst;
        MUT_IS_ACTIVE = mutActive;

        MethodHandle decayMh = null;
        try {
            Class<?> rwh = Class.forName("com.hbm.handler.radiation.RadiationWorldHandler");
            Method dm = rwh.getDeclaredMethod("decayBlock", ServerLevel.class, BlockPos.class, BlockState.class);
            dm.setAccessible(true);
            decayMh = MethodHandles.lookup().unreflect(dm);
        } catch (Throwable ignored) {
        }
        DECAY_BLOCK_MH = decayMh;
    }

    private final Map<ServerLevel, WorldSlot> worlds = new WeakHashMap<>();
    private volatile boolean registered = false;
    private volatile boolean eventsWired = false;
    private long tickCounter = 0L;

    private HbmRustRadiationBackend() {
    }

    public static void install() {
        INSTANCE.registerIfEnabled();
    }

    public static void uninstallAndFlushAll() {
        INSTANCE.uninstallAndFlush();
    }

    private static boolean isMutRadiationTakeoverActive() {
        if (MUT_TAKEOVER_INSTANCE == null || MUT_IS_ACTIVE == null) {
            return false;
        }
        try {
            return (boolean) MUT_IS_ACTIVE.invoke(MUT_TAKEOVER_INSTANCE);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private synchronized void registerIfEnabled() {
        if (!eventsWired) {
            NeoForge.EVENT_BUS.addListener(this::onServerTickPost);
            NeoForge.EVENT_BUS.addListener(this::onChunkLoad);
            NeoForge.EVENT_BUS.addListener(this::onChunkUnload);
            NeoForge.EVENT_BUS.addListener(this::onLevelSave);
            NeoForge.EVENT_BUS.addListener(this::onLevelUnload);
            RuntimeFlags.registerDisableCallback(TickRustModuleId.HBM_RADIATION_RUST,
                    () -> RuntimeFlags.enqueueServerCleanup(this::uninstallAndFlush));
            RuntimeFlags.registerNativeDisableCallback(
                    () -> RuntimeFlags.enqueueServerCleanup(this::uninstallAndFlush));
            eventsWired = true;
        }
        if (isMutRadiationTakeoverActive()) {
            if (registered) {
                uninstallAndFlush();
            }
            return;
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
        List<Map.Entry<ServerLevel, WorldSlot>> entries;
        synchronized (worlds) {
            if (worlds.isEmpty()) {
                return;
            }
            entries = new ArrayList<>(worlds.entrySet());
            worlds.clear();
        }
        for (Map.Entry<ServerLevel, WorldSlot> entry : entries) {
            ServerLevel level = entry.getKey();
            WorldSlot slot = entry.getValue();
            if (slot == null) {
                continue;
            }
            synchronized (slot) {
                if (slot.handle > 0L) {
                    if (nativeLoaded && level != null) {
                        drainAllPendingReads(level, slot, true);
                        List<PocketRecord> pockets = exportPockets(slot.handle, false, 0, 0);
                        persistAllPocketsToSidecar(level, slot, pockets, true);
                        closeSidecarQuietly(slot);
                        flushPocketsToVanilla(level, pockets);
                    } else {
                        closeSidecarQuietly(slot);
                    }
                    if (nativeLoaded) {
                        try {
                            TickRustNative.nativeArenaFree(slot.handle);
                        } catch (Throwable ignored) {
                        }
                    }
                    slot.handle = 0L;
                } else {
                    closeSidecarQuietly(slot);
                }
            }
        }
        LOGGER.info("[TickRust] Detached HBM Rust RadiationBackend and flushed state cleanly to disk & vanilla HBM.");
    }

    private static List<PocketRecord> exportPockets(long handle, boolean filterChunk, int cx, int cz) {
        if (handle <= 0L || !NativeBridgeLoader.isLibraryLoaded()) {
            return List.of();
        }
        int capacity = 4096 * 24;
        while (capacity <= MAX_EXPORT_BYTES) {
            try (DirectBufferPool.Lease lease = DirectBufferPool.acquire(capacity)) {
                ByteBuffer out = lease.buffer();
                int n = TickRustNative.nativeHbmRadExportPockets(handle, filterChunk ? 1 : 0, cx, cz, out, capacity);
                if (n == TickRustNative.ERR_OUTPUT_CAPACITY) {
                    capacity <<= 1;
                    continue;
                }
                if (n <= 0) {
                    return List.of();
                }
                List<PocketRecord> records = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    int off = i * 24;
                    int bx = out.getInt(off);
                    int by = out.getInt(off + 4);
                    int bz = out.getInt(off + 8);
                    int vol = out.getInt(off + 12);
                    double density = out.getDouble(off + 16);
                    if (Double.isFinite(density) && density > RAD_EPSILON) {
                        records.add(new PocketRecord(bx, by, bz, vol, density));
                    }
                }
                return records;
            } catch (Throwable ignored) {
                return List.of();
            }
        }
        return List.of();
    }

    private static void flushPocketsToVanilla(ServerLevel level, List<PocketRecord> pockets) {
        if (level == null || pockets.isEmpty()) {
            return;
        }
        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
        for (int i = 0, len = pockets.size(); i < len; i++) {
            PocketRecord rec = pockets.get(i);
            try {
                RadiationSystemNT.setRadForCoord(level, mpos.set(rec.bx, rec.by, rec.bz), rec.density);
            } catch (Throwable ignored) {
            }
        }
    }

    private static void persistChunkPocketsToSidecar(ServerLevel level, WorldSlot slot, ChunkPos cp, List<PocketRecord> pockets) {
        if (slot.sidecar == null || level == null || cp == null) {
            return;
        }
        long chunkKey = cp.toLong();
        if (slot.pendingReads.containsKey(chunkKey)) {
            return;
        }
        byte[] encoded = encodeChunkPockets(level, pockets);
        long fp = encoded == null ? 0L : RadiationPayload.fingerprint(encoded);
        long prevFp = slot.storedFingerprints.get(chunkKey);
        if (fp == prevFp) {
            return;
        }
        try {
            slot.sidecar.write(cp, encoded);
            if (fp == 0L) {
                slot.storedFingerprints.remove(chunkKey);
            } else {
                slot.storedFingerprints.put(chunkKey, fp);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void persistAllPocketsToSidecar(ServerLevel level, WorldSlot slot, List<PocketRecord> pockets, boolean flush) {
        if (slot.sidecar == null || level == null) {
            return;
        }
        Long2ObjectOpenHashMap<List<PocketRecord>> byChunk = new Long2ObjectOpenHashMap<>(64);
        for (int i = 0, len = pockets.size(); i < len; i++) {
            PocketRecord rec = pockets.get(i);
            long key = ChunkPos.asLong(rec.bx >> 4, rec.bz >> 4);
            List<PocketRecord> list = byChunk.get(key);
            if (list == null) {
                list = new ArrayList<>(4);
                byChunk.put(key, list);
            }
            list.add(rec);
        }
        for (var entry : byChunk.long2ObjectEntrySet()) {
            long chunkKey = entry.getLongKey();
            if (slot.pendingReads.containsKey(chunkKey)) {
                continue;
            }
            ChunkPos cp = new ChunkPos(chunkKey);
            persistChunkPocketsToSidecar(level, slot, cp, entry.getValue());
        }
        long[] staleKeys = null;
        int staleCount = 0;
        for (var it = slot.storedFingerprints.long2LongEntrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            long ck = e.getLongKey();
            if (!byChunk.containsKey(ck) && !slot.pendingReads.containsKey(ck) && e.getLongValue() != 0L) {
                if (staleKeys == null) {
                    staleKeys = new long[16];
                } else if (staleCount >= staleKeys.length) {
                    staleKeys = java.util.Arrays.copyOf(staleKeys, staleKeys.length << 1);
                }
                staleKeys[staleCount++] = ck;
            }
        }
        for (int i = 0; i < staleCount; i++) {
            long ck = staleKeys[i];
            try {
                slot.sidecar.write(new ChunkPos(ck), null);
                slot.storedFingerprints.remove(ck);
            } catch (Throwable ignored) {
            }
        }
        if (flush) {
            try {
                slot.sidecar.flush();
            } catch (Throwable ignored) {
            }
        }
    }

    private static byte[] encodeChunkPockets(ServerLevel level, List<PocketRecord> pockets) {
        if (pockets == null || pockets.isEmpty()) {
            return null;
        }
        int minSy = level.getMinSection();
        int secCount = level.getSectionsCount();
        @SuppressWarnings("unchecked")
        List<Double>[] perSection = new List[secCount];
        boolean any = false;
        for (int i = 0, len = pockets.size(); i < len; i++) {
            PocketRecord rec = pockets.get(i);
            int idx = (rec.by >> 4) - minSy;
            if (idx < 0 || idx >= secCount) {
                continue;
            }
            if (perSection[idx] == null) {
                perSection[idx] = new ArrayList<>(2);
            }
            perSection[idx].add(rec.density);
            any = true;
        }
        if (!any) {
            return null;
        }
        double[][] arr = new double[secCount][];
        for (int i = 0; i < secCount; i++) {
            List<Double> vals = perSection[i];
            if (vals != null && !vals.isEmpty()) {
                double[] d = new double[vals.size()];
                for (int j = 0; j < vals.size(); j++) {
                    d[j] = vals.get(j);
                }
                arr[i] = d;
            }
        }
        return RadiationPayload.encode(arr);
    }

    private static void settleChunkRead(ServerLevel level, WorldSlot slot, long chunkKey, boolean block) {
        CompletableFuture<byte[]> fut = slot.pendingReads.get(chunkKey);
        if (fut == null) {
            return;
        }
        if (!block && !fut.isDone()) {
            return;
        }
        slot.pendingReads.remove(chunkKey);
        byte[] bytes;
        try {
            bytes = fut.join();
        } catch (Throwable ignored) {
            return;
        }
        if (bytes == null || bytes.length == 0 || slot.handle <= 0L || !NativeBridgeLoader.isNativeActive()) {
            return;
        }
        double[][] decoded = RadiationPayload.decode(bytes);
        if (decoded == null) {
            return;
        }
        slot.storedFingerprints.put(chunkKey, RadiationPayload.fingerprint(bytes));
        int cx = ChunkPos.getX(chunkKey);
        int cz = ChunkPos.getZ(chunkKey);
        int minSy = level.getMinSection();
        LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
        for (int secIdx = 0; secIdx < decoded.length; secIdx++) {
            double[] densities = decoded[secIdx];
            if (densities == null || densities.length == 0) {
                continue;
            }
            int sy = minSy + secIdx;
            double maxDensity = 0.0;
            for (double v : densities) {
                if (Double.isFinite(v) && v > maxDensity) {
                    maxDensity = v;
                }
            }
            if (maxDensity <= RAD_EPSILON) {
                continue;
            }
            int tx = (cx << 4) + 8;
            int ty = (sy << 4) + 8;
            int tz = (cz << 4) + 8;
            if (chunk != null && secIdx >= 0 && secIdx < chunk.getSectionsCount()) {
                LevelChunkSection sec = chunk.getSection(secIdx);
                if (sec != null && !sec.hasOnlyAir()) {
                    mpos.set(tx, ty, tz);
                    if (isRadiationWall(level, sec.getBlockState(8, 8, 8), mpos)) {
                        boolean found = false;
                        for (int ly = 0; ly < 16 && !found; ly++) {
                            for (int lz = 0; lz < 16 && !found; lz++) {
                                for (int lx = 0; lx < 16; lx++) {
                                    int wx = (cx << 4) + lx;
                                    int wy = (sy << 4) + ly;
                                    int wz = (cz << 4) + lz;
                                    mpos.set(wx, wy, wz);
                                    if (!isRadiationWall(level, sec.getBlockState(lx, ly, lz), mpos)) {
                                        tx = wx;
                                        ty = wy;
                                        tz = wz;
                                        found = true;
                                        break;
                                    }
                                }
                            }
                        }
                    }
                }
            }
            TickRustNative.nativeHbmRadSet(slot.handle, tx, ty, tz, maxDensity, RAD_MAX, RAD_EPSILON);
            synchronized (slot.dirtySections) {
                if (slot.dirtySections.size() < 8192) {
                    slot.dirtySections.add(packSection(cx, sy, cz));
                }
            }
        }
    }

    private static void drainAllPendingReads(ServerLevel level, WorldSlot slot, boolean block) {
        if (slot.pendingReads.isEmpty()) {
            return;
        }
        long[] keys = slot.pendingReads.keySet().toLongArray();
        for (int i = 0; i < keys.length; i++) {
            settleChunkRead(level, slot, keys[i], block);
        }
    }

    private static void closeSidecarQuietly(WorldSlot slot) {
        ChunkSidecar sc = slot.sidecar;
        slot.sidecar = null;
        slot.pendingReads.clear();
        slot.storedFingerprints.clear();
        if (sc != null) {
            try {
                sc.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private WorldSlot getOrCreate(ServerLevel level) {
        synchronized (worlds) {
            WorldSlot slot = worlds.get(level);
            if (slot != null) {
                return slot;
            }
            long h = NativeBridgeLoader.isNativeActive() ? TickRustNative.nativeHbmRadCreateWorld() : 0L;
            ChunkSidecar sidecar = null;
            if (h > 0L) {
                try {
                    sidecar = ChunkSidecar.open(level, SIDECAR_NAME);
                } catch (Throwable t) {
                    LOGGER.warn("[TickRust] Could not open HBM radiation ChunkSidecar for {}: {}",
                            level.dimension().location(), t.toString());
                }
            }
            slot = new WorldSlot(h, sidecar);
            worlds.put(level, slot);
            return slot;
        }
    }

    @Override
    public double getRadiation(ServerLevel level, BlockPos pos) {
        if (!registered || !NativeBridgeLoader.isNativeActive()) {
            return 0.0;
        }
        WorldSlot slot;
        synchronized (worlds) {
            slot = worlds.get(level);
        }
        if (slot == null || slot.handle <= 0L) {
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
        synchronized (slot) {
            if (slot.handle > 0L) {
                long ck = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
                if (slot.pendingReads.containsKey(ck)) {
                    settleChunkRead(level, slot, ck, true);
                }
                TickRustNative.nativeHbmRadSet(slot.handle, pos.getX(), pos.getY(), pos.getZ(), rad, RAD_MAX, RAD_EPSILON);
            }
        }
    }

    @Override
    public void incrementRad(ServerLevel level, BlockPos pos, double amount, double cap) {
        if (!registered || !NativeBridgeLoader.isNativeActive()) {
            return;
        }
        WorldSlot slot = getOrCreate(level);
        synchronized (slot) {
            if (slot.handle > 0L) {
                long ck = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
                if (slot.pendingReads.containsKey(ck)) {
                    settleChunkRead(level, slot, ck, true);
                }
                TickRustNative.nativeHbmRadIncrement(slot.handle, pos.getX(), pos.getY(), pos.getZ(), amount, cap, RAD_MAX, RAD_EPSILON);
            }
        }
    }

    @Override
    public void decrementRad(ServerLevel level, BlockPos pos, double amount) {
        if (!registered || !NativeBridgeLoader.isNativeActive()) {
            return;
        }
        WorldSlot slot = getOrCreate(level);
        synchronized (slot) {
            if (slot.handle > 0L) {
                long ck = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
                if (slot.pendingReads.containsKey(ck)) {
                    settleChunkRead(level, slot, ck, true);
                }
                TickRustNative.nativeHbmRadDecrement(slot.handle, pos.getX(), pos.getY(), pos.getZ(), amount, RAD_MAX, RAD_EPSILON);
            }
        }
    }

    @Override
    public void clear(ServerLevel level) {
        WorldSlot slot;
        synchronized (worlds) {
            slot = worlds.get(level);
        }
        if (slot == null) {
            return;
        }
        synchronized (slot) {
            if (slot.handle > 0L && NativeBridgeLoader.isNativeActive()) {
                TickRustNative.nativeHbmRadClear(slot.handle);
            }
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
            if (slot.dirtySections.size() < 8192) {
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
        if (slot == null || slot.handle <= 0L) {
            return;
        }
        int outBytes = 4096 * 16;
        while (outBytes <= MAX_EXPORT_BYTES) {
            try (DirectBufferPool.Lease lease = DirectBufferPool.acquire(outBytes)) {
                ByteBuffer out = lease.buffer();
                int n = TickRustNative.nativeHbmRadExportChunkMaxima(slot.handle, out, outBytes);
                if (n == TickRustNative.ERR_OUTPUT_CAPACITY) {
                    outBytes <<= 1;
                    continue;
                }
                for (int i = 0; i < n; i++) {
                    int off = i * 16;
                    int cx = out.getInt(off);
                    int cz = out.getInt(off + 4);
                    double maxRad = out.getDouble(off + 8);
                    consumer.accept(cx, cz, maxRad);
                }
                return;
            }
        }
    }

    private void onChunkLoad(ChunkEvent.Load event) {
        if (!registered || !NativeBridgeLoader.isNativeActive()) {
            return;
        }
        if (event.getLevel() instanceof ServerLevel level && event.getChunk() instanceof LevelChunk chunk) {
            WorldSlot slot = getOrCreate(level);
            synchronized (slot) {
                if (slot.handle > 0L) {
                    ChunkPos cp = chunk.getPos();
                    TickRustNative.nativeHbmRadLoadChunk(slot.handle, cp.x, cp.z);
                    if (slot.sidecar != null) {
                        long ck = cp.toLong();
                        if (!slot.pendingReads.containsKey(ck)) {
                            slot.pendingReads.put(ck, slot.sidecar.read(cp));
                        }
                    }
                }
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
            if (slot == null) {
                return;
            }
            synchronized (slot) {
                if (slot.handle > 0L) {
                    ChunkPos cp = event.getChunk().getPos();
                    long ck = cp.toLong();
                    if (slot.pendingReads.remove(ck) == null) {
                        List<PocketRecord> pockets = exportPockets(slot.handle, true, cp.x, cp.z);
                        persistChunkPocketsToSidecar(level, slot, cp, pockets);
                    }
                    TickRustNative.nativeHbmRadUnloadChunk(slot.handle, cp.x, cp.z);
                }
            }
        }
    }

    private void onLevelSave(LevelEvent.Save event) {
        if (!registered || !NativeBridgeLoader.isLibraryLoaded()) {
            return;
        }
        if (event.getLevel() instanceof ServerLevel level) {
            WorldSlot slot;
            synchronized (worlds) {
                slot = worlds.get(level);
            }
            if (slot == null) {
                return;
            }
            synchronized (slot) {
                if (slot.handle > 0L) {
                    drainAllPendingReads(level, slot, false);
                    List<PocketRecord> pockets = exportPockets(slot.handle, false, 0, 0);
                    persistAllPocketsToSidecar(level, slot, pockets, true);
                }
            }
        }
    }

    private void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            WorldSlot slot;
            synchronized (worlds) {
                slot = worlds.remove(level);
            }
            if (slot == null) {
                return;
            }
            synchronized (slot) {
                if (slot.handle > 0L && NativeBridgeLoader.isLibraryLoaded()) {
                    drainAllPendingReads(level, slot, true);
                    List<PocketRecord> pockets = exportPockets(slot.handle, false, 0, 0);
                    persistAllPocketsToSidecar(level, slot, pockets, true);
                    closeSidecarQuietly(slot);
                    try {
                        TickRustNative.nativeArenaFree(slot.handle);
                    } catch (Throwable ignored) {
                    }
                    slot.handle = 0L;
                } else {
                    closeSidecarQuietly(slot);
                }
            }
        }
    }

    private void onServerTickPost(ServerTickEvent.Post event) {
        if (isMutRadiationTakeoverActive()) {
            if (registered) {
                uninstallAndFlush();
            }
            return;
        }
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
        if (!GeneralConfig.enableRads || !RadiationConfig.enableChunkRads) {
            return;
        }
        int rate = Math.max(1, RadiationConfig.radTickRate);
        tickCounter++;

        MinecraftServer server = event.getServer();
        if (RadiationConfig.worldRadEffects && DECAY_BLOCK_MH != null) {
            for (ServerLevel level : server.getAllLevels()) {
                WorldSlot slot;
                synchronized (worlds) {
                    slot = worlds.get(level);
                }
                if (slot != null && slot.handle > 0L) {
                    handleWorldDestructionTick(level, slot);
                }
            }
        }

        if (tickCounter % rate != 0L) {
            return;
        }

        double dtSec = rate / 20.0;
        double halfLife = Math.max(1.0, RadiationConfig.radHalfLifeSeconds);
        double retentionDt = Math.pow(0.5, dtSec / halfLife);
        double diffusionDt = Math.max(0.0, RadiationConfig.radDiffusivity) * dtSec;

        for (ServerLevel level : server.getAllLevels()) {
            WorldSlot slot;
            synchronized (worlds) {
                slot = worlds.get(level);
            }
            if (slot == null || slot.handle <= 0L) {
                continue;
            }
            synchronized (slot) {
                if (slot.handle <= 0L) {
                    continue;
                }
                drainAllPendingReads(level, slot, false);
                if (slot.rebuildAllPending) {
                    slot.rebuildAllPending = false;
                    TickRustNative.nativeHbmRadMarkAllDirty(slot.handle);
                }
                rebuildPendingSections(level, slot);
                int minSy = level.getMinSection();
                int maxSy = level.getMaxSection() - 1;
                TickRustNative.nativeHbmRadStepTick(slot.handle, retentionDt, diffusionDt, RAD_EPSILON, RAD_MAX, minSy, maxSy);
                if (RadiationConfig.worldRadEffects) {
                    refreshDestructionCandidates(slot);
                }
            }
        }
    }

    private void refreshDestructionCandidates(WorldSlot slot) {
        double threshold = Math.max(RAD_EPSILON, RadiationConfig.worldRadThreshold);
        List<PocketRecord> pockets = exportPockets(slot.handle, false, 0, 0);
        slot.destructionCandidates.clear();
        for (int i = 0, len = pockets.size(); i < len; i++) {
            PocketRecord rec = pockets.get(i);
            if (rec.density >= threshold) {
                slot.destructionCandidates.add(packSection(rec.bx >> 4, rec.by >> 4, rec.bz >> 4));
                if (slot.destructionCandidates.size() >= 256) {
                    break;
                }
            }
        }
    }

    private void handleWorldDestructionTick(ServerLevel level, WorldSlot slot) {
        int budget = Math.max(1, RadiationConfig.worldRad);
        Protection.Gate gate = null;
        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
        for (int n = 0; n < budget; n++) {
            long secKey;
            synchronized (slot) {
                if (slot.destructionCandidates.isEmpty()) {
                    return;
                }
                Iterator<Long> it = slot.destructionCandidates.iterator();
                secKey = it.next();
                it.remove();
            }
            int cx = unpackCx(secKey);
            int sy = unpackSy(secKey);
            int cz = unpackCz(secKey);
            LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
            if (chunk == null) {
                continue;
            }
            if (gate == null) {
                gate = Protection.gate(level, Protection.Source.NONE, Protection.Cause.RADIATION_BLOCK_CONVERSION);
            }
            if (gate.coverage(cx, cz) == Protection.Coverage.CLOSED) {
                continue;
            }
            int secIdx = level.getSectionIndexFromSectionY(sy);
            if (secIdx < 0 || secIdx >= chunk.getSectionsCount()) {
                continue;
            }
            LevelChunkSection section = chunk.getSection(secIdx);
            if (section == null || section.hasOnlyAir()) {
                continue;
            }
            var rng = level.getRandom();
            for (int tries = 0; tries < 16; tries++) {
                int lx = rng.nextInt(16);
                int ly = rng.nextInt(16);
                int lz = rng.nextInt(16);
                BlockState bs = section.getBlockState(lx, ly, lz);
                if (bs.isAir()) {
                    continue;
                }
                int wx = (cx << 4) + lx;
                int wy = (sy << 4) + ly;
                int wz = (cz << 4) + lz;
                mpos.set(wx, wy, wz);
                if (!gate.mayAlter(wx, wy, wz)) {
                    continue;
                }
                try {
                    DECAY_BLOCK_MH.invokeExact(level, (BlockPos) mpos, bs);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private void rebuildPendingSections(ServerLevel level, WorldSlot slot) {
        try (DirectBufferPool.Lease drainLease = DirectBufferPool.acquire(64 * 12)) {
            ByteBuffer drainBuf = drainLease.buffer();
            int drained = TickRustNative.nativeHbmRadDrainDirtySections(slot.handle, drainBuf, 64);
            if (drained > 0) {
                synchronized (slot.dirtySections) {
                    for (int i = 0; i < drained; i++) {
                        int off = i * 12;
                        int cx = drainBuf.getInt(off);
                        int sy = drainBuf.getInt(off + 4);
                        int cz = drainBuf.getInt(off + 8);
                        slot.dirtySections.add(packSection(cx, sy, cz));
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        long[] dirty;
        synchronized (slot.dirtySections) {
            if (slot.dirtySections.isEmpty()) {
                return;
            }
            int take = Math.min(MAX_REBUILDS_PER_TICK, slot.dirtySections.size());
            dirty = new long[take];
            var it = slot.dirtySections.iterator();
            for (int i = 0; i < take && it.hasNext(); i++) {
                dirty[i] = it.nextLong();
                it.remove();
            }
        }

        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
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
                if (section != null && !section.hasOnlyAir()) {
                    int baseX = cx << 4;
                    int baseY = sy << 4;
                    int baseZ = cz << 4;
                    for (int ly = 0; ly < 16; ly++) {
                        int wy = baseY + ly;
                        for (int lz = 0; lz < 16; lz++) {
                            int wz = baseZ + lz;
                            int rowOff = (ly << 8) | (lz << 4);
                            for (int lx = 0; lx < 16; lx++) {
                                BlockState bs = section.getBlockState(lx, ly, lz);
                                if (bs.isAir()) {
                                    continue;
                                }
                                mpos.set(baseX + lx, wy, wz);
                                if (isRadiationWall(level, bs, mpos)) {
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

    private static boolean isRadiationWall(ServerLevel level, BlockState bs, BlockPos.MutableBlockPos mpos) {
        if (bs.is(HbmBlockTags.RADIATION_RESISTANT)) {
            return true;
        }
        return bs.getBlock() instanceof IRadResistantBlock rrb && rrb.isRadResistant(level, mpos);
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

    private record PocketRecord(int bx, int by, int bz, int volume, double density) {
    }

    private static final class WorldSlot {
        long handle;
        ChunkSidecar sidecar;
        volatile boolean rebuildAllPending;
        final LongOpenHashSet dirtySections = new LongOpenHashSet(32);
        final LongOpenHashSet destructionCandidates = new LongOpenHashSet(32);
        final Long2ObjectOpenHashMap<CompletableFuture<byte[]>> pendingReads = new Long2ObjectOpenHashMap<>(32);
        final Long2LongOpenHashMap storedFingerprints = new Long2LongOpenHashMap(64);

        WorldSlot(long handle, ChunkSidecar sidecar) {
            this.handle = handle;
            this.sidecar = sidecar;
            this.storedFingerprints.defaultReturnValue(0L);
        }
    }
}
