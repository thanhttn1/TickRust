package me.thanhtnt2.tickrust.core;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;

import java.util.List;

public final class CoreTrackerDiffEngine {
    private static final double COALESCE_MSPT_THRESHOLD = 32.0;
    private static final double COALESCE_FAR_DIST_SQ = 48.0 * 48.0;
    private static final double COALESCE_SLOW_SPEED_SQ = 0.0025;

    private CoreTrackerDiffEngine() {
    }

    public static boolean shouldCoalesceServerEntity(ServerLevel level, Entity entity, int tickCount, int updateInterval) {
        if (level == null || entity == null) {
            return false;
        }
        if (CoreMsptGovernor.currentEwmaMspt() < COALESCE_MSPT_THRESHOLD) {
            return false;
        }
        if (level.getClass().getName().contains("SubLevel")) {
            return false;
        }
        if (entity instanceof Player
                || entity instanceof Projectile
                || entity instanceof ItemFrame
                || entity instanceof PrimedTnt
                || entity instanceof EnderDragon
                || entity instanceof WitherBoss
                || entity instanceof Warden) {
            return false;
        }
        int baseInterval = Math.max(1, updateInterval);
        if (tickCount % 20 == 0 || tickCount % (baseInterval * 2) == 0) {
            return false;
        }
        Vec3 vel = entity.getDeltaMovement();
        if (vel.x * vel.x + vel.y * vel.y + vel.z * vel.z >= COALESCE_SLOW_SPEED_SQ) {
            return false;
        }
        List<ServerPlayer> players = level.players();
        int pCount = players.size();
        if (pCount == 0) {
            return true;
        }
        double ex = entity.getX();
        double ez = entity.getZ();
        for (int i = 0; i < pCount; i++) {
            ServerPlayer sp = players.get(i);
            double dx = sp.getX() - ex;
            double dz = sp.getZ() - ez;
            if (dx * dx + dz * dz <= COALESCE_FAR_DIST_SQ) {
                return false;
            }
            Entity camera = sp.getCamera();
            if (camera != null && camera != sp) {
                double cdx = camera.getX() - ex;
                double cdz = camera.getZ() - ez;
                if (cdx * cdx + cdz * cdz <= COALESCE_FAR_DIST_SQ) {
                    return false;
                }
            }
        }
        return true;
    }
}
