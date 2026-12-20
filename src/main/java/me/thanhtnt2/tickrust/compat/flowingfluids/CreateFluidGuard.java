package me.thanhtnt2.tickrust.compat.flowingfluids;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

public final class CreateFluidGuard {
    private static final int MAX_AABB_VOLUME = 64;

    private CreateFluidGuard() {
    }

    public static boolean shouldSkipEntityTick(EntityTickEvent.Pre event) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_CREATE) || event == null) {
            return false;
        }
        Entity entity = event.getEntity();
        if (entity == null) {
            return false;
        }
        Level level = entity.level();
        if (level.isClientSide() || !entity.isAlive()) {
            return true;
        }
        if (entity.isInFluidType()) {
            return false;
        }
        if (!(level instanceof ServerLevel serverLevel)) {
            return false;
        }
        return !hasAnyFluidInUndeflatedAabb(serverLevel, entity.getBoundingBox());
    }

    private static boolean hasAnyFluidInUndeflatedAabb(ServerLevel level, AABB bb) {
        int minX = Mth.floor(bb.minX);
        int maxX = Mth.floor(bb.maxX);
        int minY = Math.max(level.getMinBuildHeight(), Mth.floor(bb.minY));
        int maxY = Math.min(level.getMaxBuildHeight() - 1, Mth.floor(bb.maxY));
        int minZ = Mth.floor(bb.minZ);
        int maxZ = Mth.floor(bb.maxZ);
        if (minY > maxY) {
            return false;
        }
        long vol = (long) (maxX - minX + 1) * (long) (maxY - minY + 1) * (long) (maxZ - minZ + 1);
        if (vol <= 0L || vol > MAX_AABB_VOLUME) {
            return true;
        }
        ServerChunkCache chunkSource = level.getChunkSource();
        int minCx = minX >> 4;
        int maxCx = maxX >> 4;
        int minCz = minZ >> 4;
        int maxCz = maxZ >> 4;
        int minSy = minY >> 4;
        int maxSy = maxY >> 4;

        for (int cx = minCx; cx <= maxCx; cx++) {
            int bx0 = Math.max(minX, cx << 4);
            int bx1 = Math.min(maxX, (cx << 4) + 15);
            for (int cz = minCz; cz <= maxCz; cz++) {
                LevelChunk chunk = chunkSource.getChunkNow(cx, cz);
                if (chunk == null) {
                    return true;
                }
                int bz0 = Math.max(minZ, cz << 4);
                int bz1 = Math.min(maxZ, (cz << 4) + 15);
                for (int sy = minSy; sy <= maxSy; sy++) {
                    int secIdx = chunk.getSectionIndexFromSectionY(sy);
                    if (secIdx < 0 || secIdx >= chunk.getSectionsCount()) {
                        continue;
                    }
                    LevelChunkSection section = chunk.getSection(secIdx);
                    if (section == null || section.hasOnlyAir()) {
                        continue;
                    }
                    int by0 = Math.max(minY, sy << 4);
                    int by1 = Math.min(maxY, (sy << 4) + 15);
                    for (int y = by0; y <= by1; y++) {
                        int ly = y & 15;
                        for (int z = bz0; z <= bz1; z++) {
                            int lz = z & 15;
                            for (int x = bx0; x <= bx1; x++) {
                                if (!section.getFluidState(x & 15, ly, lz).isEmpty()) {
                                    return true;
                                }
                            }
                        }
                    }
                }
            }
        }
        return false;
    }
}
