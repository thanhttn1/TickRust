package me.thanhtnt2.tickrust.compat.hbm;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.connection.ConnectionType;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class HbmFastCaches {
    private static final int MAX_ID_CACHE = 4096;
    private static final Map<String, ResourceLocation> PARSED_IDS = new ConcurrentHashMap<>(256);
    private static final Map<ResourceKey<Level>, String> DIM_STRINGS = new ConcurrentHashMap<>(16);

    private static final ThreadLocal<ByteBuf> PACK_SCRATCH = ThreadLocal.withInitial(() -> Unpooled.buffer(512));
    private static final ThreadLocal<byte[]> PREBUILT_PAYLOAD = new ThreadLocal<>();

    private HbmFastCaches() {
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
    }
}
