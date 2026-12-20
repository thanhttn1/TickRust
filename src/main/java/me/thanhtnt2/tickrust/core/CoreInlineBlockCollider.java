package me.thanhtnt2.tickrust.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;

public final class CoreInlineBlockCollider {
    private static final double EPSILON = 1.0E-7;
    private static final int MAX_SWEEP_SPAN = 8;

    private static final ClassValue<Boolean> OVERRIDES_CAN_STAND_ON_FLUID = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            Class<?> cur = type;
            while (cur != null && cur != LivingEntity.class && cur != Object.class) {
                try {
                    cur.getDeclaredMethod("canStandOnFluid", FluidState.class);
                    return Boolean.TRUE;
                } catch (NoSuchMethodException ignored) {
                    cur = cur.getSuperclass();
                } catch (Throwable ignored) {
                    return Boolean.TRUE;
                }
            }
            return Boolean.FALSE;
        }
    };

    private CoreInlineBlockCollider() {
    }

    public static Vec3 tryCollideBoundingBox(
            Entity entity,
            Vec3 vec,
            AABB aabb,
            Level level,
            List<VoxelShape> potentialHits
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_INLINE_BLOCK_COLLISION)) {
            return null;
        }
        if (!(level instanceof ServerLevel sl) || vec == null || aabb == null) {
            return null;
        }
        if (potentialHits != null && !potentialHits.isEmpty()) {
            return null;
        }
        if (entity instanceof LivingEntity && OVERRIDES_CAN_STAND_ON_FLUID.get(entity.getClass())) {
            return null;
        }
        double dx = vec.x;
        double dy = vec.y;
        double dz = vec.z;
        if (dx == 0.0 && dy == 0.0 && dz == 0.0) {
            return vec;
        }
        if (!Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)
                || !Double.isFinite(aabb.minX) || !Double.isFinite(aabb.maxX)
                || !Double.isFinite(aabb.minY) || !Double.isFinite(aabb.maxY)
                || !Double.isFinite(aabb.minZ) || !Double.isFinite(aabb.maxZ)) {
            return null;
        }
        if (sl.getClass().getName().contains("SubLevel")) {
            return null;
        }

        double sweepMinX = dx < 0.0 ? aabb.minX + dx : aabb.minX;
        double sweepMaxX = dx > 0.0 ? aabb.maxX + dx : aabb.maxX;
        double sweepMinY = dy < 0.0 ? aabb.minY + dy : aabb.minY;
        double sweepMaxY = dy > 0.0 ? aabb.maxY + dy : aabb.maxY;
        double sweepMinZ = dz < 0.0 ? aabb.minZ + dz : aabb.minZ;
        double sweepMaxZ = dz > 0.0 ? aabb.maxZ + dz : aabb.maxZ;

        if (entity != null) {
            WorldBorder border = sl.getWorldBorder();
            if (sweepMinX <= border.getMinX() + 1.0 || sweepMaxX >= border.getMaxX() - 1.0
                    || sweepMinZ <= border.getMinZ() + 1.0 || sweepMaxZ >= border.getMaxZ() - 1.0) {
                return null;
            }
        }

        int minBx = Mth.floor(sweepMinX - EPSILON);
        int maxBx = Mth.floor(sweepMaxX + EPSILON);
        int minBy = Mth.floor(sweepMinY - EPSILON);
        int maxBy = Mth.floor(sweepMaxY + EPSILON);
        int minBz = Mth.floor(sweepMinZ - EPSILON);
        int maxBz = Mth.floor(sweepMaxZ + EPSILON);

        if (minBy < sl.getMinBuildHeight() || maxBy >= sl.getMaxBuildHeight()) {
            return null;
        }
        if ((maxBx - minBx) > MAX_SWEEP_SPAN || (maxBy - minBy) > MAX_SWEEP_SPAN || (maxBz - minBz) > MAX_SWEEP_SPAN) {
            return null;
        }

        int minCx = minBx >> 4;
        int maxCx = maxBx >> 4;
        int minSy = minBy >> 4;
        int maxSy = maxBy >> 4;
        int minCz = minBz >> 4;
        int maxCz = maxBz >> 4;

        // Fast single-section path (~90% of entity moves)
        if (minCx == maxCx && minSy == maxSy && minCz == maxCz) {
            CoreVoxelGridBridge.JavaBitSection sec = CoreVoxelGridBridge.getOrBuildJavaBitSection(sl, minCx, minSy, minCz);
            if (sec == null) {
                return null;
            }
            int scan = scanSectionRange(sec, minBx & 15, maxBx & 15, minBy & 15, maxBy & 15, minBz & 15, maxBz & 15);
            if (scan < 0) {
                return null;
            }
            if (scan == 0) {
                return vec;
            }
            return resolveSingleSection(sec, minCx << 4, minSy << 4, minCz << 4, aabb, dx, dy, dz, vec);
        }

        // Multi-section path (at most 2x2x2 sections since span <= 8)
        int anySolid = 0;
        for (int sy = minSy; sy <= maxSy; sy++) {
            int ly0 = sy == minSy ? (minBy & 15) : 0;
            int ly1 = sy == maxSy ? (maxBy & 15) : 15;
            for (int cz = minCz; cz <= maxCz; cz++) {
                int lz0 = cz == minCz ? (minBz & 15) : 0;
                int lz1 = cz == maxCz ? (maxBz & 15) : 15;
                for (int cx = minCx; cx <= maxCx; cx++) {
                    CoreVoxelGridBridge.JavaBitSection sec = CoreVoxelGridBridge.getOrBuildJavaBitSection(sl, cx, sy, cz);
                    if (sec == null) {
                        return null;
                    }
                    int lx0 = cx == minCx ? (minBx & 15) : 0;
                    int lx1 = cx == maxCx ? (maxBx & 15) : 15;
                    int scan = scanSectionRange(sec, lx0, lx1, ly0, ly1, lz0, lz1);
                    if (scan < 0) {
                        return null;
                    }
                    anySolid |= scan;
                }
            }
        }
        if (anySolid == 0) {
            return vec;
        }
        return resolveMultiSection(sl, aabb, dx, dy, dz, vec);
    }

    // Returns -1 if any complex bit is set, 0 if all air/non-solid, 1 if solid present and complex==0.
    private static int scanSectionRange(
            CoreVoxelGridBridge.JavaBitSection sec,
            int lx0, int lx1,
            int ly0, int ly1,
            int lz0, int lz1
    ) {
        long[] solid = sec.solid;
        long[] complex = sec.complex;
        boolean checkComplex = sec.complexCount != 0;
        int xWidth = lx1 - lx0 + 1;
        long xRowMask = (xWidth == 16 ? 0xFFFFL : ((1L << xWidth) - 1L)) << lx0;
        boolean hasSolid = false;

        int wz0 = lz0 >> 2;
        int wz1 = lz1 >> 2;
        for (int wz = wz0; wz <= wz1; wz++) {
            int zStart = Math.max(lz0, wz << 2) & 3;
            int zEnd = Math.min(lz1, (wz << 2) + 3) & 3;
            long mask = 0L;
            for (int zInWord = zStart; zInWord <= zEnd; zInWord++) {
                mask |= xRowMask << (zInWord << 4);
            }
            for (int ly = ly0; ly <= ly1; ly++) {
                int wIdx = (ly << 2) | wz;
                if (checkComplex && (complex[wIdx] & mask) != 0L) {
                    return -1;
                }
                if ((solid[wIdx] & mask) != 0L) {
                    hasSolid = true;
                }
            }
        }
        return hasSolid ? 1 : 0;
    }

    private static Vec3 resolveSingleSection(
            CoreVoxelGridBridge.JavaBitSection sec,
            int baseX, int baseY, int baseZ,
            AABB aabb,
            double dx, double dy, double dz,
            Vec3 origVec
    ) {
        double minX = aabb.minX;
        double maxX = aabb.maxX;
        double minY = aabb.minY;
        double maxY = aabb.maxY;
        double minZ = aabb.minZ;
        double maxZ = aabb.maxZ;
        long[] solid = sec.solid;

        double ry = dy;
        if (ry != 0.0) {
            ry = collideAxisYSingle(solid, baseX, baseY, baseZ, minX, maxX, minY, maxY, minZ, maxZ, ry);
            if (ry != 0.0) {
                minY += ry;
                maxY += ry;
            }
        }

        double rx = dx;
        double rz = dz;
        boolean zFirst = Math.abs(rx) < Math.abs(rz);
        if (zFirst) {
            if (rz != 0.0) {
                rz = collideAxisZSingle(solid, baseX, baseY, baseZ, minX, maxX, minY, maxY, minZ, maxZ, rz);
                if (rz != 0.0) {
                    minZ += rz;
                    maxZ += rz;
                }
            }
            if (rx != 0.0) {
                rx = collideAxisXSingle(solid, baseX, baseY, baseZ, minX, maxX, minY, maxY, minZ, maxZ, rx);
            }
        } else {
            if (rx != 0.0) {
                rx = collideAxisXSingle(solid, baseX, baseY, baseZ, minX, maxX, minY, maxY, minZ, maxZ, rx);
                if (rx != 0.0) {
                    minX += rx;
                    maxX += rx;
                }
            }
            if (rz != 0.0) {
                rz = collideAxisZSingle(solid, baseX, baseY, baseZ, minX, maxX, minY, maxY, minZ, maxZ, rz);
            }
        }

        if (rx == dx && ry == dy && rz == dz) {
            return origVec;
        }
        return new Vec3(rx, ry, rz);
    }

    private static double collideAxisYSingle(
            long[] solid, int baseX, int baseY, int baseZ,
            double minX, double maxX, double minY, double maxY, double minZ, double maxZ, double dy
    ) {
        if (Math.abs(dy) < EPSILON) {
            return 0.0;
        }
        int x0 = Mth.floor(minX + EPSILON) - baseX;
        int x1 = Mth.floor(maxX - EPSILON) - baseX;
        int z0 = Mth.floor(minZ + EPSILON) - baseZ;
        int z1 = Mth.floor(maxZ - EPSILON) - baseZ;
        if (x0 > x1 || z0 > z1) {
            return dy;
        }
        if (dy > 0.0) {
            int y0 = Math.max(0, Mth.floor(maxY - EPSILON) - baseY);
            int y1 = Math.min(15, Mth.floor(maxY + dy + EPSILON) - baseY);
            for (int ly = y0; ly <= y1; ly++) {
                double blockMin = baseY + ly;
                if (blockMin < maxY - EPSILON) {
                    continue;
                }
                if (anySolidInSlice(solid, ly, x0, x1, z0, z1)) {
                    double d = blockMin - maxY;
                    if (d < dy) {
                        dy = d < EPSILON ? 0.0 : d;
                    }
                    break;
                }
            }
        } else {
            int yStart = Math.min(15, Mth.floor(minY + EPSILON) - baseY);
            int yEnd = Math.max(0, Mth.floor(minY + dy - EPSILON) - baseY);
            for (int ly = yStart; ly >= yEnd; ly--) {
                double blockMax = baseY + ly + 1;
                if (blockMax > minY + EPSILON) {
                    continue;
                }
                if (anySolidInSlice(solid, ly, x0, x1, z0, z1)) {
                    double d = blockMax - minY;
                    if (d > dy) {
                        dy = d > -EPSILON ? 0.0 : d;
                    }
                    break;
                }
            }
        }
        return Math.abs(dy) < EPSILON ? 0.0 : dy;
    }

    private static double collideAxisXSingle(
            long[] solid, int baseX, int baseY, int baseZ,
            double minX, double maxX, double minY, double maxY, double minZ, double maxZ, double dx
    ) {
        if (Math.abs(dx) < EPSILON) {
            return 0.0;
        }
        int y0 = Mth.floor(minY + EPSILON) - baseY;
        int y1 = Mth.floor(maxY - EPSILON) - baseY;
        int z0 = Mth.floor(minZ + EPSILON) - baseZ;
        int z1 = Mth.floor(maxZ - EPSILON) - baseZ;
        if (y0 > y1 || z0 > z1) {
            return dx;
        }
        if (dx > 0.0) {
            int x0 = Math.max(0, Mth.floor(maxX - EPSILON) - baseX);
            int x1 = Math.min(15, Mth.floor(maxX + dx + EPSILON) - baseX);
            for (int lx = x0; lx <= x1; lx++) {
                double blockMin = baseX + lx;
                if (blockMin < maxX - EPSILON) {
                    continue;
                }
                if (anySolidInXPlane(solid, lx, y0, y1, z0, z1)) {
                    double d = blockMin - maxX;
                    if (d < dx) {
                        dx = d < EPSILON ? 0.0 : d;
                    }
                    break;
                }
            }
        } else {
            int xStart = Math.min(15, Mth.floor(minX + EPSILON) - baseX);
            int xEnd = Math.max(0, Mth.floor(minX + dx - EPSILON) - baseX);
            for (int lx = xStart; lx >= xEnd; lx--) {
                double blockMax = baseX + lx + 1;
                if (blockMax > minX + EPSILON) {
                    continue;
                }
                if (anySolidInXPlane(solid, lx, y0, y1, z0, z1)) {
                    double d = blockMax - minX;
                    if (d > dx) {
                        dx = d > -EPSILON ? 0.0 : d;
                    }
                    break;
                }
            }
        }
        return Math.abs(dx) < EPSILON ? 0.0 : dx;
    }

    private static double collideAxisZSingle(
            long[] solid, int baseX, int baseY, int baseZ,
            double minX, double maxX, double minY, double maxY, double minZ, double maxZ, double dz
    ) {
        if (Math.abs(dz) < EPSILON) {
            return 0.0;
        }
        int x0 = Mth.floor(minX + EPSILON) - baseX;
        int x1 = Mth.floor(maxX - EPSILON) - baseX;
        int y0 = Mth.floor(minY + EPSILON) - baseY;
        int y1 = Mth.floor(maxY - EPSILON) - baseY;
        if (x0 > x1 || y0 > y1) {
            return dz;
        }
        if (dz > 0.0) {
            int z0 = Math.max(0, Mth.floor(maxZ - EPSILON) - baseZ);
            int z1 = Math.min(15, Mth.floor(maxZ + dz + EPSILON) - baseZ);
            for (int lz = z0; lz <= z1; lz++) {
                double blockMin = baseZ + lz;
                if (blockMin < maxZ - EPSILON) {
                    continue;
                }
                if (anySolidInZPlane(solid, lz, x0, x1, y0, y1)) {
                    double d = blockMin - maxZ;
                    if (d < dz) {
                        dz = d < EPSILON ? 0.0 : d;
                    }
                    break;
                }
            }
        } else {
            int zStart = Math.min(15, Mth.floor(minZ + EPSILON) - baseZ);
            int zEnd = Math.max(0, Mth.floor(minZ + dz - EPSILON) - baseZ);
            for (int lz = zStart; lz >= zEnd; lz--) {
                double blockMax = baseZ + lz + 1;
                if (blockMax > minZ + EPSILON) {
                    continue;
                }
                if (anySolidInZPlane(solid, lz, x0, x1, y0, y1)) {
                    double d = blockMax - minZ;
                    if (d > dz) {
                        dz = d > -EPSILON ? 0.0 : d;
                    }
                    break;
                }
            }
        }
        return Math.abs(dz) < EPSILON ? 0.0 : dz;
    }

    private static boolean anySolidInSlice(long[] solid, int ly, int x0, int x1, int z0, int z1) {
        int cx0 = Math.max(0, x0);
        int cx1 = Math.min(15, x1);
        int cz0 = Math.max(0, z0);
        int cz1 = Math.min(15, z1);
        if (cx0 > cx1 || cz0 > cz1) {
            return false;
        }
        int xw = cx1 - cx0 + 1;
        long xMask = (xw == 16 ? 0xFFFFL : ((1L << xw) - 1L)) << cx0;
        int wz0 = cz0 >> 2;
        int wz1 = cz1 >> 2;
        for (int wz = wz0; wz <= wz1; wz++) {
            int zs = Math.max(cz0, wz << 2) & 3;
            int ze = Math.min(cz1, (wz << 2) + 3) & 3;
            long mask = 0L;
            for (int zz = zs; zz <= ze; zz++) {
                mask |= xMask << (zz << 4);
            }
            if ((solid[(ly << 2) | wz] & mask) != 0L) {
                return true;
            }
        }
        return false;
    }

    private static boolean anySolidInXPlane(long[] solid, int lx, int y0, int y1, int z0, int z1) {
        int cy0 = Math.max(0, y0);
        int cy1 = Math.min(15, y1);
        int cz0 = Math.max(0, z0);
        int cz1 = Math.min(15, z1);
        if (cy0 > cy1 || cz0 > cz1) {
            return false;
        }
        long xBit = 1L << lx;
        int wz0 = cz0 >> 2;
        int wz1 = cz1 >> 2;
        for (int wz = wz0; wz <= wz1; wz++) {
            int zs = Math.max(cz0, wz << 2) & 3;
            int ze = Math.min(cz1, (wz << 2) + 3) & 3;
            long mask = 0L;
            for (int zz = zs; zz <= ze; zz++) {
                mask |= xBit << (zz << 4);
            }
            for (int ly = cy0; ly <= cy1; ly++) {
                if ((solid[(ly << 2) | wz] & mask) != 0L) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean anySolidInZPlane(long[] solid, int lz, int x0, int x1, int y0, int y1) {
        int cx0 = Math.max(0, x0);
        int cx1 = Math.min(15, x1);
        int cy0 = Math.max(0, y0);
        int cy1 = Math.min(15, y1);
        if (cx0 > cx1 || cy0 > cy1) {
            return false;
        }
        int xw = cx1 - cx0 + 1;
        long xMask = (xw == 16 ? 0xFFFFL : ((1L << xw) - 1L)) << cx0;
        int wz = lz >> 2;
        long mask = xMask << ((lz & 3) << 4);
        for (int ly = cy0; ly <= cy1; ly++) {
            if ((solid[(ly << 2) | wz] & mask) != 0L) {
                return true;
            }
        }
        return false;
    }

    private static Vec3 resolveMultiSection(
            ServerLevel sl,
            AABB aabb,
            double dx, double dy, double dz,
            Vec3 origVec
    ) {
        double minX = aabb.minX;
        double maxX = aabb.maxX;
        double minY = aabb.minY;
        double maxY = aabb.maxY;
        double minZ = aabb.minZ;
        double maxZ = aabb.maxZ;

        double ry = dy;
        if (ry != 0.0) {
            ry = collideAxisYMulti(sl, minX, maxX, minY, maxY, minZ, maxZ, ry);
            if (ry != 0.0) {
                minY += ry;
                maxY += ry;
            }
        }
        double rx = dx;
        double rz = dz;
        boolean zFirst = Math.abs(rx) < Math.abs(rz);
        if (zFirst) {
            if (rz != 0.0) {
                rz = collideAxisZMulti(sl, minX, maxX, minY, maxY, minZ, maxZ, rz);
                if (rz != 0.0) {
                    minZ += rz;
                    maxZ += rz;
                }
            }
            if (rx != 0.0) {
                rx = collideAxisXMulti(sl, minX, maxX, minY, maxY, minZ, maxZ, rx);
            }
        } else {
            if (rx != 0.0) {
                rx = collideAxisXMulti(sl, minX, maxX, minY, maxY, minZ, maxZ, rx);
                if (rx != 0.0) {
                    minX += rx;
                    maxX += rx;
                }
            }
            if (rz != 0.0) {
                rz = collideAxisZMulti(sl, minX, maxX, minY, maxY, minZ, maxZ, rz);
            }
        }
        if (rx == dx && ry == dy && rz == dz) {
            return origVec;
        }
        return new Vec3(rx, ry, rz);
    }

    private static double collideAxisYMulti(
            ServerLevel sl, double minX, double maxX, double minY, double maxY, double minZ, double maxZ, double dy
    ) {
        if (Math.abs(dy) < EPSILON) {
            return 0.0;
        }
        int x0 = Mth.floor(minX + EPSILON);
        int x1 = Mth.floor(maxX - EPSILON);
        int z0 = Mth.floor(minZ + EPSILON);
        int z1 = Mth.floor(maxZ - EPSILON);
        if (x0 > x1 || z0 > z1) {
            return dy;
        }
        if (dy > 0.0) {
            int y0 = Mth.floor(maxY - EPSILON);
            int y1 = Mth.floor(maxY + dy + EPSILON);
            for (int by = y0; by <= y1; by++) {
                if (by < maxY - EPSILON) {
                    continue;
                }
                if (anySolidBlockWorld(sl, x0, x1, by, by, z0, z1)) {
                    double d = by - maxY;
                    if (d < dy) {
                        dy = d < EPSILON ? 0.0 : d;
                    }
                    break;
                }
            }
        } else {
            int yStart = Mth.floor(minY + EPSILON);
            int yEnd = Mth.floor(minY + dy - EPSILON);
            for (int by = yStart; by >= yEnd; by--) {
                if (by + 1 > minY + EPSILON) {
                    continue;
                }
                if (anySolidBlockWorld(sl, x0, x1, by, by, z0, z1)) {
                    double d = (by + 1) - minY;
                    if (d > dy) {
                        dy = d > -EPSILON ? 0.0 : d;
                    }
                    break;
                }
            }
        }
        return Math.abs(dy) < EPSILON ? 0.0 : dy;
    }

    private static double collideAxisXMulti(
            ServerLevel sl, double minX, double maxX, double minY, double maxY, double minZ, double maxZ, double dx
    ) {
        if (Math.abs(dx) < EPSILON) {
            return 0.0;
        }
        int y0 = Mth.floor(minY + EPSILON);
        int y1 = Mth.floor(maxY - EPSILON);
        int z0 = Mth.floor(minZ + EPSILON);
        int z1 = Mth.floor(maxZ - EPSILON);
        if (y0 > y1 || z0 > z1) {
            return dx;
        }
        if (dx > 0.0) {
            int x0 = Mth.floor(maxX - EPSILON);
            int x1 = Mth.floor(maxX + dx + EPSILON);
            for (int bx = x0; bx <= x1; bx++) {
                if (bx < maxX - EPSILON) {
                    continue;
                }
                if (anySolidBlockWorld(sl, bx, bx, y0, y1, z0, z1)) {
                    double d = bx - maxX;
                    if (d < dx) {
                        dx = d < EPSILON ? 0.0 : d;
                    }
                    break;
                }
            }
        } else {
            int xStart = Mth.floor(minX + EPSILON);
            int xEnd = Mth.floor(minX + dx - EPSILON);
            for (int bx = xStart; bx >= xEnd; bx--) {
                if (bx + 1 > minX + EPSILON) {
                    continue;
                }
                if (anySolidBlockWorld(sl, bx, bx, y0, y1, z0, z1)) {
                    double d = (bx + 1) - minX;
                    if (d > dx) {
                        dx = d > -EPSILON ? 0.0 : d;
                    }
                    break;
                }
            }
        }
        return Math.abs(dx) < EPSILON ? 0.0 : dx;
    }

    private static double collideAxisZMulti(
            ServerLevel sl, double minX, double maxX, double minY, double maxY, double minZ, double maxZ, double dz
    ) {
        if (Math.abs(dz) < EPSILON) {
            return 0.0;
        }
        int x0 = Mth.floor(minX + EPSILON);
        int x1 = Mth.floor(maxX - EPSILON);
        int y0 = Mth.floor(minY + EPSILON);
        int y1 = Mth.floor(maxY - EPSILON);
        if (x0 > x1 || y0 > y1) {
            return dz;
        }
        if (dz > 0.0) {
            int z0 = Mth.floor(maxZ - EPSILON);
            int z1 = Mth.floor(maxZ + dz + EPSILON);
            for (int bz = z0; bz <= z1; bz++) {
                if (bz < maxZ - EPSILON) {
                    continue;
                }
                if (anySolidBlockWorld(sl, x0, x1, y0, y1, bz, bz)) {
                    double d = bz - maxZ;
                    if (d < dz) {
                        dz = d < EPSILON ? 0.0 : d;
                    }
                    break;
                }
            }
        } else {
            int zStart = Mth.floor(minZ + EPSILON);
            int zEnd = Mth.floor(minZ + dz - EPSILON);
            for (int bz = zStart; bz >= zEnd; bz--) {
                if (bz + 1 > minZ + EPSILON) {
                    continue;
                }
                if (anySolidBlockWorld(sl, x0, x1, y0, y1, bz, bz)) {
                    double d = (bz + 1) - minZ;
                    if (d > dz) {
                        dz = d > -EPSILON ? 0.0 : d;
                    }
                    break;
                }
            }
        }
        return Math.abs(dz) < EPSILON ? 0.0 : dz;
    }

    private static boolean anySolidBlockWorld(ServerLevel sl, int x0, int x1, int y0, int y1, int z0, int z1) {
        int minCx = x0 >> 4;
        int maxCx = x1 >> 4;
        int minSy = y0 >> 4;
        int maxSy = y1 >> 4;
        int minCz = z0 >> 4;
        int maxCz = z1 >> 4;
        for (int sy = minSy; sy <= maxSy; sy++) {
            int ly0 = sy == minSy ? (y0 & 15) : 0;
            int ly1 = sy == maxSy ? (y1 & 15) : 15;
            for (int cz = minCz; cz <= maxCz; cz++) {
                int lz0 = cz == minCz ? (z0 & 15) : 0;
                int lz1 = cz == maxCz ? (z1 & 15) : 15;
                for (int cx = minCx; cx <= maxCx; cx++) {
                    CoreVoxelGridBridge.JavaBitSection sec = CoreVoxelGridBridge.getCachedJavaBitSection(sl, cx, sy, cz);
                    if (sec == null) {
                        continue;
                    }
                    int lx0 = cx == minCx ? (x0 & 15) : 0;
                    int lx1 = cx == maxCx ? (x1 & 15) : 15;
                    int scan = scanSectionRange(sec, lx0, lx1, ly0, ly1, lz0, lz1);
                    if (scan != 0) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
