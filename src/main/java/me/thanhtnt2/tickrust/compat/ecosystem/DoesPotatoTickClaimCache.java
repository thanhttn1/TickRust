package me.thanhtnt2.tickrust.compat.ecosystem;

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

public final class DoesPotatoTickClaimCache {
    public static final byte MISS = 0;
    public static final byte UNCLAIMED = 1;
    public static final byte CLAIMED = 2;

    private static final int MAX_CHUNKS_PER_TICK = 4096;

    private static final class LevelClaimSlot {
        long tick = Long.MIN_VALUE;
        final Long2ByteOpenHashMap chunkStates = new Long2ByteOpenHashMap(128);

        LevelClaimSlot() {
            chunkStates.defaultReturnValue(MISS);
        }
    }

    private record LastClaimSlot(WeakReference<ServerLevel> levelRef, LevelClaimSlot slot) {
    }

    private static final Map<ServerLevel, LevelClaimSlot> SLOTS = new WeakHashMap<>();
    private static volatile LastClaimSlot lastSlot;

    static {
        TickRust.registerLevelUnloadHook(DoesPotatoTickClaimCache::onLevelUnload);
        TickRust.registerUnloadHook(DoesPotatoTickClaimCache::clearAll);
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_DOESPOTATOTICK, DoesPotatoTickClaimCache::clearAll);
    }

    private DoesPotatoTickClaimCache() {
    }

    public static void onLevelUnload(ServerLevel level) {
        if (level == null) {
            return;
        }
        synchronized (SLOTS) {
            SLOTS.remove(level);
            LastClaimSlot cur = lastSlot;
            if (cur != null && cur.levelRef().get() == level) {
                lastSlot = null;
            }
        }
    }

    public static void clearAll() {
        synchronized (SLOTS) {
            SLOTS.clear();
            lastSlot = null;
        }
    }

    public static byte lookup(ServerLevel level, BlockPos pos) {
        LevelClaimSlot slot = getExistingSlot(level);
        if (slot == null) {
            return MISS;
        }
        long now = level.getGameTime();
        long ck = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
        synchronized (slot) {
            if (slot.tick != now) {
                return MISS;
            }
            return slot.chunkStates.get(ck);
        }
    }

    public static void store(ServerLevel level, BlockPos pos, boolean claimed) {
        LevelClaimSlot slot = getOrCreateSlot(level);
        long now = level.getGameTime();
        long ck = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
        synchronized (slot) {
            if (slot.tick != now) {
                slot.tick = now;
                slot.chunkStates.clear();
            }
            if (slot.chunkStates.size() < MAX_CHUNKS_PER_TICK) {
                slot.chunkStates.put(ck, claimed ? CLAIMED : UNCLAIMED);
            }
        }
    }

    private static LevelClaimSlot getExistingSlot(ServerLevel level) {
        LastClaimSlot cur = lastSlot;
        if (cur != null && cur.levelRef().get() == level) {
            return cur.slot();
        }
        synchronized (SLOTS) {
            LevelClaimSlot slot = SLOTS.get(level);
            if (slot != null) {
                lastSlot = new LastClaimSlot(new WeakReference<>(level), slot);
            }
            return slot;
        }
    }

    private static LevelClaimSlot getOrCreateSlot(ServerLevel level) {
        LastClaimSlot cur = lastSlot;
        if (cur != null && cur.levelRef().get() == level) {
            return cur.slot();
        }
        synchronized (SLOTS) {
            LevelClaimSlot slot = SLOTS.get(level);
            if (slot == null) {
                slot = new LevelClaimSlot();
                SLOTS.put(level, slot);
            }
            lastSlot = new LastClaimSlot(new WeakReference<>(level), slot);
            return slot;
        }
    }
}
