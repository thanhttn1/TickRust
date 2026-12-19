package me.thanhtnt2.tickrust.compat.hbm;

import com.hbm.tileentity.machine.TileEntityMachineRadarNT;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.connection.ConnectionType;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

public final class HbmFastCaches {
    private static final int MAX_ID_CACHE = 4096;
    private static final int RADAR_IDLE_TICKS = 40;
    private static final Map<String, ResourceLocation> PARSED_IDS = new ConcurrentHashMap<>(256);
    private static final Map<ResourceKey<Level>, String> DIM_STRINGS = new ConcurrentHashMap<>(16);

    private static final ThreadLocal<ByteBuf> PACK_SCRATCH = ThreadLocal.withInitial(() -> Unpooled.buffer(512));
    private static final ThreadLocal<byte[]> PREBUILT_PAYLOAD = new ThreadLocal<>();

    private static final Map<ServerLevel, HashMap<String, Object>> SAVED_DATA_CACHE = new WeakHashMap<>();
    private static WeakReference<ServerLevel> lastSavedDataLevelRef;
    private static HashMap<String, Object> lastSavedDataMap;

    private static volatile int lastRadarTick = Integer.MIN_VALUE;
    private static volatile int lastRadarPopulatedTick = Integer.MIN_VALUE;
    private static volatile boolean radarGracePending = false;

    static {
        RuntimeFlags.registerDisableCallback(TickRustModuleId.HBM_IDLE_SYNC_AND_PACK, HbmFastCaches::clearSavedDataCache);
        RuntimeFlags.registerDisableCallback(TickRustModuleId.HBM_RBMK_AND_MACHINES, () -> {
            radarGracePending = true;
            lastRadarTick = Integer.MIN_VALUE;
            lastRadarPopulatedTick = Integer.MIN_VALUE;
        });
        TickRust.registerLevelUnloadHook(HbmFastCaches::onLevelUnload);
        TickRust.registerUnloadHook(HbmFastCaches::clearAll);
    }

    private HbmFastCaches() {
    }

    public static void markRadarActive(Level level) {
        if (level instanceof ServerLevel serverLevel) {
            MinecraftServer server = serverLevel.getServer();
            if (server != null) {
                lastRadarTick = server.getTickCount();
                radarGracePending = false;
            }
        }
    }

    public static void markRadarPopulated(MinecraftServer server) {
        if (server != null) {
            lastRadarPopulatedTick = server.getTickCount();
        }
    }

    public static void ensureRadarPopulated(Level level) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        MinecraftServer server = serverLevel.getServer();
        if (server == null) {
            return;
        }
        int now = server.getTickCount();
        lastRadarTick = now;
        radarGracePending = false;
        if (lastRadarPopulatedTick != now) {
            lastRadarPopulatedTick = now;
            TileEntityMachineRadarNT.updateSystem(server);
        }
    }

    public static boolean shouldSkipRadarUpdate(MinecraftServer server) {
        if (server == null) {
            return false;
        }
        int now = server.getTickCount();
        if (radarGracePending) {
            radarGracePending = false;
            lastRadarTick = now;
            return false;
        }
        int last = lastRadarTick;
        if (last == Integer.MIN_VALUE) {
            return true;
        }
        return (now - last) > RADAR_IDLE_TICKS;
    }

    public static Object getSavedData(ServerLevel level, String name) {
        if (level == null || name == null) {
            return null;
        }
        HashMap<String, Object> map = getSavedDataMapIfPresent(level);
        return map == null ? null : map.get(name);
    }

    public static void putSavedDataIfAbsent(ServerLevel level, String name, Object data) {
        if (level == null || name == null || data == null) {
            return;
        }
        HashMap<String, Object> fast = getSavedDataMapIfPresent(level);
        if (fast != null && fast.get(name) == data) {
            return;
        }
        synchronized (SAVED_DATA_CACHE) {
            HashMap<String, Object> map = SAVED_DATA_CACHE.get(level);
            if (map == null) {
                map = new HashMap<>(16);
                SAVED_DATA_CACHE.put(level, map);
            }
            if (map.size() < 256) {
                map.put(name, data);
            }
            lastSavedDataLevelRef = new WeakReference<>(level);
            lastSavedDataMap = map;
        }
    }

    public static void onLevelUnload(ServerLevel level) {
        if (level == null) {
            return;
        }
        synchronized (SAVED_DATA_CACHE) {
            SAVED_DATA_CACHE.remove(level);
            WeakReference<ServerLevel> ref = lastSavedDataLevelRef;
            if (ref != null && ref.get() == level) {
                lastSavedDataLevelRef = null;
                lastSavedDataMap = null;
            }
        }
    }

    public static void clearSavedDataCache() {
        synchronized (SAVED_DATA_CACHE) {
            SAVED_DATA_CACHE.clear();
            lastSavedDataLevelRef = null;
            lastSavedDataMap = null;
        }
    }

    private static HashMap<String, Object> getSavedDataMapIfPresent(ServerLevel level) {
        WeakReference<ServerLevel> ref = lastSavedDataLevelRef;
        if (ref != null && ref.get() == level) {
            return lastSavedDataMap;
        }
        synchronized (SAVED_DATA_CACHE) {
            HashMap<String, Object> map = SAVED_DATA_CACHE.get(level);
            if (map != null) {
                lastSavedDataLevelRef = new WeakReference<>(level);
                lastSavedDataMap = map;
            }
            return map;
        }
    }

    public static ResourceLocation parseIdCached(String raw) {
        if (raw == null) {
            return null;
        }
        ResourceLocation cached = PARSED_IDS.get(raw);
        if (cached != null) {
            return cached;
        }
        ResourceLocation parsed = ResourceLocation.tryParse(raw);
        if (parsed != null && PARSED_IDS.size() < MAX_ID_CACHE) {
            PARSED_IDS.put(raw, parsed);
        }
        return parsed;
    }

    public static String dimensionKeyString(ResourceKey<Level> key) {
        return DIM_STRINGS.computeIfAbsent(key, k -> k.location().toString());
    }

    public static RegistryFriendlyByteBuf acquirePackBuf(RegistryAccess access) {
        ByteBuf raw = PACK_SCRATCH.get();
        raw.clear();
        return new RegistryFriendlyByteBuf(raw, access, ConnectionType.NEOFORGE);
    }

    public static long fnv1a64(ByteBuf buf) {
        long hash = 0xcbf29ce484222325L;
        int start = buf.readerIndex();
        int len = buf.readableBytes();
        for (int i = 0; i < len; i++) {
            hash ^= (buf.getByte(start + i) & 0xFFL);
            hash *= 0x100000001b3L;
        }
        return hash;
    }

    public static byte[] copyReadableBytes(ByteBuf buf) {
        int len = buf.readableBytes();
        byte[] out = new byte[len];
        buf.getBytes(buf.readerIndex(), out, 0, len);
        return out;
    }

    public static void stashPrebuiltPayload(byte[] payload) {
        PREBUILT_PAYLOAD.set(payload);
    }

    public static byte[] takePrebuiltPayload() {
        byte[] p = PREBUILT_PAYLOAD.get();
        if (p != null) {
            PREBUILT_PAYLOAD.remove();
        }
        return p;
    }

    public static int randomNextInt(long seedState, int bound) {
        long next = (seedState * 0x5DEECE66DL + 0xBL) & ((1L << 48) - 1);
        int r = (int) (next >>> 17);
        int m = bound - 1;
        if ((bound & m) == 0) {
            return (int) ((bound * (long) r) >> 31);
        }
        int u = r;
        int val = u % bound;
        while (u - val + m < 0) {
            next = (next * 0x5DEECE66DL + 0xBL) & ((1L << 48) - 1);
            u = (int) (next >>> 17);
            val = u % bound;
        }
        return val;
    }

    public static long weightedShareExactJava(long amount, long share, long total, long cap) {
        if (amount <= 0L || share <= 0L || total <= 0L || cap <= 0L) {
            return 0L;
        }
        if (amount <= Long.MAX_VALUE / share) {
            long q = (amount * share) / total;
            return Math.min(q, cap);
        }
        long hi = Math.unsignedMultiplyHigh(amount, share);
        long lo = amount * share;
        if (hi == 0L && lo >= 0L) {
            return Math.min(lo / total, cap);
        }
        long rem = hi % total;
        long quotient = 0L;
        if (hi / total > 0L) {
            return cap;
        }
        for (int bit = 63; bit >= 0; bit--) {
            long carry = (lo >>> bit) & 1L;
            boolean overflow = rem < 0L;
            rem = (rem << 1) | carry;
            quotient <<= 1;
            if (overflow || Long.compareUnsigned(rem, total) >= 0) {
                rem -= total;
                quotient |= 1L;
            }
        }
        if (quotient < 0L) {
            return cap;
        }
        return Math.min(quotient, cap);
    }

    public static long quartPosKey(BlockPos pos) {
        long qx = pos.getX() >> 2;
        long qy = pos.getY() >> 2;
        long qz = pos.getZ() >> 2;
        return ((qx & 0x3F_FFFFL) << 42) | ((qz & 0x3F_FFFFL) << 20) | (qy & 0xF_FFFFL);
    }

    public static double[] buildAttenuationTableExact(float nukeRes, int radius) {
        int len = radius + 1;
        double[] table = new double[len];
        double ceilStr = Math.max(1.0, radius);
        for (int dist = 0; dist < len; dist++) {
            double attenFactor = (100.0 - (dist / ceilStr) * 100.0) * 0.07;
            table[dist] = StrictMath.pow(Math.max(0.001, nukeRes), 7.5 - attenFactor);
        }
        return table;
    }

    public static void clearAll() {
        PARSED_IDS.clear();
        DIM_STRINGS.clear();
        PREBUILT_PAYLOAD.remove();
        clearSavedDataCache();
        lastRadarTick = Integer.MIN_VALUE;
        lastRadarPopulatedTick = Integer.MIN_VALUE;
        radarGracePending = false;
    }
}
