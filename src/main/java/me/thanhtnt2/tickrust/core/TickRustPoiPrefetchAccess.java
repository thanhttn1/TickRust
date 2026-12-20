package me.thanhtnt2.tickrust.core;

import net.minecraft.world.level.ChunkPos;

public interface TickRustPoiPrefetchAccess {
    void tickrust$prefetchColumn(ChunkPos pos);

    void tickrust$sweepExpiredPrefetches(long nowMs);

    void tickrust$clearPrefetches();
}
