package me.thanhtnt2.tickrust.mixin.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
public abstract class ChunkMapTrackerMixin {
    @Shadow
    @Final
    Entity entity;

    @Shadow
    @Final
    private int range;

    @Unique
    private long tickrust$lastEntityBlockKey = Long.MIN_VALUE;

    @Unique
    private int tickrust$lastPlayerCount = -1;

    @Unique
    private long tickrust$lastPlayerPosHash = 0L;

    @Unique
    private long tickrust$lastFullTick = Long.MIN_VALUE;

    @Inject(method = "updatePlayers", at = @At("HEAD"), cancellable = true)
    private void tickrust$skipUnchangedVisibility(List<ServerPlayer> players, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_TRACKER_DIFF)) {
            return;
        }
        int pCount = players.size();
        if (pCount == 0) {
            this.tickrust$lastPlayerCount = 0;
            return;
        }
        long now = this.entity.level().getGameTime();
        if (now - this.tickrust$lastFullTick >= 20L || pCount != this.tickrust$lastPlayerCount) {
            this.tickrust$recordState(players, pCount, now);
            return;
        }
        long eKey = (((long) (int) Math.floor(this.entity.getX()) >> 2) << 32)
                ^ (((long) (int) Math.floor(this.entity.getZ()) >> 2) & 0xFFFF_FFFFL);
        if (eKey != this.tickrust$lastEntityBlockKey) {
            this.tickrust$recordState(players, pCount, now);
            return;
        }
        long pHash = tickrust$computePlayerHash(players, pCount);
        if (pHash != this.tickrust$lastPlayerPosHash) {
            this.tickrust$lastPlayerPosHash = pHash;
            this.tickrust$lastFullTick = now;
            return;
        }
        double r = this.range;
        double innerSq = (r > 10.0) ? (r - 10.0) * (r - 10.0) : -1.0;
        double outerSq = (r + 10.0) * (r + 10.0);
        double ex = this.entity.getX();
        double ez = this.entity.getZ();
        for (int i = 0; i < pCount; i++) {
            ServerPlayer sp = players.get(i);
            if (sp.isRemoved() || sp.level() != this.entity.level()) {
                this.tickrust$lastFullTick = now;
                return;
            }
            double dx = sp.getX() - ex;
            double dz = sp.getZ() - ez;
            double dSq = dx * dx + dz * dz;
            if (dSq >= innerSq && dSq <= outerSq) {
                this.tickrust$lastFullTick = now;
                return;
            }
        }
        ci.cancel();
    }

    @Unique
    private void tickrust$recordState(List<ServerPlayer> players, int pCount, long now) {
        this.tickrust$lastEntityBlockKey = (((long) (int) Math.floor(this.entity.getX()) >> 2) << 32)
                ^ (((long) (int) Math.floor(this.entity.getZ()) >> 2) & 0xFFFF_FFFFL);
        this.tickrust$lastPlayerCount = pCount;
        this.tickrust$lastPlayerPosHash = tickrust$computePlayerHash(players, pCount);
        this.tickrust$lastFullTick = now;
    }

    @Unique
    private static long tickrust$computePlayerHash(List<ServerPlayer> players, int pCount) {
        long h = 0x9E37_79B9_7F4A_7C15L;
        for (int i = 0; i < pCount; i++) {
            ServerPlayer sp = players.get(i);
            long px = ((long) (int) Math.floor(sp.getX())) >> 2;
            long pz = ((long) (int) Math.floor(sp.getZ())) >> 2;
            h = (h * 31L) ^ (px * 0x517C_C1B7_2722_0A95L) ^ pz ^ sp.getId();
        }
        return h;
    }
}
